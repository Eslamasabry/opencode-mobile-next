//! Live proof of the team engine's OpenCode 2 driver against the OpenCode 2
//! program the phone installs, with no account and no credential.
//!
//! Runs only when `OC2_BIN` names an OpenCode 2 program (the build server's
//! engine check exports the pinned 2.5.1); without it the test returns at
//! once. It starts a fake OpenAI-format model on loopback inside the test, a
//! throwaway `OC2_BIN serve` with its own home, XDG folders, settings file
//! (`tests/fixtures/oc2-fake-live-opencode.json`), port and per-run password,
//! and a scratch git repository, then runs the same driver flow as
//! `tests/oc2_live.rs`: the planner answers text, the worker writes `LIVE.md`
//! through the server's own tools, and event frames arrive during the turn.
//!
//! The server's environment is cleared first, so no key or account of the
//! machine can reach it. The password travels in the environment only and is
//! never printed; the server's log is shown with it blanked.
use axum::{
    body::{Body, Bytes},
    extract::State,
    http::{Method, Response, Uri},
    Router,
};
use oc_phone_engine::opencode::OpenCodeClient;
use rand::{distributions::Alphanumeric, Rng};
use serde_json::{json, Map, Value};
use std::{
    fs,
    path::{Path, PathBuf},
    process::{Child, Command, Stdio},
    sync::{Arc, Mutex},
    time::{Duration, Instant},
};

const LINE: &str = "Hello from the live proof";
const SETTINGS: &str = include_str!("fixtures/oc2-fake-live-opencode.json");

/// The fake model: answers in the OpenAI chat-completions format, and keeps
/// one line per request so a failure shows what the server asked for.
struct Fake {
    dir: String,
    log: Mutex<Vec<String>>,
}

enum Reply {
    Text(String),
    Tool { name: String, arguments: String },
}

impl Reply {
    fn label(&self) -> String {
        match self {
            Reply::Text(text) => format!("text {text:?}"),
            Reply::Tool { name, arguments } => format!("tool {name} {arguments}"),
        }
    }
}

impl Fake {
    fn note(&self, line: String) {
        if let Ok(mut log) = self.log.lock() {
            log.push(line);
        }
    }

    fn reply(&self, request: &Value) -> Reply {
        let messages = request["messages"].as_array().cloned().unwrap_or_default();
        let all = messages
            .iter()
            .map(|m| text_of(&m["content"]))
            .collect::<Vec<_>>()
            .join("\n");
        let results = messages
            .iter()
            .filter(|m| m["role"] == "tool")
            .map(|m| text_of(&m["content"]).chars().take(200).collect::<String>())
            .collect::<Vec<_>>();
        let tools = request["tools"].as_array().cloned().unwrap_or_default();
        let names = tools
            .iter()
            .filter_map(|t| t.pointer("/function/name").and_then(Value::as_str))
            .collect::<Vec<_>>();
        let reply = if all.contains("LIVE.md") && results.is_empty() {
            write_call(&tools, &self.dir).unwrap_or(Reply::Text("Writing LIVE.md".into()))
        } else if all.contains("LIVE.md") {
            Reply::Text("Done: LIVE.md is written.".into())
        } else {
            Reply::Text("READY".into())
        };
        self.note(format!(
            "chat: {} messages, stream {}, tools {names:?}, tool results {results:?} -> {}",
            messages.len(),
            request["stream"],
            reply.label()
        ));
        reply
    }
}

fn text_of(content: &Value) -> String {
    match content {
        Value::String(text) => text.clone(),
        Value::Array(parts) => parts
            .iter()
            .filter_map(|p| p["text"].as_str())
            .collect::<Vec<_>>()
            .join("\n"),
        _ => String::new(),
    }
}

/// One call of the server's own file-write tool (or its shell) that writes
/// `LIVE.md`, with arguments filled from the tool's own parameter schema.
fn write_call(tools: &[Value], dir: &str) -> Option<Reply> {
    fn name_of(tool: &Value) -> Option<String> {
        tool.pointer("/function/name")
            .and_then(Value::as_str)
            .map(str::to_owned)
    }
    let pick =
        |want: &dyn Fn(&str) -> bool| tools.iter().find(|t| name_of(t).is_some_and(|n| want(&n)));
    let tool = pick(&|n: &str| n == "write")
        .or_else(|| pick(&|n: &str| n.contains("write")))
        .or_else(|| pick(&|n: &str| n == "bash" || n.contains("shell")))?;
    let path = format!("{dir}/LIVE.md");
    let mut args = Map::new();
    let props = tool
        .pointer("/function/parameters/properties")
        .and_then(Value::as_object);
    for key in props.into_iter().flat_map(|p| p.keys()) {
        let k = key.to_lowercase();
        let value = if k.contains("command") {
            format!("printf '%s\\n' '{LINE}' > '{path}'")
        } else if k.contains("content") || k == "text" {
            format!("{LINE}\n")
        } else if k.contains("path") || k.contains("file") {
            path.clone()
        } else if k.contains("description") {
            "Write LIVE.md".into()
        } else {
            continue;
        };
        args.insert(key.clone(), Value::String(value));
    }
    Some(Reply::Tool {
        name: name_of(tool)?,
        arguments: Value::Object(args).to_string(),
    })
}

const USAGE: &str = r#"{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}"#;

fn chunk(delta: Value, finish: Option<&str>) -> String {
    let mut c = json!({"id":"chatcmpl-live","object":"chat.completion.chunk","created":0,
        "model":"fake-model","choices":[{"index":0,"delta":delta,"finish_reason":finish}]});
    if finish.is_some() {
        c["usage"] = serde_json::from_str(USAGE).unwrap();
    }
    format!("data: {c}\n\n")
}

fn call_json(name: &str, arguments: &str, index: bool) -> Value {
    let mut call = json!({"id":"call_live_1","type":"function",
        "function":{"name":name,"arguments":arguments}});
    if index {
        call["index"] = json!(0);
    }
    call
}

fn streamed(reply: &Reply) -> String {
    let (delta, finish) = match reply {
        Reply::Text(text) => (json!({"role":"assistant","content":text}), "stop"),
        Reply::Tool { name, arguments } => (
            json!({"role":"assistant","content":null,
                "tool_calls":[call_json(name, arguments, true)]}),
            "tool_calls",
        ),
    };
    chunk(delta, None) + &chunk(json!({}), Some(finish)) + "data: [DONE]\n\n"
}

fn whole(reply: &Reply) -> String {
    let (message, finish) = match reply {
        Reply::Text(text) => (json!({"role":"assistant","content":text}), "stop"),
        Reply::Tool { name, arguments } => (
            json!({"role":"assistant","content":null,
                "tool_calls":[call_json(name, arguments, false)]}),
            "tool_calls",
        ),
    };
    json!({"id":"chatcmpl-live","object":"chat.completion","created":0,"model":"fake-model",
        "choices":[{"index":0,"message":message,"finish_reason":finish}],
        "usage":serde_json::from_str::<Value>(USAGE).unwrap()})
    .to_string()
}

async fn model(
    State(fake): State<Arc<Fake>>,
    method: Method,
    uri: Uri,
    body: Bytes,
) -> Response<Body> {
    if method != Method::POST || !uri.path().ends_with("/chat/completions") {
        fake.note(format!("{method} {} -> 404", uri.path()));
        return Response::builder()
            .status(404)
            .header("content-type", "application/json")
            .body(Body::from(r#"{"error":{"message":"not found"}}"#))
            .unwrap();
    }
    let request: Value = serde_json::from_slice(&body).unwrap_or(Value::Null);
    let reply = fake.reply(&request);
    let (kind, text) = if request["stream"] == true {
        ("text/event-stream", streamed(&reply))
    } else {
        ("application/json", whole(&reply))
    };
    Response::builder()
        .header("content-type", kind)
        .body(Body::from(text))
        .unwrap()
}

/// The throwaway OpenCode 2 server; killed by its own handle (exact PID).
struct Server {
    child: Child,
    logs: PathBuf,
    password: String,
}

impl Drop for Server {
    fn drop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

impl Server {
    /// The last lines of the server's output, with the password blanked.
    fn tail(&self) -> String {
        ["out.log", "err.log"]
            .iter()
            .map(|name| {
                let text = fs::read_to_string(self.logs.join(name)).unwrap_or_default();
                let lines = text.lines().collect::<Vec<_>>();
                let tail = lines[lines.len().saturating_sub(60)..].join("\n");
                format!("--- {name}\n{}", tail.replace(&self.password, "<password>"))
            })
            .collect::<Vec<_>>()
            .join("\n")
    }
}

fn git(repo: &Path, args: &[&str]) {
    let status = Command::new("git")
        .args([
            "-c",
            "user.name=Live proof",
            "-c",
            "user.email=live-proof@example.invalid",
        ])
        .args(args)
        .current_dir(repo)
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status()
        .expect("git runs");
    assert!(status.success(), "git {args:?}");
}

fn start_server(bin: &std::ffi::OsStr, root: &Path, repo: &Path, base_url: &str) -> (Server, u16) {
    let folder = |name: &str| {
        let path = root.join(name);
        fs::create_dir_all(&path).unwrap();
        path
    };
    let (home, tmp, logs) = (folder("home"), folder("tmp"), folder("logs"));
    let (data, cache, state) = (folder("data"), folder("cache"), folder("state"));
    let config = folder("config");
    let settings = folder("config/opencode");
    fs::create_dir_all(data.join("opencode")).unwrap();
    fs::write(
        settings.join("opencode.json"),
        SETTINGS.replace("{BASE_URL}", base_url),
    )
    .unwrap();
    let port = std::net::TcpListener::bind("127.0.0.1:0")
        .unwrap()
        .local_addr()
        .unwrap()
        .port();
    let password: String = rand::thread_rng()
        .sample_iter(&Alphanumeric)
        .take(32)
        .map(char::from)
        .collect();
    let child = Command::new(bin)
        .args([
            "serve",
            "--hostname",
            "127.0.0.1",
            "--port",
            &port.to_string(),
            "--log-level",
            "debug",
        ])
        .current_dir(repo)
        .env_clear()
        .env("PATH", std::env::var_os("PATH").unwrap_or_default())
        .env("LANG", "C.UTF-8")
        .env("HOME", &home)
        .env("TMPDIR", &tmp)
        .env("XDG_DATA_HOME", &data)
        .env("XDG_CACHE_HOME", &cache)
        .env("XDG_STATE_HOME", &state)
        .env("XDG_CONFIG_HOME", &config)
        .env("OPENCODE_CONFIG_DIR", &settings)
        .env("OPENCODE_DB", data.join("opencode/opencode.db"))
        .env("OPENCODE_SERVER_USERNAME", "opencode")
        .env("OPENCODE_SERVER_PASSWORD", &password)
        .env("OPENCODE_PASSWORD", &password)
        .env("OPENCODE_DISABLE_AUTOUPDATE", "1")
        .stdin(Stdio::null())
        .stdout(fs::File::create(logs.join("out.log")).unwrap())
        .stderr(fs::File::create(logs.join("err.log")).unwrap())
        .spawn()
        .expect("OC2_BIN starts");
    (
        Server {
            child,
            logs,
            password,
        },
        port,
    )
}

/// Waits until `/api/info` answers with the password; returns that answer.
async fn wait_ready(
    server: &mut Server,
    http: &reqwest::Client,
    url: &str,
) -> Result<Value, String> {
    let deadline = Instant::now() + Duration::from_secs(120);
    loop {
        if let Ok(Some(status)) = server.child.try_wait() {
            return Err(format!("the server exited before it answered: {status}"));
        }
        let answer = http
            .get(format!("{url}/api/info"))
            .basic_auth("opencode", Some(&server.password))
            .send()
            .await;
        if let Ok(response) = answer {
            if response.status().is_success() {
                return response.json().await.map_err(|e| format!("/api/info: {e}"));
            }
        }
        if Instant::now() > deadline {
            return Err("the server did not answer /api/info in 120 s".into());
        }
        tokio::time::sleep(Duration::from_millis(500)).await;
    }
}

/// A raw read for the failure report only (never a key: the fake has none).
async fn raw(
    http: &reqwest::Client,
    url: &str,
    password: &str,
    path: &str,
    dir: &str,
    limit: usize,
) -> String {
    let answer = http
        .get(format!("{url}{path}"))
        .query(&[("location[directory]", dir)])
        .basic_auth("opencode", Some(password))
        .send()
        .await;
    match answer {
        Ok(response) => {
            let status = response.status();
            let text = response.text().await.unwrap_or_default();
            format!("{status} {}", text.chars().take(limit).collect::<String>())
        }
        Err(e) => format!("no answer: {e}"),
    }
}

/// Waits until the server's default model is the fake one: 2.5.1 answers its
/// default only after its model catalog loaded, some seconds after it listens.
async fn wait_fake_default(http: &reqwest::Client, url: &str, password: &str, dir: &str) -> String {
    let start = Instant::now();
    loop {
        let answer = http
            .get(format!("{url}/api/model/default"))
            .query(&[("location[directory]", dir)])
            .basic_auth("opencode", Some(password))
            .send()
            .await;
        let provider = match answer {
            Ok(response) => response
                .json::<Value>()
                .await
                .ok()
                .map(|v| v["data"]["providerID"].clone()),
            Err(_) => None,
        };
        if provider.as_ref().is_some_and(|p| p == "livefake") {
            return format!(
                "the fake model is the default after {} s",
                start.elapsed().as_secs()
            );
        }
        if start.elapsed() > Duration::from_secs(90) {
            return format!("no fake default after 90 s; last provider {provider:?}");
        }
        tokio::time::sleep(Duration::from_secs(1)).await;
    }
}

/// What the server knows of settings, providers and models, for the failure report: lists are
/// cut to their ids and the entries that name the fake provider.
async fn catalog(http: &reqwest::Client, url: &str, password: &str, dir: &str) -> String {
    let mut out = String::new();
    for path in [
        "/api/model/default",
        "/api/config",
        "/api/integration",
        "/api/credential",
        "/api/provider",
        "/api/model",
    ] {
        let answer = raw(http, url, password, path, dir, 200_000).await;
        let list = answer
            .find(['{', '['])
            .and_then(|at| serde_json::from_str::<Value>(&answer[at..]).ok())
            .and_then(|v| v["data"].as_array().cloned());
        let shown = match list {
            Some(items) => {
                let ids = items
                    .iter()
                    .map(|i| i["id"].to_string())
                    .collect::<Vec<_>>();
                let ours = items
                    .iter()
                    .filter(|i| i.to_string().contains("livefake"))
                    .map(Value::to_string)
                    .collect::<Vec<_>>();
                format!(
                    "{} entries, ids {}\n  ours: {}",
                    items.len(),
                    ids.join(","),
                    ours.join("\n  ")
                )
            }
            None => answer.chars().take(3000).collect(),
        };
        out += &format!("{path}: {shown}\n");
    }
    out + "operations:\n" + &operations(http, url, password).await
}

/// The server's `/api` operations, for the failure report when the schema check fails.
async fn operations(http: &reqwest::Client, url: &str, password: &str) -> String {
    let answer = http
        .get(format!("{url}/openapi.json"))
        .basic_auth("opencode", Some(password))
        .send()
        .await;
    let Ok(Ok(doc)) = (match answer {
        Ok(response) => Ok(response.json::<Value>().await),
        Err(e) => Err(e),
    }) else {
        return "no /openapi.json".into();
    };
    let mut lines = Vec::new();
    for (path, item) in doc["paths"].as_object().into_iter().flatten() {
        for (method, op) in item.as_object().into_iter().flatten() {
            lines.push(format!("{method} {path} {}", op["operationId"]));
        }
    }
    lines.join("\n")
}

/// The lines of the server's own log files (under its XDG folders) that speak of
/// providers, settings or errors, with the password blanked.
fn log_files(root: &Path, password: &str) -> String {
    fn walk(dir: &Path, found: &mut Vec<PathBuf>) {
        for entry in fs::read_dir(dir).into_iter().flatten().flatten() {
            let path = entry.path();
            if path.is_dir() {
                walk(&path, found);
            } else if path.extension().is_some_and(|e| e == "log") {
                found.push(path);
            }
        }
    }
    let mut found = Vec::new();
    walk(root, &mut found);
    found.retain(|path| !path.starts_with(root.join("logs")));
    let wanted = ["livefake", "provider", "model", "error", "warn", "package"];
    found
        .iter()
        .map(|path| {
            let text = fs::read_to_string(path).unwrap_or_default();
            let lines = text
                .lines()
                .filter(|l| wanted.iter().any(|w| l.to_lowercase().contains(w)))
                .map(|l| l.chars().take(400).collect::<String>())
                .collect::<Vec<_>>();
            let tail = lines[lines.len().saturating_sub(40)..].join("\n");
            format!(
                "{}:\n{}",
                path.display(),
                tail.replace(password, "<password>")
            )
        })
        .collect::<Vec<_>>()
        .join("\n")
}

/// `OC2_BIN serve --help`, run with the same cleared environment.
fn help(bin: &std::ffi::OsStr, root: &Path) -> String {
    let output = Command::new(bin)
        .args(["serve", "--help"])
        .env_clear()
        .env("PATH", std::env::var_os("PATH").unwrap_or_default())
        .env("HOME", root.join("home"))
        .env("XDG_CONFIG_HOME", root.join("config"))
        .env("XDG_DATA_HOME", root.join("data"))
        .env("XDG_CACHE_HOME", root.join("cache"))
        .env("XDG_STATE_HOME", root.join("state"))
        .stdin(Stdio::null())
        .output();
    match output {
        Ok(out) => {
            let text = String::from_utf8_lossy(&out.stdout) + String::from_utf8_lossy(&out.stderr);
            text.chars().take(4000).collect()
        }
        Err(e) => format!("did not run: {e}"),
    }
}

/// Polls the driver's own observation until the turn settles.
async fn settle(client: &OpenCodeClient, dir: &str, id: &str) -> Result<Value, String> {
    let start = Instant::now();
    loop {
        let seen = client
            .observe(dir, id)
            .await
            .map_err(|e| format!("observe: {e}"))?;
        let state = seen["state"].as_str().unwrap_or_default().to_owned();
        eprintln!("  observe {id}: {state} ({} s)", start.elapsed().as_secs());
        if matches!(state.as_str(), "completed" | "failed" | "blocked") {
            return Ok(seen);
        }
        if start.elapsed() > Duration::from_secs(240) {
            return Err(format!("turn did not settle in 240 s: {seen}"));
        }
        tokio::time::sleep(Duration::from_secs(2)).await;
    }
}

/// The driver flow of `tests/oc2_live.rs`, step for step.
async fn drive(client: &OpenCodeClient, dir: &str, model: &str) -> Result<(), String> {
    let mut observer = client
        .global_status_observer()
        .await
        .map_err(|e| format!("events: {e}"))?;
    let planner = client
        .create_session(dir, "AI Team live proof: planner")
        .await
        .map_err(|e| format!("create planner session: {e}"))?;
    let idle = client
        .person_directory_status(&[dir.to_owned()], std::slice::from_ref(&planner))
        .await
        .map_err(|e| format!("directory status: {e}"))?;
    if !idle {
        return Err("the directory was not idle before the planner turn".into());
    }
    let accepted = client
        .prompt(
            dir,
            &planner,
            "planner",
            model,
            "Answer in one short line. Do not use tools.",
            "Reply with the single word READY.",
            true,
        )
        .await
        .map_err(|e| format!("planner prompt: {e}"))?;
    if accepted["accepted"] != true {
        return Err(format!("planner prompt not accepted: {accepted}"));
    }
    let frames = tokio::spawn(async move {
        let mut seen = 0usize;
        let deadline = Instant::now() + Duration::from_secs(20);
        while Instant::now() < deadline {
            match tokio::time::timeout(Duration::from_secs(5), observer.next()).await {
                Ok(Ok(_)) => seen += 1,
                Err(_) => {}
                Ok(Err(e)) => return Err(format!("event stream failed: {e}")),
            }
        }
        Ok(seen)
    });
    let seen = settle(client, dir, &planner).await?;
    eprintln!("planner: {} text={:?}", seen["state"], seen["text"]);
    if seen["state"] != "completed" || seen["text"].as_str().unwrap_or_default().is_empty() {
        return Err(format!("planner did not complete with text: {seen}"));
    }
    let frames = frames.await.map_err(|e| format!("frames task: {e}"))??;
    eprintln!("event frames during the planner turn: {frames}");
    if frames == 0 {
        return Err("no event frames during the planner turn".into());
    }
    worker(client, dir, model).await
}

async fn worker(client: &OpenCodeClient, dir: &str, model: &str) -> Result<(), String> {
    let worker = client
        .create_session(dir, "AI Team live proof: worker")
        .await
        .map_err(|e| format!("create worker session: {e}"))?;
    client
        .prompt(
            dir,
            &worker,
            "worker",
            model,
            "You are the worker. Make the change, then reply with one short line.",
            "Create a file named LIVE.md in the current folder containing exactly the line: \
             Hello from the live proof",
            false,
        )
        .await
        .map_err(|e| format!("worker prompt: {e}"))?;
    let seen = settle(client, dir, &worker).await?;
    eprintln!("worker: {} text={:?}", seen["state"], seen["text"]);
    if seen["state"] != "completed" {
        return Err(format!("worker did not complete: {seen}"));
    }
    let written =
        fs::read_to_string(format!("{dir}/LIVE.md")).map_err(|e| format!("LIVE.md: {e}"))?;
    if !written.contains(LINE) {
        return Err(format!("LIVE.md holds {written:?}"));
    }
    client
        .abort(dir, &worker)
        .await
        .map_err(|e| format!("abort idle worker: {e}"))
}

#[tokio::test(flavor = "multi_thread", worker_threads = 2)]
async fn team_07_001_driver_runs_on_the_pinned_opencode_2_with_a_local_fake_model() {
    let Some(bin) = std::env::var_os("OC2_BIN").filter(|b| !b.is_empty()) else {
        eprintln!("OC2_BIN is not set: the live proof does not run here");
        return;
    };
    let root = tempfile::tempdir().unwrap();
    let repo = root.path().join("repo");
    fs::create_dir_all(&repo).unwrap();
    fs::write(repo.join("README.md"), "AI Team live proof\n").unwrap();
    git(&repo, &["init", "-q"]);
    git(&repo, &["add", "README.md"]);
    git(&repo, &["commit", "-q", "-m", "start"]);
    let dir = repo.to_str().unwrap().to_owned();

    let fake = Arc::new(Fake {
        dir: dir.clone(),
        log: Mutex::new(Vec::new()),
    });
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let base_url = format!("http://{}/v1", listener.local_addr().unwrap());
    let app = Router::new().fallback(model).with_state(fake.clone());
    let fake_server = tokio::spawn(async move { axum::serve(listener, app).await });

    let (mut server, port) = start_server(&bin, root.path(), &repo, &base_url);
    let url = format!("http://127.0.0.1:{port}");
    let http = reqwest::Client::builder().no_proxy().build().unwrap();
    let result = match wait_ready(&mut server, &http, &url).await {
        Err(e) => Err(e),
        Ok(info) => {
            eprintln!("server /api/info version {}", info["version"]);
            let waited = wait_fake_default(&http, &url, &server.password, &dir).await;
            eprintln!("{waited}");
            let client = OpenCodeClient::new(&url, "opencode", &server.password).expect("client");
            match client.verify().await {
                Err(e) => Err(format!(
                    "verify: {e}\n/api/info: {info}\noperations:\n{}",
                    operations(&http, &url, &server.password).await
                )),
                Ok(verified) => match client.resolve_model(&dir, "").await {
                    Err(e) => Err(format!(
                        "verify ok ({}); default model: {e}\n{}",
                        verified["version"],
                        catalog(&http, &url, &server.password, &dir).await
                    )),
                    Ok(model) => {
                        eprintln!(
                            "verify: version {}; default model: {model}",
                            verified["version"]
                        );
                        drive(&client, &dir, &model).await
                    }
                },
            }
        }
    };
    let report = result.err().map(|error| {
        let requests = fake.log.lock().map(|l| l.join("\n")).unwrap_or_default();
        format!(
            "{error}\n--- fake model requests\n{requests}\n{}\n--- server log files\n{}\n--- serve --help\n{}",
            server.tail(),
            log_files(root.path(), &server.password),
            help(&bin, root.path())
        )
    });
    drop(server);
    fake_server.abort();
    if let Some(report) = report {
        panic!("{report}");
    }
}
