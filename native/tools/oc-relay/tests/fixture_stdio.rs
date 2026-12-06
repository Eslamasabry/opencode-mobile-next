#![cfg(feature = "test-fixture")]

use serde_json::{json, Value};
use std::io::Write;
use std::process::{Command, Stdio};

#[test]
fn b_relay_000_fixture_serves_a_permission_gated_turn() {
    let mut child = Command::new(env!("CARGO_BIN_EXE_fake-acp"))
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .spawn()
        .expect("start the Cargo-built stdio fixture");

    let request = |id, method, params| json!({"jsonrpc": "2.0", "id": id, "method": method, "params": params});
    let mut input = child.stdin.take().expect("fixture has piped stdin");
    for message in [
        request(1, "initialize", json!({"protocolVersion": 1})),
        request(2, "session/new", json!({"cwd": "/fixture", "mcpServers": []})),
        request(3, "session/prompt", json!({
            "sessionId": "fixture-session", "prompt": [{"type": "text", "text": "Continue"}]
        })),
        json!({"jsonrpc": "2.0", "id": "fixture-permission", "result": {
            "outcome": {"outcome": "selected", "optionId": "allow"}
        }}),
    ] {
        writeln!(input, "{message}").expect("write a newline-delimited message");
    }
    drop(input);

    let output = child.wait_with_output().expect("reap the fixture");
    assert!(output.status.success());
    let stdout = String::from_utf8(output.stdout).expect("fixture stdout uses UTF-8");
    let messages: Vec<Value> = stdout.lines()
        .map(|line| serde_json::from_str(line).expect("one ACP message per line"))
        .collect();
    assert_eq!(messages.len(), 6);
    assert_eq!(messages[0]["result"]["protocolVersion"], 1);
    assert_eq!(messages[1]["result"]["sessionId"], "fixture-session");
    assert_eq!(messages[2]["params"]["update"]["content"]["text"], "before approval");
    assert_eq!(messages[3]["method"], "session/request_permission");
    assert_eq!(messages[3]["id"], "fixture-permission");
    assert_eq!(messages[4]["params"]["update"]["content"]["text"], "after approval");
    assert_eq!(messages[5]["id"], 3);
    assert_eq!(messages[5]["result"]["stopReason"], "end_turn");
}
