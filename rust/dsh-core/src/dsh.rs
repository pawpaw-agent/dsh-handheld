//! Minimal dsh Remote API client (unary RPC first; WebSocket streams come next).
//!
//! Wire format is the current dsh Connection/Gateway protocol:
//! - GET /connect?token=...&interactions=answer|none -> 302 + API session cookie
//! - POST /api/<namespace>/<method> with a client-request envelope

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{self, Receiver, RecvTimeoutError};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use futures_util::{SinkExt, StreamExt};
use reqwest::header::{CONTENT_TYPE, COOKIE, SET_COOKIE};
use reqwest::{Client, StatusCode};
use serde_json::{json, Value};
use tokio::runtime::Runtime;
use tokio_tungstenite::tungstenite::client::IntoClientRequest;
use tokio_tungstenite::tungstenite::http::HeaderValue;
use tokio_tungstenite::tungstenite::Message;

#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum DshError {
    #[error("{0}")]
    Failed(String),
}

fn fail(message: impl Into<String>) -> DshError {
    DshError::Failed(message.into())
}

struct Inner {
    base: String,
    cookie: String,
    client: Client,
    runtime: Arc<Runtime>,
}

#[derive(uniffi::Object)]
pub struct DshClient {
    inner: Mutex<Inner>,
}

fn extract_cookie_pair(raw: &str) -> Option<String> {
    let pair = raw.split(';').next()?.trim();
    if pair.contains('=') { Some(pair.to_string()) } else { None }
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum DshStreamEvent {
    Item { value_json: String },
    End,
    Error { code: String, message: String },
}

fn parse_stream_frame(raw: &str, stream_id: &str) -> Option<DshStreamEvent> {
    let value: Value = serde_json::from_str(raw).ok()?;
    if value.get("streamId").and_then(Value::as_str) != Some(stream_id) {
        return None;
    }
    match value.get("type").and_then(Value::as_str)? {
        "item" => {
            let item = value.get("value").cloned().unwrap_or(Value::Null);
            Some(DshStreamEvent::Item {
                value_json: serde_json::to_string(&item).unwrap_or_else(|_| "null".to_string()),
            })
        }
        "end" => Some(DshStreamEvent::End),
        "error" => {
            let error = value.get("error");
            Some(DshStreamEvent::Error {
                code: error
                    .and_then(|e| e.get("code"))
                    .and_then(Value::as_str)
                    .unwrap_or("unknown")
                    .to_string(),
                message: error
                    .and_then(|e| e.get("message"))
                    .and_then(Value::as_str)
                    .unwrap_or("Remote stream failed")
                    .to_string(),
            })
        }
        _ => None,
    }
}

#[derive(uniffi::Object)]
pub struct DshStream {
    receiver: Mutex<Receiver<DshStreamEvent>>,
    closed: AtomicBool,
    task: Mutex<Option<tokio::task::JoinHandle<()>>>,
    _runtime: Arc<Runtime>,
}

#[uniffi::export]
impl DshStream {
    /// Block until the next stream frame or the timeout; returns null on timeout/end.
    pub fn next(&self, timeout_ms: i32) -> Option<DshStreamEvent> {
        if self.closed.load(Ordering::SeqCst) {
            return None;
        }
        let timeout = if timeout_ms > 0 { timeout_ms as u64 } else { 1_000 };
        let receiver = self.receiver.lock().unwrap_or_else(|e| e.into_inner());
        match receiver.recv_timeout(Duration::from_millis(timeout)) {
            Ok(event) => Some(event),
            Err(RecvTimeoutError::Timeout) => None,
            Err(RecvTimeoutError::Disconnected) => {
                self.closed.store(true, Ordering::SeqCst);
                None
            }
        }
    }

    pub fn shutdown(&self) {
        self.closed.store(true, Ordering::SeqCst);
        let mut task = self.task.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(handle) = task.take() {
            handle.abort();
        }
    }
}
#[uniffi::export]
impl DshClient {
    /// Exchange the launch token for an API cookie and keep the API session.
    #[uniffi::constructor]
    pub fn connect(
        base_url: String,
        launch_token: String,
        interactions: String,
    ) -> Result<std::sync::Arc<Self>, DshError> {
        if interactions != "answer" && interactions != "none" {
            return Err(fail(format!("invalid interactions: {interactions}")));
        }
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(1)
            .enable_all()
            .thread_name("dsh-rust-http")
            .build()
            .map_err(|e| fail(format!("failed to start tokio runtime: {e}")))?;
        let client = runtime
            .block_on(async {
                Client::builder()
                    .redirect(reqwest::redirect::Policy::none())
                    .timeout(Duration::from_secs(30))
                    .build()
            })
            .map_err(|e| fail(format!("failed to build HTTP client: {e}")))?;
        let base = base_url.trim_end_matches('/').to_string();
        let mut url = reqwest::Url::parse(&format!("{base}/connect"))
            .map_err(|e| fail(format!("invalid base URL: {e}")))?;
        url.query_pairs_mut()
            .append_pair("token", &launch_token)
            .append_pair("interactions", &interactions);
        let response = runtime
            .block_on(async { client.get(url).send().await })
            .map_err(|e| fail(format!("token exchange failed: {e}")))?;
        let status = response.status();
        if status != StatusCode::FOUND
            && status != StatusCode::SEE_OTHER
            && status != StatusCode::TEMPORARY_REDIRECT
        {
            return Err(fail(format!(
                "token exchange rejected: HTTP {}", status.as_u16()
            )));
        }
        let mut cookie: Option<String> = None;
        for value in response.headers().get_all(SET_COOKIE) {
            if let Ok(raw) = value.to_str() {
                if let Some(pair) = extract_cookie_pair(raw) {
                    cookie = Some(pair);
                    break;
                }
            }
        }
        let cookie = cookie.ok_or_else(|| fail("token exchange returned no session cookie"))?;
        Ok(std::sync::Arc::new(Self {
            inner: Mutex::new(Inner { base, cookie, client, runtime: Arc::new(runtime) }),
        }))
    }

    /// Call a unary Remote method; argsJson must be a JSON object; returns the value JSON.
    pub fn rpc(&self, method: String, args_json: String) -> Result<String, DshError> {
        let method = method.trim().trim_start_matches('/').to_string();
        if method.is_empty() || method.split('/').any(|seg| seg.is_empty() || seg == "." || seg == "..") {
            return Err(fail(format!("invalid Remote method: {method}")));
        }
        let args: Value = serde_json::from_str(&args_json)
            .map_err(|e| fail(format!("invalid args JSON: {e}")))?;
        if !args.is_object() {
            return Err(fail("Remote args must be a JSON object"));
        }
        let guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        let rpc_id = uuid::Uuid::new_v4().to_string();
        let message = json!({
            "type": "client-request",
            "rpcId": rpc_id,
            "method": method,
            "payload": { "args": args },
        });
        let endpoint = format!("{}/api/{}", guard.base, method);
        let response = guard
            .runtime
            .block_on(async {
                guard
                    .client
                    .post(&endpoint)
                    .header(CONTENT_TYPE, "application/json")
                    .header(COOKIE, &guard.cookie)
                    .json(&message)
                    .send()
                    .await
            })
            .map_err(|e| fail(format!("RPC transport failed: {e}")))?;
        let status = response.status();
        if !status.is_success() {
            return Err(fail(format!("RPC HTTP {}", status.as_u16())));
        }
        let body: Value = guard
            .runtime
            .block_on(response.json::<Value>())
            .map_err(|e| fail(format!("invalid RPC response JSON: {e}")))?;
        let envelope_type = body.get("type").and_then(Value::as_str);
        let returned_id = body.get("rpcId").and_then(Value::as_str);
        if envelope_type != Some("server-response") || returned_id != Some(rpc_id.as_str()) {
            return Err(fail("invalid server-response envelope"));
        }
        let result = body
            .get("result")
            .ok_or_else(|| fail("server-response missing result"))?;
        if result.get("ok").and_then(Value::as_bool) == Some(true) {
            let value = result.get("value").cloned().unwrap_or(Value::Null);
            Ok(serde_json::to_string(&value).unwrap_or_else(|_| "null".to_string()))
        } else {
            let error = result.get("error").cloned().unwrap_or(Value::Null);
            let code = error.get("code").and_then(Value::as_str).unwrap_or("unknown");
            let message = error.get("message").and_then(Value::as_str).unwrap_or("RPC failed");
            Err(fail(format!("{code}: {message}")))
        }
    }
    /// Open a Remote stream over /api/remote.mux (one WebSocket per stream for now).
    pub fn open_stream(&self, endpoint: String, args_json: String) -> Result<Arc<DshStream>, DshError> {
        let endpoint = endpoint.trim().trim_start_matches('/').to_string();
        if endpoint.is_empty()
            || endpoint.split('/').any(|seg| seg.is_empty() || seg == "." || seg == "..")
        {
            return Err(fail(format!("invalid Remote stream endpoint: {endpoint}")));
        }
        let args: Value = serde_json::from_str(&args_json)
            .map_err(|e| fail(format!("invalid args JSON: {e}")))?;
        if !args.is_object() {
            return Err(fail("stream args must be a JSON object"));
        }
        let (base, cookie, runtime) = {
            let guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
            (guard.base.clone(), guard.cookie.clone(), guard.runtime.clone())
        };
        let ws_base = if let Some(rest) = base.strip_prefix("https://") {
            format!("wss://{rest}")
        } else if let Some(rest) = base.strip_prefix("http://") {
            format!("ws://{rest}")
        } else {
            return Err(fail(format!("unsupported base URL: {base}")));
        };
        let ws_url = format!("{ws_base}/api/remote.mux");
        let mut request = ws_url
            .as_str()
            .into_client_request()
            .map_err(|e| fail(format!("invalid mux URL: {e}")))?;
        request.headers_mut().insert(
            "Cookie",
            HeaderValue::from_str(&cookie).map_err(|e| fail(format!("invalid cookie: {e}")))?,
        );
        let stream_id = uuid::Uuid::new_v4().to_string();
        let stream_id_for_task = stream_id.clone();
        let (tx, rx) = mpsc::channel::<DshStreamEvent>();
        let task = runtime.spawn(async move {
            let (mut ws, _response) = match tokio_tungstenite::connect_async(request).await {
                Ok(value) => value,
                Err(e) => {
                    let _ = tx.send(DshStreamEvent::Error {
                        code: "gateway/transport".into(),
                        message: format!("WebSocket connect failed: {e}"),
                    });
                    return;
                }
            };
            let open = json!({
                "type": "open",
                "streamId": stream_id_for_task,
                "endpoint": endpoint,
                "payload": { "args": args },
            });
            if let Err(e) = ws.send(Message::Text(open.to_string().into())).await {
                let _ = tx.send(DshStreamEvent::Error {
                    code: "gateway/transport".into(),
                    message: format!("stream open send failed: {e}"),
                });
                return;
            }
            loop {
                match ws.next().await {
                    Some(Ok(Message::Text(text))) => {
                        if let Some(event) = parse_stream_frame(&text, &stream_id_for_task) {
                            let terminal = matches!(
                                event,
                                DshStreamEvent::End | DshStreamEvent::Error { .. }
                            );
                            let _ = tx.send(event);
                            if terminal {
                                break;
                            }
                        }
                    }
                    Some(Ok(Message::Close(_))) | None => break,
                    Some(Ok(_)) => {}
                    Some(Err(e)) => {
                        let _ = tx.send(DshStreamEvent::Error {
                            code: "gateway/transport".into(),
                            message: format!("WebSocket read failed: {e}"),
                        });
                        break;
                    }
                }
            }
            let _ = ws.close(None).await;
        });
        Ok(Arc::new(DshStream {
            receiver: Mutex::new(rx),
            closed: AtomicBool::new(false),
            task: Mutex::new(Some(task)),
            _runtime: runtime,
        }))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Read, Write};
    use std::net::TcpListener;

    fn read_request(stream: &mut std::net::TcpStream) -> (String, String) {
        let mut buffer = Vec::new();
        let mut chunk = [0u8; 4096];
        let mut header_end = 0usize;
        loop {
            let n = stream.read(&mut chunk).unwrap();
            if n == 0 {
                break;
            }
            buffer.extend_from_slice(&chunk[..n]);
            if let Some(pos) = buffer.windows(4).position(|w| w == b"\r\n\r\n") {
                header_end = pos + 4;
                break;
            }
        }
        let headers = String::from_utf8_lossy(&buffer[..header_end]).to_string();
        let lower = headers.to_lowercase();
        let content_length = lower
            .lines()
            .find_map(|line| line.strip_prefix("content-length:"))
            .and_then(|v| v.trim().parse::<usize>().ok())
            .unwrap_or(0);
        while buffer.len() < header_end + content_length {
            let n = stream.read(&mut chunk).unwrap();
            if n == 0 {
                break;
            }
            buffer.extend_from_slice(&chunk[..n]);
        }
        (headers, String::from_utf8_lossy(&buffer[header_end..header_end + content_length]).to_string())
    }

    fn respond(stream: &mut std::net::TcpStream, status: u16, headers: &str, body: &str) {
        let reason = if status == 302 { "Found" } else if status == 401 { "Unauthorized" } else { "OK" };
        write!(
            stream,
            "HTTP/1.1 {status} {reason}\r\n{headers}Content-Length: {}\r\nConnection: close\r\n\r\n{body}",
            body.len()
        )
        .unwrap();
    }

    #[test]
    fn connect_and_unary_rpc_round_trip() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            let (headers, _) = read_request(&mut stream);
            assert!(headers.starts_with("GET /connect?token=secret&interactions=answer"), "{headers}");
            respond(&mut stream, 302, "Set-Cookie: dsh-auth-test=abc123; Path=/; HttpOnly\r\n", "");
            let (mut stream, _) = listener.accept().unwrap();
            let (headers, body) = read_request(&mut stream);
            assert!(headers.starts_with("POST /api/host/describe"), "{headers}");
            assert!(headers.to_lowercase().contains("cookie: dsh-auth-test=abc123"), "{headers}");
            let envelope: Value = serde_json::from_str(&body).unwrap();
            assert_eq!(envelope["type"], "client-request");
            assert_eq!(envelope["method"], "host/describe");
            assert_eq!(envelope["payload"]["args"]["a"], 1);
            let rpc_id = envelope["rpcId"].as_str().unwrap();
            let reply = json!({"type":"server-response","rpcId":rpc_id,"result":{"ok":true,"value":{"version":"test-1"}}});
            respond(&mut stream, 200, "Content-Type: application/json\r\n", &reply.to_string());
        });
        let client = DshClient::connect(format!("http://127.0.0.1:{port}"), "secret".into(), "answer".into()).unwrap();
        let value = client.rpc("host/describe".into(), "{\"a\":1}".into()).unwrap();
        let parsed: Value = serde_json::from_str(&value).unwrap();
        assert_eq!(parsed["version"], "test-1");
        server.join().unwrap();
    }

    #[test]
    fn rejected_token_returns_unauthorized() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            let _ = read_request(&mut stream);
            respond(&mut stream, 401, "", "unauthorized");
        });
        let error = DshClient::connect(format!("http://127.0.0.1:{port}"), "bad".into(), "answer".into()).err().unwrap();
        assert!(error.to_string().contains("HTTP 401"), "{error}");
        server.join().unwrap();
    }

    #[test]
    fn stream_item_end_and_error_frames_parse() {
        let item = parse_stream_frame(
            "{\"type\":\"item\",\"streamId\":\"s1\",\"value\":{\"x\":1}}",
            "s1",
        )
        .unwrap();
        match item {
            DshStreamEvent::Item { value_json } => {
                assert_eq!(serde_json::from_str::<Value>(&value_json).unwrap()["x"], 1);
            }
            _ => panic!("expected item"),
        }
        assert!(parse_stream_frame("{\"type\":\"end\",\"streamId\":\"s1\"}", "s1")
            .is_some_and(|e| matches!(e, DshStreamEvent::End)));
        assert!(parse_stream_frame("{\"type\":\"item\",\"streamId\":\"other\"}", "s1").is_none());
        match parse_stream_frame(
            "{\"type\":\"error\",\"streamId\":\"s1\",\"error\":{\"code\":\"gateway/internal\",\"message\":\"boom\",\"details\":{}}}",
            "s1",
        )
        .unwrap()
        {
            DshStreamEvent::Error { code, message } => {
                assert_eq!(code, "gateway/internal");
                assert_eq!(message, "boom");
            }
            _ => panic!("expected error"),
        }
    }

    #[test]
    fn open_stream_websocket_round_trip() {
        use tokio::net::TcpListener as AsyncListener;
        use tokio_tungstenite::accept_async;

        let server_runtime = Runtime::new().unwrap();
        let listener = server_runtime.block_on(async { AsyncListener::bind("127.0.0.1:0").await.unwrap() });
        let addr = listener.local_addr().unwrap();
        let server = std::thread::spawn(move || {
            server_runtime.block_on(async move {
                let (tcp, _) = listener.accept().await.unwrap();
                let mut ws = accept_async(tcp).await.unwrap();
                let msg = ws.next().await.unwrap().unwrap();
                let open: Value = serde_json::from_str(msg.to_text().unwrap()).unwrap();
                assert_eq!(open["type"], "open");
                assert_eq!(open["endpoint"], "session/follow");
                assert_eq!(open["payload"]["args"]["request"]["sessionId"], "s1");
                let sid = open["streamId"].as_str().unwrap();
                let item = json!({"type":"item","streamId":sid,"value":{"kind":"hello"}});
                ws.send(Message::Text(item.to_string().into())).await.unwrap();
                let end = json!({"type":"end","streamId":sid});
                ws.send(Message::Text(end.to_string().into())).await.unwrap();
                let _ = ws.close(None).await;
            });
        });
        let runtime = Arc::new(Runtime::new().unwrap());
        let http = runtime.block_on(async { Client::new() });
        let dsh = DshClient {
            inner: Mutex::new(Inner {
                base: format!("http://{addr}"),
                cookie: "dsh-auth-test=abc".into(),
                client: http,
                runtime: runtime.clone(),
            }),
        };
        let stream = dsh
            .open_stream(
                "session/follow".into(),
                "{\"request\":{\"sessionId\":\"s1\"}}".into(),
            )
            .unwrap();
        match stream.next(5_000) {
            Some(DshStreamEvent::Item { value_json }) => {
                assert_eq!(serde_json::from_str::<Value>(&value_json).unwrap()["kind"], "hello");
            }
            other => panic!("expected item, got {other:?}"),
        }
        assert!(matches!(stream.next(5_000), Some(DshStreamEvent::End)));
        server.join().unwrap();
        stream.shutdown();
    }
}
