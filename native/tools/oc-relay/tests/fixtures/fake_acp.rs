use agent_client_protocol::schema::ProtocolVersion;
use serde_json::{json, Value};
use std::io::{self, BufRead, Write};

const SESSION: &str = "fixture-session";
const PERMISSION_ID: &str = "fixture-permission";

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let mut output = io::stdout().lock();
    let mut turn = None;
    for line in io::stdin().lock().lines() {
        let message = serde_json::from_str::<Value>(&line?)?;
        for response in handle(message, &mut turn) {
            serde_json::to_writer(&mut output, &response)?;
            writeln!(output)?;
        }
        output.flush()?;
    }
    Ok(())
}

fn handle(message: Value, turn: &mut Option<Value>) -> Vec<Value> {
    let id = &message["id"];
    match message["method"].as_str() {
        Some("initialize") => vec![reply(id, json!({
            "protocolVersion": ProtocolVersion::V1,
            "agentCapabilities": {"sessionCapabilities": {"close": {}}},
            "authMethods": [],
            "agentInfo": {"name": "fake-acp", "version": "0.1.0"}
        }))],
        Some("session/new") => vec![reply(id, json!({"sessionId": SESSION}))],
        Some("session/prompt") if turn.is_none() => {
            *turn = Some(id.clone());
            vec![update("before approval"), permission()]
        }
        Some("session/close") => vec![reply(id, json!({}))],
        None if id == PERMISSION_ID => match turn.take() {
            Some(prompt_id) if message["result"]["outcome"]["optionId"] == "allow" => {
                vec![update("after approval"), reply(&prompt_id, json!({"stopReason": "end_turn"}))]
            }
            Some(prompt_id) => vec![reply(&prompt_id, json!({"stopReason": "cancelled"}))],
            None => Vec::new(),
        },
        _ if id.is_null() => Vec::new(),
        _ => vec![json!({"jsonrpc": "2.0", "id": id, "error": {"code": -32601, "message": "Unsupported"}})],
    }
}

fn reply(id: &Value, result: Value) -> Value {
    json!({"jsonrpc": "2.0", "id": id, "result": result})
}

fn update(text: &str) -> Value {
    json!({"jsonrpc": "2.0", "method": "session/update", "params": {
        "sessionId": SESSION,
        "update": {"sessionUpdate": "agent_message_chunk", "content": {"type": "text", "text": text}}
    }})
}

fn permission() -> Value {
    json!({"jsonrpc": "2.0", "id": PERMISSION_ID, "method": "session/request_permission", "params": {
        "sessionId": SESSION,
        "toolCall": {"toolCallId": "fixture-call", "title": "Continue turn"},
        "options": [
            {"optionId": "allow", "name": "Allow once", "kind": "allow_once"},
            {"optionId": "reject", "name": "Reject once", "kind": "reject_once"}
        ]
    }})
}
