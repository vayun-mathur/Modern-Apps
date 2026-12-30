//! Pure-Rust TLS 1.3 (RFC 8446) client and RFC 5705/8446 keying-material exporter
//! for wireless ADB bootstrap in `:watch`.
//!
//! Designed as a sans-I/O state machine with zero `unsafe` code, zero C dependencies,
//! and pull-based client certificate authentication over JNI.

#![forbid(unsafe_code)]

pub mod cipher;
pub mod client;
pub mod codec;
pub mod error;
mod handshake;
pub mod jni_api;
pub mod kex;
pub mod wire;

pub use cipher::{CipherSuite, HashAlg};
pub use client::{HandshakeStatus, TlsClient, TlsConfig};
pub use error::TlsError;
pub use kex::NamedGroup;
