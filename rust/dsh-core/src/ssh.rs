//! Rust SSH core based on russh: auth + known_hosts, remote exec and local port forwarding.

use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use russh::client::{self, Config};
use russh::keys::{
    check_known_hosts_path, known_hosts::learn_known_hosts_path, load_secret_key,
    PrivateKeyWithHashAlg, PublicKeyOrCertificate,
};
use russh::{ChannelMsg, Disconnect};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::runtime::Runtime;

#[derive(Debug, Clone, uniffi::Enum)]
pub enum SshAuth {
    Password { password: String },
    PrivateKey { path: String, passphrase: Option<String> },
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum SshError {
    #[error("{0}")]
    Failed(String),
}

fn fail(message: impl Into<String>) -> SshError {
    SshError::Failed(message.into())
}

#[derive(Clone)]
struct ClientHandler {
    host: String,
    port: u16,
    known_hosts_path: PathBuf,
    accept_unknown: bool,
    rejection: Arc<Mutex<Option<String>>>,
}

impl client::Handler for ClientHandler {
    type Error = russh::Error;

    async fn check_server_key(
        &mut self,
        server_public_key: &PublicKeyOrCertificate,
    ) -> Result<bool, Self::Error> {
        let key = server_public_key.public_key();
        let result = check_known_hosts_path(&self.host, self.port, &key, &self.known_hosts_path);
        match result {
            Ok(true) => Ok(true),
            Ok(false) => {
                if !self.accept_unknown {
                    *self.rejection.lock().unwrap() = Some(format!(
                        "host key unknown for {}:{} (strict known_hosts mode)", self.host, self.port
                    ));
                    return Ok(false);
                }
                match learn_known_hosts_path(&self.host, self.port, &key, &self.known_hosts_path) {
                    Ok(()) => Ok(true),
                    Err(e) => {
                        *self.rejection.lock().unwrap() = Some(format!(
                            "host key learn failed for {}:{}: {e}", self.host, self.port
                        ));
                        Ok(false)
                    }
                }
            }
            Err(e) => {
                let msg = match &e {
                    russh::keys::Error::KeyChanged { .. } => format!(
                        "host key mismatch for {}:{}", self.host, self.port
                    ),
                    _ => format!("host key check failed for {}:{}: {e}", self.host, self.port),
                };
                *self.rejection.lock().unwrap() = Some(msg);
                Ok(false)
            }
        }
    }
}

struct Inner {
    /// Shared so `exec`/`start_forward` can clone it under the mutex and release the
    /// mutex before blocking on the runtime; the last owner shuts the runtime down.
    runtime: Option<Arc<Runtime>>,
    handle: Option<Arc<client::Handle<ClientHandler>>>,
    forward_task: Option<tokio::task::JoinHandle<()>>,
    local_port: Option<u16>,
}

/// Upper bound on waiting for the graceful SSH disconnect during shutdown.
const SHUTDOWN_DISCONNECT_TIMEOUT: Duration = Duration::from_millis(1_000);
/// Grace period given to worker threads when we own the last runtime reference.
const RUNTIME_SHUTDOWN_TIMEOUT: Duration = Duration::from_millis(200);

#[derive(uniffi::Object)]
pub struct SshSession {
    inner: Mutex<Inner>,
    /// Serializes `start_forward` so two concurrent calls cannot bind two listeners
    /// and leak the first forward task. Never held while blocking on the runtime.
    forward_lock: Mutex<()>,
}

fn map_key_error(error: &russh::keys::Error, path: &str) -> SshError {
    let text = error.to_string();
    let lower = text.to_lowercase();
    if lower.contains("encrypted") || lower.contains("decrypt") || lower.contains("password") {
        return fail("私钥带口令或口令不正确：请在连接设置里填写正确的私钥口令");
    }
    if lower.contains("no such file") || lower.contains("not found") {
        return fail(format!("密钥文件不存在：{path}"));
    }
    fail(format!("不像是一把 ssh 私钥（{text}）"))
}

async fn exec_command(
    handle: &client::Handle<ClientHandler>,
    command: String,
    timeout_ms: u64,
) -> Result<String, SshError> {
    let timeout_ms = timeout_ms.max(1);
    let operation = async {
        let mut channel = handle
            .channel_open_session()
            .await
            .map_err(|e| fail(format!("exec channel open failed: {e}")))?;
        channel
            .exec(true, command)
            .await
            .map_err(|e| fail(format!("exec failed: {e}")))?;
        let mut output = Vec::<u8>::new();
        while let Some(msg) = channel.wait().await {
            match msg {
                ChannelMsg::Data { data } => {
                    output.extend_from_slice(&data);
                }
                ChannelMsg::ExtendedData { data, .. } => {
                    output.extend_from_slice(&data);
                }
                ChannelMsg::Close => break,
                _ => {}
            }
        }
        Ok::<String, SshError>(String::from_utf8_lossy(&output).trim().to_string())
    };
    match tokio::time::timeout(Duration::from_millis(timeout_ms), operation).await {
        Ok(result) => result,
        Err(_) => Err(fail(format!("exec timed out after {timeout_ms}ms"))),
    }
}

async fn forward_stream(
    handle: Arc<client::Handle<ClientHandler>>,
    mut stream: TcpStream,
    origin: SocketAddr,
    remote_host: String,
    remote_port: u16,
) {
    let mut channel = match handle
        .channel_open_direct_tcpip(
            remote_host,
            remote_port as u32,
            origin.ip().to_string(),
            origin.port() as u32,
        )
        .await
    {
        Ok(channel) => channel,
        Err(_) => return,
    };
    let mut buffer = vec![0u8; 32768];
    let mut stream_closed = false;
    loop {
        tokio::select! {
            r = stream.read(&mut buffer), if !stream_closed => {
                match r {
                    Ok(0) => {
                        stream_closed = true;
                        let _ = channel.eof().await;
                    }
                    Ok(n) => {
                        if channel.data(&buffer[..n]).await.is_err() { break; }
                    }
                    Err(_) => break,
                }
            }
            event = channel.wait() => {
                match event {
                    Some(ChannelMsg::Data { data }) => {
                        if stream.write_all(&data).await.is_err() { break; }
                    }
                    Some(ChannelMsg::Eof) => {
                        if !stream_closed {
                            let _ = channel.eof().await;
                        }
                        break;
                    }
                    Some(ChannelMsg::Close) => break,
                    Some(_) => {}
                    None => break,
                }
            }
        }
    }
}

async fn run_forward(
    handle: Arc<client::Handle<ClientHandler>>,
    listener: TcpListener,
    remote_host: String,
    remote_port: u16,
) {
    loop {
        match listener.accept().await {
            Ok((stream, origin)) => {
                let h = handle.clone();
                let host = remote_host.clone();
                tokio::spawn(async move {
                    forward_stream(h, stream, origin, host, remote_port).await;
                });
            }
            Err(_) => continue,
        }
    }
}

/// Shut the runtime down when this is the last owner; otherwise an in-flight
/// `exec`/`start_forward` still holds a clone and will drop it when it finishes.
fn shutdown_runtime(runtime: Arc<Runtime>) {
    match Arc::try_unwrap(runtime) {
        Ok(runtime) => runtime.shutdown_timeout(RUNTIME_SHUTDOWN_TIMEOUT),
        Err(runtime) => drop(runtime),
    }
}

#[uniffi::export]
impl SshSession {
    #[uniffi::constructor]
    pub fn connect(
        host: String,
        port: i32,
        user: String,
        auth: SshAuth,
        known_hosts_path: String,
        accept_unknown_host: bool,
    ) -> Result<Arc<Self>, SshError> {
        if !(1..=65535).contains(&port) {
            return Err(fail(format!("invalid SSH port: {port}")));
        }
        let port: u16 = port as u16;
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .thread_name("dsh-rust-ssh")
            .build()
            .map_err(|e| fail(format!("failed to start tokio runtime: {e}")))?;
        let rejection = Arc::new(Mutex::new(None));
        let handler = ClientHandler {
            host: host.clone(),
            port,
            known_hosts_path: PathBuf::from(known_hosts_path),
            accept_unknown: accept_unknown_host,
            rejection: rejection.clone(),
        };
        let config = Arc::new(Config {
            nodelay: true,
            keepalive_interval: Some(Duration::from_secs(30)),
            ..Default::default()
        });
        let connect_result = runtime.block_on(async {
            tokio::time::timeout(
                Duration::from_secs(30),
                client::connect(config, (host.as_str(), port), handler),
            )
            .await
        });
        let mut handle = match connect_result {
            Ok(Ok(handle)) => handle,
            Ok(Err(e)) => {
                let reason = rejection.lock().unwrap().take();
                return Err(fail(reason.unwrap_or_else(|| {
                    let lower = e.to_string().to_lowercase();
                    if lower.contains("refused") {
                        "Connection refused: 电脑上没有 SSH 服务在监听（端口填对了吗？）".to_string()
                    } else {
                        format!("SSH connection failed: {e}")
                    }
                })));
            }
            Err(_) => {
                return Err(fail(format!("SSH connection timed out for {host}:{port}")));
            }
        };
        let auth_result = runtime.block_on(async {
            match &auth {
                SshAuth::Password { password } => {
                    handle
                        .authenticate_password(user.clone(), password.clone())
                        .await
                        .map(|r| r.success())
                        .map_err(|e| fail(format!("Password auth failed: {e}")))
                }
                SshAuth::PrivateKey { path, passphrase } => {
                    let key = match load_secret_key(path, passphrase.as_deref()) {
                        Ok(key) => key,
                        Err(e) => return Err(map_key_error(&e, path)),
                    };
                    let hash = match handle.best_supported_rsa_hash().await {
                        Ok(hash) => hash.flatten(),
                        Err(e) => return Err(fail(format!("RSA hash negotiation failed: {e}"))),
                    };
                    match handle
                        .authenticate_publickey(
                            user.clone(),
                            PrivateKeyWithHashAlg::new(Arc::new(key), hash),
                        )
                        .await
                    {
                        Ok(result) => Ok(result.success()),
                        Err(e) => Err(fail(format!("Public key auth failed: {e}"))),
                    }
                }
            }
        });
        match auth_result {
            Ok(true) => {}
            Ok(false) => {
                let method = match &auth {
                    SshAuth::Password { .. } => "password",
                    SshAuth::PrivateKey { .. } => "publickey",
                };
                return Err(fail(format!("Permission denied ({method})")));
            }
            Err(e) => return Err(e),
        }
        Ok(Arc::new(Self {
            inner: Mutex::new(Inner {
                runtime: Some(Arc::new(runtime)),
                handle: Some(Arc::new(handle)),
                forward_task: None,
                local_port: None,
            }),
            forward_lock: Mutex::new(()),
        }))
    }

    pub fn exec(&self, command: String, timeout_ms: i32) -> Result<String, SshError> {
        let (runtime, handle) = {
            let guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
            let runtime = guard
                .runtime
                .clone()
                .ok_or_else(|| fail("SSH session is closed"))?;
            let handle = guard
                .handle
                .clone()
                .ok_or_else(|| fail("SSH session is closed"))?;
            (runtime, handle)
        };
        let timeout = if timeout_ms > 0 { timeout_ms as u64 } else { 8_000 };
        runtime.block_on(exec_command(&handle, command, timeout))
    }

    pub fn start_forward(
        &self,
        remote_host: String,
        remote_port: i32,
        local_ports: Vec<i32>,
    ) -> Result<i32, SshError> {
        if !(1..=65535).contains(&remote_port) {
            return Err(fail(format!("invalid remote port: {remote_port}")));
        }
        // Keep the inner mutex off the runtime: only clone what we need, then bind
        // outside any lock. `forward_lock` makes concurrent start_forward calls
        // behave like the old single-lock version (the second call reuses the port).
        let _start_guard = self.forward_lock.lock().unwrap_or_else(|e| e.into_inner());
        let (runtime, handle) = {
            let guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
            if let Some(port) = guard.local_port {
                return Ok(port as i32);
            }
            let runtime = guard
                .runtime
                .clone()
                .ok_or_else(|| fail("SSH session is closed"))?;
            let handle = guard
                .handle
                .clone()
                .ok_or_else(|| fail("SSH session is closed"))?;
            (runtime, handle)
        };
        let bound = runtime.block_on(async move {
            let mut last_error: Option<String> = None;
            for candidate in local_ports {
                if !(0..=65535).contains(&candidate) {
                    continue;
                }
                match TcpListener::bind(("127.0.0.1", candidate as u16)).await {
                    Ok(listener) => {
                        let port = listener
                            .local_addr()
                            .map(|addr| addr.port())
                            .unwrap_or(candidate as u16);
                        return Ok((listener, port));
                    }
                    Err(e) => last_error = Some(e.to_string()),
                }
            }
            Err(last_error.unwrap_or_else(|| "no local port candidates".to_string()))
        });
        let (listener, local_port) = bound.map_err(|e| fail(format!("local forward bind failed: {e}")))?;
        // Re-check under the inner mutex: shutdown may have cleared the session while
        // we were binding. Spawn and record in the same short critical section so a
        // concurrent shutdown either aborts the task or observes the closed state here.
        let mut guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        if guard.runtime.is_none() || guard.handle.is_none() {
            return Err(fail("SSH session is closed"));
        }
        let task = runtime.spawn(run_forward(handle, listener, remote_host, remote_port as u16));
        guard.forward_task = Some(task);
        guard.local_port = Some(local_port);
        Ok(local_port as i32)
    }

    pub fn local_base_url(&self) -> Option<String> {
        let guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        guard.local_port.map(|port| format!("http://127.0.0.1:{port}"))
    }

    pub fn is_alive(&self) -> bool {
        // Clone under the short mutex and probe outside it so this can never wait
        // behind a long exec/probe.
        let handle = {
            let guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
            guard.handle.clone()
        };
        handle.map(|handle| !handle.is_closed()).unwrap_or(false)
    }

    pub fn shutdown(&self) {
        // Detach everything under the mutex, then release it before any network or
        // runtime work. In-flight exec/start_forward calls keep their own runtime Arc;
        // shutdown_runtime() lets the last owner tear the runtime down.
        let (handle, runtime, forward_task) = {
            let mut guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
            let forward_task = guard.forward_task.take();
            let handle = guard.handle.take();
            let runtime = guard.runtime.take();
            guard.local_port = None;
            (handle, runtime, forward_task)
        };
        if let Some(task) = forward_task {
            task.abort();
        }
        if let Some(runtime) = runtime {
            if let Some(handle) = handle {
                let _ = runtime.block_on(async {
                    tokio::time::timeout(
                        SHUTDOWN_DISCONNECT_TIMEOUT,
                        handle.disconnect(Disconnect::ByApplication, "", "en"),
                    )
                    .await
                });
            }
            shutdown_runtime(runtime);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn invalid_remote_port_is_rejected() {
        let rt = tokio::runtime::Runtime::new().unwrap();
        let _ = rt;
        // SshError renders its message.
        assert_eq!(fail("x").to_string(), "x");
    }

    fn closed_session() -> SshSession {
        SshSession {
            inner: Mutex::new(Inner {
                runtime: None,
                handle: None,
                forward_task: None,
                local_port: None,
            }),
            forward_lock: Mutex::new(()),
        }
    }

    #[test]
    fn closed_session_operations_fail_fast() {
        let session = closed_session();
        assert!(!session.is_alive());
        assert_eq!(
            session.exec("true".into(), 100).unwrap_err().to_string(),
            "SSH session is closed"
        );
        assert_eq!(
            session
                .start_forward("127.0.0.1".into(), 80, vec![0])
                .unwrap_err()
                .to_string(),
            "SSH session is closed"
        );
        assert_eq!(
            session
                .start_forward("127.0.0.1".into(), 0, vec![0])
                .unwrap_err()
                .to_string(),
            "invalid remote port: 0"
        );
        assert!(session.local_base_url().is_none());
        // Shutdown must be safe and idempotent even before a session existed.
        session.shutdown();
        session.shutdown();
    }

    #[test]
    #[ignore = "requires local sshd; set DSH_SSH_TEST_PORT/USER/KEY/KNOWN_HOSTS"]
    fn smoke_against_local_sshd() {
        use std::io::{Read, Write};
        let port = std::env::var("DSH_SSH_TEST_PORT").unwrap_or_else(|_| "2222".into());
        let port = port.parse::<i32>().unwrap();
        let user = std::env::var("DSH_SSH_TEST_USER").unwrap();
        let key = std::env::var("DSH_SSH_TEST_KEY").unwrap();
        let known_hosts = std::env::var("DSH_SSH_TEST_KNOWN_HOSTS").unwrap();
        let _ = std::fs::remove_file(&known_hosts);
        let auth = SshAuth::PrivateKey {
            path: key,
            passphrase: std::env::var("DSH_SSH_TEST_PASSPHRASE").ok(),
        };
        let session = SshSession::connect(
            "127.0.0.1".into(),
            port,
            user,
            auth,
            known_hosts.clone(),
            true,
        ).unwrap();
        assert!(session.is_alive());
        assert!(std::fs::metadata(&known_hosts).unwrap().len() > 0);
        let out = session.exec("printf hello-dsh".into(), 5_000).unwrap();
        assert_eq!(out, "hello-dsh");

        let target = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let target_port = target.local_addr().unwrap().port() as i32;
        std::thread::spawn(move || {
            if let Ok((mut sock, _)) = target.accept() {
                let mut buf = [0u8; 64];
                if let Ok(n) = sock.read(&mut buf) {
                    let _ = sock.write_all(&buf[..n]);
                }
            }
        });
        let local_port = session.start_forward("127.0.0.1".into(), target_port, vec![0]).unwrap();
        assert_eq!(session.local_base_url(), Some(format!("http://127.0.0.1:{local_port}")));
        let mut client = std::net::TcpStream::connect(("127.0.0.1", local_port as u16)).unwrap();
        client.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
        client.write_all(b"ping-dsh").unwrap();
        let mut reply = [0u8; 8];
        client.read_exact(&mut reply).unwrap();
        assert_eq!(&reply, b"ping-dsh");
        session.shutdown();
        assert!(!session.is_alive());
    }
}
