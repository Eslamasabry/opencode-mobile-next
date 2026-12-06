use serde_json::Value;
use std::collections::{HashMap, VecDeque};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::sync::{mpsc, watch, Notify, OwnedSemaphorePermit, Semaphore};
use tokio::time::{sleep_until, Instant};
use tokio_util::sync::CancellationToken;

const MAX_REPLAY_FRAMES: usize = 2000;
const MAX_REPLAY_BYTES: usize = 8 * 1024 * 1024;
pub const MAX_MESSAGE_BYTES: usize = 64 * 1024 * 1024;
const MAX_LIVE_FRAMES: usize = 4096;
const MAX_LIVE_BYTES: usize = MAX_MESSAGE_BYTES + 1024;
const RESUME_WINDOW: Duration = Duration::from_secs(600);

#[derive(Clone)]
pub struct Frame {
    seq: u64,
    pub text: Arc<str>,
}

pub struct Outgoing {
    pub frame: Frame,
    // Keep these bytes accounted for until the socket sends or discards the frame.
    _bytes: OwnedSemaphorePermit,
}

struct LiveSender {
    frames: mpsc::Sender<Outgoing>,
    bytes: Arc<Semaphore>,
    overflowed: CancellationToken,
}

pub struct Attachment {
    pub session: Arc<Session>,
    pub replay: Vec<Frame>,
    pub live: mpsc::Receiver<Outgoing>,
    pub overflowed: CancellationToken,
}

pub struct Session {
    state: Mutex<State>,
    input: mpsc::Sender<String>,
    changed: Notify,
    pub stop: CancellationToken,
    pub exit: watch::Sender<Option<i32>>,
}

#[derive(Default)]
struct State {
    head: u64,
    replay: VecDeque<Frame>,
    replay_bytes: usize,
    pending_permissions: HashMap<String, Frame>,
    live: Option<LiveSender>,
    detached_until: Option<Instant>,
    ending: bool,
}

pub enum InputError {
    Invalid,
    Unavailable,
}

impl Session {
    pub fn new() -> (Arc<Self>, mpsc::Receiver<String>) {
        let (input, receiver) = mpsc::channel(1);
        let (exit, _) = watch::channel(None);
        let session = Arc::new(Self {
            state: Mutex::new(State::default()),
            input,
            changed: Notify::new(),
            stop: CancellationToken::new(),
            exit,
        });
        (session, receiver)
    }

    pub fn attach(self: &Arc<Self>, after: u64) -> Option<Attachment> {
        let mut state = self.state.lock().unwrap();
        if state.ending || state.live.is_some() || state.detached_until.is_some_and(|end| end <= Instant::now()) {
            return None;
        }
        // Install the live sender under the same lock that snapshots replay, so no update can fall between them.
        let mut replay: Vec<_> = state.replay.iter().filter(|frame| frame.seq > after).cloned().collect();
        replay.extend(state.pending_permissions.values().cloned());
        replay.sort_unstable_by_key(|frame| frame.seq);
        replay.dedup_by_key(|frame| frame.seq);
        let (frames, live) = mpsc::channel(MAX_LIVE_FRAMES);
        let overflowed = CancellationToken::new();
        state.live = Some(LiveSender { frames, bytes: Arc::new(Semaphore::new(MAX_LIVE_BYTES)),
            overflowed: overflowed.clone() });
        state.detached_until = None;
        self.changed.notify_one();
        Some(Attachment { session: Arc::clone(self), replay, live, overflowed })
    }

    pub fn publish(&self, raw: &str, parsed: &Value) {
        let mut state = self.state.lock().unwrap();
        state.head += 1;
        let frame = Frame { seq: state.head, text: format!(r#"{{"seq":{},"msg":{raw}}}"#, state.head).into() };
        if parsed["method"] == "session/request_permission" {
            if let Some(id) = request_id(parsed) {
                state.pending_permissions.insert(id, frame.clone());
            }
        }
        if let Some(live) = &state.live {
            live.send(frame.clone());
        }
        state.replay_bytes += frame.text.len();
        state.replay.push_back(frame);
        while state.replay.len() > MAX_REPLAY_FRAMES || state.replay_bytes > MAX_REPLAY_BYTES {
            let oldest = state.replay.pop_front().expect("an exceeded replay budget has retained frames");
            state.replay_bytes -= oldest.text.len();
        }
    }

    pub async fn forward(&self, text: &str) -> Result<(), InputError> {
        let json: Value = serde_json::from_str(text).map_err(|_| InputError::Invalid)?;
        let is_response = json.get("method").is_none() && (json.get("result").is_some() || json.get("error").is_some());
        if text.contains(['\r', '\n']) || json["jsonrpc"] != "2.0" || !(json["method"].is_string() || is_response) {
            return Err(InputError::Invalid);
        }
        let permit = self.input.reserve().await.map_err(|_| InputError::Unavailable)?;
        let mut state = self.state.lock().unwrap();
        if state.ending {
            return Err(InputError::Unavailable);
        }
        permit.send(text.to_owned());
        if is_response {
            if let Some(id) = request_id(&json) {
                state.pending_permissions.remove(&id);
            }
        }
        Ok(())
    }

    pub fn end(&self) {
        self.state.lock().unwrap().ending = true;
        self.stop.cancel();
    }

    pub async fn expire(&self) {
        loop {
            let deadline = self.state.lock().unwrap().detached_until;
            let Some(deadline) = deadline else {
                self.changed.notified().await;
                continue;
            };
            tokio::select! {
                _ = self.changed.notified() => (),
                _ = sleep_until(deadline) => {
                    let mut state = self.state.lock().unwrap();
                    if state.detached_until == Some(deadline) {
                        state.ending = true;
                        return;
                    }
                }
            }
        }
    }

    pub fn finish(&self, exit: i32) {
        self.state.lock().unwrap().ending = true;
        self.exit.send_replace(Some(exit));
    }
}

impl LiveSender {
    fn send(&self, frame: Frame) {
        let budget = frame.text.len() as u32;
        if let Ok(bytes) = Arc::clone(&self.bytes).try_acquire_many_owned(budget) {
            if self.frames.try_send(Outgoing { frame, _bytes: bytes }).is_ok() {
                return;
            }
        }
        // A client that falls behind can reconnect using its last received sequence.
        self.overflowed.cancel();
    }
}

impl Drop for Attachment {
    fn drop(&mut self) {
        let mut state = self.session.state.lock().unwrap();
        state.live = None;
        if !state.ending {
            state.detached_until = Some(Instant::now() + RESUME_WINDOW);
            self.session.changed.notify_one();
        }
    }
}

fn request_id(value: &Value) -> Option<String> {
    let id = value.get("id")?;
    (id.is_string() || id.is_number()).then(|| id.to_string())
}
