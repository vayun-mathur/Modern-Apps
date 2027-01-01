//! Pluggable HTTP transport abstraction for Smart HTTP v1 Git remotes.
//!
//! Production Android builds use [`JniHttpTransport`], which delegates every request through
//! `library/jni-http` → `com.vayunmathur.library.network.NativeHttpBridge` → `NetworkClient`
//! (OS-enforced `network_security_config.xml`). Host-side Rust tests plug in an in-process mock implementation.

use base64::engine::general_purpose::STANDARD as BASE64;
use base64::Engine;

use crate::error::{GitError, GitResult};

/// An HTTP response returned by an [`HttpTransport`].
#[derive(Debug, Clone)]
pub struct HttpResponse {
    /// HTTP status code (e.g. 200, 401, 404).
    pub status: u16,
    /// Response headers as `(name, value)` pairs.
    pub headers: Vec<(String, String)>,
    /// Raw response body bytes.
    pub body: Vec<u8>,
}

/// Abstract HTTP transport for Git Smart Protocol v1 operations.
pub trait HttpTransport {
    /// Performs an HTTP `GET` request.
    fn get(&self, url: &str, headers: &[(String, String)]) -> GitResult<HttpResponse>;

    /// Performs an HTTP `POST` request with raw `body` bytes.
    fn post(&self, url: &str, headers: &[(String, String)], body: &[u8])
        -> GitResult<HttpResponse>;
}

/// Production HTTP transport backed by `library/jni-http` (`NativeHttpBridge` / `NetworkClient`).
#[derive(Debug, Default, Clone, Copy)]
pub struct JniHttpTransport;

impl HttpTransport for JniHttpTransport {
    fn get(&self, url: &str, headers: &[(String, String)]) -> GitResult<HttpResponse> {
        let frame = jni_http::request(jni_http::Method::Get, url, headers, None)
            .map_err(|e| GitError::io(e.to_string()))?;
        Ok(HttpResponse { status: frame.status, headers: frame.headers, body: frame.body })
    }

    fn post(
        &self,
        url: &str,
        headers: &[(String, String)],
        body: &[u8],
    ) -> GitResult<HttpResponse> {
        let frame = jni_http::request(jni_http::Method::Post, url, headers, Some(body))
            .map_err(|e| GitError::io(e.to_string()))?;
        Ok(HttpResponse { status: frame.status, headers: frame.headers, body: frame.body })
    }
}

/// Builds an HTTP Basic `Authorization` header when `token` is non-blank.
///
/// Mirrors GitHub/GitLab PAT convention: if `username` is blank, `token` is used as the
/// Basic-auth username as well.
pub fn basic_auth_header(username: &str, token: &str) -> Option<(String, String)> {
    if token.trim().is_empty() {
        return None;
    }
    let user = if username.trim().is_empty() { token } else { username };
    let encoded = BASE64.encode(format!("{user}:{token}").as_bytes());
    Some(("Authorization".to_string(), format!("Basic {encoded}")))
}
