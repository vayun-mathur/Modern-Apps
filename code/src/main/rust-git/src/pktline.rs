//! Git Smart HTTP Protocol v1 pkt-line framing, ref advertisement, sideband, and report-status.

use std::collections::BTreeMap;

use crate::error::{GitError, GitResult};
use crate::oid::Oid;

/// Flush packet (`0000`).
pub const FLUSH_PKT: &[u8; 4] = b"0000";

/// One parsed pkt-line frame.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PktLine {
    /// Flush packet (`0000`).
    Flush,
    /// Delimiter packet (`0001`).
    Delim,
    /// Payload bytes (without the 4-byte hex length prefix).
    Data(Vec<u8>),
}

/// Parsed Smart HTTP ref advertisement returned by `/info/refs?service=...`.
#[derive(Debug, Clone, Default)]
pub struct RemoteRefs {
    /// `ref_name -> Oid` (e.g. `"HEAD"`, `"refs/heads/main"`).
    pub refs: BTreeMap<String, Oid>,
    /// Symbolic `HEAD` target advertised via `symref=HEAD:...`, if any.
    pub head_symref: Option<String>,
    /// Advertised server capability tokens.
    pub capabilities: Vec<String>,
}

impl RemoteRefs {
    /// Returns true if the server advertised `cap`.
    pub fn has_capability(&self, cap: &str) -> bool {
        self.capabilities.iter().any(|c| c == cap || c.starts_with(&format!("{cap}=")))
    }
}

/// Encodes `payload` as a pkt-line (`4-hex-len` including header + payload).
pub fn encode_pkt_line(payload: &[u8]) -> GitResult<Vec<u8>> {
    let total =
        payload.len().checked_add(4).ok_or_else(|| GitError::state("pkt-line length overflow"))?;
    if total > 0xffff {
        return Err(GitError::state(format!("pkt-line payload too large: {total}")));
    }
    let mut out = Vec::with_capacity(total);
    out.extend_from_slice(format!("{total:04x}").as_bytes());
    out.extend_from_slice(payload);
    Ok(out)
}

/// Reads one pkt-line at `pos`, returning `(line, next_pos)` or `Ok(None)` at EOF.
pub fn read_one_pkt(buf: &[u8], pos: usize) -> GitResult<Option<(PktLine, usize)>> {
    if pos >= buf.len() {
        return Ok(None);
    }
    let hdr_end =
        pos.checked_add(4).ok_or_else(|| GitError::state("pkt-line header offset overflow"))?;
    let hdr =
        buf.get(pos..hdr_end).ok_or_else(|| GitError::state("truncated pkt-line length header"))?;
    if !hdr.iter().all(u8::is_ascii_hexdigit) {
        return Err(GitError::state("invalid pkt-line hex length header"));
    }
    let hdr_str =
        std::str::from_utf8(hdr).map_err(|_| GitError::state("non-ASCII pkt-line length"))?;
    let len = usize::from_str_radix(hdr_str, 16)
        .map_err(|_| GitError::state(format!("invalid pkt-line hex length: '{hdr_str}'")))?;
    match len {
        0 => Ok(Some((PktLine::Flush, hdr_end))),
        1 => Ok(Some((PktLine::Delim, hdr_end))),
        2 | 3 => Err(GitError::state(format!("invalid pkt-line length: {len}"))),
        _ => {
            let end =
                pos.checked_add(len).ok_or_else(|| GitError::state("pkt-line end overflow"))?;
            let payload = buf
                .get(hdr_end..end)
                .ok_or_else(|| GitError::state("truncated pkt-line payload"))?;
            Ok(Some((PktLine::Data(payload.to_vec()), end)))
        }
    }
}

/// Parses a Smart HTTP `/info/refs?service=<service>` body into [`RemoteRefs`].
pub fn parse_ref_advertisement(body: &[u8], expected_service: &str) -> GitResult<RemoteRefs> {
    let mut out = RemoteRefs::default();
    let mut pos = 0usize;
    let mut saw_first_ref = false;

    while let Some((pkt, next_pos)) = read_one_pkt(body, pos)? {
        pos = next_pos;
        let PktLine::Data(data) = pkt else {
            continue;
        };
        let text = String::from_utf8_lossy(&data);
        let trimmed = text.trim_end_matches(['\n', '\r']);
        if trimmed.starts_with('#') {
            let expected_banner = format!("# service={expected_service}");
            if trimmed != expected_banner {
                return Err(GitError::state(format!(
                    "unexpected git service banner: '{trimmed}' (expected '{expected_banner}')"
                )));
            }
            continue;
        }
        let (ref_part, caps_part) = if !saw_first_ref {
            saw_first_ref = true;
            match trimmed.split_once('\0') {
                Some((r, c)) => (r, Some(c)),
                None => (trimmed, None),
            }
        } else {
            (trimmed, None)
        };
        if let Some(caps) = caps_part {
            for tok in caps.split_whitespace() {
                if let Some(target) = tok.strip_prefix("symref=HEAD:") {
                    out.head_symref = Some(target.to_string());
                }
                out.capabilities.push(tok.to_string());
            }
        }
        let Some((hex, name)) = ref_part.split_once(' ') else { continue };
        let Ok(oid) = Oid::from_hex(hex) else { continue };
        if name == "capabilities^{}" && oid.is_zero() {
            continue;
        }
        if !name.ends_with("^{}") {
            let _ = out.refs.insert(name.to_string(), oid);
        }
    }
    Ok(out)
}

/// Extracts the raw `PACK...` byte stream from a `POST /git-upload-pack` response.
///
/// Handles both `side-band-64k` / `side-band` multiplexed pkt-lines (channel 1 = pack data,
/// channel 2 = progress ignored, channel 3 = fatal server error) and raw `PACK` responses.
pub fn extract_pack_from_upload_response(body: &[u8], use_sideband: bool) -> GitResult<Vec<u8>> {
    let mut pos = 0usize;
    let mut pack = Vec::new();

    // Consume leading NAK / ACK pkt-lines.
    while pos < body.len() {
        if body.get(pos..pos + 4) == Some(b"PACK".as_slice()) {
            return Ok(body.get(pos..).unwrap_or(&[]).to_vec());
        }
        let Some((pkt, next_pos)) = read_one_pkt(body, pos)? else { break };
        pos = next_pos;
        match pkt {
            PktLine::Flush | PktLine::Delim => continue,
            PktLine::Data(data) => {
                if data == b"NAK\n" || data == b"NAK" || data.starts_with(b"ACK ") {
                    if !use_sideband {
                        break;
                    }
                    continue;
                }
                if use_sideband {
                    handle_sideband_frame(&data, &mut pack)?;
                } else {
                    pack.extend_from_slice(&data);
                }
            }
        }
    }

    if !use_sideband {
        if let Some(rest) = body.get(pos..) {
            if rest.starts_with(b"PACK") {
                return Ok(rest.to_vec());
            }
        }
    }

    if pack.is_empty() {
        return Err(GitError::state("server returned empty pack stream"));
    }
    Ok(pack)
}

fn handle_sideband_frame(data: &[u8], pack: &mut Vec<u8>) -> GitResult<()> {
    let Some((&channel, payload)) = data.split_first() else { return Ok(()) };
    match channel {
        1 => {
            pack.extend_from_slice(payload);
            Ok(())
        }
        2 => Ok(()), // Progress message — ignored.
        3 => {
            let msg = String::from_utf8_lossy(payload).trim().to_string();
            Err(GitError::state(format!("remote error: {msg}")))
        }
        _ => Err(GitError::state(format!("unexpected sideband channel: {channel}"))),
    }
}

/// Parses a `POST /git-receive-pack` `report-status` response (with or without side-band-64k).
pub fn parse_receive_pack_status(body: &[u8], use_sideband: bool) -> GitResult<()> {
    let status_bytes = if use_sideband {
        let mut unpacked = Vec::new();
        let mut pos = 0usize;
        while let Some((pkt, next_pos)) = read_one_pkt(body, pos)? {
            pos = next_pos;
            if let PktLine::Data(data) = pkt {
                handle_sideband_frame(&data, &mut unpacked)?;
            }
        }
        unpacked
    } else {
        body.to_vec()
    };

    let mut pos = 0usize;
    let mut saw_unpack_ok = false;
    while let Some((pkt, next_pos)) = read_one_pkt(&status_bytes, pos)? {
        pos = next_pos;
        let PktLine::Data(data) = pkt else { continue };
        let line = String::from_utf8_lossy(&data);
        let trimmed = line.trim_end_matches(['\n', '\r']);
        if trimmed == "unpack ok" {
            saw_unpack_ok = true;
        } else if let Some(err) = trimmed.strip_prefix("unpack ") {
            return Err(GitError::state(format!("remote unpack failed: {err}")));
        } else if let Some(ng) = trimmed.strip_prefix("ng ") {
            return Err(GitError::state(format!("push rejected: {ng}")));
        }
    }

    if !saw_unpack_ok && !status_bytes.is_empty() {
        return Err(GitError::state("remote did not confirm 'unpack ok'"));
    }
    Ok(())
}
