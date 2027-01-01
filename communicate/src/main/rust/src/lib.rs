#![forbid(unsafe_code)]
//! Pure-Rust WebRTC audio + video + TURN/TURNS + Signal 1:1 V4 engine (`str0m` + `dimpl` DTLS 1.2 +
//! SRTP + STUN + RFC 5766/8656 TURN + adaptive audio jitter buffer + ITU-T G.711 PCMU/PCMA +
//! RFC 4733 DTMF + H.264/VP8 video tracks + RTCP PLI/FIR/NACK + TWCC/REMB BWE + CVO rotation +
//! Signal V4 protobuf/key agreement + SCTP `DataChannel`) for Communicate.
//!
//! Contains zero C/C++/ASM dependencies (`aws-lc-sys`, `ring`, `openssl-sys`, `boring-sys`).

pub mod cert;
pub mod crypto;
mod driver;
mod driver_media;
mod driver_signal;
pub mod dtmf;
pub mod engine;
pub mod g711;
pub mod jitter;
pub mod proto_wire;
pub mod sfu_audio;
pub mod sfu_crypto;
pub mod sfu_frame_crypto;
pub mod sfu_json;
pub mod sfu_mrp;
pub mod sfu_mrp_wire;
pub mod sfu_proto;
pub mod sfu_session;
pub mod sfu_stun;
mod sfu_worker;
pub mod signal_call;
pub mod signal_dc;
pub mod stun;
pub mod turn;
pub mod turn_wire;
pub mod video;

mod jni;
mod jni_sfu;
mod jni_signal;
