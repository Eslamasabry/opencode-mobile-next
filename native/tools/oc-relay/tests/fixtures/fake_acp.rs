use agent_client_protocol::schema::ProtocolVersion;
use serde_json::{json, Value};
use std::fs::OpenOptions;
use std::io::{self, BufRead, Write};
use std::path::PathBuf;
use std::thread;
use std::time::{Duration, Instant};

const SESSION: &str = "fixture-session";
const PERMISSION_ID: &str = "fixture-permission";

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let mut args = std::env::args_os().skip(1);
    let trace_path = args.next().map(PathBuf::from);
    let mut trace = trace_path.as_ref()
        .map(|path| OpenOptions::new().create(true).append(true).open(path)).transpose()?;
    let hold_final = trace_path.as_ref().map(|path| path.with_file_name("hold-final"));
    if let Some(file) = &mut trace {
        let configured_arg = args.next().and_then(|arg| arg.into_string().ok());
        writeln!(file, "{}", json!({"event": "spawn", "pid": std::process::id(),
            "cwd": std::env::current_dir()?, "arg": configured_arg}))?;
    }
    let mut output = io::stdout().lock();
    let mut turn = None;
    for line in io::stdin().lock().lines() {
        let message = serde_json::from_str::<Value>(&line?)?;
        if let Some(file) = &mut trace {
            if message["method"] == "session/prompt" {
                writeln!(file, "{}", json!({"event": "prompt"}))?;
            }
            if message.get("method").is_none() && message["id"] == PERMISSION_ID {
                writeln!(file, "{}", json!({"event": "permission-reply"}))?;
                if let Some(hold) = &hold_final {
                    let deadline = Instant::now() + Duration::from_secs(5);
                    while hold.exists() && Instant::now() < deadline {
                        thread::sleep(Duration::from_millis(10));
                    }
                }
            }
        }
        if message["method"] == "fixture/exit" {
            std::process::exit(7);
        }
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
        Some("fixture/burst") => {
            let mut frames = vec![update("buffer filler"); 2001];
            frames.push(reply(id, json!({})));
            frames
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
