mod child;
mod config;
mod relay;
mod session;
mod socket;

use config::{Options, USAGE};
use std::process::ExitCode;

fn main() -> ExitCode {
    match run() {
        Ok(()) => ExitCode::SUCCESS,
        Err(message) => {
            eprintln!("oc-relay: {message}");
            ExitCode::FAILURE
        }
    }
}

fn run() -> Result<(), &'static str> {
    let Some(options) = Options::read()? else {
        println!("{USAGE}");
        return Ok(());
    };
    let runtime = tokio::runtime::Builder::new_multi_thread().worker_threads(2).enable_all().build()
        .map_err(|_| "Cannot start the relay runtime")?;
    runtime.block_on(relay::run(options))
}
