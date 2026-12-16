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

fn session_address(session_id: &str) -> Value {
    json!({ "kind": "session", "sessionId": session_id })
}

fn session_follow_args(session_id: &str, activate: bool) -> Value {
    json!({ "request": { "address": session_address(session_id), "activate": activate } })
}

fn session_events_args(
    session_id: &str,
    before_seq: Option<i64>,
    through_seq: Option<i64>,
    max_messages: Option<i32>,
) -> Value {
    let mut request = json!({ "address": session_address(session_id) });
    let object = request.as_object_mut().unwrap();
    if let Some(value) = before_seq {
        object.insert("beforeSeq".into(), json!(value));
    }
    if let Some(value) = through_seq {
        object.insert("throughSeq".into(), json!(value));
    }
    if let Some(value) = max_messages {
        object.insert("maxMessages".into(), json!(value));
    }
    json!({ "request": request })
}

fn session_create_args(
    cwd: Option<String>,
    workspace_id: Option<String>,
    session_id: Option<String>,
) -> Result<Value, DshError> {
    if cwd.is_some() && workspace_id.is_some() {
        return Err(fail("session/create accepts either cwd or workspaceId, not both"));
    }
    let mut request = serde_json::Map::new();
    if let Some(value) = cwd {
        request.insert("cwd".into(), json!(value));
    }
    if let Some(value) = workspace_id {
        request.insert("workspaceId".into(), json!(value));
    }
    if let Some(value) = session_id {
        request.insert("sessionId".into(), json!(value));
    }
    Ok(json!({ "request": Value::Object(request) }))
}

fn session_prompt_args(session_id: &str, text: &str, mode: &str) -> Result<Value, DshError> {
    if mode != "queue" && mode != "steer" {
        return Err(fail(format!("invalid prompt mode: {mode}")));
    }
    if text.trim().is_empty() {
        return Err(fail("prompt text must not be blank"));
    }
    Ok(json!({
        "request": {
            "requestId": uuid::Uuid::new_v4().to_string(),
            "sessionId": session_id,
            "mode": mode,
            "content": [ { "type": "text", "text": text } ],
        }
    }))
}
fn event_result_args(
    client_id: &str,
    event_id: &str,
    outcome: &str,
    value_json: Option<&str>,
) -> Result<Value, DshError> {
    let outcome_value = match outcome {
        "next" => json!({ "kind": "next" }),
        "result" => {
            let mut map = serde_json::Map::new();
            map.insert("kind".into(), json!("result"));
            if let Some(raw) = value_json {
                let parsed: Value = serde_json::from_str(raw)
                    .map_err(|e| fail(format!("invalid event result JSON: {e}")))?;
                map.insert("value".into(), parsed);
            }
            Value::Object(map)
        }
        "rejected" => {
            let error = match value_json {
                Some(raw) => serde_json::from_str(raw)
                    .map_err(|e| fail(format!("invalid event rejection JSON: {e}")))?,
                None => json!({ "name": "Error", "message": "rejected by client" }),
            };
            json!({ "kind": "rejected", "error": error })
        }
        _ => return Err(fail(format!("invalid event outcome: {outcome}"))),
    };
    Ok(json!({ "clientId": client_id, "eventId": event_id, "outcome": outcome_value }))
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
    /// Open the global forwarded-event stream (`$events`) used for waterfalls like approvals/questions.
    pub fn events_stream(&self) -> Result<Arc<DshStream>, DshError> {
        self.open_stream("$events".into(), "{}".into())
    }

    /// Answer one forwarded waterfall event via `$events/result`.
    pub fn answer_event(
        &self,
        client_id: String,
        event_id: String,
        outcome: String,
        value_json: Option<String>,
    ) -> Result<String, DshError> {
        let args = event_result_args(&client_id, &event_id, &outcome, value_json.as_deref())?;
        self.rpc("$events/result".into(), args.to_string())
    }

    /// `session/list` with the current `_request` wire parameter.
    pub fn session_list(&self) -> Result<String, DshError> {
        self.rpc("session/list".into(), json!({ "_request": {} }).to_string())
    }

    /// Subscribe to a Session's follow stream (opening snapshot + durable events).
    pub fn session_follow(&self, session_id: String, activate: bool) -> Result<Arc<DshStream>, DshError> {
        self.open_stream(
            "session/follow".into(),
            session_follow_args(&session_id, activate).to_string(),
        )
    }

    /// Read one backwards page of durable Session events.
    pub fn session_events(
        &self,
        session_id: String,
        before_seq: Option<i64>,
        through_seq: Option<i64>,
        max_messages: Option<i32>,
    ) -> Result<String, DshError> {
        self.rpc(
            "session/events".into(),
            session_events_args(&session_id, before_seq, through_seq, max_messages).to_string(),
        )
    }

    /// Create (or reuse a blank) Session anchored by cwd or workspace.
    pub fn session_create(
        &self,
        cwd: Option<String>,
        workspace_id: Option<String>,
        session_id: Option<String>,
    ) -> Result<String, DshError> {
        let args = session_create_args(cwd, workspace_id, session_id)?;
        self.rpc("session/create".into(), args.to_string())
    }

    /// Send a text prompt to a Session; mode is `queue` or `steer`.
    pub fn session_prompt(
        &self,
        session_id: String,
        text: String,
        mode: String,
    ) -> Result<String, DshError> {
        let args = session_prompt_args(&session_id, &text, &mode)?;
        self.rpc("session/prompt".into(), args.to_string())
    }

    /// Request cancellation of the Session's active turn.
    pub fn session_cancel(&self, session_id: String) -> Result<String, DshError> {
        self.rpc(
            "session/cancel".into(),
            json!({ "request": { "sessionId": session_id } }).to_string(),
        )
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
                assert_eq!(open["payload"]["args"]["request"]["address"]["sessionId"], "s1");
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
                session_follow_args("s1", true).to_string(),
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

    #[test]
    fn session_payloads_match_current_wire_shape() {
        let follow = session_follow_args("s1", true);
        assert_eq!(follow["request"]["address"]["kind"], "session");
        assert_eq!(follow["request"]["address"]["sessionId"], "s1");
        assert_eq!(follow["request"]["activate"], true);
        let events = session_events_args("s1", Some(10), Some(20), Some(50));
        assert_eq!(events["request"]["address"]["sessionId"], "s1");
        assert_eq!(events["request"]["beforeSeq"], 10);
        assert_eq!(events["request"]["throughSeq"], 20);
        assert_eq!(events["request"]["maxMessages"], 50);
        assert!(session_create_args(Some("/tmp".into()), Some("w1".into()), None).is_err());
        let create = session_create_args(Some("/tmp".into()), None, None).unwrap();
        assert_eq!(create["request"]["cwd"], "/tmp");
        let prompt = session_prompt_args("s1", "hello", "queue").unwrap();
        assert_eq!(prompt["request"]["sessionId"], "s1");
        assert_eq!(prompt["request"]["mode"], "queue");
        assert_eq!(prompt["request"]["content"][0]["type"], "text");
        assert_eq!(prompt["request"]["content"][0]["text"], "hello");
        assert!(prompt["request"]["requestId"].as_str().is_some());
        assert!(session_prompt_args("s1", "   ", "queue").is_err());
        assert!(session_prompt_args("s1", "hello", "bad").is_err());
    }

    #[test]
    #[ignore = "requires a live dsh web server; set DSH_LIVE_BASE and DSH_LIVE_TOKEN"]
    fn live_dsh_server_smoke() {
        let base = std::env::var("DSH_LIVE_BASE").expect("DSH_LIVE_BASE not set");
        let token = std::env::var("DSH_LIVE_TOKEN").expect("DSH_LIVE_TOKEN not set");
        let client = DshClient::connect(base, token, "answer".into()).expect("connect failed");
        let list = client.session_list().expect("session/list failed");
        let value: Value = serde_json::from_str(&list).expect("invalid session list JSON");
        let items = value["items"].as_array().expect("session/list missing items");
        eprintln!("live session/list ok: {} sessions", items.len());
        if let Some(session_id) = items
            .iter()
            .find_map(|item| item.get("sessionId").and_then(Value::as_str))
        {
            let events = client
                .session_events(session_id.to_string(), None, None, Some(5))
                .expect("session/events failed");
            let events_value: Value = serde_json::from_str(&events).expect("invalid events JSON");
            eprintln!(
                "live session/events ok: records={}",
                events_value["records"].as_array().map(Vec::len).unwrap_or(0)
            );
            let stream = client
                .session_follow(session_id.to_string(), false)
                .expect("session/follow open failed");
            let mut items_seen = 0;
            loop {
                match stream.next(5_000) {
                    Some(DshStreamEvent::Item { .. }) => {
                        items_seen += 1;
                        if items_seen >= 1 {
                            break;
                        }
                    }
                    Some(DshStreamEvent::End) => break,
                    Some(DshStreamEvent::Error { code, message }) => {
                        panic!("session/follow error: {code}: {message}");
                    }
                    None => {
                        eprintln!("live session/follow: no frame within timeout");
                        break;
                    }
                }
            }
            eprintln!("live session/follow ok: items={items_seen}");
            stream.shutdown();
        }
    }

    #[test]
    fn event_result_payloads_match_protocol() {
        let approval = event_result_args("c1", "e1", "result", Some("\"allowed-once\"")).unwrap();
        assert_eq!(approval["clientId"], "c1");
        assert_eq!(approval["eventId"], "e1");
        assert_eq!(approval["outcome"]["kind"], "result");
        assert_eq!(approval["outcome"]["value"], "allowed-once");
        let answer = event_result_args(
            "c1",
            "e2",
            "result",
            Some("{\"answers\":[{\"id\":\"q1\",\"selected\":[\"A\"]}]}"),
        )
        .unwrap();
        assert_eq!(answer["outcome"]["value"]["answers"][0]["id"], "q1");
        let next = event_result_args("c1", "e3", "next", None).unwrap();
        assert_eq!(next["outcome"]["kind"], "next");
        assert!(event_result_args("c1", "e4", "bad", None).is_err());
        assert!(event_result_args("c1", "e5", "result", Some("not-json")).is_err());
    }
}
