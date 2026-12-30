//! Error types for the pure-Rust JavaScript engine.

use std::fmt;

/// Classified evaluation failure returned by the JavaScript engine.
#[derive(Debug, Clone)]
pub enum JsError {
    /// Lexing or parsing failure while loading source code.
    Syntax(String),
    /// Uncaught JavaScript exception or runtime error.
    Runtime(String),
    /// Wall-clock evaluation deadline expired.
    Timeout(String),
    /// Caller cancelled execution via its cancellation handle or host callback.
    Cancelled(String),
    /// Heap allocation budget was exceeded.
    MemoryLimit(String),
    /// Call-stack depth limit was exceeded.
    StackOverflow(String),
}

impl JsError {
    /// Short machine-readable kind tag for JNI JSON envelopes.
    pub fn kind_tag(&self) -> &'static str {
        match self {
            Self::Syntax(_) => "syntax",
            Self::Runtime(_) => "runtime",
            Self::Timeout(_) => "timeout",
            Self::Cancelled(_) => "cancelled",
            Self::MemoryLimit(_) => "memory",
            Self::StackOverflow(_) => "stack",
        }
    }

    /// Human-readable diagnostic message.
    pub fn message(&self) -> &str {
        match self {
            Self::Syntax(m)
            | Self::Runtime(m)
            | Self::Timeout(m)
            | Self::Cancelled(m)
            | Self::MemoryLimit(m)
            | Self::StackOverflow(m) => m,
        }
    }

    /// True when the failure is a non-catchable engine abort (timeout, cancel, OOM, stack).
    pub fn is_fatal_abort(&self) -> bool {
        matches!(
            self,
            Self::Timeout(_) | Self::Cancelled(_) | Self::MemoryLimit(_) | Self::StackOverflow(_)
        )
    }

    /// Constructs a syntax error.
    pub fn syntax(msg: impl Into<String>) -> Self {
        Self::Syntax(msg.into())
    }

    /// Constructs a runtime error.
    pub fn runtime(msg: impl Into<String>) -> Self {
        Self::Runtime(msg.into())
    }

    /// Constructs a timeout error.
    pub fn timeout(msg: impl Into<String>) -> Self {
        Self::Timeout(msg.into())
    }

    /// Constructs a cancellation error.
    pub fn cancelled(msg: impl Into<String>) -> Self {
        Self::Cancelled(msg.into())
    }

    /// Constructs a memory-limit error.
    pub fn memory_limit(msg: impl Into<String>) -> Self {
        Self::MemoryLimit(msg.into())
    }

    /// Constructs a stack-overflow error.
    pub fn stack_overflow(msg: impl Into<String>) -> Self {
        Self::StackOverflow(msg.into())
    }
}

impl fmt::Display for JsError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.message())
    }
}

impl std::error::Error for JsError {}

/// Convenience result alias for engine operations.
pub type JsResult<T> = Result<T, JsError>;
