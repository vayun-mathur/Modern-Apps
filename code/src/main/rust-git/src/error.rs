//! Error types for the pure-Rust Git engine.

use std::fmt;

/// Result alias using [`GitError`].
pub type GitResult<T> = Result<T, GitError>;

/// Categorised error returned by Git engine operations.
///
/// The JNI boundary maps [`GitError::Io`] to `java.io.IOException` and
/// [`GitError::State`] to `java.lang.IllegalStateException`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum GitError {
    /// Filesystem or network transport I/O error.
    Io(String),
    /// Repository state, protocol, or validation error.
    State(String),
}

impl GitError {
    /// Constructs an I/O error with a message.
    pub fn io(msg: impl Into<String>) -> Self {
        Self::Io(msg.into())
    }

    /// Constructs a state/validation/protocol error with a message.
    pub fn state(msg: impl Into<String>) -> Self {
        Self::State(msg.into())
    }

    /// Short machine-readable kind tag for the JNI envelope.
    pub fn kind_tag(&self) -> &'static str {
        match self {
            Self::Io(_) => "io",
            Self::State(_) => "state",
        }
    }

    /// Human-readable error message.
    pub fn message(&self) -> &str {
        match self {
            Self::Io(m) | Self::State(m) => m,
        }
    }
}

impl fmt::Display for GitError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.message())
    }
}

impl std::error::Error for GitError {}

impl From<std::io::Error> for GitError {
    fn from(err: std::io::Error) -> Self {
        Self::Io(err.to_string())
    }
}
