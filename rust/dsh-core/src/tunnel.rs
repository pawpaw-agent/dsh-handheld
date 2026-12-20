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

const PROBE_CONNECT_MS: u64 = 1_500;
const PROBE_TIMEOUT_MS: u64 = 8_000;

/// Retry/probe policy shared by the steady supervisor and the initial-failure retry loop.
/// Defaults equal the previous device-tuned constants/Kotlin DshApp backoff schedule.
#[derive(Debug, Clone, uniffi::Record)]
pub struct TunnelPolicy {
    pub attempts_per_dial: i32,
    pub probe_interval_ms: i32,
    pub probe_retry_ms: i32,
    pub probe_miss_limit: i32,
    pub steady_backoff_ms: Vec<i32>,
    pub initial_backoff_ms: Vec<i32>,
    pub initial_max_attempts: i32,
}

impl Default for TunnelPolicy {
    fn default() -> Self {
        Self {
            attempts_per_dial: 3,
            probe_interval_ms: 30_000,
            probe_retry_ms: 5_000,
            probe_miss_limit: 4,
            steady_backoff_ms: vec![5_000, 15_000, 45_000],
            initial_backoff_ms: vec![5_000, 15_000, 30_000, 60_000, 120_000, 300_000],
            initial_max_attempts: 40,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum RetryPhase {
    /// Waiting for the next automatic retry (`next_in_ms` is the remaining delay).
    Waiting,
    /// A retry dial is in progress (`next_in_ms = 0`).
    Dialing,
    /// An initial-failure retry dial succeeded; `base` is the live local base URL.
    Succeeded,
    /// The initial retry sequence reached `initial_max_attempts` without success.
    Exhausted,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct RetrySnapshot {
    pub phase: RetryPhase,
    /// 1-based automatic retry attempt number.
    pub attempt: i32,
    /// Remaining wait before the next retry; 0 while dialing or terminal.
    pub next_in_ms: i32,
    pub last_error: Option<String>,
    pub base: Option<String>,
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum TunnelEvent {
    State { state: String },
    /// A new local base URL is available; `changed` is true only for a non-first change.
    Base { base: String, changed: bool },
    /// Local base URL was cleared after a failed reconnect.
    BaseCleared,
    /// Initial-failure automatic retry progress; owned by Rust (Kotlin only maps it to UI).
    Retry { snapshot: RetrySnapshot },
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
    policy: TunnelPolicy,
    /// Latest initial-retry snapshot (only Waiting/Dialing are kept; terminal phases clear it).
    retry_snapshot: Mutex<Option<RetrySnapshot>>,
}

#[derive(uniffi::Object)]
pub struct TunnelManager {
    inner: Arc<TunnelInner>,
}

fn steady_backoff_ms(policy: &TunnelPolicy, consecutive_failures: u32) -> u64 {
    let list = &policy.steady_backoff_ms;
    if list.is_empty() {
        return 0;
    }
    let index = (consecutive_failures.saturating_sub(1) as usize).min(list.len() - 1);
    list[index].max(0) as u64
}

fn initial_backoff_ms(policy: &TunnelPolicy, step: usize) -> u64 {
    let list = &policy.initial_backoff_ms;
    if list.is_empty() {
        return 0;
    }
    let index = step.min(list.len() - 1);
    list[index].max(0) as u64
}

/// Existing steady-supervisor tuning helper kept for direct unit assertions.
fn backoff_ms(consecutive_failures: u32) -> u64 {
    steady_backoff_ms(&TunnelPolicy::default(), consecutive_failures)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum WaitOutcome {
    Elapsed,
    Nudged,
    Stopped,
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

    fn emit_retry(&self, snapshot: RetrySnapshot, keep: bool) {
        {
            let mut stored = self.retry_snapshot.lock().unwrap_or_else(|e| e.into_inner());
            *stored = if keep { Some(snapshot.clone()) } else { None };
        }
        self.emit(TunnelEvent::Retry { snapshot });
    }

    fn emit_retry_keep(&self, snapshot: RetrySnapshot) {
        self.emit_retry(snapshot, true);
    }

    fn emit_retry_clear(&self, snapshot: RetrySnapshot) {
        self.emit_retry(snapshot, false);
    }

    fn clear_retry(&self) {
        let mut stored = self.retry_snapshot.lock().unwrap_or_else(|e| e.into_inner());
        *stored = None;
    }

    fn last_error_text(&self) -> Option<String> {
        self.state
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .last_error
            .clone()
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
        let attempts = self.policy.attempts_per_dial.max(1);
        for attempt in 1..=attempts {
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
                    if attempt == attempts {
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

    fn wait_or_nudge(&self, millis: u64) -> WaitOutcome {
        let deadline = Instant::now() + Duration::from_millis(millis);
        let mut nudge = self.nudge_flag.lock().unwrap_or_else(|e| e.into_inner());
        loop {
            if !self.running.load(Ordering::SeqCst) {
                return WaitOutcome::Stopped;
            }
            if *nudge {
                *nudge = false;
                return WaitOutcome::Nudged;
            }
            let now = Instant::now();
            if now >= deadline {
                return WaitOutcome::Elapsed;
            }
            let remaining = deadline.duration_since(now);
            let (guard, _) = self
                .nudge_cv
                .wait_timeout(nudge, remaining)
                .unwrap_or_else(|e| e.into_inner());
            nudge = guard;
        }
    }

    fn sleep_or_nudge(&self, millis: u64) -> bool {
        !matches!(self.wait_or_nudge(millis), WaitOutcome::Stopped)
    }

    /// Initial-failure retry ownership: up to policy.initial_max_attempts dials with the
    /// 5s→15s→30s→60s→120s→300s schedule. A nudge skips the remaining wait and resets the
    /// next backoff step to 5s (matching the old Kotlin retryNow semantics).
    fn supervise_initial(&self, mut attempt: i32, mut next_step: usize, mut delay_ms: u64) {
        loop {
            match self.wait_or_nudge(delay_ms) {
                WaitOutcome::Stopped => {
                    self.clear_retry();
                    return;
                }
                WaitOutcome::Nudged => next_step = 0,
                WaitOutcome::Elapsed => {}
            }
            if !self.running.load(Ordering::SeqCst) {
                self.clear_retry();
                return;
            }
            let last_error = self.last_error_text();
            self.emit_retry_keep(RetrySnapshot {
                phase: RetryPhase::Dialing,
                attempt,
                next_in_ms: 0,
                last_error,
                base: None,
            });
            if self.connect_once() {
                let base = {
                    let state = self.state.lock().unwrap_or_else(|e| e.into_inner());
                    state.local_base.clone()
                };
                self.emit_retry_clear(RetrySnapshot {
                    phase: RetryPhase::Succeeded,
                    attempt,
                    next_in_ms: 0,
                    last_error: None,
                    base,
                });
                self.supervise();
                return;
            }
            if !self.running.load(Ordering::SeqCst) {
                self.clear_retry();
                return;
            }
            let last_error = self.last_error_text();
            let max_attempts = self.policy.initial_max_attempts.max(0);
            if attempt >= max_attempts {
                self.emit_retry_clear(RetrySnapshot {
                    phase: RetryPhase::Exhausted,
                    attempt,
                    next_in_ms: 0,
                    last_error,
                    base: None,
                });
                self.running.store(false, Ordering::SeqCst);
                return;
            }
            attempt += 1;
            delay_ms = initial_backoff_ms(&self.policy, next_step);
            next_step = next_step
                .saturating_add(1)
                .min(self.policy.initial_backoff_ms.len().saturating_sub(1));
            let last_error = self.last_error_text();
            self.emit_retry_keep(RetrySnapshot {
                phase: RetryPhase::Waiting,
                attempt,
                next_in_ms: delay_ms.min(i32::MAX as u64) as i32,
                last_error,
                base: None,
            });
        }
    }

    fn supervise(&self) {
        let mut misses: u32 = 0;
        let miss_limit = self.policy.probe_miss_limit.max(1) as u32;
        let probe_interval = self.policy.probe_interval_ms.max(0) as u64;
        let probe_retry = self.policy.probe_retry_ms.max(0) as u64;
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
                if forced || misses >= miss_limit {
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
                probe_interval
            } else if consecutive_failures > 0 {
                steady_backoff_ms(&self.policy, consecutive_failures)
            } else {
                probe_retry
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
                policy: TunnelPolicy::default(),
                retry_snapshot: Mutex::new(None),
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
            let handle = if connected {
                inner.clear_retry();
                let worker = inner.clone();
                thread::Builder::new()
                    .name("rust-tunnel-supervisor".into())
                    .spawn(move || worker.supervise())
                    .ok()
            } else if inner.policy.initial_max_attempts.max(0) > 0 {
                let delay = initial_backoff_ms(&inner.policy, 0);
                let last_error = inner.last_error_text();
                inner.emit_retry_keep(RetrySnapshot {
                    phase: RetryPhase::Waiting,
                    attempt: 1,
                    next_in_ms: delay.min(i32::MAX as u64) as i32,
                    last_error,
                    base: None,
                });
                let worker = inner.clone();
                let spawned = thread::Builder::new()
                    .name("rust-tunnel-initial-retry".into())
                    .spawn(move || worker.supervise_initial(1, 1, delay))
                    .ok();
                if spawned.is_none() {
                    inner.clear_retry();
                    inner.running.store(false, Ordering::SeqCst);
                }
                spawned
            } else {
                inner.clear_retry();
                inner.running.store(false, Ordering::SeqCst);
                None
            };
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

    /// Current retry/probe policy (defaults match the device-tuned values; exposed for diagnostics/tests).
    pub fn policy(&self) -> TunnelPolicy {
        self.inner.policy.clone()
    }

    /// Current initial-retry snapshot; Some only while Waiting/Dialing.
    pub fn retry_snapshot(&self) -> Option<RetrySnapshot> {
        self.inner
            .retry_snapshot
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clone()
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
        self.inner.clear_retry();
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
                    TunnelEvent::Retry { .. } => {}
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
    fn tunnel_policy_defaults_match_previous_device_tuning() {
        let policy = TunnelPolicy::default();
        assert_eq!(policy.attempts_per_dial, 3);
        assert_eq!(policy.probe_interval_ms, 30_000);
        assert_eq!(policy.probe_retry_ms, 5_000);
        assert_eq!(policy.probe_miss_limit, 4);
        assert_eq!(policy.steady_backoff_ms, vec![5_000, 15_000, 45_000]);
        assert_eq!(
            policy.initial_backoff_ms,
            vec![5_000, 15_000, 30_000, 60_000, 120_000, 300_000]
        );
        assert_eq!(policy.initial_max_attempts, 40);
    }

    #[test]
    fn initial_backoff_schedule_matches_kotlin_retry_engine() {
        let policy = TunnelPolicy::default();
        let expected = [5_000u64, 15_000, 30_000, 60_000, 120_000, 300_000, 300_000, 300_000];
        for (step, want) in expected.into_iter().enumerate() {
            assert_eq!(initial_backoff_ms(&policy, step), want, "step {step}");
        }
        assert_eq!(initial_backoff_ms(&policy, 99), 300_000);
        // Empty/malformed policies must not panic.
        let empty = TunnelPolicy {
            initial_backoff_ms: vec![],
            steady_backoff_ms: vec![],
            ..TunnelPolicy::default()
        };
        assert_eq!(initial_backoff_ms(&empty, 0), 0);
        assert_eq!(steady_backoff_ms(&empty, 1), 0);
    }

    #[test]
    fn manager_exposes_policy_and_empty_initial_retry_snapshot() {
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
        assert_eq!(manager.policy().initial_max_attempts, 40);
        assert_eq!(manager.policy().attempts_per_dial, 3);
        assert!(manager.retry_snapshot().is_none());
        manager.shutdown();
    }

    #[test]
    fn initial_failure_publishes_waiting_retry_and_keeps_manager_retrying() {
        // 127.0.0.1:1 is closed: the three initial dials fail fast, then start() must return 0
        // while the manager stays alive with a Waiting snapshot/event for attempt 1 (5s).
        let manager = TunnelManager::new(
            "127.0.0.1".into(),
            1,
            "nobody".into(),
            SshAuth::Password {
                password: "pw".into(),
            },
            "/tmp/dsh-tunnel-retry-nonexistent-known-hosts".into(),
            true,
            "127.0.0.1".into(),
            3080,
            vec![13091],
        );
        assert_eq!(manager.start(), 0);
        let snapshot = manager.retry_snapshot().expect("initial failure should schedule a retry");
        assert!(matches!(snapshot.phase, RetryPhase::Waiting), "{snapshot:?}");
        assert_eq!(snapshot.attempt, 1);
        assert_eq!(snapshot.next_in_ms, 5_000);
        assert!(snapshot.last_error.is_some(), "{snapshot:?}");
        assert!(snapshot.base.is_none());
        let mut states = Vec::new();
        let mut saw_waiting = false;
        while let Some(event) = manager.next_event(100) {
            match event {
                TunnelEvent::State { state } => states.push(state),
                TunnelEvent::Retry { snapshot } => {
                    if matches!(snapshot.phase, RetryPhase::Waiting)
                        && snapshot.attempt == 1
                        && snapshot.next_in_ms == 5_000
                    {
                        saw_waiting = true;
                    }
                }
                TunnelEvent::Base { .. } | TunnelEvent::BaseCleared => {}
            }
        }
        assert!(saw_waiting, "expected Waiting Retry event");
        assert!(states.iter().any(|state| state == "connecting"), "{states:?}");
        assert!(states.iter().any(|state| state.starts_with("failed:")), "{states:?}");
        manager.shutdown();
        assert!(manager.retry_snapshot().is_none());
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
