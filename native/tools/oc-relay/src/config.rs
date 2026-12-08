use argon2::password_hash::{PasswordHash, PasswordHasher, PasswordVerifier, SaltString};
use argon2::Argon2;
use rand::rngs::OsRng;
use serde::Deserialize;
use std::collections::HashSet;
use std::env;
use std::net::SocketAddr;
use std::path::{Path, PathBuf};
use zeroize::Zeroizing;

pub const USAGE: &str = "oc-relay [--config FILE] [--listen ADDRESS] [--max-sessions N] [--password-env NAME]";

pub struct Options {
    pub listen: SocketAddr,
    pub max_sessions: usize,
    pub config: Config,
}

#[derive(Deserialize)]
pub struct Config {
    password_hash: Option<String>,
    pub agents: Vec<Agent>,
}

#[derive(Deserialize)]
pub struct Agent {
    pub id: String,
    pub name: String,
    pub version: String,
    pub executable: PathBuf,
    #[serde(default)]
    pub args: Vec<String>,
    pub cwd: PathBuf,
    #[serde(default)]
    allowed_roots: Vec<PathBuf>,
}

impl Options {
    pub fn read() -> Result<Option<Self>, &'static str> {
        let mut args = env::args_os().skip(1);
        let mut config = PathBuf::from("oc-relay.json");
        let mut listen = SocketAddr::from(([127, 0, 0, 1], 4100));
        let mut max_sessions = 8;
        let mut password_env = None;
        while let Some(flag) = args.next() {
            if flag == "--help" || flag == "-h" {
                return Ok(None);
            }
            let value = args.next().ok_or("Missing command-line argument value")?;
            match flag.to_str() {
                Some("--config") => config = value.into(),
                Some("--listen") => {
                    listen = value.to_str().and_then(|address| address.parse().ok())
                        .ok_or("Listen address must contain an IP address and port")?;
                }
                Some("--max-sessions") => {
                    max_sessions = value.to_str().and_then(|limit| limit.parse().ok())
                        .ok_or("Maximum sessions must be a nonnegative integer")?;
                }
                Some("--password-env") if valid_env_name(value.to_str()) => password_env = Some(value),
                Some("--password-env") => return Err("Password environment variable name is invalid"),
                _ => return Err("Unknown command-line argument"),
            }
        }
        let config = Config::read(&config, password_env.as_deref())?;
        Ok(Some(Self { listen, max_sessions, config }))
    }
}

impl Config {
    fn read(path: &Path, password_env: Option<&std::ffi::OsStr>) -> Result<Self, &'static str> {
        let raw = Zeroizing::new(std::fs::read(path).map_err(|_| "Cannot read the relay configuration")?);
        let mut config: Self = serde_json::from_slice(&raw).map_err(|_| "Invalid relay configuration")?;
        if let Some(name) = password_env {
            let password = env::var(name).map(Zeroizing::new);
            // Read the secret before starting Tokio so the children never inherit it.
            env::remove_var(name);
            let password = password.map_err(|_| "Password environment variable is missing or invalid")?;
            if password.is_empty() {
                return Err("Password must be nonempty");
            }
            let salt = SaltString::generate(&mut OsRng);
            let hash = Argon2::default().hash_password(password.as_bytes(), &salt)
                .map_err(|_| "Cannot hash the password")?;
            config.password_hash = Some(hash.to_string());
        }
        config.checked_hash().ok_or("Configure an Argon2id password hash or use --password-env")?;
        let base = path.parent().unwrap_or_else(|| Path::new("."));
        let mut ids = HashSet::new();
        for agent in &mut config.agents {
            agent.prepare(base)?;
            if !ids.insert(&agent.id) {
                return Err("The agent allow list contains a duplicate ID");
            }
        }
        Ok(config)
    }

    fn checked_hash(&self) -> Option<PasswordHash<'_>> {
        let hash = PasswordHash::new(self.password_hash.as_deref()?).ok()?;
        (hash.algorithm.as_str() == "argon2id" && hash.salt.is_some() && hash.hash.is_some()).then_some(hash)
    }

    pub fn authenticates(&self, password: &[u8]) -> bool {
        self.checked_hash().is_some_and(|hash| Argon2::default().verify_password(password, &hash).is_ok())
    }
}

impl Agent {
    fn prepare(&mut self, base: &Path) -> Result<(), &'static str> {
        if self.id.is_empty() || self.executable.as_os_str().is_empty() {
            return Err("Each agent needs a nonempty ID and executable");
        }
        if self.executable.is_relative() && self.executable.parent() != Some(Path::new("")) {
            self.executable = base.join(&self.executable).canonicalize()
                .map_err(|_| "Cannot resolve a configured agent executable")?;
        }
        self.cwd = canonical_dir(&base.join(&self.cwd)).ok_or("The default agent directory is unavailable")?;
        for root in &mut self.allowed_roots {
            *root = canonical_dir(&base.join(&*root)).ok_or("An allowed root is unavailable")?;
        }
        Ok(())
    }

    pub async fn work_dir(&self, requested: Option<&str>) -> Option<PathBuf> {
        let Some(requested) = requested else { return Some(self.cwd.clone()) };
        if requested.is_empty() || self.allowed_roots.is_empty() {
            return None;
        }
        let path = tokio::fs::canonicalize(self.cwd.join(requested)).await.ok()?;
        if !self.allowed_roots.iter().any(|root| path.starts_with(root)) {
            return None;
        }
        tokio::fs::metadata(&path).await.ok()?.is_dir().then_some(path)
    }
}

fn canonical_dir(path: &Path) -> Option<PathBuf> {
    let path = path.canonicalize().ok()?;
    path.is_dir().then_some(path)
}

fn valid_env_name(name: Option<&str>) -> bool {
    name.is_some_and(|name| !name.is_empty() && !name.contains(['=', '\0']))
}
