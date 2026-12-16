//! Rust core for dsh-handheld: SSH tunnel, dsh protocol client and state.
//!
//! This crate is loaded by Kotlin through UniFFI. Keep the exported API
//! small and stable; internals stay Rust-only.

uniffi::setup_scaffolding!();

mod ssh;
mod dsh;
mod token;
mod tunnel;
pub use ssh::{SshAuth, SshError, SshSession};
pub use dsh::{DshClient, DshError};
pub use token::{fetch_launch_token, TokenFetchOutcome};
pub use tunnel::{TunnelEvent, TunnelManager};

/// Version string of the Rust core; used by the Android diagnostics page
/// to verify that the native library loaded successfully.
#[uniffi::export]
pub fn core_version() -> String {
    format!("dsh-core {}", env!("CARGO_PKG_VERSION"))
}

#[cfg(test)]
mod tests {
    use super::core_version;

    #[test]
    fn reports_version() {
        assert_eq!(core_version(), "dsh-core 0.1.0");
    }
}
