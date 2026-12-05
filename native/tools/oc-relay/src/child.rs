use crate::config::Agent;
use crate::session::{Session, MAX_MESSAGE_BYTES};
use nix::sys::signal::{kill, Signal};
use nix::unistd::Pid;
use std::io;
use std::os::unix::process::ExitStatusExt;
use std::path::Path;
use std::process::{ExitStatus, Stdio};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader};
use tokio::process::{Child, ChildStderr, ChildStdin, ChildStdout, Command};
use tokio::sync::mpsc;
use tokio::time::timeout;
use tokio_util::sync::CancellationToken;

const TERM_GRACE: Duration = Duration::from_secs(5);
const STDOUT_DRAIN: Duration = Duration::from_secs(1);

pub fn spawn(agent: &Agent, cwd: &Path) -> io::Result<Child> {
    Command::new(&agent.executable).args(&agent.args).current_dir(cwd)
        .stdin(Stdio::piped()).stdout(Stdio::piped()).stderr(Stdio::piped()).kill_on_drop(true).spawn()
}

pub async fn supervise(
    mut child: Child, session: Arc<Session>, input: mpsc::Receiver<String>, shutdown: CancellationToken,
) {
    let stdin = child.stdin.take().expect("agent stdin is piped");
    let stdout = child.stdout.take().expect("agent stdout is piped");
    let stderr = child.stderr.take().expect("agent stderr is piped");
    let mut writer = tokio::spawn(write_stdin(stdin, input));
    let mut reader = tokio::spawn(read_stdout(stdout, Arc::clone(&session)));
    let mut stderr = tokio::spawn(drain_stderr(stderr));
    let status = tokio::select! {
        status = child.wait() => status,
        _ = session.stop.cancelled() => terminate(&mut child).await,
        _ = shutdown.cancelled() => terminate(&mut child).await,
        _ = session.expire() => terminate(&mut child).await,
        _ = &mut writer => terminate(&mut child).await,
    };
    writer.abort();
    let (stdout_done, stderr_done) = tokio::join!(
        timeout(STDOUT_DRAIN, &mut reader), timeout(STDOUT_DRAIN, &mut stderr),
    );
    if stdout_done.is_err() {
        reader.abort();
        let _ = reader.await;
    }
    if stderr_done.is_err() {
        stderr.abort();
        let _ = stderr.await;
    }
    let code = match status {
        Ok(status) => exit_code(status),
        Err(_) => {
            eprintln!("oc-relay could not wait for the agent");
            -1
        }
    };
    session.finish(code);
}

async fn terminate(child: &mut Child) -> io::Result<ExitStatus> {
    if let Some(pid) = child.id() {
        // Child still owns this PID. A process that already exited is still ours to reap.
        let _ = kill(Pid::from_raw(pid as i32), Signal::SIGTERM);
    }
    if let Ok(status) = timeout(TERM_GRACE, child.wait()).await {
        return status;
    }
    let _ = child.start_kill();
    child.wait().await
}

fn exit_code(status: ExitStatus) -> i32 {
    status.code().or_else(|| status.signal().map(|signal| 128 + signal)).unwrap_or(-1)
}

async fn write_stdin(mut stdin: ChildStdin, mut input: mpsc::Receiver<String>) -> io::Result<()> {
    while let Some(text) = input.recv().await {
        stdin.write_all(text.as_bytes()).await?;
        stdin.write_all(b"\n").await?;
    }
    Ok(())
}

async fn read_stdout(stdout: ChildStdout, session: Arc<Session>) -> io::Result<()> {
    let mut reader = BufReader::new(stdout);
    let mut line = Vec::new();
    loop {
        line.clear();
        let limit = MAX_MESSAGE_BYTES as u64 + 1;
        if (&mut reader).take(limit).read_until(b'\n', &mut line).await? == 0 {
            return Ok(());
        }
        if line.len() as u64 == limit && !line.ends_with(b"\n") {
            discard_line(&mut reader).await?;
            eprintln!("oc-relay discarded an oversized line from agent stdout");
            continue;
        }
        let parsed = std::str::from_utf8(&line).ok().and_then(|raw| {
            let raw = raw.trim_end_matches(['\r', '\n']);
            Some((raw, serde_json::from_str(raw).ok()?))
        });
        if let Some((raw, json)) = parsed {
            session.publish(raw, &json);
        } else {
            eprintln!("oc-relay discarded a non-JSON line from agent stdout");
        }
    }
}

async fn discard_line(reader: &mut BufReader<ChildStdout>) -> io::Result<()> {
    loop {
        let buffer = reader.fill_buf().await?;
        let newline = buffer.iter().position(|byte| *byte == b'\n');
        let count = newline.map_or(buffer.len(), |index| index + 1);
        reader.consume(count);
        if newline.is_some() || count == 0 {
            return Ok(());
        }
    }
}

async fn drain_stderr(mut stderr: ChildStderr) -> io::Result<()> {
    let mut buffer = [0u8; 4096];
    if stderr.read(&mut buffer).await? != 0 {
        eprintln!("oc-relay received agent stderr");
        tokio::io::copy(&mut stderr, &mut tokio::io::sink()).await?;
    }
    Ok(())
}
