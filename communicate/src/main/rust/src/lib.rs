#![forbid(unsafe_code)]
//! Pure-Rust WebRTC audio engine (`str0m` + `dimpl` DTLS 1.2 + SRTP + STUN + adaptive
//! jitter buffer + ITU-T G.711 PCMU/PCMA + RFC 4733 DTMF) for Communicate.
//!
//! Contains zero C/C++/ASM dependencies (`aws-lc-sys`, `ring`, `openssl-sys`, `boring-sys`).

pub mod cert;
pub mod crypto;
mod driver;
pub mod dtmf;
pub mod engine;
pub mod g711;
pub mod jitter;
pub mod stun;

mod jni;
