//! Git packfile v2 (`.pack`) and index v2 (`.idx`) reader and stream unpacker.
//!
//! Supports all canonical Git object types (`OBJ_COMMIT`, `OBJ_TREE`, `OBJ_BLOB`, `OBJ_TAG`)
//! plus both delta encodings (`OBJ_OFS_DELTA` and `OBJ_REF_DELTA`) with arbitrarily nested
//! delta chains (bounded by `MAX_DELTA_DEPTH`).

use std::collections::HashMap;

use flate2::{Decompress, FlushDecompress, Status};

use crate::error::{GitError, GitResult};
use crate::object::{GitObject, ObjectKind};
use crate::oid::{sha1_bytes, Oid};
pub use crate::pack_delta::apply_delta;
use crate::pack_delta::resolve_pending_deltas;

const IDX_MAGIC: [u8; 4] = [0xff, b't', b'O', b'c'];
const PACK_MAGIC: &[u8; 4] = b"PACK";
pub(crate) const MAX_DELTA_DEPTH: usize = 128;
/// Maximum uncompressed size of a single Git object or delta payload (64 MiB).
pub const MAX_OBJECT_SIZE: usize = 64 * 1024 * 1024;
/// Maximum cumulative unpacked bytes permitted when unpacking a single packfile (256 MiB).
pub const MAX_PACK_TOTAL_BYTES: usize = 256 * 1024 * 1024;
/// Maximum number of objects permitted in a single packfile header.
pub const MAX_PACK_OBJECTS: usize = 1_000_000;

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
        let mut prev = 0u32;
        for (i, slot) in fanout.iter_mut().enumerate() {
            let val = read_be_u32(&raw, 8 + i * 4)?;
            if val < prev {
                return Err(GitError::state("non-monotonic pack index fanout table"));
            }
            *slot = val;
            prev = val;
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
        let raw_off =
            read_be_u32(&self.raw, offsets32_base.checked_add(index.checked_mul(4)?)?).ok()?;
        if raw_off & 0x8000_0000 == 0 {
            Some(u64::from(raw_off))
        } else {
            let ext_idx = (raw_off & 0x7fff_ffff) as usize;
            let offsets64_base = offsets32_base.checked_add(self.count.checked_mul(4)?)?;
            let ext_pos = offsets64_base.checked_add(ext_idx.checked_mul(8)?)?;
            read_be_u64(&self.raw, ext_pos).ok()
        }
    }
}

/// Reads and fully resolves one object at `offset` inside a `.pack` buffer.
pub fn read_pack_object_at<F>(pack: &[u8], offset: u64, resolve_ref: &F) -> GitResult<GitObject>
where
    F: Fn(Oid) -> GitResult<GitObject>,
{
    read_pack_object_depth_with(pack, offset, &|oid, _| resolve_ref(oid), 0)
}

pub(crate) fn read_pack_object_depth_with<F>(
    pack: &[u8],
    offset: u64,
    resolve_ref: &F,
    depth: usize,
) -> GitResult<GitObject>
where
    F: Fn(Oid, usize) -> GitResult<GitObject>,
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
            let base = read_pack_object_depth_with(pack, base_offset, resolve_ref, depth + 1)?;
            let data = apply_delta(&base.data, &delta)?;
            Ok(GitObject { kind: base.kind, data })
        }
        RawPackEntry::RefDelta { base_oid, delta } => {
            let base = resolve_ref(base_oid, depth + 1)?;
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

    // Each pack entry requires at least 2 bytes (1-byte header + >=1 byte compressed stream).
    let max_possible = body_end.saturating_sub(12) / 2;
    if expected_count > max_possible || expected_count > MAX_PACK_OBJECTS {
        return Err(GitError::state(format!(
            "packfile object count {expected_count} exceeds bounds for {body_end}-byte pack"
        )));
    }

    let init_cap = expected_count.min(4096);
    let mut by_offset: HashMap<usize, (GitObject, usize)> = HashMap::with_capacity(init_cap);
    let mut by_oid: HashMap<Oid, (GitObject, usize)> = HashMap::with_capacity(init_cap);
    let mut pending_ofs: Vec<(usize, usize, Vec<u8>)> = Vec::new();
    let mut pending_ref: Vec<(usize, Oid, Vec<u8>)> = Vec::new();
    let mut total_bytes = 0usize;

    let mut pos = 12usize;
    for _ in 0..expected_count {
        let entry_start = pos;
        let (raw, next_pos) = decode_raw_entry(body, pos)?;
        pos = next_pos;
        match raw {
            RawPackEntry::Base(obj) => {
                account_bytes(&mut total_bytes, obj.data.len())?;
                let oid = obj.oid();
                let _ = by_offset.insert(entry_start, (obj.clone(), 0));
                let _ = by_oid.insert(oid, (obj, 0));
            }
            RawPackEntry::OfsDelta { neg_offset, delta } => {
                account_bytes(&mut total_bytes, delta.len())?;
                let neg = usize::try_from(neg_offset)
                    .map_err(|_| GitError::state("OFS_DELTA offset overflow"))?;
                let base_pos = entry_start
                    .checked_sub(neg)
                    .ok_or_else(|| GitError::state("OFS_DELTA underflow"))?;
                if let Some((base, base_depth)) = by_offset.get(&base_pos).cloned() {
                    let next_depth = base_depth + 1;
                    if next_depth > MAX_DELTA_DEPTH {
                        return Err(GitError::state("pack delta chain exceeded maximum depth"));
                    }
                    let data = apply_delta(&base.data, &delta)?;
                    account_bytes(&mut total_bytes, data.len())?;
                    let obj = GitObject { kind: base.kind, data };
                    let oid = obj.oid();
                    let _ = by_offset.insert(entry_start, (obj.clone(), next_depth));
                    let _ = by_oid.insert(oid, (obj, next_depth));
                } else {
                    pending_ofs.push((entry_start, base_pos, delta));
                }
            }
            RawPackEntry::RefDelta { base_oid, delta } => {
                account_bytes(&mut total_bytes, delta.len())?;
                pending_ref.push((entry_start, base_oid, delta));
            }
        }
    }

    resolve_pending_deltas(
        &mut by_offset,
        &mut by_oid,
        pending_ofs,
        pending_ref,
        existing_lookup,
        &mut total_bytes,
    )?;

    Ok(by_oid.into_iter().map(|(oid, (obj, _))| (oid, obj)).collect())
}

pub(crate) fn account_bytes(total: &mut usize, add: usize) -> GitResult<()> {
    let next = total.checked_add(add).ok_or_else(|| GitError::state("pack total size overflow"))?;
    if next > MAX_PACK_TOTAL_BYTES {
        return Err(GitError::state("packfile exceeded maximum unpacked size"));
    }
    *total = next;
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
        let low = u64::from(b & 0x7f);
        if shift >= 64 || (low >> (64 - shift)) != 0 {
            return Err(GitError::state("pack size varint overflow"));
        }
        size |= low << shift;
        shift += 7;
        cont = b & 0x80 != 0;
    }

    let expected_size =
        usize::try_from(size).map_err(|_| GitError::state("pack entry size exceeds usize"))?;
    if expected_size > MAX_OBJECT_SIZE {
        return Err(GitError::state(format!(
            "pack entry size {expected_size} exceeds maximum {MAX_OBJECT_SIZE}"
        )));
    }

    match obj_type {
        1..=4 => {
            let kind = ObjectKind::from_pack_type_id(obj_type)?;
            let (data, consumed) = inflate_zlib_exact(pack, pos, expected_size)?;
            let next_pos =
                pos.checked_add(consumed).ok_or_else(|| GitError::state("pack pos overflow"))?;
            Ok((RawPackEntry::Base(GitObject { kind, data }), next_pos))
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
            if neg == 0 {
                return Err(GitError::state("invalid zero OFS_DELTA negative offset"));
            }
            let (delta, consumed) = inflate_zlib_exact(pack, pos, expected_size)?;
            let next_pos =
                pos.checked_add(consumed).ok_or_else(|| GitError::state("pack pos overflow"))?;
            Ok((RawPackEntry::OfsDelta { neg_offset: neg, delta }, next_pos))
        }
        7 => {
            let oid_end =
                pos.checked_add(20).ok_or_else(|| GitError::state("REF_DELTA OID pos overflow"))?;
            let oid_slice = pack
                .get(pos..oid_end)
                .ok_or_else(|| GitError::state("truncated REF_DELTA base OID"))?;
            let base_oid = Oid::from_slice(oid_slice)?;
            pos = oid_end;
            let (delta, consumed) = inflate_zlib_exact(pack, pos, expected_size)?;
            let next_pos =
                pos.checked_add(consumed).ok_or_else(|| GitError::state("pack pos overflow"))?;
            Ok((RawPackEntry::RefDelta { base_oid, delta }, next_pos))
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
    if expected_size > MAX_OBJECT_SIZE {
        return Err(GitError::state(format!(
            "pack entry size {expected_size} exceeds maximum {MAX_OBJECT_SIZE}"
        )));
    }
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
        let produced = decomp.total_out().saturating_sub(before_out) as usize;
        if out.len().saturating_add(produced) > expected_size {
            return Err(GitError::state(format!(
                "pack entry inflated beyond declared size {expected_size}"
            )));
        }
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

fn read_be_u32(buf: &[u8], offset: usize) -> GitResult<u32> {
    let end = offset.checked_add(4).ok_or_else(|| GitError::state("u32 offset overflow"))?;
    let slice =
        buf.get(offset..end).ok_or_else(|| GitError::state("unexpected EOF reading u32"))?;
    let arr: [u8; 4] = slice.try_into().map_err(|_| GitError::state("u32 slice"))?;
    Ok(u32::from_be_bytes(arr))
}

fn read_be_u64(buf: &[u8], offset: usize) -> GitResult<u64> {
    let end = offset.checked_add(8).ok_or_else(|| GitError::state("u64 offset overflow"))?;
    let slice =
        buf.get(offset..end).ok_or_else(|| GitError::state("unexpected EOF reading u64"))?;
    let arr: [u8; 8] = slice.try_into().map_err(|_| GitError::state("u64 slice"))?;
    Ok(u64::from_be_bytes(arr))
}
