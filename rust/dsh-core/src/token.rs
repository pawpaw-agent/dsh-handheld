//! Launch-token discovery over an existing SSH session.
//!
//! The shell collection/verification commands live here so token extraction and
//! validation are part of the Rust core instead of Android UI code.

use std::sync::Arc;
use std::time::Instant;

use crate::ssh::{SshError, SshSession};

const MAX_TOKEN_CANDIDATES: usize = 12;
const MIN_TOKEN_LENGTH: usize = 40;

/// Timeout for the single collection exec (also capped by the total budget).
const COLLECT_TIMEOUT_MS: u64 = 8_000;
/// Per-candidate verification exec timeout (also capped by the total budget).
const VERIFY_TIMEOUT_MS: u64 = 8_000;
/// Remote `curl --max-time` for each verification, kept below the exec timeout.
const VERIFY_CURL_MAX_TIME_SECS: u64 = 6;
/// Whole token fetch (collection + every verification) must finish within this budget.
const TOTAL_FETCH_BUDGET_MS: u64 = 15_000;
/// Status recorded when a verification exec fails or produces no output.
const UNVERIFIED_STATUS: &str = "null";

#[derive(Debug, Clone, uniffi::Record)]
pub struct TokenFetchOutcome {
    pub candidate_count: u32,
    pub verified: bool,
    /// One HTTP status (or `null`) per validated candidate, in order.
    pub statuses: Vec<String>,
    /// The accepted token, or `None` when no candidate verified.
    pub token: Option<String>,
}

fn fail(message: impl Into<String>) -> SshError {
    SshError::Failed {
        detail: message.into(),
    }
}

fn collect_command() -> String {
    let xdg = "export XDG_RUNTIME_DIR=/run/user/$(id -u 2>/dev/null || echo 1000); ";
    let body = r#"{ journalctl _SYSTEMD_USER_UNIT=dsh-web.service -n 20000 --no-pager 2>/dev/null | grep -oE 'token=[A-Za-z0-9_-]+' | tail -2; journalctl --user -u dsh-web.service -n 20000 --no-pager 2>/dev/null | grep -oE 'token=[A-Za-z0-9_-]+' | tail -2; journalctl -n 20000 --no-pager 2>/dev/null | grep -oE 'token=[A-Za-z0-9_-]+' | tail -2; ls -t ~/.dsh/run/web-*.log 2>/dev/null | head -3 | while read f; do grep -hoE 'token=[A-Za-z0-9_-]+' "$f" 2>/dev/null | tail -1; done; for f in ~/.dsh/web.log ~/.dsh/web_log ~/.dsh/dsh-web.log; do grep -hoE 'token=[A-Za-z0-9_-]+' "$f" 2>/dev/null | tail -1; done; } | sed 's/^token=//' | awk 'length >= 40'"#;
    format!("{xdg}{body}")
}

fn verify_command(token: &str, remote_port: i32) -> String {
    format!(
        "curl -s -o /dev/null -w '%{{http_code}}' --max-time {VERIFY_CURL_MAX_TIME_SECS} 'http://127.0.0.1:{remote_port}/?token={token}' 2>/dev/null"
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

/// Only HTTP 200 (served directly) or 303 (redirect after token auth) proves the
/// candidate is a live launch token.
fn is_verified_status(status: &str) -> bool {
    status == "200" || status == "303"
}

/// Normalize a verify exec's stdout: trim whitespace and map empty output to the
/// explicit `null` status so failures keep the same shape in `statuses`.
fn normalize_verify_status(output: &str) -> String {
    let trimmed = output.trim();
    if trimmed.is_empty() {
        UNVERIFIED_STATUS.to_string()
    } else {
        trimmed.to_string()
    }
}

/// Build the outcome from validation results. `token` is only ever attached to a
/// verified candidate; unverified candidates stay diagnostic-only.
fn outcome_from_statuses(
    candidates: &[String],
    statuses: Vec<String>,
    verified_index: Option<usize>,
) -> TokenFetchOutcome {
    let token = verified_index.and_then(|index| candidates.get(index).cloned());
    TokenFetchOutcome {
        candidate_count: candidates.len() as u32,
        verified: token.is_some(),
        statuses,
        token,
    }
}

/// Remaining time budget in milliseconds; `None` once the deadline is reached.
fn remaining_budget_ms(total_budget_ms: u64, elapsed_ms: u64) -> Option<u64> {
    total_budget_ms
        .checked_sub(elapsed_ms)
        .filter(|remaining| *remaining > 0)
}

/// Timeout for one exec step: its own cap, tightened to the remaining total budget.
fn step_timeout_ms(step_cap_ms: u64, total_budget_ms: u64, elapsed_ms: u64) -> Option<u64> {
    remaining_budget_ms(total_budget_ms, elapsed_ms)
        .map(|remaining| remaining.min(step_cap_ms).max(1))
}

/// Run collection and sequential verification with an explicit executor and clock.
/// Production passes `SshSession::exec` and `Instant`; tests pass fakes so the total
/// deadline, early stop and unverified-token rules are deterministic.
fn fetch_launch_token_with<E, T>(
    remote_port: i32,
    total_budget_ms: u64,
    mut exec: E,
    mut elapsed_ms: T,
) -> Result<TokenFetchOutcome, SshError>
where
    E: FnMut(String, i32) -> Result<String, SshError>,
    T: FnMut() -> u64,
{
    let collect_timeout = step_timeout_ms(COLLECT_TIMEOUT_MS, total_budget_ms, elapsed_ms())
        .ok_or_else(|| fail("launch token fetch deadline exceeded before collect"))?;
    let raw = exec(collect_command(), collect_timeout as i32)
        .map_err(|e| fail(format!("launch token collect failed: {e}")))?;
    let candidates = parse_token_candidates(Some(&raw));
    if candidates.is_empty() {
        return Ok(outcome_from_statuses(&candidates, Vec::new(), None));
    }

    let mut statuses = Vec::with_capacity(candidates.len());
    for (index, candidate) in candidates.iter().enumerate() {
        let Some(timeout_ms) = step_timeout_ms(VERIFY_TIMEOUT_MS, total_budget_ms, elapsed_ms())
        else {
            break;
        };
        match exec(verify_command(candidate, remote_port), timeout_ms as i32) {
            Ok(output) => {
                let status = normalize_verify_status(&output);
                statuses.push(status.clone());
                if is_verified_status(&status) {
                    return Ok(outcome_from_statuses(&candidates, statuses, Some(index)));
                }
            }
            Err(_) => {
                // A failed/timed-out verification is an unverified candidate; keep
                // going while budget remains, and never promote it to a token.
                statuses.push(UNVERIFIED_STATUS.to_string());
            }
        }
    }
    Ok(outcome_from_statuses(&candidates, statuses, None))
}

/// Collect and verify candidate launch tokens against the dsh web server on the
/// remote host's loopback interface.
#[uniffi::export]
pub fn fetch_launch_token(
    session: Arc<SshSession>,
    remote_port: i32,
) -> Result<TokenFetchOutcome, SshError> {
    if !(1..=65535).contains(&remote_port) {
        return Err(SshError::Failed {
            detail: format!("invalid remote port: {remote_port}"),
        });
    }
    let started = Instant::now();
    fetch_launch_token_with(
        remote_port,
        TOTAL_FETCH_BUDGET_MS,
        |command, timeout_ms| session.exec(command, timeout_ms),
        || started.elapsed().as_millis() as u64,
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::cell::Cell;
    use std::rc::Rc;

    fn token(prefix: &str, index: usize) -> String {
        format!("{}{index:02}", prefix.repeat(40))
    }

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

    #[test]
    fn only_200_and_303_count_as_verified() {
        assert!(is_verified_status("200"));
        assert!(is_verified_status("303"));
        for status in ["", "null", "000", "301", "401", "403", "500", "200 OK"] {
            assert!(!is_verified_status(status), "{status}");
        }
    }

    #[test]
    fn verify_output_normalization_maps_empty_to_null() {
        assert_eq!(normalize_verify_status(" 200\n"), "200");
        assert_eq!(normalize_verify_status("   "), UNVERIFIED_STATUS);
        assert_eq!(normalize_verify_status("000"), "000");
    }

    #[test]
    fn outcome_only_attaches_token_for_verified_candidate() {
        let candidates = vec![token("a", 1), token("b", 2)];
        let unverified = outcome_from_statuses(&candidates, vec!["401".into(), "403".into()], None);
        assert!(!unverified.verified);
        assert_eq!(unverified.candidate_count, 2);
        assert_eq!(unverified.statuses, vec!["401".to_string(), "403".to_string()]);
        assert_eq!(unverified.token, None);

        let verified = outcome_from_statuses(
            &candidates,
            vec!["401".into(), "303".into()],
            Some(1),
        );
        assert!(verified.verified);
        assert_eq!(verified.token.as_deref(), Some(candidates[1].as_str()));
        assert_eq!(verified.statuses, vec!["401".to_string(), "303".to_string()]);

        // A bogus index must never fabricate verification or a token.
        let out_of_range = outcome_from_statuses(&candidates, vec!["200".into()], Some(2));
        assert!(!out_of_range.verified);
        assert_eq!(out_of_range.token, None);
    }

    #[test]
    fn budget_helpers_tighten_timeouts_and_expire_at_deadline() {
        assert_eq!(
            step_timeout_ms(COLLECT_TIMEOUT_MS, TOTAL_FETCH_BUDGET_MS, 0),
            Some(8_000)
        );
        assert_eq!(
            step_timeout_ms(VERIFY_TIMEOUT_MS, TOTAL_FETCH_BUDGET_MS, 8_000),
            Some(7_000)
        );
        assert_eq!(
            step_timeout_ms(
                VERIFY_TIMEOUT_MS,
                TOTAL_FETCH_BUDGET_MS,
                TOTAL_FETCH_BUDGET_MS
            ),
            None
        );
        assert_eq!(step_timeout_ms(VERIFY_TIMEOUT_MS, 500, 100), Some(400));
        assert_eq!(step_timeout_ms(VERIFY_TIMEOUT_MS, 500, 500), None);
        assert_eq!(step_timeout_ms(VERIFY_TIMEOUT_MS, 500, 900), None);
    }

    #[test]
    fn total_budget_is_bounded_between_15_and_20_seconds() {
        assert!(
            (15_000..=20_000).contains(&TOTAL_FETCH_BUDGET_MS),
            "{TOTAL_FETCH_BUDGET_MS}"
        );
        assert!(TOTAL_FETCH_BUDGET_MS > COLLECT_TIMEOUT_MS);
        assert!(VERIFY_TIMEOUT_MS > VERIFY_CURL_MAX_TIME_SECS * 1_000);
    }

    #[test]
    fn verified_candidate_is_returned_and_stops_verification() {
        let candidates = vec![token("a", 1), token("b", 2), token("c", 3)];
        let raw = candidates.join("\n");
        let now = Rc::new(Cell::new(0u64));
        let clock = now.clone();
        let mut verify_calls = 0usize;
        let outcome = fetch_launch_token_with(
            3080,
            TOTAL_FETCH_BUDGET_MS,
            |command, _timeout_ms| {
                if command == collect_command() {
                    now.set(now.get() + 50);
                    Ok(raw.clone())
                } else {
                    verify_calls += 1;
                    now.set(now.get() + 100);
                    if command.contains(&candidates[0]) {
                        Ok("401".into())
                    } else if command.contains(&candidates[1]) {
                        Ok("200\n".into())
                    } else {
                        panic!("verification must stop after the first accepted candidate");
                    }
                }
            },
            move || clock.get(),
        )
        .unwrap();
        assert_eq!(verify_calls, 2);
        assert!(outcome.verified);
        assert_eq!(outcome.candidate_count, 3);
        assert_eq!(outcome.token.as_deref(), Some(candidates[1].as_str()));
        assert_eq!(
            outcome.statuses,
            vec!["401".to_string(), "200".to_string()]
        );
    }

    #[test]
    fn all_unverified_candidates_never_become_token() {
        let candidates = vec![token("a", 1), token("b", 2), token("c", 3)];
        let raw = candidates.join("\n");
        let mut verify_calls = 0usize;
        let outcome = fetch_launch_token_with(
            3080,
            TOTAL_FETCH_BUDGET_MS,
            |command, _timeout_ms| {
                if command == collect_command() {
                    Ok(raw.clone())
                } else {
                    verify_calls += 1;
                    if verify_calls == 2 {
                        Ok(String::new()) // empty output maps to the "null" status
                    } else {
                        Ok("401".into())
                    }
                }
            },
            || 0,
        )
        .unwrap();
        assert_eq!(verify_calls, 3);
        assert_eq!(outcome.candidate_count, 3);
        assert!(!outcome.verified);
        assert_eq!(outcome.token, None);
        assert_eq!(
            outcome.statuses,
            vec!["401".to_string(), "null".to_string(), "401".to_string()]
        );
    }

    #[test]
    fn collect_exec_failure_is_returned_with_context() {
        let mut calls = 0usize;
        let result = fetch_launch_token_with(
            3080,
            TOTAL_FETCH_BUDGET_MS,
            |_command, _timeout_ms| {
                calls += 1;
                Err(SshError::Closed {
                    detail: "exec channel open failed: connection closed".into(),
                })
            },
            || 0,
        );
        let error = result.unwrap_err().to_string();
        assert!(error.contains("collect"), "{error}");
        assert!(
            error.contains("exec channel open failed: connection closed"),
            "{error}"
        );
        assert_eq!(calls, 1, "verification must not run after collect failed");
    }

    #[test]
    fn collect_timeout_is_returned_as_error() {
        let mut seen_timeout = 0i32;
        let result = fetch_launch_token_with(
            3080,
            TOTAL_FETCH_BUDGET_MS,
            |_command, timeout_ms| {
                seen_timeout = timeout_ms;
                Err(SshError::Timeout {
                    detail: format!("exec timed out after {timeout_ms}ms"),
                })
            },
            || 0,
        );
        let error = result.unwrap_err().to_string();
        assert_eq!(seen_timeout, COLLECT_TIMEOUT_MS as i32);
        assert!(error.contains("collect"), "{error}");
        assert!(error.contains("timed out"), "{error}");
    }

    #[test]
    fn total_budget_stops_verification_and_keeps_null_statuses() {
        let candidates = (1..=12).map(|i| token("c", i)).collect::<Vec<_>>();
        let raw = candidates.join("\n");
        let now = Rc::new(Cell::new(0u64));
        let clock = now.clone();
        let mut verify_calls: Vec<i32> = Vec::new();
        let outcome = fetch_launch_token_with(
            3080,
            TOTAL_FETCH_BUDGET_MS,
            |command, timeout_ms| {
                if command == collect_command() {
                    now.set(now.get() + 500);
                    Ok(raw.clone())
                } else {
                    verify_calls.push(timeout_ms);
                    // Simulate each verify hanging until its exec timeout fires.
                    now.set(now.get() + timeout_ms as u64);
                    Err(SshError::Timeout {
                        detail: format!("exec timed out after {timeout_ms}ms"),
                    })
                }
            },
            move || clock.get(),
        )
        .unwrap();
        assert_eq!(outcome.candidate_count, 12);
        assert!(!outcome.verified);
        assert_eq!(outcome.token, None);
        assert_eq!(outcome.statuses.len(), verify_calls.len());
        assert!(outcome.statuses.iter().all(|status| status == "null"));
        // Each verification consumed its timeout and time never exceeded the budget.
        assert!(now.get() <= TOTAL_FETCH_BUDGET_MS, "elapsed {}ms", now.get());
        assert_eq!(now.get(), TOTAL_FETCH_BUDGET_MS, "should stop at the deadline");
        // The per-call timeout is never allowed to exceed the remaining budget.
        let mut elapsed = 500u64;
        for (index, timeout) in verify_calls.iter().enumerate() {
            let remaining = TOTAL_FETCH_BUDGET_MS - elapsed;
            let expected = remaining.min(VERIFY_TIMEOUT_MS);
            assert_eq!(
                *timeout as u64, expected,
                "verify #{index} timeout must be capped by remaining budget {remaining}ms"
            );
            elapsed += *timeout as u64;
        }
        assert!(
            verify_calls.len() < candidates.len(),
            "deadline must stop before all candidates are verified"
        );
    }

    #[test]
    fn deadline_after_known_statuses_keeps_them_without_returning_token() {
        let candidates = vec![token("a", 1), token("b", 2), token("c", 3)];
        let raw = candidates.join("\n");
        let budget = 1_000u64;
        let now = Rc::new(Cell::new(0u64));
        let clock = now.clone();
        let mut verify_calls = 0usize;
        let outcome = fetch_launch_token_with(
            3080,
            budget,
            |command, timeout_ms| {
                if command == collect_command() {
                    now.set(now.get() + 100);
                    Ok(raw.clone())
                } else {
                    verify_calls += 1;
                    if verify_calls == 1 {
                        now.set(now.get() + 200);
                        Ok("401".into())
                    } else {
                        // Consume exactly the remaining budget and time out.
                        now.set(now.get() + timeout_ms as u64);
                        Err(SshError::Timeout {
                            detail: format!("exec timed out after {timeout_ms}ms"),
                        })
                    }
                }
            },
            move || clock.get(),
        )
        .unwrap();
        assert_eq!(verify_calls, 2);
        assert_eq!(outcome.candidate_count, 3);
        assert!(!outcome.verified);
        assert_eq!(outcome.token, None);
        assert_eq!(
            outcome.statuses,
            vec!["401".to_string(), "null".to_string()]
        );
        assert_eq!(now.get(), budget);
    }

    #[test]
    fn collect_exhausting_budget_returns_no_token_without_verifying() {
        let candidates = vec![token("a", 1)];
        let raw = candidates.join("\n");
        let budget = 500u64;
        let now = Rc::new(Cell::new(0u64));
        let clock = now.clone();
        let mut verify_calls = 0usize;
        let outcome = fetch_launch_token_with(
            3080,
            budget,
            |command, timeout_ms| {
                if command == collect_command() {
                    // Even if collect ignored its timeout and overran, verification
                    // must not start past the total deadline.
                    assert_eq!(timeout_ms as u64, budget);
                    now.set(budget);
                    Ok(raw.clone())
                } else {
                    verify_calls += 1;
                    Ok("200".into())
                }
            },
            move || clock.get(),
        )
        .unwrap();
        assert_eq!(verify_calls, 0);
        assert_eq!(outcome.candidate_count, 1);
        assert!(!outcome.verified);
        assert_eq!(outcome.token, None);
        assert!(outcome.statuses.is_empty());
    }

    #[test]
    fn deadline_before_collect_returns_error() {
        let result = fetch_launch_token_with(
            3080,
            500,
            |_command, _timeout_ms| panic!("collect must not run after the deadline"),
            || 500,
        );
        let error = result.unwrap_err().to_string();
        assert!(error.contains("deadline"), "{error}");
    }

    #[test]
    fn empty_collection_yields_empty_unverified_outcome() {
        let outcome = fetch_launch_token_with(
            3080,
            TOTAL_FETCH_BUDGET_MS,
            |command, _timeout_ms| {
                assert_eq!(command, collect_command());
                Ok(String::new())
            },
            || 0,
        )
        .unwrap();
        assert_eq!(outcome.candidate_count, 0);
        assert!(!outcome.verified);
        assert!(outcome.statuses.is_empty());
        assert_eq!(outcome.token, None);
    }
}
