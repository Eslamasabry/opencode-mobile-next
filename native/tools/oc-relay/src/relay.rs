use crate::config::{Agent, Config, Options};
use crate::session::{Attachment, Session, MAX_MESSAGE_BYTES};
use crate::{child, socket};
use axum::extract::ws::WebSocketUpgrade;
use axum::extract::{Query, Request, State};
use axum::http::header::AUTHORIZATION;
use axum::http::{HeaderName, HeaderValue, StatusCode};
use axum::middleware::{self, Next};
use axum::response::{IntoResponse, Response};
use axum::routing::get;
use axum::{Json, Router};
use rand::rngs::OsRng;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::path::Path;
use std::sync::{Arc, Mutex};
use tokio::net::TcpListener;
use tokio::signal::unix::{signal, SignalKind};
use tokio::sync::{Notify, Semaphore};
use tokio_util::sync::CancellationToken;

const VERSION: &str = env!("CARGO_PKG_VERSION");
const SESSION_HEADER: HeaderName = HeaderName::from_static("x-oc-relay-session");

struct Relay {
    config: Config,
    max_sessions: usize,
    sessions: Mutex<HashMap<String, Arc<Session>>>,
    child_finished: Notify,
    auth_slots: Arc<Semaphore>,
    shutdown: CancellationToken,
}

#[derive(Serialize)]
struct AgentSummary<'a> {
    id: &'a str,
    name: &'a str,
    version: &'a str,
}

#[derive(Deserialize)]
struct Connect {
    agent: Option<String>,
    cwd: Option<String>,
    resume: Option<String>,
    after: Option<u64>,
}

pub async fn run(options: Options) -> Result<(), &'static str> {
    let mut sigterm = signal(SignalKind::terminate()).map_err(|_| "Cannot watch for shutdown")?;
    let listener = TcpListener::bind(options.listen).await.map_err(|_| "Cannot bind the relay listener")?;
    let address = listener.local_addr().map_err(|_| "Cannot read the relay listener address")?;
    let relay = Arc::new(Relay {
        config: options.config,
        max_sessions: options.max_sessions,
        sessions: Mutex::new(HashMap::new()),
        child_finished: Notify::new(),
        auth_slots: Arc::new(Semaphore::new(4)),
        shutdown: CancellationToken::new(),
    });
    let app = Router::new().route("/health", get(health)).route("/agents", get(agents)).route("/acp", get(connect))
        .layer(middleware::from_fn_with_state(Arc::clone(&relay), authorize)).with_state(Arc::clone(&relay));
    let shutdown = relay.shutdown.clone();
    println!("oc-relay listening on {address}");
    let result = axum::serve(listener, app).with_graceful_shutdown(async move {
        tokio::select! {
            _ = tokio::signal::ctrl_c() => (),
            _ = sigterm.recv() => (),
        }
        shutdown.cancel();
    }).await;
    relay.shutdown.cancel();
    relay.wait_for_children().await;
    result.map_err(|_| "The relay listener stopped unexpectedly")
}

async fn authorize(State(relay): State<Arc<Relay>>, mut request: Request, next: Next) -> Response {
    let headers = request.headers_mut();
    if headers.get_all(AUTHORIZATION).iter().count() != 1 {
        return unauthorized();
    }
    let Some(header) = headers.remove(AUTHORIZATION) else { return unauthorized() };
    if bearer(&header).is_none() {
        return unauthorized();
    }
    let worker = Arc::clone(&relay);
    let Ok(slot) = Arc::clone(&relay.auth_slots).acquire_owned().await else { return unauthorized() };
    let verified = tokio::task::spawn_blocking(move || {
        let _slot = slot;
        bearer(&header).is_some_and(|password| worker.config.authenticates(password))
    }).await.unwrap_or(false);
    if verified { next.run(request).await } else { unauthorized() }
}

fn bearer(header: &HeaderValue) -> Option<&[u8]> {
    let (scheme, password) = header.to_str().ok()?.split_once(' ')?;
    (scheme.eq_ignore_ascii_case("Bearer") && !password.is_empty()).then_some(password.as_bytes())
}

fn unauthorized() -> Response {
    (StatusCode::UNAUTHORIZED, [("www-authenticate", "Bearer")]).into_response()
}

async fn health() -> Json<Value> {
    Json(json!({"relay": "oc-relay", "version": VERSION, "protocol": 1}))
}

async fn agents(State(relay): State<Arc<Relay>>) -> Response {
    let agents: Vec<_> = relay.config.agents.iter().map(|agent| AgentSummary {
        id: &agent.id, name: &agent.name, version: &agent.version,
    }).collect();
    Json(agents).into_response()
}

async fn connect(
    State(relay): State<Arc<Relay>>, Query(query): Query<Connect>, upgrade: WebSocketUpgrade,
) -> Result<Response, StatusCode> {
    let (token, attachment) = match (query.agent, query.resume, query.after, query.cwd) {
        (Some(id), None, None, cwd) => {
            let agent = relay.config.agents.iter().find(|agent| agent.id == id).ok_or(StatusCode::NOT_FOUND)?;
            let cwd = agent.work_dir(cwd.as_deref()).await.ok_or(StatusCode::FORBIDDEN)?;
            relay.start(agent, &cwd)?
        }
        (None, Some(token), Some(after), None) => {
            let attachment = relay.resume(&token, after)?;
            (token, attachment)
        }
        _ => return Err(StatusCode::BAD_REQUEST),
    };
    let mut response = upgrade.max_frame_size(MAX_MESSAGE_BYTES).max_message_size(MAX_MESSAGE_BYTES)
        .on_upgrade(move |stream| socket::serve(stream, attachment));
    response.headers_mut().insert(SESSION_HEADER, HeaderValue::from_str(&token).expect("hex session token"));
    Ok(response)
}

impl Relay {
    fn start(self: &Arc<Self>, agent: &Agent, cwd: &Path) -> Result<(String, Attachment), StatusCode> {
        let mut sessions = self.sessions.lock().unwrap();
        if self.shutdown.is_cancelled() || sessions.len() >= self.max_sessions {
            return Err(StatusCode::SERVICE_UNAVAILABLE);
        }
        let token = loop {
            let mut bytes = [0u8; 16];
            OsRng.fill_bytes(&mut bytes);
            let token: String = bytes.iter().map(|byte| format!("{byte:02x}")).collect();
            if !sessions.contains_key(&token) {
                break token;
            }
        };
        let child = child::spawn(agent, cwd).map_err(|_| {
            eprintln!("oc-relay could not start the configured agent");
            StatusCode::INTERNAL_SERVER_ERROR
        })?;
        let (session, input) = Session::new();
        let attachment = session.attach(0).expect("new session has no attachment");
        sessions.insert(token.clone(), Arc::clone(&session));
        let relay = Arc::clone(self);
        let child_token = token.clone();
        tokio::spawn(async move {
            child::supervise(child, session, input, relay.shutdown.clone()).await;
            relay.sessions.lock().unwrap().remove(&child_token);
            relay.child_finished.notify_one();
        });
        Ok((token, attachment))
    }

    fn resume(&self, token: &str, after: u64) -> Result<Attachment, StatusCode> {
        if self.shutdown.is_cancelled() {
            return Err(StatusCode::SERVICE_UNAVAILABLE);
        }
        let sessions = self.sessions.lock().unwrap();
        sessions.get(token).and_then(|session| session.attach(after)).ok_or(StatusCode::CONFLICT)
    }

    async fn wait_for_children(&self) {
        while !self.sessions.lock().unwrap().is_empty() {
            self.child_finished.notified().await;
        }
    }
}
