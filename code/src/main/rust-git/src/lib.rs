//! Pure, safe Rust Git engine (`libcode_git.so`) for the `code` app.
//!
//! Implements local Git repositories (loose objects, packfile v2 with `OFS_DELTA`/`REF_DELTA`,
//! `DIRC` v2/v3 index, refs/`packed-refs`, `.git/config`, `.gitignore`, unified diff, branching,
//! checkout, commits, logs, and disjoint 3-way merges) plus local/`file://` and Smart HTTP v1
//! remotes over `library/jni-http` with zero C dependencies and zero `unsafe` code.

#![forbid(unsafe_code)]

pub mod config;
pub mod diff;
pub mod error;
pub mod http_transport;
pub mod ignore;
pub mod index;
mod jni_api;
pub mod merge;
pub mod object;
pub mod oid;
pub mod ops;
pub mod pack_delta;
pub mod pack_read;
pub mod pack_write;
pub mod pktline;
pub mod refs;
pub mod remote_http;
pub mod remote_local;
pub mod store;
