//! Git packfile binary delta application and pending-delta chain resolution.

use std::collections::HashMap;

use crate::error::{GitError, GitResult};
use crate::object::GitObject;
use crate::oid::Oid;
use crate::pack_read::{account_bytes, MAX_DELTA_DEPTH, MAX_OBJECT_SIZE};

/// Resolves deferred `OFS_DELTA` and `REF_DELTA` entries against unpacked and local store objects.
pub(crate) fn resolve_pending_deltas<F>(
    by_offset: &mut HashMap<usize, (GitObject, usize)>,
    by_oid: &mut HashMap<Oid, (GitObject, usize)>,
    mut pending_ofs: Vec<(usize, usize, Vec<u8>)>,
    mut pending_ref: Vec<(usize, Oid, Vec<u8>)>,
    existing_lookup: &F,
    total_bytes: &mut usize,
) -> GitResult<()>
where
    F: Fn(Oid) -> GitResult<GitObject>,
{
    let mut rounds = 0usize;
    while !pending_ofs.is_empty() || !pending_ref.is_empty() {
        rounds += 1;
        if rounds > MAX_DELTA_DEPTH {
            return Err(GitError::state("pack delta chain exceeded maximum depth"));
        }
        let mut progressed = false;

        let mut next_ofs = Vec::new();
        for (entry_start, base_pos, delta) in pending_ofs {
            if let Some((base, base_depth)) = by_offset.get(&base_pos).cloned() {
                let next_depth = base_depth + 1;
                if next_depth > MAX_DELTA_DEPTH {
                    return Err(GitError::state("pack delta chain exceeded maximum depth"));
                }
                let data = apply_delta(&base.data, &delta)?;
                account_bytes(total_bytes, data.len())?;
                let obj = GitObject { kind: base.kind, data };
                let oid = obj.oid();
                let _ = by_offset.insert(entry_start, (obj.clone(), next_depth));
                let _ = by_oid.insert(oid, (obj, next_depth));
                progressed = true;
            } else {
                next_ofs.push((entry_start, base_pos, delta));
            }
        }
        pending_ofs = next_ofs;

        let mut next_ref = Vec::new();
        for (entry_start, base_oid, delta) in pending_ref {
            let base = if let Some(found) = by_oid.get(&base_oid).cloned() {
                Some(found)
            } else {
                existing_lookup(base_oid).ok().map(|o| (o, 0))
            };
            if let Some((base, base_depth)) = base {
                let next_depth = base_depth + 1;
                if next_depth > MAX_DELTA_DEPTH {
                    return Err(GitError::state("pack delta chain exceeded maximum depth"));
                }
                let data = apply_delta(&base.data, &delta)?;
                account_bytes(total_bytes, data.len())?;
                let obj = GitObject { kind: base.kind, data };
                let oid = obj.oid();
                let _ = by_offset.insert(entry_start, (obj.clone(), next_depth));
                let _ = by_oid.insert(oid, (obj, next_depth));
                progressed = true;
            } else {
                next_ref.push((entry_start, base_oid, delta));
            }
        }
        pending_ref = next_ref;

        if !progressed {
            return Err(GitError::state(format!(
                "unresolved pack deltas remaining (ofs={}, ref={})",
                pending_ofs.len(),
                pending_ref.len()
            )));
        }
    }
    Ok(())
}

/// Applies a Git binary delta instruction stream to `base`.
pub fn apply_delta(base: &[u8], delta: &[u8]) -> GitResult<Vec<u8>> {
    let mut pos = 0usize;
    let src_size = read_delta_varint(delta, &mut pos)?;
    if src_size != base.len() {
        return Err(GitError::state(format!(
            "delta source size mismatch: expected {src_size}, base is {}",
            base.len()
        )));
    }
    let dst_size = read_delta_varint(delta, &mut pos)?;
    if dst_size > MAX_OBJECT_SIZE {
        return Err(GitError::state(format!(
            "delta target size {dst_size} exceeds maximum {MAX_OBJECT_SIZE}"
        )));
    }
    let mut out = Vec::with_capacity(dst_size.min(4 * 1024 * 1024));

    while pos < delta.len() {
        let cmd = *delta.get(pos).ok_or_else(|| GitError::state("truncated delta"))?;
        pos += 1;
        if cmd & 0x80 != 0 {
            let mut cp_off = 0usize;
            let mut cp_size = 0usize;
            for bit in 0..4usize {
                if cmd & (1u8 << bit) != 0 {
                    let b = *delta
                        .get(pos)
                        .ok_or_else(|| GitError::state("truncated delta copy offset"))?;
                    pos += 1;
                    cp_off |= usize::from(b) << (bit * 8);
                }
            }
            for bit in 0..3usize {
                if cmd & (1u8 << (bit + 4)) != 0 {
                    let b = *delta
                        .get(pos)
                        .ok_or_else(|| GitError::state("truncated delta copy size"))?;
                    pos += 1;
                    cp_size |= usize::from(b) << (bit * 8);
                }
            }
            if cp_size == 0 {
                cp_size = 0x10000;
            }
            let end = cp_off
                .checked_add(cp_size)
                .ok_or_else(|| GitError::state("delta copy range overflow"))?;
            let slice =
                base.get(cp_off..end).ok_or_else(|| GitError::state("delta copy out of bounds"))?;
            if out.len().saturating_add(slice.len()) > dst_size {
                return Err(GitError::state("delta copy exceeds declared target size"));
            }
            out.extend_from_slice(slice);
        } else if cmd > 0 {
            let len = usize::from(cmd);
            let ins_end = pos
                .checked_add(len)
                .ok_or_else(|| GitError::state("delta insert range overflow"))?;
            let slice = delta
                .get(pos..ins_end)
                .ok_or_else(|| GitError::state("delta insert out of bounds"))?;
            if out.len().saturating_add(slice.len()) > dst_size {
                return Err(GitError::state("delta insert exceeds declared target size"));
            }
            out.extend_from_slice(slice);
            pos = ins_end;
        } else {
            return Err(GitError::state("invalid delta command byte 0x00"));
        }
    }

    if out.len() != dst_size {
        return Err(GitError::state(format!(
            "delta target size mismatch: expected {dst_size}, produced {}",
            out.len()
        )));
    }
    Ok(out)
}

fn read_delta_varint(data: &[u8], pos: &mut usize) -> GitResult<usize> {
    let mut result = 0usize;
    let mut shift = 0u32;
    loop {
        let b = *data.get(*pos).ok_or_else(|| GitError::state("truncated delta varint"))?;
        *pos += 1;
        let low = usize::from(b & 0x7f);
        if shift >= usize::BITS || (shift > 0 && (low >> (usize::BITS - shift)) != 0) {
            return Err(GitError::state("delta varint overflow"));
        }
        result |= low << shift;
        if b & 0x80 == 0 {
            return Ok(result);
        }
        shift += 7;
    }
}
