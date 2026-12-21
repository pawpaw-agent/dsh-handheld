//! Minimal dsh Remote API client (unary RPC first; WebSocket streams come next).
//!
//! Wire format is the current dsh Connection/Gateway protocol:
//! - GET /connect?token=...&interactions=answer|none -> 302 + API session cookie
//! - POST /api/<namespace>/<method> with a client-request envelope

use std::collections::HashMap;
use std::io::Write as _;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{self, Receiver, RecvTimeoutError, SyncSender, TrySendError};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use futures_util::{SinkExt, StreamExt};
use reqwest::header::{CONTENT_TYPE, COOKIE, LOCATION, SET_COOKIE};
use reqwest::{Client, StatusCode};
use serde_json::{json, Value};
use tokio::runtime::Runtime;
use tokio_tungstenite::tungstenite::client::IntoClientRequest;
use tokio_tungstenite::tungstenite::http::HeaderValue;
use tokio_tungstenite::tungstenite::Message;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum DshError {
    /// The API cookie or launch token was rejected (HTTP 401 / rejected token exchange).
    // UniFFI Kotlin error classes expose fields as properties; avoid a field named `message`
    // because it collides with kotlin.Throwable.message. `detail` carries the display text.
    #[error("{detail}")]
    Unauthorized { detail: String },
    /// The Host refused access (HTTP 403, including a WebSocket mux handshake rejection).
    #[error("{detail}")]
    Forbidden { detail: String },
    /// A connect/RPC/stream operation exceeded its deadline.
    #[error("{detail}")]
    Timeout { detail: String },
    /// Network / WebSocket transport failure.
    #[error("{detail}")]
    Transport { detail: String },
    /// Malformed JSON/envelope/stream response.
    #[error("{detail}")]
    Protocol { detail: String },
    /// Non-auth HTTP status failure; `detail` preserves the historical text.
    #[error("{detail}")]
    Http { status: i32, detail: String },
    /// Remote RPC returned `{ ok: false, error: { code, message } }`.
    #[error("{code}: {detail}")]
    Remote { code: String, detail: String },
    /// Local validation or generic failure.
    #[error("{detail}")]
    Failed { detail: String },
}

fn fail(message: impl Into<String>) -> DshError {
    DshError::Failed { detail: message.into() }
}

/// Validate a same-Host GET route such as /api/session.markdown?... and build its URL.
fn build_host_route_url(base: &str, route: &str) -> Result<reqwest::Url, DshError> {
    let route = route.trim();
    if route.is_empty()
        || route.as_bytes().contains(&0u8)
        || !route.starts_with("/api/")
        || route.starts_with("//")
        || route.contains("://")
        || route.split('/').any(|part| part == "..")
        || route.chars().any(|ch| ch.is_whitespace() || ch.is_control())
    {
        return Err(fail("invalid host route"));
    }
    let base_url = reqwest::Url::parse(base).map_err(|e| fail(format!("invalid base URL: {e}")))?;
    let url = reqwest::Url::parse(&format!("{}{}", base.trim_end_matches('/'), route))
        .map_err(|e| fail(format!("invalid host route URL: {e}")))?;
    if url.origin() != base_url.origin() {
        return Err(fail("host route escaped the Host origin"));
    }
    Ok(url)
}

fn protocol_error(message: impl Into<String>) -> DshError {
    DshError::Protocol { detail: message.into() }
}

fn http_error(status: StatusCode, message: impl Into<String>) -> DshError {
    let detail = message.into();
    match status.as_u16() {
        401 => DshError::Unauthorized { detail },
        403 => DshError::Forbidden { detail },
        _ => DshError::Http { status: status.as_u16() as i32, detail },
    }
}

fn find_bytes(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    if needle.is_empty() || haystack.len() < needle.len() {
        return None;
    }
    haystack.windows(needle.len()).position(|window| window == needle)
}

fn extract_multipart_boundary(content_type: &str) -> Option<String> {
    content_type.split(';').skip(1).find_map(|part| {
        let part = part.trim();
        let (key, value) = part.split_once('=')?;
        if !key.trim().eq_ignore_ascii_case("boundary") {
            return None;
        }
        let boundary = value.trim().trim_matches('"').to_string();
        if boundary.is_empty() { None } else { Some(boundary) }
    })
}

fn multipart_part_name(headers: &str) -> String {
    for line in headers.lines() {
        if !line.to_ascii_lowercase().starts_with("content-disposition:") {
            continue;
        }
        for segment in line.split(';') {
            let segment = segment.trim();
            if let Some(rest) = segment.strip_prefix("name=") {
                return rest.trim_matches('"').to_string();
            }
        }
    }
    String::new()
}

/// Parse a form-data response into (name, bytes) parts. The metadata part is JSON text;
/// byte attachments arrive as raw binary parts with generated names such as bytes-0.
fn parse_multipart_parts(body: &[u8], boundary: &str) -> Result<Vec<(String, Vec<u8>)>, DshError> {
    let delimiter = format!("--{boundary}").into_bytes();
    let next_marker = [b"\r\n".as_slice(), delimiter.as_slice()].concat();
    let mut parts = Vec::new();
    let mut pos = find_bytes(body, &delimiter)
        .ok_or_else(|| protocol_error("multipart response missing opening boundary"))?
        + delimiter.len();
    loop {
        if body.get(pos..pos + 2) == Some(b"--") {
            break;
        }
        if body.get(pos..pos + 2) == Some(b"\r\n") {
            pos += 2;
        } else if body.get(pos) == Some(&b'\n') {
            pos += 1;
        } else {
            return Err(protocol_error("multipart response has malformed boundary separator"));
        }
        let header_end = find_bytes(&body[pos..], b"\r\n\r\n")
            .ok_or_else(|| protocol_error("multipart response part missing header terminator"))?;
        let headers = String::from_utf8_lossy(&body[pos..pos + header_end]).to_string();
        let data_start = pos + header_end + 4;
        let next = find_bytes(&body[data_start..], &next_marker)
            .map(|offset| data_start + offset)
            .unwrap_or(body.len());
        parts.push((multipart_part_name(&headers), body[data_start..next].to_vec()));
        if next >= body.len() {
            break;
        }
        pos = next + next_marker.len();
    }
    Ok(parts)
}

fn transport_error(context: &str, error: reqwest::Error) -> DshError {
    let detail = format!("{context}: {error}");
    if error.is_timeout() {
        DshError::Timeout { detail }
    } else {
        DshError::Transport { detail }
    }
}

fn mux_connect_error(error: tokio_tungstenite::tungstenite::Error) -> DshError {
    let detail = format!("WebSocket mux connect failed: {error}");
    match &error {
        tokio_tungstenite::tungstenite::Error::Http(response) => {
            let status = response.status().as_u16();
            match status {
                401 => DshError::Unauthorized { detail },
                403 => DshError::Forbidden { detail },
                _ => DshError::Http { status: status as i32, detail },
            }
        }
        _ => DshError::Transport { detail },
    }
}

const MUX_CONNECT_TIMEOUT: Duration = Duration::from_secs(15);
/// Client-side WebSocket heartbeat interval (Host replies with Pong; any received frame refreshes activity).
const MUX_PING_INTERVAL: Duration = Duration::from_secs(20);
/// If no mux frame/Pong arrives for this long, the mux is considered dead and re-muxed on the next open.
const MUX_IDLE_TIMEOUT: Duration = Duration::from_secs(60);
/// How often the watchdog re-checks the last activity timestamp.
const MUX_WATCHDOG_INTERVAL: Duration = Duration::from_secs(5);
/// Per-stream queue bound: a slow consumer gets its stream disconnected (Closed) instead of unbounded memory growth.
const STREAM_QUEUE_CAPACITY: usize = 256;

type StreamSender = SyncSender<DshStreamEvent>;
type StreamRegistry = Arc<Mutex<HashMap<String, StreamSender>>>;

#[derive(Clone)]
struct MuxHandle {
    ws_tx: tokio::sync::mpsc::UnboundedSender<Message>,
    streams: StreamRegistry,
    /// Set by the mux reader/writer/watchdog when the carrier is gone so open_stream can re-mux instead of reusing a dead socket.
    alive: Arc<AtomicBool>,
}

struct Inner {
    base: String,
    cookie: String,
    client: Client,
    runtime: Arc<Runtime>,
    mux: Option<MuxHandle>,
}

#[derive(uniffi::Object)]
pub struct DshClient {
    inner: Mutex<Inner>,
    /// Set by `shutdown`; all later RPC/stream operations fail and no new mux is created.
    closed: AtomicBool,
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
    /// No frame arrived within the requested timeout; the stream is still open.
    Timeout,
    /// The stream is closed (terminal frame already delivered, client shut down, or transport closed).
    Closed,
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
    // Opt into process-local assistant frames so mobile can render streaming text/reasoning/tool calls.
    json!({ "request": { "address": session_address(session_id), "activate": activate, "assistantStream": true } })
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

fn file_upload_args(session_id: &str, data_base64: &str, name: Option<&str>) -> Result<Value, DshError> {
    if session_id.trim().is_empty() {
        return Err(fail("file upload requires a session id"));
    }
    if data_base64.is_empty() {
        return Err(fail("file upload data must not be empty"));
    }
    let mut request = serde_json::Map::new();
    request.insert("data".into(), json!(data_base64));
    if let Some(name) = name {
        let trimmed = name.trim();
        if !trimmed.is_empty() {
            request.insert("name".into(), json!(trimmed));
        }
    }
    Ok(json!({ "agentId": session_id, "request": Value::Object(request) }))
}
fn session_attachment_args(session_id: &str, attachment_json: &str) -> Result<Value, DshError> {
    let attachment: Value = serde_json::from_str(attachment_json)
        .map_err(|e| fail(format!("invalid attachment JSON: {e}")))?;
    if !attachment.is_object() {
        return Err(fail("attachment must be a JSON object"));
    }
    let attachment_id = attachment
        .get("attachmentId")
        .and_then(Value::as_str)
        .ok_or_else(|| fail("attachment missing attachmentId"))?;
    if attachment_id.is_empty() {
        return Err(fail("attachmentId must not be empty"));
    }
    Ok(json!({ "request": { "sessionId": session_id, "attachment": attachment } }))
}
fn session_state_args(session_id: &str) -> Value {
    json!({ "request": { "sessionId": session_id } })
}

fn session_rename_args(session_id: &str, title: &str) -> Result<Value, DshError> {
    if title.trim().is_empty() {
        return Err(fail("session title must not be blank"));
    }
    Ok(json!({ "request": { "sessionId": session_id, "title": title } }))
}

fn session_fork_args(
    session_id: &str,
    at_seq: Option<i64>,
    allow_migration: Option<bool>,
    origin: Option<&str>,
) -> Result<Value, DshError> {
    let mut request = json!({ "sessionId": session_id });
    let object = request.as_object_mut().unwrap();
    if let Some(value) = at_seq {
        object.insert("atSeq".into(), json!(value));
    }
    if let Some(value) = allow_migration {
        object.insert("allowMigration".into(), json!(value));
    }
    if let Some(value) = origin {
        if value != "side" {
            return Err(fail(format!("invalid fork origin: {value}")));
        }
        object.insert("origin".into(), json!(value));
    }
    Ok(json!({ "request": request }))
}
fn session_search_args(query: &str) -> Result<Value, DshError> {
    if query.trim().is_empty() {
        return Err(fail("search query must not be blank"));
    }
    Ok(json!({ "request": { "query": query } }))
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
fn session_prompt_content_args(
    session_id: &str,
    content_json: &str,
    mode: &str,
) -> Result<Value, DshError> {
    if mode != "queue" && mode != "steer" {
        return Err(fail(format!("invalid prompt mode: {mode}")));
    }
    let content: Value = serde_json::from_str(content_json)
        .map_err(|e| fail(format!("invalid prompt content JSON: {e}")))?;
    let parts = content
        .as_array()
        .ok_or_else(|| fail("prompt content must be a JSON array"))?;
    if parts.is_empty() {
        return Err(fail("prompt content must not be empty"));
    }
    for part in parts {
        let kind = part
            .get("type")
            .and_then(Value::as_str)
            .ok_or_else(|| fail("prompt content part missing type"))?;
        match kind {
            "text" => {
                let text = part
                    .get("text")
                    .and_then(Value::as_str)
                    .ok_or_else(|| fail("text part missing text"))?;
                if text.trim().is_empty() {
                    return Err(fail("text part must not be blank"));
                }
            }
            "image" => {
                let media_type = part
                    .get("mediaType")
                    .and_then(Value::as_str)
                    .ok_or_else(|| fail("image part missing mediaType"))?;
                if !["image/png", "image/jpeg", "image/webp", "image/gif"].contains(&media_type) {
                    return Err(fail(format!("unsupported image mediaType: {media_type}")));
                }
                let data = part
                    .get("data")
                    .and_then(Value::as_str)
                    .ok_or_else(|| fail("image part missing data"))?;
                if data.is_empty() {
                    return Err(fail("image part data must not be empty"));
                }
            }
            "file" => {
                let receipt = part
                    .get("receiptId")
                    .and_then(Value::as_str)
                    .ok_or_else(|| fail("file part missing receiptId"))?;
                if receipt.is_empty() {
                    return Err(fail("file part receiptId must not be empty"));
                }
            }
            other => return Err(fail(format!("unsupported prompt content part: {other}"))),
        }
    }
    Ok(json!({
        "request": {
            "requestId": uuid::Uuid::new_v4().to_string(),
            "sessionId": session_id,
            "mode": mode,
            "content": content,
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
fn parse_stream_server_message(raw: &str) -> Option<(String, DshStreamEvent)> {
    let value: Value = serde_json::from_str(raw).ok()?;
    let stream_id = value.get("streamId").and_then(Value::as_str)?.to_string();
    let event = parse_stream_frame(raw, &stream_id)?;
    Some((stream_id, event))
}

/// Unique sibling temp file so concurrent downloads to the same destination never share/clobber a .part path.
fn download_temp_path(dest: &std::path::Path) -> PathBuf {
    let mut name = dest.as_os_str().to_os_string();
    name.push(format!(".part.{}", uuid::Uuid::new_v4()));
    PathBuf::from(name)
}

/// Deliver one mux frame to its stream. Bounded queue: a slow consumer has its stream
/// disconnected (the receiver becomes Disconnected/Closed) instead of buffering without limit.
async fn deliver_stream_event(streams: &StreamRegistry, stream_id: &str, mut event: DshStreamEvent) -> bool {
    let terminal = matches!(&event, DshStreamEvent::End | DshStreamEvent::Error { .. });
    loop {
        let sender = {
            let guard = streams.lock().unwrap_or_else(|e| e.into_inner());
            guard.get(stream_id).cloned()
        };
        let Some(sender) = sender else {
            return false;
        };
        match sender.try_send(event) {
            Ok(()) => {
                if terminal {
                    streams
                        .lock()
                        .unwrap_or_else(|e| e.into_inner())
                        .remove(stream_id);
                }
                return true;
            }
            Err(TrySendError::Full(returned)) => {
                // Apply backpressure to the mux reader until the slow consumer drains a slot.
                // Never silently disconnect a live stream on a transient burst: reconnect/baseline
                // churn during streaming causes the visible flicker this queue was meant to avoid.
                event = returned;
                tokio::time::sleep(Duration::from_millis(1)).await;
            }
            Err(TrySendError::Disconnected(_)) => {
                streams
                    .lock()
                    .unwrap_or_else(|e| e.into_inner())
                    .remove(stream_id);
                return false;
            }
        }
    }
}

/// Fail every active stream on this mux (socket close/read error/heartbeat timeout), then drop senders.
fn broadcast_stream_error(streams: &StreamRegistry, code: &str, message: &str) {
    let senders: Vec<_> = streams
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .drain()
        .map(|(_, sender)| sender)
        .collect();
    for sender in senders {
        let _ = sender.try_send(DshStreamEvent::Error {
            code: code.to_string(),
            message: message.to_string(),
        });
    }
}

async fn connect_mux(base: &str, cookie: &str) -> Result<MuxHandle, DshError> {
    connect_mux_with(
        base,
        cookie,
        MUX_PING_INTERVAL,
        MUX_IDLE_TIMEOUT,
        MUX_WATCHDOG_INTERVAL,
    )
    .await
}

async fn connect_mux_with(
    base: &str,
    cookie: &str,
    ping_interval: Duration,
    idle_timeout: Duration,
    watchdog_interval: Duration,
) -> Result<MuxHandle, DshError> {
    if ping_interval.is_zero() || idle_timeout.is_zero() || watchdog_interval.is_zero() {
        return Err(fail("invalid mux heartbeat intervals"));
    }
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
        HeaderValue::from_str(cookie).map_err(|e| fail(format!("invalid cookie: {e}")))?,
    );
    let (ws, _response) = tokio::time::timeout(MUX_CONNECT_TIMEOUT, tokio_tungstenite::connect_async(request))
        .await
        .map_err(|_| DshError::Timeout {
            detail: format!(
                "WebSocket mux connect timed out after {}s",
                MUX_CONNECT_TIMEOUT.as_secs()
            ),
        })?
        .map_err(mux_connect_error)?;
    let (mut writer, mut reader) = ws.split();
    let (ws_tx, mut ws_rx) = tokio::sync::mpsc::unbounded_channel::<Message>();
    let alive = Arc::new(AtomicBool::new(true));
    let last_activity = Arc::new(Mutex::new(Instant::now()));
    let alive_for_writer = alive.clone();
    let mut ping_timer = tokio::time::interval_at(tokio::time::Instant::now() + ping_interval, ping_interval);
    ping_timer.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
    tokio::spawn(async move {
        loop {
            tokio::select! {
                message = ws_rx.recv() => match message {
                    Some(message) => {
                        if writer.send(message).await.is_err() {
                            break;
                        }
                    }
                    None => break,
                },
                _ = ping_timer.tick() => {
                    if writer.send(Message::Ping(Vec::new().into())).await.is_err() {
                        break;
                    }
                }
            }
        }
        alive_for_writer.store(false, Ordering::SeqCst);
        let _ = writer.close().await;
    });
    let alive_for_reader = alive.clone();
    let last_activity_for_reader = last_activity.clone();
    let streams: StreamRegistry = Arc::new(Mutex::new(HashMap::new()));
    let streams_for_reader = streams.clone();
    tokio::spawn(async move {
        loop {
            match reader.next().await {
                Some(Ok(Message::Text(text))) => {
                    *last_activity_for_reader.lock().unwrap_or_else(|e| e.into_inner()) = Instant::now();
                    if let Some((stream_id, event)) = parse_stream_server_message(&text) {
                        deliver_stream_event(&streams_for_reader, &stream_id, event).await;
                    }
                }
                Some(Ok(Message::Close(_))) | None => {
                    alive_for_reader.store(false, Ordering::SeqCst);
                    broadcast_stream_error(
                        &streams_for_reader,
                        "gateway/transport",
                        "stream mux socket closed",
                    );
                    break;
                }
                Some(Ok(_)) => {
                    *last_activity_for_reader.lock().unwrap_or_else(|e| e.into_inner()) = Instant::now();
                }
                Some(Err(e)) => {
                    alive_for_reader.store(false, Ordering::SeqCst);
                    broadcast_stream_error(
                        &streams_for_reader,
                        "gateway/transport",
                        &format!("WebSocket mux read failed: {e}"),
                    );
                    break;
                }
            }
        }
    });
    let alive_for_watchdog = alive.clone();
    let last_activity_for_watchdog = last_activity.clone();
    let streams_for_watchdog = streams.clone();
    let ws_tx_for_watchdog = ws_tx.clone();
    tokio::spawn(async move {
        let mut ticker = tokio::time::interval_at(
            tokio::time::Instant::now() + watchdog_interval,
            watchdog_interval,
        );
        loop {
            ticker.tick().await;
            if !alive_for_watchdog.load(Ordering::SeqCst) {
                break;
            }
            let idle = last_activity_for_watchdog
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .elapsed()
                >= idle_timeout;
            if !idle {
                continue;
            }
            alive_for_watchdog.store(false, Ordering::SeqCst);
            broadcast_stream_error(
                &streams_for_watchdog,
                "gateway/heartbeat",
                "stream mux heartbeat timed out",
            );
            let _ = ws_tx_for_watchdog.send(Message::Close(None));
            break;
        }
    });
    Ok(MuxHandle { ws_tx, streams, alive })
}

#[derive(uniffi::Object)]
pub struct DshStream {
    receiver: Mutex<Receiver<DshStreamEvent>>,
    closed: AtomicBool,
    stream_id: String,
    streams: StreamRegistry,
    ws_tx: tokio::sync::mpsc::UnboundedSender<Message>,
    _runtime: Arc<Runtime>,
}

impl DshStream {
    fn cancel_stream(&self) {
        if self.closed.swap(true, Ordering::SeqCst) {
            return;
        }
        self.streams
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .remove(&self.stream_id);
        let cancel = json!({ "type": "cancel", "streamId": self.stream_id });
        let _ = self.ws_tx.send(Message::Text(cancel.to_string().into()));
    }
}

impl Drop for DshStream {
    fn drop(&mut self) {
        self.cancel_stream();
    }
}

#[uniffi::export]
impl DshStream {
    /// Block until the next stream frame or timeout. Timeout (still open) and Closed (terminal/closed) are distinct results.
    pub fn next(&self, timeout_ms: i32) -> DshStreamEvent {
        if self.closed.load(Ordering::SeqCst) {
            return DshStreamEvent::Closed;
        }
        let timeout = if timeout_ms > 0 { timeout_ms as u64 } else { 1_000 };
        let receiver = self.receiver.lock().unwrap_or_else(|e| e.into_inner());
        match receiver.recv_timeout(Duration::from_millis(timeout)) {
            Ok(event) => {
                if matches!(&event, DshStreamEvent::End | DshStreamEvent::Error { .. }) {
                    self.closed.store(true, Ordering::SeqCst);
                }
                event
            }
            Err(RecvTimeoutError::Timeout) => DshStreamEvent::Timeout,
            Err(RecvTimeoutError::Disconnected) => {
                self.closed.store(true, Ordering::SeqCst);
                DshStreamEvent::Closed
            }
        }
    }

    pub fn shutdown(&self) {
        self.cancel_stream();
    }

    /// Send one client->Host item on this duplex stream (e.g. terminal write/resize/ack).
    pub fn send_item(&self, value_json: String) -> Result<(), DshError> {
        if self.closed.load(Ordering::SeqCst) {
            return Err(fail("stream is closed"));
        }
        let value: Value = serde_json::from_str(&value_json)
            .map_err(|e| protocol_error(format!("invalid stream item JSON: {e}")))?;
        let message = json!({
            "type": "item",
            "streamId": self.stream_id,
            "value": value,
        });
        self.ws_tx
            .send(Message::Text(message.to_string().into()))
            .map_err(|_| DshError::Transport {
                detail: "stream mux socket is closed".into(),
            })
    }
}
impl DshClient {
    fn require_non_empty(value: &str, label: &str) -> Result<String, DshError> {
        let trimmed = value.trim();
        if trimmed.is_empty() {
            return Err(fail(format!("{label} must not be empty")));
        }
        Ok(trimmed.to_string())
    }

    fn parse_json_object(raw: &str, label: &str) -> Result<Value, DshError> {
        let value: Value = serde_json::from_str(raw)
            .map_err(|e| fail(format!("invalid {label} JSON: {e}")))?;
        if !value.is_object() {
            return Err(fail(format!("{label} must be a JSON object")));
        }
        Ok(value)
    }

    fn parse_json_array(raw: &str, label: &str) -> Result<Value, DshError> {
        let value: Value = serde_json::from_str(raw)
            .map_err(|e| fail(format!("invalid {label} JSON: {e}")))?;
        if !value.is_array() {
            return Err(fail(format!("{label} must be a JSON array")));
        }
        Ok(value)
    }

    fn ensure_open(&self) -> Result<(), DshError> {
        if self.closed.load(Ordering::SeqCst) {
            return Err(fail("DshClient is shut down"));
        }
        Ok(())
    }

    /// Snapshot the immutable connection fields so network I/O never runs while holding the client mutex.
    fn connection(&self) -> (String, String, Client, Arc<Runtime>) {
        let guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        (
            guard.base.clone(),
            guard.cookie.clone(),
            guard.client.clone(),
            guard.runtime.clone(),
        )
    }

    /// Return the current live mux, dropping a dead handle so the next open_stream reconnects.
    fn live_mux(&self) -> Option<MuxHandle> {
        let mut guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        let alive = guard
            .mux
            .as_ref()
            .map(|mux| mux.alive.load(Ordering::SeqCst))
            .unwrap_or(false);
        if !alive {
            guard.mux = None;
        }
        guard.mux.clone()
    }

    /// Authenticated HTTP GET returning the response body as text; non-2xx maps to the shared HTTP errors.
    fn api_get_json(&self, path: &str, query: &[(&str, String)]) -> Result<String, DshError> {
        self.ensure_open()?;
        let (base, cookie, client, runtime) = self.connection();
        let mut url = reqwest::Url::parse(&format!("{base}{path}"))
            .map_err(|e| fail(format!("invalid API URL: {e}")))?;
        {
            let mut pairs = url.query_pairs_mut();
            for (key, value) in query {
                pairs.append_pair(key, value);
            }
        }
        let (status, body) = runtime.block_on(async {
            let response = client
                .get(url)
                .header(COOKIE, &cookie)
                .send()
                .await
                .map_err(|e| transport_error("API GET failed", e))?;
            let status = response.status();
            let body = response
                .text()
                .await
                .map_err(|e| transport_error("API GET body failed", e))?;
            Ok::<_, DshError>((status, body))
        })?;
        if !status.is_success() {
            return Err(http_error(status, format!("{path} HTTP {}", status.as_u16())));
        }
        Ok(body)
    }

    /// Call a unary Remote method and decode optional binary response attachments (multipart/form-data).
    fn call_rpc_binary(&self, method: String, args_json: String) -> Result<(Value, Option<Vec<u8>>), DshError> {
        self.ensure_open()?;
        let method = method.trim().trim_start_matches('/').to_string();
        if method.is_empty() || method.split('/').any(|seg| seg.is_empty() || seg == "." || seg == "..") {
            return Err(fail(format!("invalid Remote method: {method}")));
        }
        let args: Value = serde_json::from_str(&args_json)
            .map_err(|e| fail(format!("invalid args JSON: {e}")))?;
        if !args.is_object() {
            return Err(fail("Remote args must be a JSON object"));
        }
        let (base, cookie, client, runtime) = self.connection();
        let rpc_id = uuid::Uuid::new_v4().to_string();
        let message = json!({
            "type": "client-request",
            "rpcId": rpc_id,
            "method": method,
            "payload": { "args": args },
        });
        let endpoint = format!("{base}/api/{method}");
        let (status, content_type, body_bytes) = runtime
            .block_on(async {
                let response = client
                    .post(&endpoint)
                    .header(CONTENT_TYPE, "application/json")
                    .header(COOKIE, &cookie)
                    .json(&message)
                    .send()
                    .await
                    .map_err(|e| transport_error("RPC transport failed", e))?;
                let status = response.status();
                let content_type = response
                    .headers()
                    .get(CONTENT_TYPE)
                    .and_then(|value| value.to_str().ok())
                    .unwrap_or("")
                    .to_string();
                let bytes = response
                    .bytes()
                    .await
                    .map_err(|e| transport_error("RPC response read failed", e))?;
                Ok::<_, DshError>((status, content_type, bytes))
            })?;
        if !status.is_success() {
            return Err(http_error(status, format!("RPC HTTP {}", status.as_u16())));
        }
        let mut attachment: Option<Vec<u8>> = None;
        let envelope: Value = if content_type.to_ascii_lowercase().starts_with("multipart/form-data") {
            let boundary = extract_multipart_boundary(&content_type)
                .ok_or_else(|| protocol_error("multipart response missing boundary"))?;
            let parts = parse_multipart_parts(&body_bytes, &boundary)?;
            let metadata_bytes = parts
                .iter()
                .find(|(name, _)| name == "metadata")
                .map(|(_, bytes)| bytes.clone())
                .ok_or_else(|| protocol_error("multipart response missing metadata part"))?;
            let envelope: Value = serde_json::from_slice(&metadata_bytes)
                .map_err(|e| protocol_error(format!("invalid multipart metadata JSON: {e}")))?;
            let attachment_items = envelope
                .get("attachments")
                .and_then(Value::as_array)
                .or_else(|| envelope.get("result").and_then(|result| result.get("attachments")).and_then(Value::as_array));
            if let Some(attachments) = attachment_items {
                for item in attachments {
                    let wants_data = item
                        .get("path")
                        .and_then(Value::as_array)
                        .map(|path| path.last().and_then(Value::as_str) == Some("data"))
                        .unwrap_or(false);
                    let part = item.get("part").and_then(Value::as_str);
                    if wants_data && part.is_some() {
                        if let Some((_, bytes)) = parts.iter().find(|(name, _)| name == part.unwrap_or("")) {
                            attachment = Some(bytes.clone());
                            break;
                        }
                    }
                }
            }
            if attachment.is_none() {
                if let Some((_, bytes)) = parts.iter().find(|(name, _)| name != "metadata") {
                    attachment = Some(bytes.clone());
                }
            }
            envelope
        } else {
            serde_json::from_slice(&body_bytes)
                .map_err(|e| protocol_error(format!("invalid RPC response JSON: {e}")))?
        };
        let envelope_type = envelope.get("type").and_then(Value::as_str);
        let returned_id = envelope.get("rpcId").and_then(Value::as_str);
        if envelope_type != Some("server-response") || returned_id != Some(rpc_id.as_str()) {
            return Err(protocol_error("invalid server-response envelope"));
        }
        let result = envelope
            .get("result")
            .cloned()
            .ok_or_else(|| protocol_error("server-response missing result"))?;
        if result.get("ok").and_then(Value::as_bool) == Some(true) {
            Ok((result.get("value").cloned().unwrap_or(Value::Null), attachment))
        } else {
            let error = result.get("error").cloned().unwrap_or(Value::Null);
            let code = error.get("code").and_then(Value::as_str).unwrap_or("unknown").to_string();
            let message = error.get("message").and_then(Value::as_str).unwrap_or("RPC failed").to_string();
            let reason = error.get("details").and_then(|details| details.get("reason")).and_then(Value::as_str);
            let detail = match reason {
                Some(reason) if !reason.is_empty() => format!("{message} [{reason}]"),
                _ => message,
            };
            Err(DshError::Remote { code, detail })
        }
    }

    /// Shared unary RPC transport. Returns the server `result` object (`{ok,value}` or `{ok:false,error}`).
    fn call_rpc_result(&self, method: String, args_json: String) -> Result<Value, DshError> {
        self.ensure_open()?;
        let method = method.trim().trim_start_matches('/').to_string();
        if method.is_empty() || method.split('/').any(|seg| seg.is_empty() || seg == "." || seg == "..") {
            return Err(fail(format!("invalid Remote method: {method}")));
        }
        let args: Value = serde_json::from_str(&args_json)
            .map_err(|e| fail(format!("invalid args JSON: {e}")))?;
        if !args.is_object() {
            return Err(fail("Remote args must be a JSON object"));
        }
        let (base, cookie, client, runtime) = self.connection();
        let rpc_id = uuid::Uuid::new_v4().to_string();
        let message = json!({
            "type": "client-request",
            "rpcId": rpc_id,
            "method": method,
            "payload": { "args": args },
        });
        let endpoint = format!("{base}/api/{method}");
        let response = runtime
            .block_on(async {
                client
                    .post(&endpoint)
                    .header(CONTENT_TYPE, "application/json")
                    .header(COOKIE, &cookie)
                    .json(&message)
                    .send()
                    .await
            })
            .map_err(|e| transport_error("RPC transport failed", e))?;
        let status = response.status();
        if !status.is_success() {
            return Err(http_error(status, format!("RPC HTTP {}", status.as_u16())));
        }
        let body: Value = runtime
            .block_on(response.json::<Value>())
            .map_err(|e| protocol_error(format!("invalid RPC response JSON: {e}")))?;
        let envelope_type = body.get("type").and_then(Value::as_str);
        let returned_id = body.get("rpcId").and_then(Value::as_str);
        if envelope_type != Some("server-response") || returned_id != Some(rpc_id.as_str()) {
            return Err(protocol_error("invalid server-response envelope"));
        }
        body.get("result")
            .cloned()
            .ok_or_else(|| protocol_error("server-response missing result"))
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
            .map_err(|e| transport_error("token exchange failed", e))?;
        let status = response.status();
        if status != StatusCode::FOUND
            && status != StatusCode::SEE_OTHER
            && status != StatusCode::TEMPORARY_REDIRECT
        {
            return Err(http_error(
                status,
                format!("token exchange rejected: HTTP {}", status.as_u16()),
            ));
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
        let cookie = cookie.ok_or_else(|| protocol_error("token exchange returned no session cookie"))?;
        Ok(std::sync::Arc::new(Self {
            inner: Mutex::new(Inner {
                base,
                cookie,
                client,
                runtime: Arc::new(runtime),
                mux: None,
            }),
            closed: AtomicBool::new(false),
        }))
    }

    /// Call a unary Remote method; argsJson must be a JSON object; returns the value JSON.
    pub fn rpc(&self, method: String, args_json: String) -> Result<String, DshError> {
        let result = self.call_rpc_result(method, args_json)?;
        if result.get("ok").and_then(Value::as_bool) == Some(true) {
            let value = result.get("value").cloned().unwrap_or(Value::Null);
            Ok(serde_json::to_string(&value).unwrap_or_else(|_| "null".to_string()))
        } else {
            let error = result.get("error").cloned().unwrap_or(Value::Null);
            let code = error.get("code").and_then(Value::as_str).unwrap_or("unknown").to_string();
            let message = error.get("message").and_then(Value::as_str).unwrap_or("RPC failed").to_string();
            Err(DshError::Remote { code, detail: message })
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


    /// Read one durable image attachment (base64 data) by reference.
    pub fn session_attachment(
        &self,
        session_id: String,
        attachment_json: String,
    ) -> Result<String, DshError> {
        let args = session_attachment_args(&session_id, &attachment_json)?;
        self.rpc("session/attachment".into(), args.to_string())
    }
    /// Subscribe to a Session's follow stream (opening snapshot + durable events).
    pub fn session_follow(&self, session_id: String, activate: bool) -> Result<Arc<DshStream>, DshError> {
        self.open_stream(
            "session/follow".into(),
            session_follow_args(&session_id, activate).to_string(),
        )
    }


    /// Stage one file for a Session; returns `{receiptId, file}` JSON.
    pub fn file_upload(
        &self,
        session_id: String,
        data_base64: String,
        name: Option<String>,
    ) -> Result<String, DshError> {
        let args = file_upload_args(&session_id, &data_base64, name.as_deref())?;
        self.rpc("fileUploads/upload".into(), args.to_string())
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


    /// Passive Session state read (`cursor`, `active`, `running`, `queue`, `pendingInput`).
    pub fn session_state(&self, session_id: String) -> Result<String, DshError> {
        self.rpc("session/state".into(), session_state_args(&session_id).to_string())
    }

    /// Rename a Session; returns the accepted title and durable seq.
    pub fn session_rename(&self, session_id: String, title: String) -> Result<String, DshError> {
        let args = session_rename_args(&session_id, &title)?;
        self.rpc("session/rename".into(), args.to_string())
    }

    /// Fork a Session at an optional exact cut; returns the child session id.
    pub fn session_fork(
        &self,
        session_id: String,
        at_seq: Option<i64>,
        allow_migration: Option<bool>,
        origin: Option<String>,
    ) -> Result<String, DshError> {
        let args = session_fork_args(&session_id, at_seq, allow_migration, origin.as_deref())?;
        self.rpc("session/fork".into(), args.to_string())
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


    /// Search visible session message content; returns `{items, hasMore}` JSON.
    pub fn session_search(&self, query: String) -> Result<String, DshError> {
        let args = session_search_args(&query)?;
        self.rpc("session/search".into(), args.to_string())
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


    /// Send a prompt with arbitrary content parts (text / image / file receipt).
    pub fn session_prompt_content(
        &self,
        session_id: String,
        content_json: String,
        mode: String,
    ) -> Result<String, DshError> {
        let args = session_prompt_content_args(&session_id, &content_json, &mode)?;
        self.rpc("session/prompt".into(), args.to_string())
    }
    /// Request cancellation of the Session's active turn.
    pub fn session_cancel(&self, session_id: String) -> Result<String, DshError> {
        self.rpc(
            "session/cancel".into(),
            json!({ "request": { "sessionId": session_id } }).to_string(),
        )
    }

    /// Open a Remote stream multiplexed over the client's shared /api/remote.mux carrier.
    pub fn open_stream(&self, endpoint: String, args_json: String) -> Result<Arc<DshStream>, DshError> {
        self.ensure_open()?;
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
        let runtime = {
            let guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
            guard.runtime.clone()
        };
        let mut mux = self.live_mux();
        if mux.is_none() {
            // Connect outside the client/mux locks so a slow/hanging handshake cannot block RPCs or other streams.
            let (base, cookie, _, _) = self.connection();
            let fresh = runtime.block_on(connect_mux(&base, &cookie))?;
            let mut guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
            match guard.mux.as_ref().filter(|existing| existing.alive.load(Ordering::SeqCst)) {
                Some(existing) => mux = Some(existing.clone()),
                None => {
                    guard.mux = Some(fresh.clone());
                    mux = Some(fresh);
                }
            }
        }
        let mux = mux.ok_or_else(|| fail("stream mux is unavailable"))?;
        let ws_tx = mux.ws_tx.clone();
        let streams = mux.streams.clone();
        let stream_id = uuid::Uuid::new_v4().to_string();
        let (tx, rx) = mpsc::sync_channel::<DshStreamEvent>(STREAM_QUEUE_CAPACITY);
        streams
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .insert(stream_id.clone(), tx);
        let open = json!({
            "type": "open",
            "streamId": stream_id.clone(),
            "endpoint": endpoint,
            "payload": { "args": args },
        });
        if ws_tx.send(Message::Text(open.to_string().into())).is_err() {
            mux.alive.store(false, Ordering::SeqCst);
            streams
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .remove(&stream_id);
            return Err(DshError::Transport {
                detail: "stream mux socket is closed".into(),
            });
        }
        Ok(Arc::new(DshStream {
            receiver: Mutex::new(rx),
            closed: AtomicBool::new(false),
            stream_id,
            streams,
            ws_tx,
            _runtime: runtime,
        }))
    }

    /// Like `rpc` but returns the full server `result` object (`{ok,value}` or `{ok:false,error}`)
    /// so callers can inspect structured error details (e.g. workspace/session-active activity).
    pub fn rpc_envelope(&self, method: String, args_json: String) -> Result<String, DshError> {
        let result = self.call_rpc_result(method, args_json)?;
        Ok(result.to_string())
    }

    /// Download an absolute workspace/media file through `GET /api/file?path=...&v=...`
    /// using the API session cookie; follows one same-base redirect to refresh the version.
    /// Returns `{dest, bytes, contentType}` JSON after writing `dest_path` atomically.
    pub fn download_file(
        &self,
        absolute_path: String,
        version: String,
        dest_path: String,
        max_bytes: i64,
    ) -> Result<String, DshError> {
        self.ensure_open()?;
        if absolute_path.trim().is_empty() || absolute_path.contains('\0') {
            return Err(fail("invalid download path"));
        }
        if dest_path.trim().is_empty() || dest_path.contains('\0') {
            return Err(fail("invalid destination path"));
        }
        let (base, cookie, client, runtime) = self.connection();
        let build_url = |version: &str| -> Result<reqwest::Url, DshError> {
            let mut url = reqwest::Url::parse(&format!("{base}/api/file"))
                .map_err(|e| fail(format!("invalid base URL: {e}")))?;
            {
                let mut pairs = url.query_pairs_mut();
                pairs.append_pair("path", &absolute_path);
                if !version.is_empty() {
                    pairs.append_pair("v", version);
                }
            }
            Ok(url)
        };
        let mut url = build_url(&version)?;
        let mut response = None;
        for _ in 0..2 {
            let resp = runtime
                .block_on(async {
                    client
                        .get(url.clone())
                        .header(COOKIE, &cookie)
                        .send()
                        .await
                })
                .map_err(|e| transport_error("file download failed", e))?;
            if resp.status() == StatusCode::FOUND || resp.status() == StatusCode::SEE_OTHER {
                if let Some(location) = resp.headers().get(LOCATION).and_then(|v| v.to_str().ok()) {
                    url = reqwest::Url::parse(location)
                        .or_else(|_| reqwest::Url::parse(&format!("{}/{}", base, location.trim_start_matches('/'))))
                        .map_err(|e| fail(format!("invalid redirect URL: {e}")))?;
                    if url.origin().ascii_serialization() != reqwest::Url::parse(&base)
                        .map(|u| u.origin().ascii_serialization())
                        .unwrap_or_default()
                    {
                        return Err(fail("file download redirected to a different origin"));
                    }
                    continue;
                }
            }
            response = Some(resp);
            break;
        }
        let response = response.ok_or_else(|| fail("file download redirect without location"))?;
        let status = response.status();
        if !status.is_success() {
            return Err(http_error(
                status,
                format!("file download HTTP {}", status.as_u16()),
            ));
        }
        let content_type = response
            .headers()
            .get(CONTENT_TYPE)
            .and_then(|v| v.to_str().ok())
            .unwrap_or("application/octet-stream")
            .to_string();
        let dest = PathBuf::from(&dest_path);
        if let Some(parent) = dest.parent() {
            std::fs::create_dir_all(parent).map_err(|e| fail(format!("create download dir failed: {e}")))?;
        }
        let tmp = download_temp_path(&dest);
        let mut file = std::fs::File::create(&tmp).map_err(|e| fail(format!("create download temp failed: {e}")))?;
        // Stream to disk with a hard cap: never buffer an unbounded response body in memory.
        let stream_result: Result<u64, DshError> = runtime.block_on(async {
            let mut stream = response.bytes_stream();
            let mut total: u64 = 0;
            while let Some(chunk) = stream.next().await {
                let chunk = chunk.map_err(|e| transport_error("file download read failed", e))?;
                total = total.saturating_add(chunk.len() as u64);
                if max_bytes > 0 && total > max_bytes as u64 {
                    return Err(fail(format!("file download exceeds {max_bytes} bytes")));
                }
                file.write_all(&chunk).map_err(|e| fail(format!("write download failed: {e}")))?;
            }
            Ok(total)
        });
        let flush_result = file.flush().map_err(|e| fail(format!("write download failed: {e}")));
        drop(file);
        let total = match stream_result {
            Ok(total) => total,
            Err(error) => {
                let _ = std::fs::remove_file(&tmp);
                return Err(error);
            }
        };
        if let Err(error) = flush_result {
            let _ = std::fs::remove_file(&tmp);
            return Err(error);
        }
        if let Err(e) = std::fs::rename(&tmp, &dest) {
            let _ = std::fs::remove_file(&tmp);
            return Err(fail(format!("finalize download failed: {e}")));
        }
        Ok(json!({ "dest": dest_path, "bytes": total, "contentType": content_type }).to_string())
    }

    /// Fetch a same-Host text route (for example /api/session.markdown?sessionId=...).
    /// Returns the response body as UTF-8 text and enforces a hard byte cap.
    pub fn fetch_route_text(&self, route: String, max_bytes: i64) -> Result<String, DshError> {
        self.ensure_open()?;
        let (base, cookie, client, runtime) = self.connection();
        let url = build_host_route_url(&base, &route)?;
        let mut response = runtime
            .block_on(async {
                client
                    .get(url.clone())
                    .header(COOKIE, &cookie)
                    .send()
                    .await
            })
            .map_err(|e| transport_error("route fetch failed", e))?;
        for _ in 0..2 {
            if response.status() != StatusCode::FOUND && response.status() != StatusCode::SEE_OTHER {
                break;
            }
            let Some(location) = response.headers().get(LOCATION).and_then(|v| v.to_str().ok()) else {
                return Err(fail("route fetch redirect without location"));
            };
            let next = reqwest::Url::parse(location)
                .or_else(|_| reqwest::Url::parse(&format!("{}/{}", base, location.trim_start_matches('/'))))
                .map_err(|e| fail(format!("invalid redirect URL: {e}")))?;
            if next.origin() != reqwest::Url::parse(&base).map(|u| u.origin()).unwrap_or(next.origin().clone()) {
                return Err(fail("route fetch redirected to a different origin"));
            }
            response = runtime
                .block_on(async {
                    client
                        .get(next.clone())
                        .header(COOKIE, &cookie)
                        .send()
                        .await
                })
                .map_err(|e| transport_error("route fetch redirect failed", e))?;
        }
        let status = response.status();
        if !status.is_success() {
            return Err(http_error(status, format!("route fetch HTTP {}", status.as_u16())));
        }
        if max_bytes > 0 {
            if let Some(length) = response.content_length() {
                if length > max_bytes as u64 {
                    return Err(fail(format!("route response exceeds {max_bytes} bytes")));
                }
            }
        }
        let body: Result<Vec<u8>, DshError> = runtime.block_on(async {
            let mut stream = response.bytes_stream();
            let mut out: Vec<u8> = Vec::new();
            while let Some(chunk) = stream.next().await {
                let chunk = chunk.map_err(|e| transport_error("route fetch read failed", e))?;
                if max_bytes > 0 && out.len().saturating_add(chunk.len()) > max_bytes as usize {
                    return Err(fail(format!("route response exceeds {max_bytes} bytes")));
                }
                out.extend_from_slice(&chunk);
            }
            Ok(out)
        });
        let body = body?;
        String::from_utf8(body).map_err(|_| protocol_error("route response is not valid UTF-8"))
    }

    /// Download a same-Host binary route (for example /api/session.export?sessionId=...)
    /// atomically to dest_path using the API session cookie.
    pub fn download_route(&self, route: String, dest_path: String, max_bytes: i64) -> Result<String, DshError> {
        self.ensure_open()?;
        if dest_path.trim().is_empty() || dest_path.as_bytes().contains(&0u8) {
            return Err(fail("invalid destination path"));
        }
        let (base, cookie, client, runtime) = self.connection();
        let mut url = build_host_route_url(&base, &route)?;
        let mut response = None;
        for _ in 0..2 {
            let resp = runtime
                .block_on(async {
                    client
                        .get(url.clone())
                        .header(COOKIE, &cookie)
                        .send()
                        .await
                })
                .map_err(|e| transport_error("route download failed", e))?;
            if resp.status() == StatusCode::FOUND || resp.status() == StatusCode::SEE_OTHER {
                if let Some(location) = resp.headers().get(LOCATION).and_then(|v| v.to_str().ok()) {
                    let next = reqwest::Url::parse(location)
                        .or_else(|_| reqwest::Url::parse(&format!("{}/{}", base, location.trim_start_matches('/'))))
                        .map_err(|e| fail(format!("invalid redirect URL: {e}")))?;
                    if next.origin() != reqwest::Url::parse(&base).map(|u| u.origin()).unwrap_or(next.origin().clone()) {
                        return Err(fail("route download redirected to a different origin"));
                    }
                    url = next;
                    continue;
                }
            }
            response = Some(resp);
            break;
        }
        let response = response.ok_or_else(|| fail("route download redirect without location"))?;
        let status = response.status();
        if !status.is_success() {
            return Err(http_error(status, format!("route download HTTP {}", status.as_u16())));
        }
        let content_type = response
            .headers()
            .get(CONTENT_TYPE)
            .and_then(|v| v.to_str().ok())
            .unwrap_or("application/octet-stream")
            .to_string();
        let dest = PathBuf::from(&dest_path);
        if let Some(parent) = dest.parent() {
            std::fs::create_dir_all(parent).map_err(|e| fail(format!("create download dir failed: {e}")))?;
        }
        let tmp = download_temp_path(&dest);
        let mut file = std::fs::File::create(&tmp).map_err(|e| fail(format!("create download temp failed: {e}")))?;
        let stream_result: Result<u64, DshError> = runtime.block_on(async {
            let mut stream = response.bytes_stream();
            let mut total: u64 = 0;
            while let Some(chunk) = stream.next().await {
                let chunk = chunk.map_err(|e| transport_error("route download read failed", e))?;
                total = total.saturating_add(chunk.len() as u64);
                if max_bytes > 0 && total > max_bytes as u64 {
                    return Err(fail(format!("route download exceeds {max_bytes} bytes")));
                }
                file.write_all(&chunk).map_err(|e| fail(format!("write download failed: {e}")))?;
            }
            Ok(total)
        });
        let flush_result = file.flush().map_err(|e| fail(format!("write download failed: {e}")));
        drop(file);
        let total = match stream_result {
            Ok(total) => total,
            Err(error) => {
                let _ = std::fs::remove_file(&tmp);
                return Err(error);
            }
        };
        if let Err(error) = flush_result {
            let _ = std::fs::remove_file(&tmp);
            return Err(error);
        }
        if let Err(e) = std::fs::rename(&tmp, &dest) {
            let _ = std::fs::remove_file(&tmp);
            return Err(fail(format!("finalize download failed: {e}")));
        }
        Ok(json!({ "dest": dest_path, "bytes": total, "contentType": content_type }).to_string())
    }

    // ── settings / models / presets / cotTranslation ──────────────

    /// Read the settings document metadata/namespaces (settings/describe).
    pub fn settings_describe(&self) -> Result<String, DshError> {
        self.rpc("settings/describe".into(), "{}".into())
    }

    /// Apply mutation ops to a settings namespace (settings/mutate); opsJson must be an array.
    pub fn settings_mutate(
        &self,
        namespace: String,
        ops_json: String,
        expected_revision: Option<i64>,
    ) -> Result<String, DshError> {
        let namespace = Self::require_non_empty(&namespace, "ns")?;
        let ops = Self::parse_json_array(&ops_json, "settings ops")?;
        let mut args = json!({ "ns": namespace, "ops": ops });
        if let Some(revision) = expected_revision {
            args["expectedRevision"] = json!(revision);
        }
        self.rpc("settings/mutate".into(), args.to_string())
    }

    /// Patch a settings namespace (settings/update); patchJson must be an object.
    pub fn settings_update(
        &self,
        namespace: String,
        patch_json: String,
        expected_revision: Option<i64>,
    ) -> Result<String, DshError> {
        let namespace = Self::require_non_empty(&namespace, "ns")?;
        let patch = Self::parse_json_object(&patch_json, "settings patch")?;
        let mut args = json!({ "ns": namespace, "patch": patch });
        if let Some(revision) = expected_revision {
            args["expectedRevision"] = json!(revision);
        }
        self.rpc("settings/update".into(), args.to_string())
    }

    /// Ask the Host to open its settings document (settings/openSettingsDocument).
    pub fn settings_open_document(&self) -> Result<String, DshError> {
        self.rpc("settings/openSettingsDocument".into(), "{}".into())
    }

    /// Read available model providers/groups (models/catalog).
    pub fn models_catalog(&self) -> Result<String, DshError> {
        self.rpc("models/catalog".into(), "{}".into())
    }

    /// Read permission presets (permissionPresets/catalog).
    pub fn permission_presets_catalog(&self) -> Result<String, DshError> {
        self.rpc("permissionPresets/catalog".into(), "{}".into())
    }

    /// Set a session's permission preset (permissionPresets/set).
    pub fn permission_presets_set(&self, session_id: String, preset: String) -> Result<String, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        let preset = Self::require_non_empty(&preset, "preset")?;
        let args = json!({ "request": { "sessionId": session_id, "preset": preset } });
        self.rpc("permissionPresets/set".into(), args.to_string())
    }

    /// List agent presets (agentPresets/list).
    pub fn agent_presets_list(&self) -> Result<String, DshError> {
        self.rpc("agentPresets/list".into(), "{}".into())
    }

    /// Select an agent preset for a session (agentPresets/select).
    pub fn agent_presets_select(&self, agent_id: String, agent_preset: String) -> Result<String, DshError> {
        let agent_id = Self::require_non_empty(&agent_id, "agentId")?;
        let agent_preset = Self::require_non_empty(&agent_preset, "agentPreset")?;
        let args = json!({ "agentId": agent_id, "agentPreset": agent_preset });
        self.rpc("agentPresets/select".into(), args.to_string())
    }

    /// Select a session model (session/selectModel); reasoningEffort is sent only when non-blank.
    pub fn session_select_model(
        &self,
        session_id: String,
        provider: String,
        model: String,
        reasoning_effort: Option<String>,
    ) -> Result<String, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        let provider = Self::require_non_empty(&provider, "provider")?;
        let model = Self::require_non_empty(&model, "model")?;
        let mut request = json!({
            "sessionId": session_id,
            "provider": provider,
            "model": model,
        });
        if let Some(effort) = reasoning_effort.as_deref().map(str::trim).filter(|value| !value.is_empty()) {
            request["reasoningEffort"] = json!(effort);
        }
        let args = json!({ "request": request });
        self.rpc("session/selectModel".into(), args.to_string())
    }

    /// Read cot-translation limits/availability (cotTranslation/limits).
    pub fn cot_translation_limits(&self) -> Result<String, DshError> {
        self.rpc("cotTranslation/limits".into(), "{}".into())
    }

    /// Translate one reasoning fragment (cotTranslation/translate).
    pub fn cot_translation_translate(
        &self,
        session_id: String,
        text: String,
        target_language: String,
        provider: String,
    ) -> Result<String, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        let args = json!({
            "request": {
                "text": text,
                "targetLanguage": target_language,
                "provider": provider,
                "sessionId": session_id,
            }
        });
        self.rpc("cotTranslation/translate".into(), args.to_string())
    }

    // ── jobs ──────────────────────────────────────────────────────

    /// Open the session job-list stream (job/list).
    pub fn job_list(&self, session_id: String) -> Result<Arc<DshStream>, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        self.open_stream(
            "job/list".into(),
            json!({ "request": { "sessionId": session_id } }).to_string(),
        )
    }

    /// Open the job output follow stream (job/follow).
    pub fn job_follow(
        &self,
        session_id: String,
        job_id: String,
        from: i32,
    ) -> Result<Arc<DshStream>, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        let job_id = Self::require_non_empty(&job_id, "jobId")?;
        if from < 0 {
            return Err(fail("job/follow from must be >= 0"));
        }
        self.open_stream(
            "job/follow".into(),
            json!({ "request": { "jobId": job_id, "sessionId": session_id, "from": from } }).to_string(),
        )
    }

    /// Kill a background job (job/kill); returns the full result envelope.
    pub fn job_kill(&self, session_id: String, job_id: String) -> Result<String, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        let job_id = Self::require_non_empty(&job_id, "jobId")?;
        self.rpc_envelope(
            "job/kill".into(),
            json!({ "request": { "sessionId": session_id, "jobId": job_id } }).to_string(),
        )
    }

    // ── Queue / inbox ─────────────────────────────────────────────

    /// Edit/remove/steer a queued message via session/updateQueue (actionJson must be a JSON object).
    pub fn update_queue_item(
        &self,
        session_id: String,
        item_id: String,
        action_json: String,
    ) -> Result<String, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        let item_id = Self::require_non_empty(&item_id, "itemId")?;
        let action = Self::parse_json_object(&action_json, "queue action")?;
        let args = json!({
            "request": {
                "sessionId": session_id,
                "itemId": item_id,
                "action": action,
            }
        });
        self.rpc("session/updateQueue".into(), args.to_string())
    }

    /// Read the session projections envelope (session/projections) as value JSON.
    pub fn session_projections(&self, session_id: String) -> Result<String, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        let args = json!({ "request": { "sessionId": session_id } });
        self.rpc("session/projections".into(), args.to_string())
    }

    /// Read the inbox projection (values.inbox) or None when the projection is unavailable.
    pub fn session_inbox(&self, session_id: String) -> Result<Option<String>, DshError> {
        let raw = self.session_projections(session_id)?;
        let root: Value = serde_json::from_str(&raw)
            .map_err(|e| protocol_error(format!("invalid session/projections JSON: {e}")))?;
        let values = root.get("values").unwrap_or(&root);
        Ok(values
            .get("inbox")
            .filter(|inbox| !inbox.is_null())
            .map(|inbox| inbox.to_string()))
    }

    // ── workspaceFiles ────────────────────────────────────────────

    /// Stat a workspace file (workspaceFiles/stat) by file scope id + path.
    pub fn workspace_files_stat(&self, scope_id: String, path: String) -> Result<String, DshError> {
        let scope_id = Self::require_non_empty(&scope_id, "workspaceFileScopeId")?;
        let path = Self::require_non_empty(&path, "path")?;
        let args = json!({ "workspaceFileScopeId": scope_id, "path": path });
        self.rpc("workspaceFiles/stat".into(), args.to_string())
    }

    /// Read a page of a workspace text file (workspaceFiles/read).
    pub fn workspace_files_read(
        &self,
        scope_id: String,
        path: String,
        offset: i32,
        limit: i32,
    ) -> Result<String, DshError> {
        let scope_id = Self::require_non_empty(&scope_id, "workspaceFileScopeId")?;
        let path = Self::require_non_empty(&path, "path")?;
        if offset < 1 {
            return Err(fail("workspaceFiles/read offset must be >= 1"));
        }
        if limit < 1 {
            return Err(fail("workspaceFiles/read limit must be > 0"));
        }
        let args = json!({
            "workspaceFileScopeId": scope_id,
            "path": path,
            "range": { "offset": offset, "limit": limit },
        });
        self.rpc("workspaceFiles/read".into(), args.to_string())
    }

    /// Read one `workspace/changes` event's changed-file summary via authenticated `GET /api/changes.summary`.
    pub fn changes_summary(&self, session_id: String, seq: i64) -> Result<String, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        if seq < 0 {
            return Err(fail("seq must be non-negative"));
        }
        self.api_get_json(
            "/api/changes.summary",
            &[("sessionId", session_id), ("seq", seq.to_string())],
        )
    }

    /// Read one listed changed file's comparison via authenticated `GET /api/changes.diff`.
    pub fn changes_diff(&self, session_id: String, seq: i64, index: i64) -> Result<String, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        if seq < 0 {
            return Err(fail("seq must be non-negative"));
        }
        if index < 0 {
            return Err(fail("index must be non-negative"));
        }
        self.api_get_json(
            "/api/changes.diff",
            &[
                ("sessionId", session_id),
                ("seq", seq.to_string()),
                ("index", index.to_string()),
            ],
        )
    }

    /// Convert an Office document (doc/docx/ppt/pptx) through Host officeKit/render and save the PDF bytes.
    /// Returns the Host metadata JSON; writes the PDF atomically to dest_path.
    pub fn office_render(
        &self,
        session_id: String,
        path: String,
        priority: String,
        dest_path: String,
    ) -> Result<String, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        let path = Self::require_non_empty(&path, "path")?;
        if priority != "foreground" && priority != "background" {
            return Err(fail(format!("invalid Office priority: {priority}")));
        }
        if dest_path.trim().is_empty() || dest_path.contains('\0') {
            return Err(fail("invalid destination path"));
        }
        let args = json!({
            "workspaceFileScopeId": session_id,
            "path": path,
            "priority": priority,
        });
        let (value, attachment) = self.call_rpc_binary("officeKit/render".into(), args.to_string())?;
        let bytes = attachment.ok_or_else(|| protocol_error("officeKit/render returned no PDF attachment"))?;
        if bytes.is_empty() {
            return Err(protocol_error("officeKit/render returned an empty PDF"));
        }
        if bytes.len() > 64 * 1024 * 1024 {
            return Err(fail("office preview PDF exceeds 64 MiB"));
        }
        let dest = PathBuf::from(&dest_path);
        if let Some(parent) = dest.parent() {
            std::fs::create_dir_all(parent)
                .map_err(|e| fail(format!("create office preview dir failed: {e}")))?;
        }
        let tmp = download_temp_path(&dest);
        std::fs::write(&tmp, &bytes)
            .map_err(|e| fail(format!("write office preview failed: {e}")))?;
        std::fs::rename(&tmp, &dest).map_err(|e| {
            let _ = std::fs::remove_file(&tmp);
            fail(format!("rename office preview failed: {e}"))
        })?;
        Ok(serde_json::to_string(&value).unwrap_or_else(|_| "{}".to_string()))
    }

    /// List a workspace directory (workspaceFiles/list).
    pub fn workspace_files_list(&self, scope_id: String, path: String) -> Result<String, DshError> {
        let scope_id = Self::require_non_empty(&scope_id, "workspaceFileScopeId")?;
        let path = Self::require_non_empty(&path, "path")?;
        let args = json!({ "workspaceFileScopeId": scope_id, "path": path });
        self.rpc("workspaceFiles/list".into(), args.to_string())
    }

    /// Search workspace files (workspaceFiles/search); excludedPathsJson must be a JSON array.
    pub fn workspace_files_search(
        &self,
        scope_id: String,
        query: String,
        excluded_paths_json: String,
        include_hidden: bool,
        respect_gitignore: bool,
    ) -> Result<String, DshError> {
        let scope_id = Self::require_non_empty(&scope_id, "workspaceFileScopeId")?;
        let excluded_paths = Self::parse_json_array(&excluded_paths_json, "excludedPaths")?;
        let args = json!({
            "workspaceFileScopeId": scope_id,
            "request": {
                "query": query,
                "excludedPaths": excluded_paths,
                "includeHidden": include_hidden,
                "respectGitignore": respect_gitignore,
            },
        });
        self.rpc("workspaceFiles/search".into(), args.to_string())
    }

    // ── terminal ──────────────────────────────────────────────────

    /// Read terminal environment/limits (terminal/environment).
    pub fn terminal_environment(&self, agent_id: String) -> Result<String, DshError> {
        let agent_id = Self::require_non_empty(&agent_id, "agentId")?;
        self.rpc("terminal/environment".into(), json!({ "agentId": agent_id }).to_string())
    }

    /// Read available terminal shells (terminal/shells).
    pub fn terminal_shells(&self, agent_id: String) -> Result<String, DshError> {
        let agent_id = Self::require_non_empty(&agent_id, "agentId")?;
        self.rpc("terminal/shells".into(), json!({ "agentId": agent_id }).to_string())
    }

    /// List retained terminals for a session (terminal/list).
    pub fn terminal_list(&self, session_id: String) -> Result<String, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        self.rpc("terminal/list".into(), json!({ "sessionId": session_id }).to_string())
    }

    /// Create a terminal (terminal/create); requestJson must be a JSON object.
    pub fn terminal_create(&self, agent_id: String, request_json: String) -> Result<String, DshError> {
        let agent_id = Self::require_non_empty(&agent_id, "agentId")?;
        let request = Self::parse_json_object(&request_json, "terminal create request")?;
        let args = json!({ "agentId": agent_id, "request": request });
        self.rpc("terminal/create".into(), args.to_string())
    }

    /// Close a terminal (terminal/close).
    pub fn terminal_close(&self, agent_id: String, terminal_id: String) -> Result<String, DshError> {
        let agent_id = Self::require_non_empty(&agent_id, "agentId")?;
        let terminal_id = Self::require_non_empty(&terminal_id, "terminalId")?;
        let args = json!({ "agentId": agent_id, "id": terminal_id });
        self.rpc("terminal/close".into(), args.to_string())
    }

    /// Rename a terminal (terminal/rename).
    pub fn terminal_rename(
        &self,
        agent_id: String,
        terminal_id: String,
        title: String,
    ) -> Result<String, DshError> {
        let agent_id = Self::require_non_empty(&agent_id, "agentId")?;
        let terminal_id = Self::require_non_empty(&terminal_id, "terminalId")?;
        let title = Self::require_non_empty(&title, "title")?;
        let args = json!({ "agentId": agent_id, "id": terminal_id, "title": title });
        self.rpc("terminal/rename".into(), args.to_string())
    }

    /// Open the terminal watch stream (terminal/watch) for a session.
    pub fn terminal_watch(&self, session_id: String) -> Result<Arc<DshStream>, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        self.open_stream(
            "terminal/watch".into(),
            json!({ "sessionId": session_id }).to_string(),
        )
    }

    /// Open the retain stream (terminal/retain) for a terminal.
    pub fn terminal_retain(
        &self,
        session_id: String,
        terminal_id: String,
    ) -> Result<Arc<DshStream>, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        let terminal_id = Self::require_non_empty(&terminal_id, "terminalId")?;
        self.open_stream(
            "terminal/retain".into(),
            json!({ "sessionId": session_id, "id": terminal_id }).to_string(),
        )
    }

    /// Open the bidirectional attach stream (terminal/attach) for a terminal.
    pub fn terminal_attach(
        &self,
        agent_id: String,
        terminal_id: String,
    ) -> Result<Arc<DshStream>, DshError> {
        let agent_id = Self::require_non_empty(&agent_id, "agentId")?;
        let terminal_id = Self::require_non_empty(&terminal_id, "terminalId")?;
        self.open_stream(
            "terminal/attach".into(),
            json!({ "agentId": agent_id, "id": terminal_id }).to_string(),
        )
    }

    // ── commands ──────────────────────────────────────────────────

    /// List slash commands available to an agent (commands/list).
    pub fn commands_list(&self, agent_id: String) -> Result<String, DshError> {
        let agent_id = Self::require_non_empty(&agent_id, "agentId")?;
        self.rpc("commands/list".into(), json!({ "agentId": agent_id }).to_string())
    }

    /// Execute a slash command (commands/execute); submittedAttachmentsJson must be a JSON array.
    pub fn commands_execute(
        &self,
        agent_id: String,
        line: String,
        submitted_attachments_json: String,
    ) -> Result<String, DshError> {
        let agent_id = Self::require_non_empty(&agent_id, "agentId")?;
        if line.trim().is_empty() {
            return Err(fail("command line must not be blank"));
        }
        let attachments = Self::parse_json_array(&submitted_attachments_json, "submittedAttachments")?;
        let args = json!({
            "agentId": agent_id,
            "line": line,
            "submittedAttachments": attachments,
        });
        self.rpc("commands/execute".into(), args.to_string())
    }

    // ── workspace archive / pinning ───────────────────────────────

    /// Open the workspace/follow baseline stream (workspace/follow).
    pub fn workspace_follow(&self) -> Result<Arc<DshStream>, DshError> {
        self.open_stream("workspace/follow".into(), "{}".into())
    }

    /// Archive a session (workspace/archiveSession), optionally stopping active work first; returns the result envelope.
    pub fn workspace_archive_session(&self, session_id: String, stop_activity: bool) -> Result<String, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        let mut request = json!({ "sessionId": session_id });
        if stop_activity {
            request["stopActivity"] = json!(true);
        }
        self.rpc_envelope(
            "workspace/archiveSession".into(),
            json!({ "request": request }).to_string(),
        )
    }

    /// Unarchive a session (workspace/unarchiveSession); returns the result envelope.
    pub fn workspace_unarchive_session(&self, session_id: String) -> Result<String, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        self.rpc_envelope(
            "workspace/unarchiveSession".into(),
            json!({ "request": { "sessionId": session_id } }).to_string(),
        )
    }

    /// Pin/unpin a session (workspace/pinSession or workspace/unpinSession); returns the result envelope.
    pub fn workspace_pin_session(&self, session_id: String, pin: bool) -> Result<String, DshError> {
        let session_id = Self::require_non_empty(&session_id, "sessionId")?;
        let method = if pin { "workspace/pinSession" } else { "workspace/unpinSession" };
        self.rpc_envelope(
            method.into(),
            json!({ "request": { "sessionId": session_id } }).to_string(),
        )
    }

    // ── schedule ──────────────────────────────────────────────────
    // Schedule operations return the full server result envelope ({ok,value} / {ok:false,error})
    // so the automation UI keeps structured conflict/input-invalid details.

    /// Read the schedule catalog/tool schema (schedule/catalog).
    pub fn schedule_catalog(&self) -> Result<String, DshError> {
        self.rpc_envelope("schedule/catalog".into(), "{}".into())
    }

    /// Create a schedule (schedule/create); requestJson must be a JSON object.
    pub fn schedule_create(&self, request_json: String) -> Result<String, DshError> {
        let request = Self::parse_json_object(&request_json, "schedule request")?;
        self.rpc_envelope(
            "schedule/create".into(),
            json!({ "request": request }).to_string(),
        )
    }

    /// Edit a schedule (schedule/edit); requestJson must be a JSON object.
    pub fn schedule_edit(&self, request_json: String) -> Result<String, DshError> {
        let request = Self::parse_json_object(&request_json, "schedule request")?;
        self.rpc_envelope(
            "schedule/edit".into(),
            json!({ "request": request }).to_string(),
        )
    }

    /// Run a schedule now (schedule/run); requestJson must be a JSON object.
    pub fn schedule_run(&self, request_json: String) -> Result<String, DshError> {
        let request = Self::parse_json_object(&request_json, "schedule request")?;
        self.rpc_envelope(
            "schedule/run".into(),
            json!({ "request": request }).to_string(),
        )
    }

    /// Read a schedule's delivery history (schedule/history).
    pub fn schedule_history(&self, id: String, limit: i32) -> Result<String, DshError> {
        let id = Self::require_non_empty(&id, "schedule id")?;
        if limit < 1 {
            return Err(fail("schedule/history limit must be > 0"));
        }
        self.rpc_envelope(
            "schedule/history".into(),
            json!({ "request": { "id": id, "limit": limit } }).to_string(),
        )
    }

    /// Close the shared stream mux, fail active streams, and reject all future calls.
    /// Idempotent; the object can still be dropped/closed after this returns.
    pub fn shutdown(&self) {
        if self.closed.swap(true, Ordering::SeqCst) {
            return;
        }
        let mux = {
            let mut guard = self.inner.lock().unwrap_or_else(|e| e.into_inner());
            guard.mux.take()
        };
        let Some(mux) = mux else {
            return;
        };
        mux.alive.store(false, Ordering::SeqCst);
        let senders: Vec<_> = mux
            .streams
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .drain()
            .map(|(_, sender)| sender)
            .collect();
        for sender in senders {
            let _ = sender.try_send(DshStreamEvent::Error {
                code: "gateway/transport".into(),
                message: "client shut down".into(),
            });
        }
        let _ = mux.ws_tx.send(Message::Close(None));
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
        assert!(matches!(&error, DshError::Unauthorized { .. }), "{error:?}");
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
                mux: None,
            }),
            closed: AtomicBool::new(false),
        };
        let stream = dsh
            .open_stream(
                "session/follow".into(),
                session_follow_args("s1", true).to_string(),
            )
            .unwrap();
        match stream.next(5_000) {
            DshStreamEvent::Item { value_json } => {
                assert_eq!(serde_json::from_str::<Value>(&value_json).unwrap()["kind"], "hello");
            }
            other => panic!("expected item, got {other:?}"),
        }
        assert!(matches!(stream.next(5_000), DshStreamEvent::End));
        server.join().unwrap();
        stream.shutdown();
    }

    #[test]
    fn multiple_streams_share_one_mux_and_cancel_one() {
        use tokio::net::TcpListener as AsyncListener;
        use tokio_tungstenite::accept_async;

        let server_runtime = Runtime::new().unwrap();
        let listener = server_runtime.block_on(async { AsyncListener::bind("127.0.0.1:0").await.unwrap() });
        let addr = listener.local_addr().unwrap();
        let server = std::thread::spawn(move || {
            server_runtime.block_on(async move {
                let (tcp, _) = listener.accept().await.unwrap();
                let mut ws = accept_async(tcp).await.unwrap();
                let first = ws.next().await.unwrap().unwrap();
                let open1: Value = serde_json::from_str(first.to_text().unwrap()).unwrap();
                let sid1 = open1["streamId"].as_str().unwrap().to_string();
                assert_eq!(open1["endpoint"], "$events");
                let second = ws.next().await.unwrap().unwrap();
                let open2: Value = serde_json::from_str(second.to_text().unwrap()).unwrap();
                let sid2 = open2["streamId"].as_str().unwrap().to_string();
                assert_ne!(sid1, sid2);
                assert_eq!(open2["endpoint"], "session/follow");
                let item2 = json!({"type":"item","streamId":sid2,"value":{"n":2}});
                ws.send(Message::Text(item2.to_string().into())).await.unwrap();
                let item1 = json!({"type":"item","streamId":sid1,"value":{"n":1}});
                ws.send(Message::Text(item1.to_string().into())).await.unwrap();
                let cancel_msg = ws.next().await.unwrap().unwrap();
                let cancel: Value = serde_json::from_str(cancel_msg.to_text().unwrap()).unwrap();
                assert_eq!(cancel["type"], "cancel");
                assert_eq!(cancel["streamId"], sid1);
                let end = json!({"type":"end","streamId":sid2});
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
                mux: None,
            }),
            closed: AtomicBool::new(false),
        };
        let events = dsh.events_stream().unwrap();
        let follow = dsh.session_follow("s1".into(), false).unwrap();
        match follow.next(5_000) {
            DshStreamEvent::Item { value_json } => {
                assert_eq!(serde_json::from_str::<Value>(&value_json).unwrap()["n"], 2);
            }
            other => panic!("expected follow item, got {other:?}"),
        }
        match events.next(5_000) {
            DshStreamEvent::Item { value_json } => {
                assert_eq!(serde_json::from_str::<Value>(&value_json).unwrap()["n"], 1);
            }
            other => panic!("expected events item, got {other:?}"),
        }
        events.shutdown();
        assert!(matches!(follow.next(5_000), DshStreamEvent::End));
        server.join().unwrap();
        follow.shutdown();
    }
    #[test]
    fn session_payloads_match_current_wire_shape() {
        let follow = session_follow_args("s1", true);
        assert_eq!(follow["request"]["address"]["kind"], "session");
        assert_eq!(follow["request"]["address"]["sessionId"], "s1");
        assert_eq!(follow["request"]["activate"], true);
        assert_eq!(follow["request"]["assistantStream"], true);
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
        match client.session_search("dsh".into()) {
            Ok(search) => {
                let search_value: Value =
                    serde_json::from_str(&search).expect("invalid session search JSON");
                eprintln!(
                    "live session/search ok: items={}",
                    search_value["items"].as_array().map(Vec::len).unwrap_or(0)
                );
            }
            Err(error) => {
                eprintln!("live session/search unavailable: {error}");
            }
        }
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
            let live_events = client.events_stream().expect("$events open failed");
            let ready = loop {
                match live_events.next(5_000) {
                    DshStreamEvent::Item { value_json } => {
                        let frame: Value = serde_json::from_str(&value_json).expect("invalid events frame");
                        if frame["type"] == "ready" {
                            break true;
                        }
                    }
                    DshStreamEvent::End | DshStreamEvent::Closed | DshStreamEvent::Timeout => break false,
                    DshStreamEvent::Error { code, message } => {
                        panic!("$events error: {code}: {message}");
                    }
                }
            };
            eprintln!("live $events ready={ready}");
            let stream = client
                .session_follow(session_id.to_string(), false)
                .expect("session/follow open failed");
            let mut items_seen = 0;
            loop {
                match stream.next(5_000) {
                    DshStreamEvent::Item { .. } => {
                        items_seen += 1;
                        if items_seen >= 1 {
                            break;
                        }
                    }
                    DshStreamEvent::End | DshStreamEvent::Closed => break,
                    DshStreamEvent::Error { code, message } => {
                        panic!("session/follow error: {code}: {message}");
                    }
                    DshStreamEvent::Timeout => {
                        eprintln!("live session/follow: no frame within timeout");
                        break;
                    }
                }
            }
            eprintln!("live session/follow ok: items={items_seen}");
            stream.shutdown();
            let _ = client.session_list().expect("session/list after follow cancel failed");
            live_events.shutdown();
            let _ = client.session_list().expect("session/list after all streams cancelled failed");
            eprintln!("live shared mux + cancel kept API peer cookie valid");
        }
    }

    #[test]
    #[ignore = "requires a live dsh web server; set DSH_LIVE_BASE and DSH_LIVE_TOKEN (optional DSH_LIVE_AUDIT_DIR)"]
    fn live_workspace_watch_and_office_smoke() {
        let base = std::env::var("DSH_LIVE_BASE").expect("DSH_LIVE_BASE not set");
        let token = std::env::var("DSH_LIVE_TOKEN").expect("DSH_LIVE_TOKEN not set");
        let client = DshClient::connect(base, token, "answer".into()).expect("connect failed");
        let workspace = match std::env::var("DSH_LIVE_AUDIT_DIR") {
            Ok(dir) => PathBuf::from(dir),
            Err(_) => std::env::temp_dir().join(format!("dsh-live-audit-{}", uuid::Uuid::new_v4())),
        };
        std::fs::create_dir_all(&workspace).unwrap();
        std::fs::write(workspace.join("watch.txt"), "one\n").unwrap();
        let created = client
            .session_create(Some(workspace.to_string_lossy().to_string()), None, None)
            .expect("session/create failed");
        let created_value: Value = serde_json::from_str(&created).expect("invalid session/create JSON");
        let session_id = created_value["sessionId"]
            .as_str()
            .expect("session/create missing sessionId")
            .to_string();
        eprintln!("live session/create ok: {session_id}");
        let listed = client
            .workspace_files_list(session_id.clone(), workspace.to_string_lossy().to_string())
            .expect("workspaceFiles/list failed");
        eprintln!("live workspaceFiles/list ok: {}", listed.len());

        let watch = client
            .open_stream(
                "workspaceFiles/changes".into(),
                json!({
                    "workspaceFileScopeId": session_id,
                    "path": workspace.to_string_lossy().to_string(),
                })
                .to_string(),
            )
            .expect("workspaceFiles/changes open failed");
        let mut ready = false;
        let mut changed = false;
        let mut modified = false;
        let deadline = Instant::now() + Duration::from_secs(8);
        while Instant::now() < deadline && !(ready && changed) {
            match watch.next(500) {
                DshStreamEvent::Item { value_json } => {
                    eprintln!("live watch frame: {value_json}");
                    let frame: Value = serde_json::from_str(&value_json).expect("invalid watch JSON");
                    let kind = frame
                        .get("kind")
                        .or_else(|| frame.get("type"))
                        .and_then(Value::as_str)
                        .unwrap_or("");
                    if kind == "ready" {
                        ready = true;
                        if !modified {
                            std::fs::write(workspace.join("watch.txt"), "two\n").unwrap();
                            modified = true;
                        }
                    } else if kind == "change" {
                        changed = true;
                    }
                }
                DshStreamEvent::Timeout => {
                    if ready && !modified {
                        std::fs::write(workspace.join("watch.txt"), "two\n").unwrap();
                        modified = true;
                    }
                }
                DshStreamEvent::Error { code, message } => {
                    panic!("watch error: {code}: {message}");
                }
                DshStreamEvent::End | DshStreamEvent::Closed => {
                    eprintln!("live watch ended early");
                    break;
                }
            }
        }
        watch.shutdown();
        eprintln!("live watch ready={ready} changed={changed}");
        assert!(ready, "workspaceFiles/changes did not emit ready");
        assert!(changed, "workspaceFiles/changes did not emit change after write");

        let error = client.changes_summary(session_id.clone(), 1).unwrap_err();
        eprintln!("live changes.summary missing: {error}");
        assert!(error.to_string().contains("404"), "expected 404, got {error}");

        let docx = workspace.join("audit.docx");
        if docx.exists() {
            let dest = workspace.join("audit-preview.pdf");
            match client.office_render(
                session_id.clone(),
                "audit.docx".into(),
                "foreground".into(),
                dest.to_string_lossy().to_string(),
            ) {
                Ok(meta) => {
                    let pdf = std::fs::read(&dest).expect("read rendered PDF failed");
                    assert!(pdf.starts_with(b"%PDF"), "rendered attachment is not a PDF");
                    eprintln!("live officeKit/render ok: pdf_bytes={} meta={meta}", pdf.len());
                }
                Err(error) => panic!("officeKit/render failed: {error}"),
            }
        } else {
            eprintln!("live officeKit/render skipped: no audit.docx in workspace");
        }
    }

    #[test]
    #[ignore = "requires a live dsh web server with a recorded workspace/changes event; set DSH_LIVE_BASE, DSH_LIVE_TOKEN, DSH_LIVE_SESSION_ID, DSH_LIVE_CHANGES_SEQ"]
    fn live_changes_review_smoke() {
        let base = std::env::var("DSH_LIVE_BASE").expect("DSH_LIVE_BASE not set");
        let token = std::env::var("DSH_LIVE_TOKEN").expect("DSH_LIVE_TOKEN not set");
        let session = std::env::var("DSH_LIVE_SESSION_ID").expect("DSH_LIVE_SESSION_ID not set");
        let seq: i64 = std::env::var("DSH_LIVE_CHANGES_SEQ")
            .expect("DSH_LIVE_CHANGES_SEQ not set")
            .parse()
            .expect("DSH_LIVE_CHANGES_SEQ is not an integer");
        let client = DshClient::connect(base, token, "answer".into()).expect("connect failed");
        let summary = client.changes_summary(session.clone(), seq).expect("changes.summary failed");
        let summary_value: Value = serde_json::from_str(&summary).expect("invalid changes.summary JSON");
        let files = summary_value["files"].as_array().expect("changes.summary missing files");
        assert!(!files.is_empty(), "changes.summary returned no files");
        let first = &files[0];
        let path = first["path"].as_str().expect("summary file missing path");
        let display = first["display"].as_str().expect("summary file missing display");
        assert!(!path.is_empty() && !display.is_empty());
        assert_eq!(summary_value["turn"], 1);
        assert!(summary_value["total"].as_i64().unwrap_or(0) >= 1);

        let diff = client.changes_diff(session, seq, 0).expect("changes.diff failed");
        let diff_value: Value = serde_json::from_str(&diff).expect("invalid changes.diff JSON");
        assert_eq!(diff_value["kind"], "text");
        assert_eq!(diff_value["path"], first["path"]);
        let hunks = diff_value["hunks"].as_array().expect("changes.diff missing hunks");
        assert!(!hunks.is_empty(), "changes.diff returned no hunks");
        let lines = hunks[0]["lines"].as_array().expect("hunk missing lines");
        assert!(lines.iter().any(|line| line.as_str().is_some_and(|text| text.starts_with('+'))));
        eprintln!("live changes.summary ok: files={} summary={summary}", files.len());
        eprintln!("live changes.diff ok: hunks={} diff={diff}", hunks.len());
    }

    #[test]
    fn session_state_rename_fork_args_match_wire_shape() {
        let state = session_state_args("s1");
        assert_eq!(state["request"]["sessionId"], "s1");
        let rename = session_rename_args("s1", "New title").unwrap();
        assert_eq!(rename["request"]["sessionId"], "s1");
        assert_eq!(rename["request"]["title"], "New title");
        assert!(session_rename_args("s1", "   ").is_err());
        let fork = session_fork_args("s1", Some(12), Some(false), Some("side")).unwrap();
        assert_eq!(fork["request"]["sessionId"], "s1");
        assert_eq!(fork["request"]["atSeq"], 12);
        assert_eq!(fork["request"]["allowMigration"], false);
        assert_eq!(fork["request"]["origin"], "side");
        let plain = session_fork_args("s1", None, None, None).unwrap();
        assert!(plain["request"].get("atSeq").is_none());
        assert!(session_fork_args("s1", None, None, Some("bad")).is_err());
    }
    #[test]
    fn session_search_args_match_wire_shape() {
        let args = session_search_args("needle").unwrap();
        assert_eq!(args["request"]["query"], "needle");
        assert!(session_search_args("   ").is_err());
    }
    #[test]
    fn file_upload_args_match_wire_shape() {
        let args = file_upload_args("s1", "aGVsbG8=", Some("notes.txt")).unwrap();
        assert_eq!(args["agentId"], "s1");
        assert_eq!(args["request"]["data"], "aGVsbG8=");
        assert_eq!(args["request"]["name"], "notes.txt");
        let unnamed = file_upload_args("s1", "aGVsbG8=", Some("  ")).unwrap();
        assert!(unnamed["request"].get("name").is_none());
        assert!(file_upload_args("  ", "aGVsbG8=", None).is_err());
        assert!(file_upload_args("s1", "", None).is_err());
    }
    #[test]
    fn prompt_content_accepts_text_and_image_parts() {
        let args = session_prompt_content_args(
            "s1",
            r#"[{"type":"text","text":"hi"},{"type":"image","mediaType":"image/png","data":"aGVsbG8=","name":"a.png"}]"#,
            "queue",
        )
        .unwrap();
        assert_eq!(args["request"]["sessionId"], "s1");
        assert_eq!(args["request"]["mode"], "queue");
        assert!(args["request"]["requestId"].as_str().is_some());
        assert_eq!(args["request"]["content"][0]["type"], "text");
        assert_eq!(args["request"]["content"][1]["mediaType"], "image/png");
        assert_eq!(args["request"]["content"][1]["data"], "aGVsbG8=");
        assert!(session_prompt_content_args("s1", "[]", "queue").is_err());
        assert!(session_prompt_content_args("s1", r#"[{"type":"text","text":"  "}]"#, "queue").is_err());
        assert!(session_prompt_content_args(
            "s1",
            r#"[{"type":"image","mediaType":"image/tiff","data":"x"}]"#,
            "queue",
        )
        .is_err());
        assert!(session_prompt_content_args(
            "s1",
            r#"[{"type":"image","mediaType":"image/png","data":""}]"#,
            "queue",
        )
        .is_err());
        assert!(session_prompt_content_args("s1", "not-json", "queue").is_err());
        assert!(session_prompt_content_args("s1", r#"[{"type":"text","text":"hi"}]"#, "bad").is_err());
    }
    #[test]
    fn session_attachment_args_validate_reference() {
        let args = session_attachment_args(
            "s1",
            r#"{"attachmentId":"a1","mediaType":"image/png","bytes":12,"width":4,"height":3}"#,
        )
        .unwrap();
        assert_eq!(args["request"]["sessionId"], "s1");
        assert_eq!(args["request"]["attachment"]["attachmentId"], "a1");
        assert_eq!(args["request"]["attachment"]["mediaType"], "image/png");
        assert!(session_attachment_args("s1", "not-json").is_err());
        assert!(session_attachment_args("s1", "[]").is_err());
        assert!(session_attachment_args("s1", r#"{"mediaType":"image/png"}"#).is_err());
        assert!(session_attachment_args("s1", r#"{"attachmentId":""}"#).is_err());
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
    fn raw_client(base: String) -> DshClient {
        let runtime = Arc::new(Runtime::new().unwrap());
        let client = runtime.block_on(async { Client::new() });
        DshClient {
            inner: Mutex::new(Inner {
                base,
                cookie: "dsh-auth-test=abc".into(),
                client,
                runtime,
                mux: None,
            }),
            closed: AtomicBool::new(false),
        }
    }

    #[test]
    fn download_streams_with_cap_and_cleans_temp_files() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            for (status, body) in [(200u16, "x".repeat(2048)), (200u16, "hello world".to_string())] {
                let (mut stream, _) = listener.accept().unwrap();
                let (headers, _) = read_request(&mut stream);
                assert!(headers.starts_with("GET /api/file?"), "{headers}");
                respond(&mut stream, status, "Content-Type: application/octet-stream\r\n", &body);
            }
        });
        let client = raw_client(format!("http://127.0.0.1:{port}"));
        let dir = std::env::temp_dir().join(format!("dsh-download-test-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let dest = dir.join("file.bin");

        let error = client
            .download_file("/remote".into(), String::new(), dest.to_string_lossy().to_string(), 1024)
            .unwrap_err();
        assert!(error.to_string().contains("exceeds 1024 bytes"), "{error}");
        assert!(!dest.exists());
        let leftovers: Vec<_> = std::fs::read_dir(&dir)
            .unwrap()
            .filter_map(|entry| entry.ok())
            .map(|entry| entry.file_name().to_string_lossy().to_string())
            .filter(|name| name.contains(".part."))
            .collect();
        assert!(leftovers.is_empty(), "temp files leaked: {leftovers:?}");

        let receipt = client
            .download_file("/remote".into(), String::new(), dest.to_string_lossy().to_string(), 64)
            .unwrap();
        let receipt: Value = serde_json::from_str(&receipt).unwrap();
        assert_eq!(receipt["bytes"], 11);
        assert_eq!(receipt["contentType"], "application/octet-stream");
        assert_eq!(std::fs::read_to_string(&dest).unwrap(), "hello world");
        let leftovers: Vec<_> = std::fs::read_dir(&dir)
            .unwrap()
            .filter_map(|entry| entry.ok())
            .map(|entry| entry.file_name().to_string_lossy().to_string())
            .filter(|name| name.contains(".part."))
            .collect();
        assert!(leftovers.is_empty(), "temp files leaked: {leftovers:?}");
        std::fs::remove_dir_all(&dir).unwrap();
        server.join().unwrap();
    }

    #[test]
    fn changes_routes_authenticate_with_cookie_and_query() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            let cases = [
                (200u16, "{\"turn\":1}", "/api/changes.summary?sessionId=s1&seq=12"),
                (200u16, "{\"kind\":\"binary\"}", "/api/changes.diff?sessionId=s1&seq=12&index=3"),
                (404u16, "not found", "/api/changes.diff?sessionId=s1&seq=12&index=9"),
            ];
            for (status, body, path) in cases {
                let (mut stream, _) = listener.accept().unwrap();
                let (headers, _) = read_request(&mut stream);
                assert!(headers.starts_with(&format!("GET {path} HTTP/1.1")), "{headers}");
                assert!(headers.to_lowercase().contains("cookie: dsh-auth-test=abc"), "{headers}");
                respond(&mut stream, status, "Content-Type: application/json\r\n", body);
            }
        });
        let client = raw_client(format!("http://127.0.0.1:{port}"));
        let summary = client.changes_summary("s1".into(), 12).unwrap();
        assert_eq!(summary, "{\"turn\":1}");
        let diff = client.changes_diff("s1".into(), 12, 3).unwrap();
        assert_eq!(diff, "{\"kind\":\"binary\"}");
        let error = client.changes_diff("s1".into(), 12, 9).unwrap_err();
        assert!(error.to_string().contains("HTTP 404"), "{error}");
        assert!(client.changes_summary(" ".into(), 1).is_err());
        assert!(client.changes_diff("s1".into(), -1, 0).is_err());
        assert!(client.changes_diff("s1".into(), 1, -1).is_err());
        server.join().unwrap();
    }

    #[test]
    fn office_render_reads_multipart_binary_and_errors() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            // First request: multipart response with a binary PDF attachment.
            let (mut stream, _) = listener.accept().unwrap();
            let (headers, body) = read_request(&mut stream);
            assert!(headers.starts_with("POST /api/officeKit/render HTTP/1.1"), "{headers}");
            assert!(headers.to_lowercase().contains("cookie: dsh-auth-test=abc"), "{headers}");
            let request: Value = serde_json::from_str(&body).unwrap();
            assert_eq!(request["type"], "client-request");
            assert_eq!(request["method"], "officeKit/render");
            assert_eq!(request["payload"]["args"]["workspaceFileScopeId"], "s1");
            assert_eq!(request["payload"]["args"]["path"], "docs/a.docx");
            assert_eq!(request["payload"]["args"]["priority"], "foreground");
            let rpc_id = request["rpcId"].as_str().unwrap();
            let pdf = b"%PDF-1.4\nhello-pdf-bytes\n";
            let boundary = "test-boundary-7f3a";
            let metadata = json!({
                "type": "server-response",
                "rpcId": rpc_id,
                "result": {
                    "ok": true,
                    "value": {
                        "missingFonts": ["F"],
                        "generation": "g1",
                        "offset": 0,
                        "data": null,
                        "eof": true,
                        "absolutePath": "/tmp/a.pdf",
                        "version": "v1",
                        "bytes": pdf.len()
                    }
                },
                "attachments": [{"path": ["data"], "codec": "bytes", "part": "bytes-0"}]
            });
            let mut multipart_body = Vec::new();
            multipart_body.extend_from_slice(
                format!("--{boundary}\r\nContent-Disposition: form-data; name=\"bytes-0\"; filename=\"blob\"\r\nContent-Type: application/octet-stream\r\n\r\n").as_bytes(),
            );
            multipart_body.extend_from_slice(pdf);
            multipart_body.extend_from_slice(
                format!("\r\n--{boundary}\r\nContent-Disposition: form-data; name=\"metadata\"\r\n\r\n{metadata}\r\n--{boundary}--\r\n").as_bytes(),
            );
            let head = format!(
                "HTTP/1.1 200 OK\r\nContent-Type: multipart/form-data; boundary={boundary}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                multipart_body.len()
            );
            stream.write_all(head.as_bytes()).unwrap();
            stream.write_all(&multipart_body).unwrap();

            // Second request: Remote error envelope.
            let (mut stream, _) = listener.accept().unwrap();
            let (headers, body) = read_request(&mut stream);
            assert!(headers.starts_with("POST /api/officeKit/render HTTP/1.1"), "{headers}");
            let request: Value = serde_json::from_str(&body).unwrap();
            let rpc_id = request["rpcId"].as_str().unwrap();
            let envelope = json!({
                "type": "server-response",
                "rpcId": rpc_id,
                "result": {
                    "ok": false,
                    "error": {"code": "document-render/failed", "message": "convert failed", "details": {"reason": "unavailable"}}
                }
            });
            respond(&mut stream, 200, "Content-Type: application/json\r\n", &envelope.to_string());
        });
        let client = raw_client(format!("http://127.0.0.1:{port}"));
        let dir = std::env::temp_dir().join(format!("dsh-office-test-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        let dest = dir.join("preview.pdf");
        let value = client
            .office_render("s1".into(), "docs/a.docx".into(), "foreground".into(), dest.to_string_lossy().to_string())
            .unwrap();
        let value: Value = serde_json::from_str(&value).unwrap();
        assert_eq!(value["missingFonts"][0], "F");
        assert_eq!(std::fs::read(&dest).unwrap(), b"%PDF-1.4\nhello-pdf-bytes\n");
        let missing_dest = dir.join("failed.pdf");
        let error = client
            .office_render("s1".into(), "docs/a.docx".into(), "foreground".into(), missing_dest.to_string_lossy().to_string())
            .unwrap_err();
        assert!(error.to_string().contains("document-render/failed"), "{error}");
        assert!(!missing_dest.exists());
        assert!(client
            .office_render("s1".into(), "docs/a.docx".into(), "fast".into(), dir.join("x.pdf").to_string_lossy().to_string())
            .is_err());
        std::fs::remove_dir_all(&dir).unwrap();
        server.join().unwrap();
    }

    #[test]
    fn download_temp_paths_are_unique_siblings() {
        let dest = PathBuf::from("/tmp/dsh-download-target.bin");
        let first = download_temp_path(&dest);
        let second = download_temp_path(&dest);
        assert_ne!(first, second);
        assert_eq!(first.parent(), dest.parent());
        assert!(first.file_name().unwrap().to_string_lossy().starts_with("dsh-download-target.bin.part."));
    }

    #[test]
    fn open_stream_reconnects_after_dead_mux() {
        use tokio::net::TcpListener as AsyncListener;
        use tokio_tungstenite::accept_async;

        let server_runtime = Runtime::new().unwrap();
        let listener = server_runtime.block_on(async { AsyncListener::bind("127.0.0.1:0").await.unwrap() });
        let addr = listener.local_addr().unwrap();
        let server = std::thread::spawn(move || {
            server_runtime.block_on(async move {
                for round in 0..2u32 {
                    let (tcp, _) = listener.accept().await.unwrap();
                    let mut ws = accept_async(tcp).await.unwrap();
                    let msg = ws.next().await.unwrap().unwrap();
                    let open: Value = serde_json::from_str(msg.to_text().unwrap()).unwrap();
                    assert_eq!(open["endpoint"], "$events");
                    let sid = open["streamId"].as_str().unwrap().to_string();
                    if round == 0 {
                        let end = json!({"type":"end","streamId":sid});
                        ws.send(Message::Text(end.to_string().into())).await.unwrap();
                    } else {
                        let item = json!({"type":"item","streamId":sid,"value":{"revived":true}});
                        ws.send(Message::Text(item.to_string().into())).await.unwrap();
                        let end = json!({"type":"end","streamId":sid});
                        ws.send(Message::Text(end.to_string().into())).await.unwrap();
                    }
                    let _ = ws.close(None).await;
                }
            });
        });
        let client = raw_client(format!("http://{addr}"));
        let first = client.open_stream("$events".into(), "{}".into()).unwrap();
        assert!(matches!(first.next(5_000), DshStreamEvent::End));
        assert!(matches!(first.next(10), DshStreamEvent::Closed));
        assert!(first.send_item("{}".into()).is_err());

        let deadline = std::time::Instant::now() + Duration::from_secs(3);
        while client.live_mux().is_some() && std::time::Instant::now() < deadline {
            std::thread::sleep(Duration::from_millis(10));
        }
        assert!(client.live_mux().is_none(), "dead mux was not observed as dead");

        let second = client.open_stream("$events".into(), "{}".into()).unwrap();
        match second.next(5_000) {
            DshStreamEvent::Item { value_json } => {
                assert_eq!(serde_json::from_str::<Value>(&value_json).unwrap()["revived"], true);
            }
            other => panic!("expected item from reconnected mux, got {other:?}"),
        }
        assert!(matches!(second.next(5_000), DshStreamEvent::End));
        first.shutdown();
        second.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn stream_next_distinguishes_timeout_and_closed() {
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
                let _ = tokio::time::timeout(Duration::from_secs(2), ws.next()).await;
                let _ = ws.close(None).await;
            });
        });
        let client = raw_client(format!("http://{addr}"));
        let stream = client.open_stream("$events".into(), "{}".into()).unwrap();
        assert!(matches!(stream.next(20), DshStreamEvent::Timeout));
        stream.shutdown();
        assert!(matches!(stream.next(10), DshStreamEvent::Closed));
        assert!(matches!(stream.next(10), DshStreamEvent::Closed));
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn concurrent_rpc_calls_do_not_serialize_on_client_lock() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let saw_second_before_first_replied = Arc::new(AtomicBool::new(false));
        let flag = saw_second_before_first_replied.clone();
        let server = std::thread::spawn(move || {
            let (gate_tx, gate_rx) = std::sync::mpsc::channel::<()>();
            let (mut first_stream, _) = listener.accept().unwrap();
            let (first_headers, first_body) = read_request(&mut first_stream);
            assert!(first_headers.starts_with("POST /api/slow/one"), "{first_headers}");
            let flag_for_first = flag.clone();
            let first = std::thread::spawn(move || {
                let request: Value = serde_json::from_str(&first_body).unwrap();
                let rpc_id = request["rpcId"].as_str().unwrap().to_string();
                let woke = gate_rx.recv_timeout(Duration::from_millis(1200)).is_ok();
                if woke {
                    flag_for_first.store(true, Ordering::SeqCst);
                }
                let reply = json!({"type":"server-response","rpcId":rpc_id,"result":{"ok":true,"value":{"woke":woke}}});
                respond(&mut first_stream, 200, "Content-Type: application/json\r\n", &reply.to_string());
            });
            let (mut second_stream, _) = listener.accept().unwrap();
            let (second_headers, second_body) = read_request(&mut second_stream);
            assert!(second_headers.starts_with("POST /api/fast/two"), "{second_headers}");
            let _ = gate_tx.send(());
            let request: Value = serde_json::from_str(&second_body).unwrap();
            let rpc_id = request["rpcId"].as_str().unwrap().to_string();
            let reply = json!({"type":"server-response","rpcId":rpc_id,"result":{"ok":true,"value":{"fast":true}}});
            respond(&mut second_stream, 200, "Content-Type: application/json\r\n", &reply.to_string());
            first.join().unwrap();
        });
        let client = Arc::new(raw_client(format!("http://127.0.0.1:{port}")));
        let first_client = client.clone();
        let first = std::thread::spawn(move || first_client.rpc("slow/one".into(), "{}".into()));
        std::thread::sleep(Duration::from_millis(40));
        let second_client = client.clone();
        let second = std::thread::spawn(move || second_client.rpc("fast/two".into(), "{}".into()));
        let first_value: Value = serde_json::from_str(&first.join().unwrap().unwrap()).unwrap();
        let second_value: Value = serde_json::from_str(&second.join().unwrap().unwrap()).unwrap();
        assert_eq!(second_value["fast"], true);
        assert_eq!(first_value["woke"], true);
        assert!(saw_second_before_first_replied.load(Ordering::SeqCst));
        server.join().unwrap();
    }

    #[test]
    fn rpc_envelope_returns_remote_error_without_string_throwing() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            let (_, body) = read_request(&mut stream);
            let request: Value = serde_json::from_str(&body).unwrap();
            let rpc_id = request["rpcId"].as_str().unwrap();
            let reply = json!({"type":"server-response","rpcId":rpc_id,"result":{"ok":false,"error":{"code":"session/conflict","message":"busy"}}});
            respond(&mut stream, 200, "Content-Type: application/json\r\n", &reply.to_string());
        });
        let client = raw_client(format!("http://127.0.0.1:{port}"));
        let envelope = client.rpc_envelope("session/rename".into(), "{}".into()).unwrap();
        let parsed: Value = serde_json::from_str(&envelope).unwrap();
        assert_eq!(parsed["ok"], false);
        assert_eq!(parsed["error"]["code"], "session/conflict");
        server.join().unwrap();
    }

    #[test]
    fn token_rejected_forbidden_is_typed() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            let _ = read_request(&mut stream);
            respond(&mut stream, 403, "", "forbidden");
        });
        let error = DshClient::connect(format!("http://127.0.0.1:{port}"), "bad".into(), "answer".into())
            .err()
            .unwrap();
        assert!(matches!(&error, DshError::Forbidden { .. }), "{error:?}");
        assert!(error.to_string().contains("HTTP 403"), "{error}");
        server.join().unwrap();
    }

    #[test]
    fn rpc_http_and_remote_errors_are_typed_with_legacy_messages() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            // connect
            let (mut stream, _) = listener.accept().unwrap();
            let (headers, _) = read_request(&mut stream);
            assert!(headers.starts_with("GET /connect?"), "{headers}");
            respond(&mut stream, 302, "Set-Cookie: dsh-auth-test=abc; Path=/\r\n", "");
            // RPC -> 401
            let (mut stream, _) = listener.accept().unwrap();
            let (_, _) = read_request(&mut stream);
            respond(&mut stream, 401, "", "unauthorized");
            // RPC -> envelope ok:false
            let (mut stream, _) = listener.accept().unwrap();
            let (_, body) = read_request(&mut stream);
            let request: Value = serde_json::from_str(&body).unwrap();
            let rpc_id = request["rpcId"].as_str().unwrap();
            let reply = json!({"type":"server-response","rpcId":rpc_id,"result":{"ok":false,"error":{"code":"session/conflict","message":"busy"}}});
            respond(&mut stream, 200, "Content-Type: application/json\r\n", &reply.to_string());
        });
        let client = DshClient::connect(format!("http://127.0.0.1:{port}"), "secret".into(), "answer".into()).unwrap();
        let unauthorized = client.rpc("session/list".into(), "{}".into()).unwrap_err();
        assert!(matches!(&unauthorized, DshError::Unauthorized { .. }), "{unauthorized:?}");
        assert!(unauthorized.to_string().contains("RPC HTTP 401"), "{unauthorized}");
        let remote = client.rpc("session/rename".into(), "{}".into()).unwrap_err();
        assert!(matches!(&remote, DshError::Remote { code, detail } if code == "session/conflict" && detail == "busy"), "{remote:?}");
        assert_eq!(remote.to_string(), "session/conflict: busy");
        server.join().unwrap();
    }

    #[test]
    fn slow_stream_consumer_backpressure_preserves_stream_and_events() {
        let streams: StreamRegistry = Arc::new(Mutex::new(HashMap::new()));
        let (tx, rx) = mpsc::sync_channel::<DshStreamEvent>(1);
        streams.lock().unwrap().insert("s1".into(), tx);
        let runtime = Runtime::new().unwrap();
        let streams_for_task = streams.clone();
        let task = runtime.spawn(async move {
            let first = deliver_stream_event(
                &streams_for_task,
                "s1",
                DshStreamEvent::Item { value_json: "1".into() },
            )
            .await;
            let second = deliver_stream_event(
                &streams_for_task,
                "s1",
                DshStreamEvent::Item { value_json: "2".into() },
            )
            .await;
            (first, second)
        });
        // Queue capacity is 1: the first item fills it and the second delivery must wait,
        // NOT remove the stream (the old behavior caused reconnect/baseline flicker).
        match rx.recv_timeout(Duration::from_secs(2)) {
            Ok(DshStreamEvent::Item { value_json }) => assert_eq!(value_json, "1"),
            other => panic!("expected first queued item, got {other:?}"),
        }
        match rx.recv_timeout(Duration::from_secs(2)) {
            Ok(DshStreamEvent::Item { value_json }) => assert_eq!(value_json, "2"),
            other => panic!("expected second item after backpressure, got {other:?}"),
        }
        assert_eq!(runtime.block_on(task).unwrap(), (true, true));
        assert!(streams.lock().unwrap().contains_key("s1"));
        assert!(!runtime.block_on(deliver_stream_event(&streams, "missing", DshStreamEvent::End)));
    }

    #[test]
    fn burst_stream_backpressure_preserves_order_without_disconnect() {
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
                let sid = open["streamId"].as_str().unwrap().to_string();
                for n in 0..600u32 {
                    let item = json!({"type":"item","streamId":sid,"value":{"n":n}});
                    ws.send(Message::Text(item.to_string().into())).await.unwrap();
                }
                let end = json!({"type":"end","streamId":sid});
                ws.send(Message::Text(end.to_string().into())).await.unwrap();
                let _ = ws.close(None).await;
            });
        });
        let client = raw_client(format!("http://{addr}"));
        let stream = client
            .open_stream(
                "session/follow".into(),
                session_follow_args("s1", true).to_string(),
            )
            .unwrap();
        // Let the producer overrun the 256-event queue before the consumer starts reading.
        std::thread::sleep(Duration::from_millis(200));
        let mut received = 0u32;
        loop {
            match stream.next(5_000) {
                DshStreamEvent::Item { value_json } => {
                    let value: Value = serde_json::from_str(&value_json).unwrap();
                    assert_eq!(value["n"], received);
                    received += 1;
                }
                DshStreamEvent::Timeout => continue,
                DshStreamEvent::End => break,
                other => panic!("burst stream must preserve order and stay open, got {other:?}"),
            }
        }
        assert_eq!(received, 600);
        stream.shutdown();
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn mux_heartbeat_ping_keeps_idle_mux_alive() {
        use tokio::net::TcpListener as AsyncListener;
        use tokio_tungstenite::accept_async;

        let server_runtime = Runtime::new().unwrap();
        let listener = server_runtime.block_on(async { AsyncListener::bind("127.0.0.1:0").await.unwrap() });
        let addr = listener.local_addr().unwrap();
        let saw_ping = Arc::new(AtomicBool::new(false));
        let saw_ping_for_server = saw_ping.clone();
        let server = std::thread::spawn(move || {
            server_runtime.block_on(async move {
                let (tcp, _) = listener.accept().await.unwrap();
                let mut ws = accept_async(tcp).await.unwrap();
                let deadline = tokio::time::Instant::now() + Duration::from_secs(3);
                loop {
                    let remaining = deadline.saturating_duration_since(tokio::time::Instant::now());
                    if remaining.is_zero() {
                        break;
                    }
                    match tokio::time::timeout(remaining, ws.next()).await {
                        Ok(Some(Ok(Message::Ping(payload)))) => {
                            saw_ping_for_server.store(true, Ordering::SeqCst);
                            let _ = ws.send(Message::Pong(payload)).await;
                        }
                        Ok(Some(Ok(Message::Close(_)))) | Ok(None) | Err(_) => break,
                        Ok(Some(Ok(_))) => {}
                        Ok(Some(Err(_))) => break,
                    }
                }
                let _ = ws.close(None).await;
            });
        });
        let runtime = Runtime::new().unwrap();
        let mux = runtime
            .block_on(connect_mux_with(
                &format!("http://{addr}"),
                "dsh-auth-test=abc",
                Duration::from_millis(25),
                Duration::from_millis(250),
                Duration::from_millis(20),
            ))
            .unwrap();
        for _ in 0..12 {
            std::thread::sleep(Duration::from_millis(30));
            if !mux.alive.load(Ordering::SeqCst) {
                break;
            }
        }
        assert!(mux.alive.load(Ordering::SeqCst), "Pong replies should keep an idle mux alive");
        assert!(saw_ping.load(Ordering::SeqCst), "expected at least one Ping frame");
        let _ = mux.ws_tx.send(Message::Close(None));
        let deadline = Instant::now() + Duration::from_millis(500);
        while mux.alive.load(Ordering::SeqCst) && Instant::now() < deadline {
            std::thread::sleep(Duration::from_millis(10));
        }
        drop(mux);
        server.join().unwrap();
        drop(runtime);
    }

    #[test]
    fn mux_heartbeat_watchdog_fails_silent_mux_and_streams() {
        use tokio::net::TcpListener as AsyncListener;
        use tokio_tungstenite::accept_async;

        let server_runtime = Runtime::new().unwrap();
        let listener = server_runtime.block_on(async { AsyncListener::bind("127.0.0.1:0").await.unwrap() });
        let addr = listener.local_addr().unwrap();
        let server = std::thread::spawn(move || {
            server_runtime.block_on(async move {
                let (tcp, _) = listener.accept().await.unwrap();
                let ws = accept_async(tcp).await.unwrap();
                // Deliberately do not read/answer pings: a silent peer must trip the watchdog.
                tokio::time::sleep(Duration::from_millis(300)).await;
                drop(ws);
            });
        });
        let runtime = Runtime::new().unwrap();
        let mux = runtime
            .block_on(connect_mux_with(
                &format!("http://{addr}"),
                "dsh-auth-test=abc",
                Duration::from_millis(15),
                Duration::from_millis(80),
                Duration::from_millis(10),
            ))
            .unwrap();
        let (tx, rx) = mpsc::sync_channel::<DshStreamEvent>(4);
        mux.streams.lock().unwrap().insert("s1".into(), tx);
        let deadline = Instant::now() + Duration::from_secs(2);
        while mux.alive.load(Ordering::SeqCst) && Instant::now() < deadline {
            std::thread::sleep(Duration::from_millis(10));
        }
        assert!(!mux.alive.load(Ordering::SeqCst), "silent mux must be marked dead");
        match rx.recv_timeout(Duration::from_millis(300)) {
            Ok(DshStreamEvent::Error { code, message }) => {
                assert_eq!(code, "gateway/heartbeat");
                assert_eq!(message, "stream mux heartbeat timed out");
            }
            other => panic!("expected heartbeat error, got {other:?}"),
        }
        assert!(mux.streams.lock().unwrap().is_empty());
        server.join().unwrap();
        drop(mux);
        drop(runtime);
    }

    #[test]
    fn shutdown_fails_streams_and_rejects_future_calls() {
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
                // Wait for the client's Close frame (bounded so a regression cannot hang CI forever).
                let _ = tokio::time::timeout(Duration::from_secs(2), ws.next()).await;
                let _ = ws.close(None).await;
            });
        });
        let client = raw_client(format!("http://{addr}"));
        let stream = client.open_stream("$events".into(), "{}".into()).unwrap();
        client.shutdown();
        match stream.next(2_000) {
            DshStreamEvent::Error { code, message } => {
                assert_eq!(code, "gateway/transport");
                assert_eq!(message, "client shut down");
            }
            other => panic!("expected shutdown error, got {other:?}"),
        }
        assert!(matches!(stream.next(10), DshStreamEvent::Closed));
        let rpc_error = client.rpc("session/list".into(), "{}".into()).unwrap_err();
        assert!(rpc_error.to_string().contains("shut down"), "{rpc_error}");
        assert!(client.open_stream("$events".into(), "{}".into()).is_err());
        assert!(client
            .download_file("/remote".into(), String::new(), "/tmp/dsh-shutdown-test".into(), 0)
            .is_err());
        client.shutdown();
        assert!(client.live_mux().is_none());
        server.join().unwrap();
    }
    #[test]
    fn typed_api_validation_rejects_bad_arguments_before_network() {
        let client = raw_client("http://127.0.0.1:1".into());
        assert!(client.update_queue_item("".into(), "i".into(), "{}".into()).is_err());
        assert!(client.update_queue_item("s".into(), "i".into(), "[]".into()).is_err());
        assert!(client.session_projections(" ".into()).is_err());
        assert!(client.workspace_files_stat("s".into(), "".into()).is_err());
        assert!(client.workspace_files_read("s".into(), "p".into(), 0, 10).is_err());
        assert!(client.workspace_files_read("s".into(), "p".into(), 1, 0).is_err());
        assert!(client
            .workspace_files_search("s".into(), "q".into(), "{}".into(), false, true)
            .is_err());
        assert!(client.terminal_create("s".into(), "[]".into()).is_err());
        assert!(client.terminal_rename("s".into(), "t".into(), "  ".into()).is_err());
        assert!(client.terminal_watch("".into()).is_err());
        assert!(client.terminal_retain("s".into(), "".into()).is_err());
        assert!(client.terminal_attach("".into(), "t".into()).is_err());
        assert!(client.commands_execute("s".into(), "   ".into(), "[]".into()).is_err());
        assert!(client.commands_execute("s".into(), "/help".into(), "{}".into()).is_err());
        assert!(client.schedule_create("[]".into()).is_err());
        assert!(client.schedule_edit("not-json".into()).is_err());
        assert!(client.schedule_run("[]".into()).is_err());
        assert!(client.schedule_history("".into(), 20).is_err());
        assert!(client.schedule_history("id".into(), 0).is_err());
        assert!(client.workspace_archive_session(" ".into(), false).is_err());
        assert!(client.workspace_unarchive_session("".into()).is_err());
        assert!(client.workspace_pin_session("".into(), true).is_err());
        assert!(client.settings_mutate("".into(), "[]".into(), None).is_err());
        assert!(client.settings_mutate("ns".into(), "{}".into(), None).is_err());
        assert!(client.settings_update("ns".into(), "[]".into(), None).is_err());
        assert!(client.permission_presets_set("".into(), "p".into()).is_err());
        assert!(client.agent_presets_select("".into(), "p".into()).is_err());
        assert!(client.session_select_model("s".into(), "".into(), "m".into(), None).is_err());
        assert!(client.cot_translation_translate("" .into(), "t".into(), "zh".into(), "p".into()).is_err());
        assert!(client.job_list("".into()).is_err());
        assert!(client.job_follow("s".into(), "".into(), 0).is_err());
        assert!(client.job_follow("s".into(), "j".into(), -1).is_err());
        assert!(client.job_kill("".into(), "j".into()).is_err());
    }

    #[test]
    fn typed_workspace_archive_and_pin_round_trip() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            const CALLS: usize = 5;
            for _ in 0..CALLS {
                let (mut stream, _) = listener.accept().unwrap();
                let (_, body) = read_request(&mut stream);
                let request: Value = serde_json::from_str(&body).unwrap();
                let method = request["method"].as_str().unwrap();
                let rpc_id = request["rpcId"].as_str().unwrap();
                let args = &request["payload"]["args"];
                let result = match method {
                    "workspace/archiveSession" if args["request"].get("stopActivity").is_none() => {
                        assert_eq!(args["request"]["sessionId"], "s1");
                        json!({"ok":true,"value":{"archivedSessionIds":["s1"]}})
                    }
                    "workspace/archiveSession" => {
                        assert_eq!(args["request"]["stopActivity"], true);
                        json!({"ok":false,"error":{"code":"workspace/session-active","message":"active","details":{"activity":[]}}})
                    }
                    "workspace/unarchiveSession" => {
                        assert_eq!(args["request"]["sessionId"], "s1");
                        json!({"ok":true,"value":{"archivedSessionIds":[]}})
                    }
                    "workspace/pinSession" => {
                        assert_eq!(args["request"]["sessionId"], "s1");
                        json!({"ok":true,"value":{"pinnedSessionIds":["s1"]}})
                    }
                    "workspace/unpinSession" => {
                        assert_eq!(args["request"]["sessionId"], "s1");
                        json!({"ok":true,"value":{"pinnedSessionIds":[]}})
                    }
                    other => panic!("unexpected method {other}"),
                };
                let reply = json!({"type":"server-response","rpcId":rpc_id,"result":result});
                respond(&mut stream, 200, "Content-Type: application/json\r\n", &reply.to_string());
            }
        });
        let client = raw_client(format!("http://127.0.0.1:{port}"));
        let archived: Value = serde_json::from_str(&client.workspace_archive_session("s1".into(), false).unwrap()).unwrap();
        assert_eq!(archived["ok"], true);
        assert_eq!(archived["value"]["archivedSessionIds"], json!(["s1"]));
        let active: Value = serde_json::from_str(&client.workspace_archive_session("s1".into(), true).unwrap()).unwrap();
        assert_eq!(active["ok"], false);
        assert_eq!(active["error"]["code"], "workspace/session-active");
        let unarchived: Value = serde_json::from_str(&client.workspace_unarchive_session("s1".into()).unwrap()).unwrap();
        assert_eq!(unarchived["ok"], true);
        let pinned: Value = serde_json::from_str(&client.workspace_pin_session("s1".into(), true).unwrap()).unwrap();
        assert_eq!(pinned["value"]["pinnedSessionIds"], json!(["s1"]));
        let unpinned: Value = serde_json::from_str(&client.workspace_pin_session("s1".into(), false).unwrap()).unwrap();
        assert_eq!(unpinned["value"]["pinnedSessionIds"], json!([]));
        server.join().unwrap();
    }

    #[test]
    fn typed_settings_models_presets_cot_jobs_wire_round_trip() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            const CALLS: usize = 13;
            for _ in 0..CALLS {
                let (mut stream, _) = listener.accept().unwrap();
                let (_, body) = read_request(&mut stream);
                let request: Value = serde_json::from_str(&body).unwrap();
                let method = request["method"].as_str().unwrap();
                let rpc_id = request["rpcId"].as_str().unwrap();
                let args = &request["payload"]["args"];
                let result = match method {
                    "settings/describe" => {
                        assert!(args.is_object());
                        json!({"ok":true,"value":{"writable":true,"namespaces":[]}})
                    }
                    "settings/mutate" => {
                        assert_eq!(args["ns"], "ui-theme");
                        assert_eq!(args["ops"], json!([{"op":"set"}]));
                        assert_eq!(args["expectedRevision"], 7);
                        json!({"ok":true,"value":{"ns":"ui-theme","revision":8}})
                    }
                    "settings/update" => {
                        assert_eq!(args["ns"], "ui-theme");
                        assert_eq!(args["patch"]["preference"], "dark");
                        assert!(args.get("expectedRevision").is_none());
                        json!({"ok":true,"value":{"ns":"ui-theme","revision":9}})
                    }
                    "settings/openSettingsDocument" => json!({"ok":true,"value":true}),
                    "models/catalog" => json!({"ok":true,"value":{"groups":[]}}),
                    "permissionPresets/catalog" => json!({"ok":true,"value":{"options":[]}}),
                    "permissionPresets/set" => {
                        assert_eq!(args["request"]["sessionId"], "s1");
                        assert_eq!(args["request"]["preset"], "workspace-write");
                        json!({"ok":true,"value":{}})
                    }
                    "agentPresets/list" => json!({"ok":true,"value":{"presets":[]}}),
                    "agentPresets/select" => {
                        assert_eq!(args["agentId"], "s1");
                        assert_eq!(args["agentPreset"], "ptc");
                        json!({"ok":true,"value":{}})
                    }
                    "session/selectModel" => {
                        assert_eq!(args["request"]["sessionId"], "s1");
                        assert_eq!(args["request"]["provider"], "openai");
                        assert_eq!(args["request"]["model"], "gpt");
                        assert_eq!(args["request"]["reasoningEffort"], "high");
                        json!({"ok":true,"value":{}})
                    }
                    "cotTranslation/limits" => json!({"ok":true,"value":{"enabled":true}}),
                    "cotTranslation/translate" => {
                        assert_eq!(args["request"]["sessionId"], "s1");
                        assert_eq!(args["request"]["text"], "text");
                        assert_eq!(args["request"]["targetLanguage"], "zh");
                        assert_eq!(args["request"]["provider"], "prov");
                        json!({"ok":true,"value":{"translated":"译文"}})
                    }
                    "job/kill" => {
                        assert_eq!(args["request"]["sessionId"], "s1");
                        assert_eq!(args["request"]["jobId"], "j1");
                        json!({"ok":false,"error":{"code":"job/not-found","message":"gone","details":{}}})
                    }
                    other => panic!("unexpected typed method {other}"),
                };
                let reply = json!({"type":"server-response","rpcId":rpc_id,"result":result});
                respond(&mut stream, 200, "Content-Type: application/json\r\n", &reply.to_string());
            }
        });
        let client = raw_client(format!("http://127.0.0.1:{port}"));
        let describe: Value = serde_json::from_str(&client.settings_describe().unwrap()).unwrap();
        assert_eq!(describe["writable"], true);
        let mutated: Value = serde_json::from_str(&client.settings_mutate("ui-theme".into(), "[{\"op\":\"set\"}]".into(), Some(7)).unwrap()).unwrap();
        assert_eq!(mutated["revision"], 8);
        let updated: Value = serde_json::from_str(&client.settings_update("ui-theme".into(), "{\"preference\":\"dark\"}".into(), None).unwrap()).unwrap();
        assert_eq!(updated["revision"], 9);
        assert_eq!(client.settings_open_document().unwrap(), "true");
        let models: Value = serde_json::from_str(&client.models_catalog().unwrap()).unwrap();
        assert_eq!(models["groups"], json!([]));
        let permissions: Value = serde_json::from_str(&client.permission_presets_catalog().unwrap()).unwrap();
        assert_eq!(permissions["options"], json!([]));
        let _ = client.permission_presets_set("s1".into(), "workspace-write".into()).unwrap();
        let presets: Value = serde_json::from_str(&client.agent_presets_list().unwrap()).unwrap();
        assert_eq!(presets["presets"], json!([]));
        let _ = client.agent_presets_select("s1".into(), "ptc".into()).unwrap();
        let _ = client.session_select_model("s1".into(), "openai".into(), "gpt".into(), Some("high".into())).unwrap();
        let limits: Value = serde_json::from_str(&client.cot_translation_limits().unwrap()).unwrap();
        assert_eq!(limits["enabled"], true);
        let translated: Value = serde_json::from_str(&client.cot_translation_translate("s1".into(), "text".into(), "zh".into(), "prov".into()).unwrap()).unwrap();
        assert_eq!(translated["translated"], "译文");
        let killed: Value = serde_json::from_str(&client.job_kill("s1".into(), "j1".into()).unwrap()).unwrap();
        assert_eq!(killed["ok"], false);
        assert_eq!(killed["error"]["code"], "job/not-found");
        server.join().unwrap();
    }

    #[test]
    fn typed_job_streams_open_expected_endpoints_and_args() {
        use tokio::net::TcpListener as AsyncListener;
        use tokio_tungstenite::accept_async;

        let server_runtime = Runtime::new().unwrap();
        let listener = server_runtime.block_on(async { AsyncListener::bind("127.0.0.1:0").await.unwrap() });
        let addr = listener.local_addr().unwrap();
        let server = std::thread::spawn(move || {
            server_runtime.block_on(async move {
                let (tcp, _) = listener.accept().await.unwrap();
                let mut ws = accept_async(tcp).await.unwrap();
                for round in 0..2 {
                    let msg = ws.next().await.unwrap().unwrap();
                    let open: Value = serde_json::from_str(msg.to_text().unwrap()).unwrap();
                    let sid = open["streamId"].as_str().unwrap().to_string();
                    if round == 0 {
                        assert_eq!(open["endpoint"], "job/list");
                        assert_eq!(open["payload"]["args"]["request"]["sessionId"], "s1");
                    } else {
                        assert_eq!(open["endpoint"], "job/follow");
                        assert_eq!(open["payload"]["args"]["request"]["sessionId"], "s1");
                        assert_eq!(open["payload"]["args"]["request"]["jobId"], "j1");
                        assert_eq!(open["payload"]["args"]["request"]["from"], 5);
                    }
                    let end = json!({"type":"end","streamId":sid});
                    ws.send(Message::Text(end.to_string().into())).await.unwrap();
                }
                let _ = ws.close(None).await;
            });
        });
        let client = raw_client(format!("http://{addr}"));
        let list = client.job_list("s1".into()).unwrap();
        let follow = client.job_follow("s1".into(), "j1".into(), 5).unwrap();
        assert!(matches!(list.next(2_000), DshStreamEvent::End));
        assert!(matches!(follow.next(2_000), DshStreamEvent::End));
        list.shutdown();
        follow.shutdown();
        client.shutdown();
        server.join().unwrap();
    }

    #[test]
    fn typed_api_wire_round_trip_matches_existing_shapes() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            const CALLS: usize = 14;
            for _ in 0..CALLS {
                let (mut stream, _) = listener.accept().unwrap();
                let (headers, body) = read_request(&mut stream);
                assert!(headers.starts_with("POST /api/"), "{headers}");
                let request: Value = serde_json::from_str(&body).unwrap();
                let method = request["method"].as_str().unwrap();
                let rpc_id = request["rpcId"].as_str().unwrap();
                let args = &request["payload"]["args"];
                let result = match method {
                    "workspaceFiles/stat" => {
                        assert_eq!(args["workspaceFileScopeId"], "scope");
                        assert_eq!(args["path"], "a.txt");
                        json!({"ok":true,"value":{"absolutePath":"/tmp/a.txt","version":"v1","bytes":3}})
                    }
                    "workspaceFiles/read" => {
                        assert_eq!(args["workspaceFileScopeId"], "scope");
                        assert_eq!(args["path"], "a.txt");
                        assert_eq!(args["range"]["offset"], 2);
                        assert_eq!(args["range"]["limit"], 10);
                        json!({"ok":true,"value":{"text":"line","nextOffset":3,"eof":true}})
                    }
                    "workspaceFiles/list" => {
                        assert_eq!(args["workspaceFileScopeId"], "scope");
                        assert_eq!(args["path"], "dir");
                        json!({"ok":true,"value":{"entries":[],"truncated":false}})
                    }
                    "workspaceFiles/search" => {
                        assert_eq!(args["workspaceFileScopeId"], "scope");
                        assert_eq!(args["request"]["query"], "needle");
                        assert_eq!(args["request"]["excludedPaths"], json!(["x"]));
                        assert_eq!(args["request"]["includeHidden"], true);
                        assert_eq!(args["request"]["respectGitignore"], false);
                        json!({"ok":true,"value":{"matches":[],"truncated":false,"incomplete":true}})
                    }
                    "session/updateQueue" => {
                        assert_eq!(args["request"]["sessionId"], "s1");
                        assert_eq!(args["request"]["itemId"], "i1");
                        assert_eq!(args["request"]["action"]["kind"], "edit");
                        json!({"ok":true,"value":{"queued":true}})
                    }
                    "session/projections" => {
                        assert_eq!(args["request"]["sessionId"], "s1");
                        json!({"ok":true,"value":{"values":{"inbox":{"next-turn":[]}}}})
                    }
                    "terminal/environment" => {
                        assert_eq!(args["agentId"], "s1");
                        json!({"ok":true,"value":{"maxCols":120,"maxRows":40}})
                    }
                    "terminal/create" => {
                        assert_eq!(args["agentId"], "s1");
                        assert_eq!(args["request"]["id"], "t1");
                        assert_eq!(args["request"]["cols"], 80);
                        assert_eq!(args["request"]["rows"], 24);
                        json!({"ok":true,"value":{"id":"t1","state":"running"}})
                    }
                    "terminal/rename" => {
                        assert_eq!(args["agentId"], "s1");
                        assert_eq!(args["id"], "t1");
                        assert_eq!(args["title"], "Shell");
                        json!({"ok":true,"value":{}})
                    }
                    "commands/list" => {
                        assert_eq!(args["agentId"], "s1");
                        json!({"ok":true,"value":[]})
                    }
                    "commands/execute" => {
                        assert_eq!(args["agentId"], "s1");
                        assert_eq!(args["line"], "/help");
                        assert_eq!(args["submittedAttachments"], json!([{"name":"a"}]));
                        json!({"ok":true,"value":null})
                    }
                    "schedule/catalog" => json!({"ok":true,"value":{"catalog":[]}}),
                    "schedule/create" => {
                        assert_eq!(args["request"]["title"], "t");
                        json!({"ok":false,"error":{"code":"schedule_conflict","message":"busy","details":{"x":1}}})
                    }
                    "schedule/history" => {
                        assert_eq!(args["request"]["id"], "id1");
                        assert_eq!(args["request"]["limit"], 20);
                        json!({"ok":true,"value":{"records":[]}})
                    }
                    other => panic!("unexpected typed method: {other}"),
                };
                let reply = json!({"type":"server-response","rpcId":rpc_id,"result":result});
                respond(&mut stream, 200, "Content-Type: application/json\r\n", &reply.to_string());
            }
        });
        let client = raw_client(format!("http://127.0.0.1:{port}"));
        let stat: Value = serde_json::from_str(&client.workspace_files_stat("scope".into(), "a.txt".into()).unwrap()).unwrap();
        assert_eq!(stat["absolutePath"], "/tmp/a.txt");
        let read: Value = serde_json::from_str(&client.workspace_files_read("scope".into(), "a.txt".into(), 2, 10).unwrap()).unwrap();
        assert_eq!(read["nextOffset"], 3);
        let list: Value = serde_json::from_str(&client.workspace_files_list("scope".into(), "dir".into()).unwrap()).unwrap();
        assert_eq!(list["truncated"], false);
        let search: Value = serde_json::from_str(&client
            .workspace_files_search("scope".into(), "needle".into(), "[\"x\"]".into(), true, false)
            .unwrap()).unwrap();
        assert_eq!(search["incomplete"], true);
        let updated: Value = serde_json::from_str(&client
            .update_queue_item("s1".into(), "i1".into(), "{\"kind\":\"edit\"}".into())
            .unwrap()).unwrap();
        assert_eq!(updated["queued"], true);
        let inbox = client.session_inbox("s1".into()).unwrap().expect("inbox present");
        let inbox: Value = serde_json::from_str(&inbox).unwrap();
        assert_eq!(inbox["next-turn"], json!([]));
        let env: Value = serde_json::from_str(&client.terminal_environment("s1".into()).unwrap()).unwrap();
        assert_eq!(env["maxCols"], 120);
        let created: Value = serde_json::from_str(&client
            .terminal_create("s1".into(), "{\"id\":\"t1\",\"cols\":80,\"rows\":24}".into())
            .unwrap()).unwrap();
        assert_eq!(created["id"], "t1");
        let _ = client.terminal_rename("s1".into(), "t1".into(), "Shell".into()).unwrap();
        let commands: Value = serde_json::from_str(&client.commands_list("s1".into()).unwrap()).unwrap();
        assert_eq!(commands, json!([]));
        assert_eq!(client.commands_execute("s1".into(), "/help".into(), "[{\"name\":\"a\"}]".into()).unwrap(), "null");
        let catalog: Value = serde_json::from_str(&client.schedule_catalog().unwrap()).unwrap();
        assert_eq!(catalog["ok"], true);
        let created_schedule: Value = serde_json::from_str(&client.schedule_create("{\"title\":\"t\"}".into()).unwrap()).unwrap();
        assert_eq!(created_schedule["ok"], false);
        assert_eq!(created_schedule["error"]["code"], "schedule_conflict");
        let history: Value = serde_json::from_str(&client.schedule_history("id1".into(), 20).unwrap()).unwrap();
        assert_eq!(history["ok"], true);
        server.join().unwrap();
    }

    #[test]
    fn host_route_validation_accepts_only_same_origin_api_routes() {
        let base = "http://127.0.0.1:3080";
        let ok = build_host_route_url(base, "/api/session.markdown?sessionId=s1").unwrap();
        assert_eq!(ok.host_str(), Some("127.0.0.1"));
        assert_eq!(ok.path(), "/api/session.markdown");
        assert_eq!(ok.query(), Some("sessionId=s1"));
        assert!(build_host_route_url(base, "/api/session.export?sessionId=s1&includeDescendants=true").is_ok());
        assert!(build_host_route_url(base, "").is_err());
        assert!(build_host_route_url(base, "/api/../secret").is_err());
        assert!(build_host_route_url(base, "/other").is_err());
        assert!(build_host_route_url(base, "https://evil.example/api/x").is_err());
        assert!(build_host_route_url(base, "//evil.example/api/x").is_err());
        assert!(build_host_route_url(base, "/api/x y").is_err());
    }

    #[test]
    fn fetch_route_text_and_download_route_use_session_cookie() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            let (headers, _) = read_request(&mut stream);
            assert!(headers.starts_with("GET /connect?token=secret&interactions=answer"), "{headers}");
            respond(&mut stream, 302, "Set-Cookie: dsh-auth-test=abc123; Path=/; HttpOnly\r\n", "");
            let (mut stream, _) = listener.accept().unwrap();
            let (headers, _) = read_request(&mut stream);
            assert!(headers.starts_with("GET /api/session.markdown?sessionId=s1 "), "{headers}");
            assert!(headers.to_lowercase().contains("cookie: dsh-auth-test=abc123"), "{headers}");
            respond(&mut stream, 200, "Content-Type: text/markdown; charset=utf-8\r\n", "# hello\n");
            let (mut stream, _) = listener.accept().unwrap();
            let (headers, _) = read_request(&mut stream);
            assert!(headers.starts_with("GET /api/session.export?sessionId=s1&includeDescendants=true "), "{headers}");
            assert!(headers.to_lowercase().contains("cookie: dsh-auth-test=abc123"), "{headers}");
            respond(&mut stream, 200, "Content-Type: application/zip\r\n", "PK-fake");
        });
        let client = DshClient::connect(format!("http://127.0.0.1:{port}"), "secret".into(), "answer".into()).unwrap();
        let markdown = client.fetch_route_text("/api/session.markdown?sessionId=s1".into(), 1024).unwrap();
        assert_eq!(markdown, "# hello\n");
        let stamp = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let dest = std::env::temp_dir().join(format!("dsh-route-{}-{stamp}.zip", std::process::id()));
        let dest_text = dest.to_string_lossy().to_string();
        let result: Value = serde_json::from_str(&client
            .download_route("/api/session.export?sessionId=s1&includeDescendants=true".into(), dest_text.clone(), 1024)
            .unwrap())
            .unwrap();
        assert_eq!(result["bytes"], 7);
        assert_eq!(result["contentType"], "application/zip");
        assert_eq!(result["dest"], dest_text);
        assert_eq!(std::fs::read(&dest).unwrap(), b"PK-fake");
        let _ = std::fs::remove_file(&dest);
        server.join().unwrap();
    }
}
