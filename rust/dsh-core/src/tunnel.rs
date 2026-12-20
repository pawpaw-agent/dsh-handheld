//! Rust-owned SSH tunnel connection state machine: connect attempts, health probes,
//! reconnect backoff, nudge and lifecycle events.

use std::io::{Read, Write};
use std::net::TcpStream;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{self, Receiver, RecvTimeoutError, Sender};
use std::sync::{Arc, Condvar, Mutex};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use crate::ssh::{SshAuth, SshError, SshSession};
use crate::token::{fetch_launch_token, TokenFetchOutcome};

const MAX_ATTEMPTS: u32 = 3;
const PROBE_INTERVAL_MS: u64 = 30_000;
const PROBE_RETRY_MS: u64 = 5_000;
const PROBE_MISS_LIMIT: u32 = 4;
const PROBE_CONNECT_MS: u64 = 1_500;
const PROBE_TIMEOUT_MS: u64 = 8_000;

#[derive(Debug, Clone, uniffi::Enum)]
pub enum TunnelEvent {
    State { state: String },
    /// A new local base URL is available; `changed` is true only for a non-first change.
    Base { base: String, changed: bool },
    /// Local base URL was cleared after a failed reconnect.
    BaseCleared,
}

#[derive(Clone)]
struct TunnelConfig {
    ssh_host: String,
    ssh_port: i32,
    ssh_user: String,
    auth: SshAuth,
    known_hosts_path: String,
    accept_unknown_host: bool,
    remote_host: String,
    remote_port: i32,
    preferred_ports: Vec<i32>,
}

struct TunnelState {
    session: Option<Arc<SshSession>>,
    local_port: i32,
    local_base: Option<String>,
    last_error: Option<String>,
    consecutive_failures: u32,
    /// Last base URL actually reported to clients. Kept across `BaseCleared` so a reconnect
    /// that lands on a different port still reports `Base.changed = true`.
    last_reported_base: Option<String>,
}

struct TunnelInner {
    config: TunnelConfig,
    state: Mutex<TunnelState>,
    events_tx: Mutex<Sender<TunnelEvent>>,
    events_rx: Mutex<Receiver<TunnelEvent>>,
    running: AtomicBool,
    /// Set by `nudge_now`: next supervisor cycle treats an unhealthy probe as a miss-limit hit
    /// and reconnects immediately instead of waiting for 4 probe misses.
    force_reconnect: AtomicBool,
    nudge_flag: Mutex<bool>,
    nudge_cv: Condvar,
    supervisor: Mutex<Option<JoinHandle<()>>>,
}

#[derive(uniffi::Object)]
pub struct TunnelManager {
    inner: Arc<TunnelInner>,
}

fn backoff_ms(consecutive_failures: u32) -> u64 {
    match consecutive_failures {
        0 | 1 => 5_000,
        2 => 15_000,
        _ => 45_000,
    }
}

/// Compare a freshly established base with the last reported one and remember it.
/// First report is never `changed`; `BaseCleared` intentionally leaves the tracker intact.
fn track_base_change(last_reported: &mut Option<String>, base: &str) -> bool {
    let changed = last_reported
        .as_deref()
        .is_some_and(|previous| previous != base);
    *last_reported = Some(base.to_string());
    changed
}

fn probe_data_plane(port: i32, timeout_ms: u64) -> bool {
    if !(1..=65535).contains(&port) {
        return false;
    }
    let address = format!("127.0.0.1:{port}");
    let socket_addr = match address.parse() {
        Ok(addr) => addr,
        Err(_) => return false,
    };
    let mut stream = match TcpStream::connect_timeout(&socket_addr, Duration::from_millis(PROBE_CONNECT_MS)) {
        Ok(stream) => stream,
        Err(_) => return false,
    };
    let _ = stream.set_read_timeout(Some(Duration::from_millis(timeout_ms)));
    let request = format!("GET / HTTP/1.0\r\nHost: 127.0.0.1:{port}\r\nConnection: close\r\n\r\n");
    if stream.write_all(request.as_bytes()).is_err() {
        return false;
    }
    let _ = stream.flush();
    let mut buf = [0u8; 16];
    let mut read = 0usize;
    while read < 5 {
        match stream.read(&mut buf[read..]) {
            Ok(0) | Err(_) => break,
            Ok(n) => read += n,
        }
    }
    read >= 5 && &buf[..5] == b"HTTP/"
}

impl TunnelInner {
    fn emit(&self, event: TunnelEvent) {
        let sender = self
            .events_tx
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone();
        let _ = sender.send(event);
    }

    fn emit_state(&self, state: impl Into<String>) {
        self.emit(TunnelEvent::State { state: state.into() });
    }

    fn fail(&self, message: String) {
        let mut state = self.state.lock().unwrap_or_else(|e| e.into_inner());
        state.last_error = Some(message.clone());
        drop(state);
        self.emit_state(format!("failed: {message}"));
    }

    fn kill_current(&self) {
        let session = {
            let mut state = self.state.lock().unwrap_or_else(|e| e.into_inner());
            let session = state.session.take();
            state.local_port = 0;
            session
        };
        if let Some(session) = session {
            session.shutdown();
        }
    }

    fn connect_once(&self) -> bool {
        self.emit_state("connecting");
        self.kill_current();
        for attempt in 1..=MAX_ATTEMPTS {
            if !self.running.load(Ordering::SeqCst) {
                return false;
            }
            let mut candidate: Option<Arc<SshSession>> = None;
            let result: Result<(Arc<SshSession>, i32), SshError> = (|| {
                let session = SshSession::connect(
                    self.config.ssh_host.clone(),
                    self.config.ssh_port,
                    self.config.ssh_user.clone(),
                    self.config.auth.clone(),
                    self.config.known_hosts_path.clone(),
                    self.config.accept_unknown_host,
                )?;
                candidate = Some(session.clone());
                if !self.running.load(Ordering::SeqCst) {
                    return Err(SshError::Failed {
                        detail: "tunnel closed".into(),
                    });
                }
                let port = session.start_forward(
                    self.config.remote_host.clone(),
                    self.config.remote_port,
                    self.config.preferred_ports.clone(),
                )?;
                if !probe_data_plane(port, PROBE_TIMEOUT_MS) {
                    return Err(SshError::Failed {
                        detail: "本地端口已就绪，但对 dsh 的请求无响应（隧道可能已断，或电脑上的 dsh 没在运行）"
                            .into(),
                    });
                }
                Ok((session, port))
            })();
            match result {
                Ok((session, port)) => {
                    if !self.running.load(Ordering::SeqCst) {
                        session.shutdown();
                        return false;
                    }
                    let (base, changed) = {
                        let mut state = self.state.lock().unwrap_or_else(|e| e.into_inner());
                        let base = format!("http://127.0.0.1:{port}");
                        let changed = track_base_change(&mut state.last_reported_base, &base);
                        state.session = Some(session);
                        state.local_port = port;
                        state.local_base = Some(base.clone());
                        state.last_error = None;
                        state.consecutive_failures = 0;
                        (base, changed)
                    };
                    self.emit_state("connected");
                    self.emit(TunnelEvent::Base {
                        base: base.clone(),
                        changed,
                    });
                    return true;
                }
                Err(error) => {
                    if let Some(candidate) = candidate {
                        candidate.shutdown();
                    }
                    if attempt == MAX_ATTEMPTS {
                        self.fail(error.to_string());
                    }
                }
            }
        }
        false
    }

    fn is_healthy(&self) -> bool {
        let (session, port) = {
            let state = self.state.lock().unwrap_or_else(|e| e.into_inner());
            (state.session.clone(), state.local_port)
        };
        match session {
            Some(session) if session.is_alive() => probe_data_plane(port, PROBE_TIMEOUT_MS),
            _ => false,
        }
    }

    fn sleep_or_nudge(&self, millis: u64) -> bool {
        let deadline = Instant::now() + Duration::from_millis(millis);
        let mut nudge = self.nudge_flag.lock().unwrap_or_else(|e| e.into_inner());
        loop {
            if !self.running.load(Ordering::SeqCst) {
                return false;
            }
            if *nudge {
                *nudge = false;
                return true;
            }
            let now = Instant::now();
            if now >= deadline {
                return true;
            }
            let remaining = deadline.duration_since(now);
            let (guard, _) = self
                .nudge_cv
                .wait_timeout(nudge, remaining)
                .unwrap_or_else(|e| e.into_inner());
            nudge = guard;
        }
    }

    fn supervise(&self) {
        let mut misses: u32 = 0;
        while self.running.load(Ordering::SeqCst) {
            let forced = self.force_reconnect.swap(false, Ordering::SeqCst);
            let mut up = self.is_healthy();
            if up {
                misses = 0;
                let mut state = self.state.lock().unwrap_or_else(|e| e.into_inner());
                state.consecutive_failures = 0;
                drop(state);
            } else {
                misses += 1;
                if forced || misses >= PROBE_MISS_LIMIT {
                    misses = 0;
                    self.emit_state("reconnecting");
                    if self.connect_once() {
                        // Fresh session and base are live; probe again at the normal interval
                        // instead of inheriting the old backoff.
                        up = true;
                    } else {
                        let mut state = self.state.lock().unwrap_or_else(|e| e.into_inner());
                        state.consecutive_failures = state.consecutive_failures.saturating_add(1);
                        state.local_base = None;
                        drop(state);
                        self.emit(TunnelEvent::BaseCleared);
                    }
                }
            }
            let (consecutive_failures, running) = {
                let state = self.state.lock().unwrap_or_else(|e| e.into_inner());
                (state.consecutive_failures, self.running.load(Ordering::SeqCst))
            };
            if !running {
                break;
            }
            let sleep_ms = if up {
                PROBE_INTERVAL_MS
            } else if consecutive_failures > 0 {
                backoff_ms(consecutive_failures)
            } else {
                PROBE_RETRY_MS
            };
            if !self.sleep_or_nudge(sleep_ms) {
                break;
            }
        }
    }
}

#[uniffi::export]
impl TunnelManager {
    #[uniffi::constructor]
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        ssh_host: String,
        ssh_port: i32,
        ssh_user: String,
        auth: SshAuth,
        known_hosts_path: String,
        accept_unknown_host: bool,
        remote_host: String,
        remote_port: i32,
        preferred_ports: Vec<i32>,
    ) -> Arc<Self> {
        let (sender, receiver) = mpsc::channel();
        Arc::new(Self {
            inner: Arc::new(TunnelInner {
                config: TunnelConfig {
                    ssh_host,
                    ssh_port,
                    ssh_user,
                    auth,
                    known_hosts_path,
                    accept_unknown_host,
                    remote_host,
                    remote_port,
                    preferred_ports,
                },
                state: Mutex::new(TunnelState {
                    session: None,
                    local_port: 0,
                    local_base: None,
                    last_error: None,
                    consecutive_failures: 0,
                    last_reported_base: None,
                }),
                events_tx: Mutex::new(sender),
                events_rx: Mutex::new(receiver),
                running: AtomicBool::new(false),
                force_reconnect: AtomicBool::new(false),
                nudge_flag: Mutex::new(false),
                nudge_cv: Condvar::new(),
                supervisor: Mutex::new(None),
            }),
        })
    }

    /// Start the initial connection and background health/reconnect supervision.
    pub fn start(&self) -> i32 {
        if self.inner.running.swap(true, Ordering::SeqCst) {
            let state = self.inner.state.lock().unwrap_or_else(|e| e.into_inner());
            return state.local_port;
        }
        let inner = self.inner.clone();
        let connected = inner.connect_once();
        let port = {
            let state = inner.state.lock().unwrap_or_else(|e| e.into_inner());
            if connected { state.local_port } else { 0 }
        };
        if inner.running.load(Ordering::SeqCst) {
            let worker = inner.clone();
            let handle = thread::Builder::new()
                .name("rust-tunnel-supervisor".into())
                .spawn(move || worker.supervise())
                .ok();
            let mut supervisor = inner
                .supervisor
                .lock()
                .unwrap_or_else(|e| e.into_inner());
            *supervisor = handle;
        }
        port
    }

    pub fn is_up(&self) -> bool {
        if !self.inner.running.load(Ordering::SeqCst) {
            return false;
        }
        let (session, port) = {
            let state = self.inner.state.lock().unwrap_or_else(|e| e.into_inner());
            (state.session.clone(), state.local_port)
        };
        port > 0 && session.as_ref().map(|s| s.is_alive()).unwrap_or(false)
    }

    pub fn is_healthy(&self) -> bool {
        self.inner.is_healthy()
    }

    pub fn local_base_url(&self) -> Option<String> {
        self.inner
            .state
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .local_base
            .clone()
    }

    pub fn last_error(&self) -> Option<String> {
        self.inner
            .state
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .last_error
            .clone()
    }

    pub fn nudge_now(&self) {
        {
            let mut state = self.inner.state.lock().unwrap_or_else(|e| e.into_inner());
            state.consecutive_failures = 0;
        }
        self.inner.force_reconnect.store(true, Ordering::SeqCst);
        let mut flag = self.inner.nudge_flag.lock().unwrap_or_else(|e| e.into_inner());
        *flag = true;
        drop(flag);
        self.inner.nudge_cv.notify_all();
    }

    pub fn exec_once(&self, command: String, timeout_ms: i32) -> Option<String> {
        let session = {
            let state = self.inner.state.lock().unwrap_or_else(|e| e.into_inner());
            state.session.clone()
        }?;
        match session.exec(command, timeout_ms.max(1)) {
            Ok(output) if !output.is_empty() => Some(output),
            _ => None,
        }
    }

    pub fn fetch_launch_token(&self, remote_port: i32) -> Result<TokenFetchOutcome, SshError> {
        let session = {
            let state = self.inner.state.lock().unwrap_or_else(|e| e.into_inner());
            state.session.clone()
        }
        .ok_or_else(|| SshError::Failed {
            detail: "SSH session is not connected".into(),
        })?;
        fetch_launch_token(session, remote_port)
    }

    /// Block for the next lifecycle event; None on timeout or finite stream end.
    pub fn next_event(&self, timeout_ms: i32) -> Option<TunnelEvent> {
        let timeout = if timeout_ms > 0 { timeout_ms as u64 } else { 1_000 };
        let receiver = self
            .inner
            .events_rx
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        match receiver.recv_timeout(Duration::from_millis(timeout)) {
            Ok(event) => Some(event),
            Err(RecvTimeoutError::Timeout) | Err(RecvTimeoutError::Disconnected) => None,
        }
    }

    pub fn shutdown(&self) {
        self.inner.running.store(false, Ordering::SeqCst);
        self.inner.force_reconnect.store(false, Ordering::SeqCst);
        {
            let mut flag = self.inner.nudge_flag.lock().unwrap_or_else(|e| e.into_inner());
            *flag = true;
        }
        self.inner.nudge_cv.notify_all();
        let (session, handle) = {
            let mut state = self.inner.state.lock().unwrap_or_else(|e| e.into_inner());
            let session = state.session.take();
            state.local_port = 0;
            state.local_base = None;
            state.last_reported_base = None;
            let handle = self
                .inner
                .supervisor
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .take();
            (session, handle)
        };
        if let Some(session) = session {
            session.shutdown();
        }
        drop(handle);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::TcpListener;

    #[test]
    #[ignore = "requires local sshd + dsh web; set DSH_SSH_TEST_PORT/USER/KEY/KNOWN_HOSTS and DSH_SSH_TEST_REMOTE_PORT"]
    fn smoke_tunnel_manager_against_local_sshd() {
        let port: i32 = std::env::var("DSH_SSH_TEST_PORT")
            .unwrap_or_else(|_| "2222".into())
            .parse()
            .unwrap();
        let user = std::env::var("DSH_SSH_TEST_USER").unwrap();
        let key = std::env::var("DSH_SSH_TEST_KEY").unwrap();
        let known_hosts = std::env::var("DSH_SSH_TEST_KNOWN_HOSTS").unwrap();
        let remote_port: i32 = std::env::var("DSH_SSH_TEST_REMOTE_PORT")
            .unwrap_or_else(|_| "3080".into())
            .parse()
            .unwrap();
        let auth = SshAuth::PrivateKey {
            path: key,
            passphrase: std::env::var("DSH_SSH_TEST_PASSPHRASE").ok(),
        };
        let manager = TunnelManager::new(
            "127.0.0.1".into(),
            port,
            user,
            auth,
            known_hosts,
            true,
            "127.0.0.1".into(),
            remote_port,
            vec![13091, 13092],
        );
        let local_port = manager.start();
        assert!(local_port > 0, "initial connect failed: {:?}", manager.last_error());
        assert!(manager.is_up());
        assert!(manager.is_healthy());
        assert_eq!(
            manager.local_base_url(),
            Some(format!("http://127.0.0.1:{local_port}"))
        );
        let mut states = Vec::new();
        let mut bases = 0;
        for _ in 0..5 {
            if let Some(event) = manager.next_event(200) {
                match event {
                    TunnelEvent::State { state } => states.push(state),
                    TunnelEvent::Base { .. } => bases += 1,
                    TunnelEvent::BaseCleared => {}
                }
            }
        }
        assert!(states.iter().any(|state| state == "connected"), "{states:?}");
        assert!(bases >= 1);
        let out = manager.exec_once("printf tunnel-exec-ok".into(), 5_000).unwrap();
        assert_eq!(out, "tunnel-exec-ok");
        let token = manager.fetch_launch_token(remote_port).expect("token fetch failed");
        assert!(token.candidate_count > 0);
        assert!(token.token.is_some());
        eprintln!(
            "token fetch: candidates={} statuses={:?} verified={} len={}",
            token.candidate_count,
            token.statuses,
            token.verified,
            token.token.as_ref().map(|t| t.len()).unwrap_or(0)
        );
        assert!(token.verified);
        manager.shutdown();
        assert!(!manager.is_up());
        assert_eq!(manager.local_base_url(), None);
    }
    #[test]
    fn backoff_schedule_matches_device_tuning() {
        assert_eq!(backoff_ms(0), 5_000);
        assert_eq!(backoff_ms(1), 5_000);
        assert_eq!(backoff_ms(2), 15_000);
        assert_eq!(backoff_ms(3), 45_000);
        assert_eq!(backoff_ms(99), 45_000);
    }

    #[test]
    fn fetch_launch_token_without_session_reports_not_connected() {
        let manager = TunnelManager::new(
            "127.0.0.1".into(),
            22,
            "user".into(),
            SshAuth::Password {
                password: "pw".into(),
            },
            "/tmp/known_hosts".into(),
            false,
            "127.0.0.1".into(),
            3080,
            vec![13091],
        );
        let error = manager.fetch_launch_token(3080).unwrap_err();
        assert!(matches!(
            error,
            SshError::Failed { ref detail } if detail == "SSH session is not connected"
        ));
        assert_eq!(error.to_string(), "SSH session is not connected");
    }

    #[test]
    fn base_changed_reports_port_drift_even_after_clear() {
        let mut last = None;
        // First report is never "changed".
        assert!(!track_base_change(&mut last, "http://127.0.0.1:3080"));
        // Same port on reconnect (including after BaseCleared) stays false.
        assert!(!track_base_change(&mut last, "http://127.0.0.1:3080"));
        // Port drift is a real origin change.
        assert!(track_base_change(&mut last, "http://127.0.0.1:13080"));
        assert!(!track_base_change(&mut last, "http://127.0.0.1:13080"));
        // Returning to the old port is again a change.
        assert!(track_base_change(&mut last, "http://127.0.0.1:3080"));
    }

    #[test]
    fn probe_accepts_http_status_line() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port() as i32;
        let server = thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            let mut request = [0u8; 128];
            let _ = stream.read(&mut request);
            let _ = stream.write_all(b"HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\n\r\n");
        });
        assert!(probe_data_plane(port, 2_000));
        server.join().unwrap();
    }

    #[test]
    fn probe_rejects_non_http_response() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port() as i32;
        let server = thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            let mut request = [0u8; 128];
            let _ = stream.read(&mut request);
            let _ = stream.write_all(b"NOPE");
        });
        assert!(!probe_data_plane(port, 2_000));
        server.join().unwrap();
    }

    #[test]
    fn probe_rejects_invalid_or_closed_port() {
        assert!(!probe_data_plane(0, 100));
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port() as i32;
        drop(listener);
        assert!(!probe_data_plane(port, 500));
    }
}
