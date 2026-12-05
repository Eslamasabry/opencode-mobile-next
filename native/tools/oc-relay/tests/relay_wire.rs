#![cfg(all(unix, feature = "test-fixture"))]

use argon2::password_hash::{PasswordHasher, SaltString};
use argon2::{Algorithm, Argon2, Params, Version};
use nix::errno::Errno;
use nix::sys::signal::{kill, Signal};
use nix::unistd::Pid;
use rand::RngCore;
use serde_json::{json, Value};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::net::{SocketAddr, TcpStream};
use std::path::PathBuf;
use std::process::{Child, Command, Stdio};
use std::thread;
use std::time::{Duration, Instant};
use tempfile::TempDir;
use tungstenite::client::IntoClientRequest;
use tungstenite::protocol::frame::coding::CloseCode;
use tungstenite::protocol::CloseFrame;
use tungstenite::{Error, Message, WebSocket};

type Socket = WebSocket<TcpStream>;
const IO_TIMEOUT: Duration = Duration::from_secs(30);

struct Relay {
    child: Child,
    dir: TempDir,
    address: SocketAddr,
    password: String,
}

impl Relay {
    fn start(default_listen: bool, max_sessions: usize) -> Self {
        let Some(executable) = option_env!("CARGO_BIN_EXE_oc-relay") else {
            panic!("an authenticated client must be able to reach the relay listener");
        };
        let dir = tempfile::tempdir().unwrap();
        let workspace = dir.path().join("workspace");
        fs::create_dir(&workspace).unwrap();
        fs::create_dir(workspace.join("project")).unwrap();
        let mut bytes = [0u8; 24];
        rand::thread_rng().fill_bytes(&mut bytes);
        let password: String = bytes.iter().map(|byte| format!("{byte:02x}")).collect();
        let salt = SaltString::generate(rand::thread_rng());
        let argon2 = if default_listen {
            Argon2::default()
        } else {
            Argon2::new(Algorithm::Argon2id, Version::V0x13, Params::new(1024, 1, 1, None).unwrap())
        };
        let hash = argon2.hash_password(password.as_bytes(), &salt).unwrap().to_string();
        let config = json!({"password_hash": hash, "agents": [{
            "id": "fixture", "name": "Fixture", "version": "1", "cwd": workspace,
            "executable": env!("CARGO_BIN_EXE_fake-acp"),
            "args": [dir.path().join("trace"), PathBuf::from("configured-argument")],
            "allowed_roots": [workspace]
        }]});
        fs::write(dir.path().join("config.json"), config.to_string()).unwrap();
        let log = File::create(dir.path().join("relay.log")).unwrap();
        let mut command = Command::new(executable);
        command.arg("--config").arg(dir.path().join("config.json"))
            .arg("--max-sessions").arg(max_sessions.to_string())
            .stdout(log.try_clone().unwrap()).stderr(log).stdin(Stdio::null());
        if !default_listen {
            command.args(["--listen", "127.0.0.1:0"]);
        }
        let mut relay = Self {
            child: command.spawn().unwrap(), dir, password, address: "127.0.0.1:4100".parse().unwrap(),
        };
        relay.address = until("relay announces the bound address", || {
            let log = relay.log();
            log.lines().find_map(|line| line.strip_prefix("oc-relay listening on ")?.parse().ok())
        });
        relay
    }

    fn log(&self) -> String {
        fs::read_to_string(self.dir.path().join("relay.log")).unwrap_or_default()
    }

    fn trace(&self, name: &str) -> Vec<Value> {
        fs::read_to_string(self.dir.path().join("trace")).unwrap_or_default().lines()
            .filter_map(|line| serde_json::from_str::<Value>(line).ok())
            .filter(|event| event["event"] == name).collect()
    }

    fn http(&self, path: &str, password: Option<&str>) -> (u16, String) {
        let mut stream = self.stream();
        write!(stream, "GET {path} HTTP/1.1\r\nHost: {}\r\nConnection: close\r\n", self.address).unwrap();
        if let Some(password) = password {
            write!(stream, "Authorization: Bearer {password}\r\n").unwrap();
        }
        write!(stream, "\r\n").unwrap();
        let mut response = String::new();
        stream.read_to_string(&mut response).unwrap();
        let (headers, body) = response.split_once("\r\n\r\n").unwrap();
        let status = headers.split_whitespace().nth(1).unwrap().parse().unwrap();
        (status, body.to_owned())
    }

    fn upgrade(&self, query: &str, password: Option<&str>) -> Result<(Socket, String), u16> {
        let mut request = format!("ws://{}/acp?{query}", self.address).into_client_request().unwrap();
        if let Some(password) = password {
            request.headers_mut().insert("Authorization", format!("Bearer {password}").parse().unwrap());
        }
        match tungstenite::client(request, self.stream()) {
            Ok((socket, response)) => {
                let session = response.headers().get("X-OC-Relay-Session")
                    .map(|header| header.to_str().unwrap().to_owned()).unwrap_or_default();
                Ok((socket, session))
            }
            Err(tungstenite::HandshakeError::Failure(Error::Http(response))) => Err(response.status().as_u16()),
            Err(error) => panic!("relay must return an HTTP response to the upgrade request: {error:?}"),
        }
    }

    fn stream(&self) -> TcpStream {
        let stream = TcpStream::connect_timeout(&self.address, IO_TIMEOUT).expect("connect to the relay listener");
        stream.set_read_timeout(Some(IO_TIMEOUT)).unwrap();
        stream.set_write_timeout(Some(IO_TIMEOUT)).unwrap();
        stream
    }

    fn attach(&self) -> (Socket, String) {
        let (socket, session) = self.upgrade("agent=fixture", Some(&self.password))
            .expect("allowed agent upgrades");
        assert!(!session.is_empty(), "a new session must return its resume token");
        (socket, session)
    }

    fn resume(&self, session: &str, after: u64) -> Socket {
        until("resume the detached socket", || {
            match self.upgrade(&format!("resume={session}&after={after}"), Some(&self.password)) {
                Ok((socket, _)) => Some(socket),
                Err(409) => None,
                Err(status) => panic!("unexpected resume status {status}"),
            }
        })
    }

    fn child_pids(&self) -> Vec<Pid> {
        self.trace("spawn").iter().map(|event| Pid::from_raw(event["pid"].as_i64().unwrap() as i32)).collect()
    }
}

impl Drop for Relay {
    fn drop(&mut self) {
        let _ = kill(Pid::from_raw(self.child.id() as i32), Signal::SIGTERM);
        let deadline = Instant::now() + Duration::from_secs(10);
        while Instant::now() < deadline {
            if let Ok(Some(_)) = self.child.try_wait() {
                return;
            }
            thread::sleep(Duration::from_millis(20));
        }
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

fn until<T>(what: &str, mut try_once: impl FnMut() -> Option<T>) -> T {
    let deadline = Instant::now() + IO_TIMEOUT;
    loop {
        if let Some(value) = try_once() {
            return value;
        }
        assert!(Instant::now() < deadline, "{what}");
        thread::sleep(Duration::from_millis(20));
    }
}

fn send(socket: &mut Socket, message: Value) {
    socket.send(Message::Text(message.to_string().into())).unwrap();
}

fn request(socket: &mut Socket, id: u64, method: &str, params: Value) {
    send(socket, json!({"jsonrpc": "2.0", "id": id, "method": method, "params": params}));
}

fn frame(socket: &mut Socket) -> (u64, Value) {
    loop {
        match socket.read().expect("receive an ACP envelope") {
            Message::Text(text) => {
                let frame: Value = serde_json::from_str(&text).unwrap();
                return (frame["seq"].as_u64().unwrap(), frame["msg"].clone());
            }
            Message::Ping(_) => socket.flush().unwrap(),
            _ => panic!("expected a text envelope or ping"),
        }
    }
}

fn initialize(socket: &mut Socket) -> String {
    request(socket, 1, "initialize", json!({"protocolVersion": 1, "clientCapabilities": {}}));
    let (seq, initialized) = frame(socket);
    assert_eq!(seq, 1);
    assert_eq!(initialized["id"], 1);
    assert_eq!(initialized["result"]["protocolVersion"], 1);
    request(socket, 2, "session/new", json!({"cwd": "/fixture", "mcpServers": []}));
    let (seq, opened) = frame(socket);
    assert_eq!(seq, 2);
    assert_eq!(opened["id"], 2);
    opened["result"]["sessionId"].as_str().unwrap().to_owned()
}

fn prompt(socket: &mut Socket, session: &str) -> u64 {
    request(socket, 3, "session/prompt", json!({
        "sessionId": session, "prompt": [{"type": "text", "text": "Continue"}]
    }));
    let (seq, update) = frame(socket);
    assert_eq!(update["params"]["sessionId"], session);
    assert_eq!(update["params"]["update"]["content"]["text"], "before approval");
    seq
}

fn approve(socket: &mut Socket, permission: &Value) {
    assert_eq!(permission["method"], "session/request_permission");
    send(socket, json!({"jsonrpc": "2.0", "id": permission["id"], "result": {
        "outcome": {"outcome": "selected", "optionId": "allow"}
    }}));
}

fn complete(socket: &mut Socket, session: &str, after: u64) -> u64 {
    let (seq, update) = frame(socket);
    assert_eq!(seq, after + 1);
    assert_eq!(update["params"]["sessionId"], session);
    assert_eq!(update["params"]["update"]["content"]["text"], "after approval");
    let (seq, finished) = frame(socket);
    assert_eq!(seq, after + 2);
    assert_eq!(finished["id"], 3);
    assert_eq!(finished["result"]["stopReason"], "end_turn");
    seq
}

#[test]
fn b_relay_001_loopback_listener_requires_password_and_stores_hash() {
    let relay = Relay::start(true, 8);
    assert_eq!(relay.address, "127.0.0.1:4100".parse().unwrap());
    for password in [None, Some("deliberately-wrong")] {
        assert_eq!(relay.upgrade("agent=fixture", password).err(), Some(401));
        for path in ["/health", "/agents"] {
            assert_eq!(relay.http(path, password).0, 401);
        }
    }
    assert!(relay.trace("spawn").is_empty());
    let (status, body) = relay.http("/health", Some(&relay.password));
    assert_eq!(status, 200);
    let health: Value = serde_json::from_str(&body).unwrap();
    assert_eq!(health["relay"], "oc-relay");
    assert_eq!(health["protocol"], 1);
    assert!(health["version"].is_string());
    let (_socket, token) = relay.attach();
    assert!(!token.is_empty());
    let persisted = fs::read_to_string(relay.dir.path().join("config.json")).unwrap();
    assert!(persisted.contains("$argon2id$"));
    assert!(!persisted.contains(&relay.password));
    assert!(!relay.log().contains(&relay.password));
    assert!(!relay.log().contains("deliberately-wrong"));
    assert!(!relay.log().contains(&token));
}

#[test]
fn b_relay_002_agent_and_arguments_come_from_the_allow_list() {
    let relay = Relay::start(false, 8);
    let password = Some(relay.password.as_str());
    assert_eq!(relay.upgrade("agent=unlisted", password).err(), Some(404));
    assert_eq!(relay.upgrade("agent=fixture&cwd=%2F", password).err(), Some(403));
    assert!(relay.trace("spawn").is_empty());
    let (status, body) = relay.http("/agents", password);
    assert_eq!(status, 200);
    assert_eq!(serde_json::from_str::<Value>(&body).unwrap(), json!([{
        "id": "fixture", "name": "Fixture", "version": "1"
    }]));
    let project = relay.dir.path().join("workspace/project").canonicalize().unwrap();
    let query = format!("agent=fixture&cwd={}&executable=unlisted&args=ignored", project.display());
    let (_socket, _) = relay.upgrade(&query, password).unwrap();
    let events = until("one configured child starts", || {
        let events = relay.trace("spawn");
        (!events.is_empty()).then_some(events)
    });
    assert_eq!(events.len(), 1);
    assert_eq!(events[0]["arg"], "configured-argument");
    assert_eq!(events[0]["cwd"], project.to_str().unwrap());
}

#[test]
fn b_relay_003_initialize_open_and_prompt_over_the_socket() {
    let relay = Relay::start(false, 8);
    let (mut socket, _) = relay.attach();
    let session = initialize(&mut socket);
    let after = prompt(&mut socket, &session);
    let (seq, permission) = frame(&mut socket);
    assert_eq!(seq, after + 1);
    approve(&mut socket, &permission);
    complete(&mut socket, &session, seq);
}

#[test]
fn b_relay_004_resume_replays_the_same_turn_in_order() {
    let relay = Relay::start(false, 8);
    let hold = relay.dir.path().join("hold-final");
    File::create(&hold).unwrap();
    let (mut socket, token) = relay.attach();
    let session = initialize(&mut socket);
    let after = prompt(&mut socket, &session);
    let (seq, permission) = frame(&mut socket);
    assert_eq!(seq, after + 1);
    approve(&mut socket, &permission);
    until("fixture received the approval before the connection dropped", || {
        (relay.trace("permission-reply").len() == 1).then_some(())
    });
    drop(socket);
    fs::remove_file(hold).unwrap();
    let mut resumed = relay.resume(&token, seq);
    complete(&mut resumed, &session, seq);
    assert_eq!(relay.trace("spawn").len(), 1);
    assert_eq!(relay.trace("prompt").len(), 1);
}

#[test]
fn b_relay_005_pending_permission_survives_eviction_and_clears_on_reply() {
    let relay = Relay::start(false, 8);
    let (mut socket, token) = relay.attach();
    let session = initialize(&mut socket);
    prompt(&mut socket, &session);
    let pending = frame(&mut socket);
    request(&mut socket, 4, "fixture/burst", json!({}));
    let after = loop {
        let (seq, msg) = frame(&mut socket);
        if msg["id"] == 4 {
            break seq;
        }
    };
    assert!(after > pending.0 + 2000);
    drop(socket);
    let mut resumed = relay.resume(&token, after);
    assert_eq!(frame(&mut resumed), pending);
    approve(&mut resumed, &pending.1);
    let end = complete(&mut resumed, &session, after);
    drop(resumed);
    let mut resumed_again = relay.resume(&token, end);
    request(&mut resumed_again, 5, "initialize", json!({"protocolVersion": 1}));
    let (seq, msg) = frame(&mut resumed_again);
    assert_eq!(seq, end + 1);
    assert_eq!(msg["id"], 5);
    assert_eq!(relay.trace("permission-reply").len(), 1);
}

#[test]
fn b_relay_006_keep_alive_and_session_limit() {
    let relay = Relay::start(false, 1);
    let (mut socket, token) = relay.attach();
    let status = relay.upgrade(&format!("resume={token}&after=0"), Some(&relay.password)).err().unwrap();
    assert!((400..500).contains(&status));
    assert_eq!(relay.upgrade("agent=fixture", Some(&relay.password)).err(), Some(503));
    socket.get_mut().set_read_timeout(Some(Duration::from_secs(30))).unwrap();
    assert!(matches!(socket.read(), Ok(Message::Ping(_))));
    socket.flush().unwrap();
    assert!(matches!(socket.read(), Ok(Message::Ping(_))));

    // Keep the TCP connection open without letting the WebSocket client send automatic pongs.
    let mut stream = socket.into_inner();
    stream.set_read_timeout(Some(Duration::from_secs(65))).unwrap();
    let mut data = Vec::new();
    stream.read_to_end(&mut data).expect("relay drops the socket after missing pongs");
    let mut resumed = relay.resume(&token, 0);
    assert_eq!(initialize(&mut resumed), "fixture-session");
    assert_eq!(relay.trace("spawn").len(), 1);
}

#[test]
fn b_relay_007_normal_close_and_shutdown_reap_the_exact_child() {
    let mut relay = Relay::start(false, 8);
    let (mut socket, token) = relay.attach();
    initialize(&mut socket);
    let pid = relay.child_pids()[0];
    socket.close(Some(CloseFrame { code: CloseCode::Normal, reason: "".into() })).unwrap();
    until("the normally closed child is reaped", || (kill(pid, None) == Err(Errno::ESRCH)).then_some(()));
    assert_eq!(relay.upgrade(&format!("resume={token}&after=2"), Some(&relay.password)).err(), Some(409));

    let (mut socket, _) = relay.attach();
    initialize(&mut socket);
    request(&mut socket, 6, "fixture/exit", json!({}));
    match socket.read().unwrap() {
        Message::Close(Some(close)) => {
            assert_eq!(u16::from(close.code), 4001);
            assert_eq!(close.reason.as_str(), "exit 7");
        }
        _ => panic!("agent exit must close its attached socket"),
    }

    let (mut socket, _) = relay.attach();
    initialize(&mut socket);
    let pid = relay.child_pids()[2];
    prompt(&mut socket, "fixture-session");
    kill(Pid::from_raw(relay.child.id() as i32), Signal::SIGTERM).unwrap();
    let status = until("relay exits after shutdown", || relay.child.try_wait().unwrap());
    assert!(status.success());
    assert_eq!(kill(pid, None), Err(Errno::ESRCH));
}

#[test]
fn b_relay_009_permission_gated_turn_completes_after_transport_drop() {
    let relay = Relay::start(false, 8);
    let (mut socket, token) = relay.attach();
    let session = initialize(&mut socket);
    prompt(&mut socket, &session);
    let (seq, permission) = frame(&mut socket);
    drop(socket);
    let mut resumed = relay.resume(&token, seq);
    let (seq, replayed) = frame(&mut resumed);
    assert_eq!(replayed, permission);
    assert_eq!(replayed["params"]["sessionId"], session);
    approve(&mut resumed, &replayed);
    complete(&mut resumed, &session, seq);
    assert_eq!(relay.trace("prompt").len(), 1);
}
