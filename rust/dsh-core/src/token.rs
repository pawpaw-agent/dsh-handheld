//! Launch-token discovery over an existing SSH session.
//!
//! The shell collection/verification commands live here so token extraction and
//! validation are part of the Rust core instead of Android UI code.

use std::sync::Arc;

use crate::ssh::{SshError, SshSession};

const MAX_TOKEN_CANDIDATES: usize = 12;
const MIN_TOKEN_LENGTH: usize = 40;

#[derive(Debug, Clone, uniffi::Record)]
pub struct TokenFetchOutcome {
    pub candidate_count: u32,
    pub verified: bool,
    /// One HTTP status (or `null`) per validated candidate, in order.
    pub statuses: Vec<String>,
    /// The accepted token, or the first candidate when none verified.
    pub token: Option<String>,
}

fn collect_command() -> String {
    let xdg = "export XDG_RUNTIME_DIR=/run/user/$(id -u 2>/dev/null || echo 1000); ";
    let body = r#"{ journalctl _SYSTEMD_USER_UNIT=dsh-web.service -n 20000 --no-pager 2>/dev/null | grep -oE 'token=[A-Za-z0-9_-]+' | tail -2; journalctl --user -u dsh-web.service -n 20000 --no-pager 2>/dev/null | grep -oE 'token=[A-Za-z0-9_-]+' | tail -2; journalctl -n 20000 --no-pager 2>/dev/null | grep -oE 'token=[A-Za-z0-9_-]+' | tail -2; ls -t ~/.dsh/run/web-*.log 2>/dev/null | head -3 | while read f; do grep -hoE 'token=[A-Za-z0-9_-]+' "$f" 2>/dev/null | tail -1; done; for f in ~/.dsh/web.log ~/.dsh/web_log ~/.dsh/dsh-web.log; do grep -hoE 'token=[A-Za-z0-9_-]+' "$f" 2>/dev/null | tail -1; done; } | sed 's/^token=//' | awk 'length >= 40'"#;
    format!("{xdg}{body}")
}

fn verify_command(token: &str, remote_port: i32) -> String {
    format!(
        "curl -s -o /dev/null -w '%{{http_code}}' --max-time 6 'http://127.0.0.1:{remote_port}/?token={token}' 2>/dev/null"
    )
}

pub fn parse_token_candidates(raw: Option<&str>) -> Vec<String> {
    let Some(raw) = raw else {
        return Vec::new();
    };
    let mut result: Vec<String> = Vec::new();
    for line in raw.split('\n') {
        let candidate = line.trim();
        if candidate.len() < MIN_TOKEN_LENGTH {
            continue;
        }
        if result.iter().any(|existing| existing == candidate) {
            continue;
        }
        result.push(candidate.to_string());
        if result.len() >= MAX_TOKEN_CANDIDATES {
            break;
        }
    }
    result
}

/// Collect and verify candidate launch tokens against the dsh web server on the
/// remote host's loopback interface.
#[uniffi::export]
pub fn fetch_launch_token(
    session: Arc<SshSession>,
    remote_port: i32,
) -> Result<TokenFetchOutcome, SshError> {
    if !(1..=65535).contains(&remote_port) {
        return Err(SshError::Failed(format!("invalid remote port: {remote_port}")));
    }
    let raw = session.exec(collect_command(), 8_000).unwrap_or_default();
    let candidates = parse_token_candidates(Some(&raw));
    if candidates.is_empty() {
        return Ok(TokenFetchOutcome {
            candidate_count: 0,
            verified: false,
            statuses: Vec::new(),
            token: None,
        });
    }
    let mut statuses = Vec::with_capacity(candidates.len());
    for (index, candidate) in candidates.iter().enumerate() {
        let code = session
            .exec(verify_command(candidate, remote_port), 8_000)
            .map(|output| output.trim().to_string())
            .unwrap_or_default();
        let status = if code.is_empty() { "null".to_string() } else { code.clone() };
        statuses.push(status.clone());
        if code == "303" || code == "200" {
            return Ok(TokenFetchOutcome {
                candidate_count: candidates.len() as u32,
                verified: true,
                statuses,
                token: Some(candidates[index].clone()),
            });
        }
    }
    Ok(TokenFetchOutcome {
        candidate_count: candidates.len() as u32,
        verified: false,
        statuses,
        token: candidates.into_iter().next(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn candidates_are_trimmed_filtered_and_deduped() {
        let ok40 = "b".repeat(40);
        let ok43 = "c".repeat(43);
        let raw = format!("{}  \n\n  {ok40}  \n{ok40}\n{ok43}\n", "a".repeat(39));
        assert_eq!(
            parse_token_candidates(Some(&raw)),
            vec![ok40, ok43],
        );
    }

    #[test]
    fn candidates_cap_at_twelve() {
        let raw = (1..=20)
            .map(|i| format!("{}{i}", "t".repeat(40)))
            .collect::<Vec<_>>()
            .join("\n");
        let parsed = parse_token_candidates(Some(&raw));
        assert_eq!(parsed.len(), 12);
        assert!(parsed.first().unwrap().ends_with('1'));
    }

    #[test]
    fn null_or_empty_input_yields_empty_list() {
        assert!(parse_token_candidates(None).is_empty());
        assert!(parse_token_candidates(Some("")).is_empty());
    }

    #[test]
    fn commands_cover_all_token_sources_and_verification() {
        let collect = collect_command();
        assert!(collect.contains("sed 's/^token=//'"));
        assert!(collect.contains("_SYSTEMD_USER_UNIT=dsh-web.service"));
        assert!(collect.contains("journalctl --user -u dsh-web.service"));
        assert!(collect.contains("n 20000 --no-pager"));
        assert!(collect.contains("ls -t ~/.dsh/run/web-*.log"));
        assert!(collect.contains("~/.dsh/web.log"));
        let verify = verify_command("abc", 3080);
        assert!(verify.contains("http_code"));
        assert!(verify.contains("http://127.0.0.1:3080/?token=abc"));
        assert!(verify.contains("--max-time 6"));
    }
}
