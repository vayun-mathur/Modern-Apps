//! Git packfile v2 (`.pack`) and index v2 (`.idx`) reader and stream unpacker.
//!
//! Supports all canonical Git object types (`OBJ_COMMIT`, `OBJ_TREE`, `OBJ_BLOB`, `OBJ_TAG`)
//! plus both delta encodings (`OBJ_OFS_DELTA` and `OBJ_REF_DELTA`) with arbitrarily nested
//! delta chains (bounded by [`MAX_DELTA_DEPTH`]).

use std::collections::HashMap;

use flate2::{Decompress, FlushDecompress, Status};

use crate::error::{GitError, GitResult};
use crate::object::{GitObject, ObjectKind};
use crate::oid::{sha1_bytes, Oid};

const IDX_MAGIC: [u8; 4] = [0xff, b't', b'O', b'c'];
const PACK_MAGIC: &[u8; 4] = b"PACK";
const MAX_DELTA_DEPTH: usize = 128;

/// Parsed Git pack index v2 (`.idx`) mapping [`Oid`]s to byte offsets in the sibling `.pack`.
#[derive(Debug, Clone)]
pub struct PackIdx {
    fanout: [u32; 256],
    raw: Vec<u8>,
    count: usize,
}

impl PackIdx {
    /// Parses a Git pack index v2 byte buffer.
    pub fn parse(raw: Vec<u8>) -> GitResult<Self> {
        if raw.len() < 8 + 256 * 4 + 40 {
            return Err(GitError::state("pack index too short"));
        }
        if raw.get(..4) != Some(&IDX_MAGIC) {
            return Err(GitError::state("unsupported pack index magic (only v2 supported)"));
        }
        let ver = read_be_u32(&raw, 4)?;
        if ver != 2 {
            return Err(GitError::state(format!("unsupported pack index version: {ver}")));
        }
        let mut fanout = [0u32; 256];
        for (i, slot) in fanout.iter_mut().enumerate() {
            *slot = read_be_u32(&raw, 8 + i * 4)?;
        }
        let count = fanout.get(255).copied().unwrap_or(0) as usize;
        let min_len = 8usize
            .checked_add(256 * 4)
            .and_then(|v| v.checked_add(count.checked_mul(28)?))
            .and_then(|v| v.checked_add(40))
            .ok_or_else(|| GitError::state("pack index size overflow"))?;
        if raw.len() < min_len {
            return Err(GitError::state("truncated pack index"));
        }
        Ok(Self { fanout, raw, count })
    }

    /// Looks up `oid` in the index and returns its byte offset in the `.pack` file.
    pub fn lookup(&self, oid: Oid) -> Option<u64> {
        let first = usize::from(*oid.as_bytes().first()?);
        let lo = if first == 0 { 0 } else { *self.fanout.get(first - 1)? as usize };
        let hi = *self.fanout.get(first)? as usize;
        if lo >= hi || hi > self.count {
            return None;
        }
        let oids_base = 8 + 256 * 4;
        let mut left = lo;
        let mut right = hi;
        while left < right {
            let mid = left + (right - left) / 2;
            let start = oids_base + mid * 20;
            let cand = self.raw.get(start..start + 20)?;
            match cand.cmp(oid.as_bytes().as_slice()) {
                std::cmp::Ordering::Equal => return self.offset_at(mid),
                std::cmp::Ordering::Less => left = mid + 1,
                std::cmp::Ordering::Greater => right = mid,
            }
        }
        None
    }

    fn offset_at(&self, index: usize) -> Option<u64> {
        let offsets32_base = 8 + 256 * 4 + self.count * 20 + self.count * 4;
        let raw_off = read_be_u32(&self.raw, offsets32_base + index * 4).ok()?;
        if raw_off & 0x8000_0000 == 0 {
            Some(u64::from(raw_off))
        } else {
            let ext_idx = (raw_off & 0x7fff_ffff) as usize;
            let offsets64_base = offsets32_base + self.count * 4;
            read_be_u64(&self.raw, offsets64_base + ext_idx * 8).ok()
        }
    }
}

/// Reads and fully resolves one object at `offset` inside a `.pack` buffer.
pub fn read_pack_object_at<F>(pack: &[u8], offset: u64, resolve_ref: &F) -> GitResult<GitObject>
where
    F: Fn(Oid) -> GitResult<GitObject>,
{
    read_pack_object_depth(pack, offset, resolve_ref, 0)
}

fn read_pack_object_depth<F>(
    pack: &[u8],
    offset: u64,
    resolve_ref: &F,
    depth: usize,
) -> GitResult<GitObject>
where
    F: Fn(Oid) -> GitResult<GitObject>,
{
    if depth > MAX_DELTA_DEPTH {
        return Err(GitError::state("pack delta chain exceeded maximum depth"));
    }
    let pos = usize::try_from(offset).map_err(|_| GitError::state("pack offset overflow"))?;
    let (raw_entry, _next_pos) = decode_raw_entry(pack, pos)?;
    match raw_entry {
        RawPackEntry::Base(obj) => Ok(obj),
        RawPackEntry::OfsDelta { neg_offset, delta } => {
            let base_offset = offset
                .checked_sub(neg_offset)
                .ok_or_else(|| GitError::state("OFS_DELTA negative offset underflow"))?;
            let base = read_pack_object_depth(pack, base_offset, resolve_ref, depth + 1)?;
            let data = apply_delta(&base.data, &delta)?;
            Ok(GitObject { kind: base.kind, data })
        }
        RawPackEntry::RefDelta { base_oid, delta } => {
            let base = resolve_ref(base_oid)?;
            let data = apply_delta(&base.data, &delta)?;
            Ok(GitObject { kind: base.kind, data })
        }
    }
}

/// Unpacks a complete Git packfile v2 stream into `(Oid, GitObject)` pairs.
///
/// Resolves both `OFS_DELTA` and `REF_DELTA` entries (including thin packs whose `REF_DELTA`
/// bases already exist in the local object store, consulted via `existing_lookup`).
pub fn unpack_pack_stream<F>(pack: &[u8], existing_lookup: &F) -> GitResult<Vec<(Oid, GitObject)>>
where
    F: Fn(Oid) -> GitResult<GitObject>,
{
    if pack.len() < 32 {
        return Err(GitError::state("packfile too short"));
    }
    if pack.get(..4) != Some(PACK_MAGIC.as_slice()) {
        return Err(GitError::state("invalid packfile magic"));
    }
    let version = read_be_u32(pack, 4)?;
    if version != 2 {
        return Err(GitError::state(format!("unsupported packfile version: {version}")));
    }
    let expected_count = read_be_u32(pack, 8)? as usize;

    // Verify trailing 20-byte SHA-1 checksum over the pack payload.
    let body_end = pack.len() - 20;
    let body = pack.get(..body_end).ok_or_else(|| GitError::state("pack body slice"))?;
    let trailer = pack.get(body_end..).ok_or_else(|| GitError::state("pack trailer slice"))?;
    let expected_sha = Oid::from_slice(trailer)?;
    let actual_sha = sha1_bytes(body);
    if actual_sha != expected_sha {
        return Err(GitError::state(format!(
            "packfile checksum mismatch: expected {expected_sha}, got {actual_sha}"
        )));
    }

    let mut by_offset: HashMap<usize, GitObject> = HashMap::with_capacity(expected_count);
    let mut by_oid: HashMap<Oid, GitObject> = HashMap::with_capacity(expected_count);
    let mut pending_ofs: Vec<(usize, usize, Vec<u8>)> = Vec::new();
    let mut pending_ref: Vec<(usize, Oid, Vec<u8>)> = Vec::new();

    let mut pos = 12usize;
    for _ in 0..expected_count {
        let entry_start = pos;
        let (raw, next_pos) = decode_raw_entry(body, pos)?;
        pos = next_pos;
        match raw {
            RawPackEntry::Base(obj) => {
                let oid = obj.oid();
                let _ = by_offset.insert(entry_start, obj.clone());
                let _ = by_oid.insert(oid, obj);
            }
            RawPackEntry::OfsDelta { neg_offset, delta } => {
                let neg = usize::try_from(neg_offset)
                    .map_err(|_| GitError::state("OFS_DELTA offset overflow"))?;
                let base_pos = entry_start
                    .checked_sub(neg)
                    .ok_or_else(|| GitError::state("OFS_DELTA underflow"))?;
                if let Some(base) = by_offset.get(&base_pos).cloned() {
                    let obj = GitObject { kind: base.kind, data: apply_delta(&base.data, &delta)? };
                    let oid = obj.oid();
                    let _ = by_offset.insert(entry_start, obj.clone());
                    let _ = by_oid.insert(oid, obj);
                } else {
                    pending_ofs.push((entry_start, base_pos, delta));
                }
            }
            RawPackEntry::RefDelta { base_oid, delta } => {
                pending_ref.push((entry_start, base_oid, delta));
            }
        }
    }

    resolve_pending_deltas(&mut by_offset, &mut by_oid, pending_ofs, pending_ref, existing_lookup)?;

    Ok(by_oid.into_iter().collect())
}

fn resolve_pending_deltas<F>(
    by_offset: &mut HashMap<usize, GitObject>,
    by_oid: &mut HashMap<Oid, GitObject>,
    mut pending_ofs: Vec<(usize, usize, Vec<u8>)>,
    mut pending_ref: Vec<(usize, Oid, Vec<u8>)>,
    existing_lookup: &F,
) -> GitResult<()>
where
    F: Fn(Oid) -> GitResult<GitObject>,
{
    while !pending_ofs.is_empty() || !pending_ref.is_empty() {
        let mut progressed = false;

        let mut next_ofs = Vec::new();
        for (entry_start, base_pos, delta) in pending_ofs {
            if let Some(base) = by_offset.get(&base_pos).cloned() {
                let obj = GitObject { kind: base.kind, data: apply_delta(&base.data, &delta)? };
                let oid = obj.oid();
                let _ = by_offset.insert(entry_start, obj.clone());
                let _ = by_oid.insert(oid, obj);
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
                existing_lookup(base_oid).ok()
            };
            if let Some(base) = base {
                let obj = GitObject { kind: base.kind, data: apply_delta(&base.data, &delta)? };
                let oid = obj.oid();
                let _ = by_offset.insert(entry_start, obj.clone());
                let _ = by_oid.insert(oid, obj);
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

enum RawPackEntry {
    Base(GitObject),
    OfsDelta { neg_offset: u64, delta: Vec<u8> },
    RefDelta { base_oid: Oid, delta: Vec<u8> },
}

fn decode_raw_entry(pack: &[u8], start: usize) -> GitResult<(RawPackEntry, usize)> {
    let mut pos = start;
    let first = *pack.get(pos).ok_or_else(|| GitError::state("truncated pack entry header"))?;
    pos += 1;
    let obj_type = (first >> 4) & 0x07;
    let mut size = u64::from(first & 0x0f);
    let mut shift = 4u32;
    let mut cont = first & 0x80 != 0;
    while cont {
        let b = *pack.get(pos).ok_or_else(|| GitError::state("truncated pack size varint"))?;
        pos += 1;
        if shift >= 64 {
            return Err(GitError::state("pack size varint overflow"));
        }
        size |= u64::from(b & 0x7f) << shift;
        shift += 7;
        cont = b & 0x80 != 0;
    }

    match obj_type {
        1..=4 => {
            let kind = ObjectKind::from_pack_type_id(obj_type)?;
            let (data, consumed) = inflate_zlib_exact(pack, pos, size as usize)?;
            Ok((RawPackEntry::Base(GitObject { kind, data }), pos + consumed))
        }
        6 => {
            let b0 = *pack.get(pos).ok_or_else(|| GitError::state("truncated OFS_DELTA offset"))?;
            pos += 1;
            let mut neg = u64::from(b0 & 0x7f);
            let mut more = b0 & 0x80 != 0;
            while more {
                let b =
                    *pack.get(pos).ok_or_else(|| GitError::state("truncated OFS_DELTA offset"))?;
                pos += 1;
                neg = neg
                    .checked_add(1)
                    .and_then(|v| v.checked_shl(7))
                    .ok_or_else(|| GitError::state("OFS_DELTA offset overflow"))?
                    | u64::from(b & 0x7f);
                more = b & 0x80 != 0;
            }
            let (delta, consumed) = inflate_zlib_exact(pack, pos, size as usize)?;
            Ok((RawPackEntry::OfsDelta { neg_offset: neg, delta }, pos + consumed))
        }
        7 => {
            let oid_slice = pack
                .get(pos..pos + 20)
                .ok_or_else(|| GitError::state("truncated REF_DELTA base OID"))?;
            let base_oid = Oid::from_slice(oid_slice)?;
            pos += 20;
            let (delta, consumed) = inflate_zlib_exact(pack, pos, size as usize)?;
            Ok((RawPackEntry::RefDelta { base_oid, delta }, pos + consumed))
        }
        _ => Err(GitError::state(format!("invalid pack object type: {obj_type}"))),
    }
}

/// Inflates one zlib stream starting at `pack[start..]` and returns `(output, bytes_consumed)`.
fn inflate_zlib_exact(
    pack: &[u8],
    start: usize,
    expected_size: usize,
) -> GitResult<(Vec<u8>, usize)> {
    let input = pack.get(start..).ok_or_else(|| GitError::state("zlib start out of bounds"))?;
    let mut decomp = Decompress::new(true);
    let mut out = Vec::with_capacity(expected_size.min(1024 * 1024));
    let mut chunk = [0u8; 8192];

    loop {
        let in_pos = decomp.total_in() as usize;
        let remaining = input.get(in_pos..).unwrap_or(&[]);
        let before_out = decomp.total_out();
        let status = decomp
            .decompress(remaining, &mut chunk, FlushDecompress::None)
            .map_err(|e| GitError::state(format!("zlib inflate error: {e}")))?;
        let produced = (decomp.total_out() - before_out) as usize;
        if let Some(slice) = chunk.get(..produced) {
            out.extend_from_slice(slice);
        }
        match status {
            Status::StreamEnd => break,
            Status::Ok | Status::BufError => {
                if produced == 0 && decomp.total_in() as usize == in_pos {
                    return Err(GitError::state("truncated zlib stream in packfile"));
                }
            }
        }
    }

    if out.len() != expected_size {
        return Err(GitError::state(format!(
            "pack entry size mismatch: header {expected_size}, inflated {}",
            out.len()
        )));
    }
    Ok((out, decomp.total_in() as usize))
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
            out.extend_from_slice(slice);
        } else if cmd > 0 {
            let len = usize::from(cmd);
            let slice = delta
                .get(pos..pos + len)
                .ok_or_else(|| GitError::state("delta insert out of bounds"))?;
            out.extend_from_slice(slice);
            pos += len;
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
        if shift >= usize::BITS {
            return Err(GitError::state("delta varint overflow"));
        }
        result |= usize::from(b & 0x7f) << shift;
        if b & 0x80 == 0 {
            return Ok(result);
        }
        shift += 7;
    }
}

fn read_be_u32(buf: &[u8], offset: usize) -> GitResult<u32> {
    let slice =
        buf.get(offset..offset + 4).ok_or_else(|| GitError::state("unexpected EOF reading u32"))?;
    let arr: [u8; 4] = slice.try_into().map_err(|_| GitError::state("u32 slice"))?;
    Ok(u32::from_be_bytes(arr))
}

fn read_be_u64(buf: &[u8], offset: usize) -> GitResult<u64> {
    let slice =
        buf.get(offset..offset + 8).ok_or_else(|| GitError::state("unexpected EOF reading u64"))?;
    let arr: [u8; 8] = slice.try_into().map_err(|_| GitError::state("u64 slice"))?;
    Ok(u64::from_be_bytes(arr))
}
