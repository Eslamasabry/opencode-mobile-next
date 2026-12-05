use crate::session::{Attachment, Frame, InputError};
use axum::extract::ws::{CloseFrame, Message, WebSocket};
use futures_util::SinkExt;
use std::mem;
use std::time::Duration;
use tokio::time::{interval_at, sleep_until, timeout, Instant, MissedTickBehavior};

const PING_INTERVAL: Duration = Duration::from_secs(20);
const PONG_TIMEOUT: Duration = Duration::from_secs(60);
const IO_TIMEOUT: Duration = Duration::from_secs(5);

pub async fn serve(mut socket: WebSocket, mut attachment: Attachment) {
    for frame in mem::take(&mut attachment.replay) {
        if !send_frame(&mut socket, frame).await {
            return;
        }
    }

    let attached_at = Instant::now();
    let pong_deadline = sleep_until(attached_at + PONG_TIMEOUT);
    tokio::pin!(pong_deadline);
    let mut ping = interval_at(attached_at + PING_INTERVAL, PING_INTERVAL);
    ping.set_missed_tick_behavior(MissedTickBehavior::Skip);
    let mut exit = attachment.session.exit.subscribe();

    loop {
        tokio::select! {
            _ = attachment.overflowed.cancelled() => break,
            _ = &mut pong_deadline => break,
            _ = ping.tick() => {
                if !send(&mut socket, Message::Ping(Default::default())).await {
                    break;
                }
            }
            changed = exit.wait_for(Option::is_some) => {
                let code = changed.ok().and_then(|value| *value);
                if let Some(code) = code {
                    finish(&mut socket, &mut attachment, code).await;
                }
                break;
            }
            outgoing = attachment.live.recv() => {
                let Some(outgoing) = outgoing else { break };
                if !send_frame(&mut socket, outgoing.frame.clone()).await {
                    break;
                }
            }
            incoming = socket.recv() => {
                match incoming {
                    Some(Ok(Message::Pong(_))) => pong_deadline.as_mut().reset(Instant::now() + PONG_TIMEOUT),
                    Some(Ok(Message::Ping(_))) => {
                        if !matches!(timeout(IO_TIMEOUT, socket.flush()).await, Ok(Ok(()))) {
                            break;
                        }
                    }
                    Some(Ok(Message::Text(text))) => {
                        match timeout(IO_TIMEOUT, attachment.session.forward(text.as_str())).await {
                            Ok(Ok(())) => (),
                            Ok(Err(InputError::Invalid)) => {
                                close(&mut socket, 1007, "Expected one ACP message".into()).await;
                                break;
                            }
                            _ => break,
                        }
                    }
                    Some(Ok(Message::Binary(_))) => {
                        close(&mut socket, 1003, "Expected ACP text".into()).await;
                        break;
                    }
                    Some(Ok(Message::Close(frame))) => {
                        if frame.is_some_and(|frame| frame.code == 1000) {
                            attachment.session.end();
                        }
                        let _ = timeout(IO_TIMEOUT, socket.flush()).await;
                        break;
                    }
                    None | Some(Err(_)) => break,
                }
            }
        }
    }
}

async fn finish(socket: &mut WebSocket, attachment: &mut Attachment, status: i32) {
    while let Ok(outgoing) = attachment.live.try_recv() {
        if !send_frame(socket, outgoing.frame.clone()).await {
            return;
        }
    }
    close(socket, 4001, format!("exit {status}")).await;
}

async fn send_frame(socket: &mut WebSocket, frame: Frame) -> bool {
    send(socket, Message::Text(frame.text.to_string().into())).await
}

async fn close(socket: &mut WebSocket, code: u16, reason: String) {
    send(socket, Message::Close(Some(CloseFrame { code, reason: reason.into() }))).await;
}

async fn send(socket: &mut WebSocket, message: Message) -> bool {
    matches!(timeout(IO_TIMEOUT, socket.send(message)).await, Ok(Ok(())))
}
