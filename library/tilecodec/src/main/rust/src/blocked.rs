//! Blocked zstd sections: random-access compression for graph tables.
//!
//! `nodes.bin` (12 B records), `edges.bin` (7 B records) and `elevation.bin`
//! (`i16`s) are read by index throughout routing — `node(id)` is pointer
//! arithmetic — so whole-file compression would cost a full inflate per
//! lookup. Instead each file is independent zstd frames over 4096-record
//! blocks behind a `u64` offset table: a lookup inflates one block (49–196 KB
//! of records) and caches it.
//!
//! Wire (all little-endian):
//!
//! ```text
//! [magic "ZBLK" u32][flags u32][record_len u32][records_per_block u32]
//! [unpacked_len u64][block_count u32][offsets u64 x (block_count + 1)]
//! [zstd frame][zstd frame]...
//! ```
//!
//! * `record_len` is the caller's stride (12/7/2); `records_per_block` is the
//!   blocking (4096). The last block holds the remainder.
//! * `offsets` are absolute from file start; `offsets[block_count]` is the
//!   file end, so a block's length needs no separate table.
//! * A record id maps to `block = id / records_per_block`,
//!   `index = id % records_per_block`, bytes
//!   `block_unpacked[0..] + index * record_len`.
//!
//! `flags` bit 0 ([`BLOCKED_FLAG_COLUMNS`], planet5 graph v9): each block is stored column-wise
//! before zstd -- see [`columns_forward`]. A reader that predates the flag refuses the section.
//!
//! The writer ([`write_blocked`], behind the `write` feature) and the reader
//! ([`Blocked`]) share this layout and nothing else: the MARG version gates
//! which layout a file holds, and the magic cross-checks it.

use crate::proto::{err, Error, Result};

/// Magic opening every blocked section.
pub const BLOCKED_MAGIC: u32 = 0x4B4C_425A; // "ZBLK" LE
/// Header flag: blocks are column-transformed ([`columns_forward`]) before compression.
pub const BLOCKED_FLAG_COLUMNS: u32 = 1;
const KNOWN_BLOCKED_FLAGS: u32 = BLOCKED_FLAG_COLUMNS;

/// The column transform of one block of `record_len`-byte records (in place of the rows):
///
/// 1. when `record_len % 4 == 0`, every 4-byte little-endian word column is replaced by its
///    zigzag-coded wrapping difference from the same word of the previous record (the first
///    record keeps its own value): node coordinates on a space-filling curve and the
///    monotone edge pointer turn into small numbers;
///    otherwise the first 2-byte field is zigzag-coded in place (the edge record's signed
///    target delta), with no differencing;
/// 2. the block is then written as byte planes: byte 0 of every record, then byte 1, ...
///
/// Each block stands alone (differences restart per block), so random access is unchanged.
/// Measured on the planet graph at zstd 19: nodes.bin 3.40 -> 1.92 GB; edge records 4.23 ->
/// 4.04 GB.
pub fn columns_forward(block: &[u8], record_len: usize) -> Vec<u8> {
    let w = record_len;
    let n = block.len() / w;
    let mut t = block[..n * w].to_vec();
    if w % 4 == 0 {
        for col in 0..w / 4 {
            let mut prev = 0u32;
            for i in 0..n {
                let at = i * w + col * 4;
                let v = u32::from_le_bytes(block[at..at + 4].try_into().unwrap());
                let d = v.wrapping_sub(prev) as i32;
                prev = v;
                t[at..at + 4].copy_from_slice(&(((d << 1) ^ (d >> 31)) as u32).to_le_bytes());
            }
        }
    } else if w >= 2 {
        for i in 0..n {
            let at = i * w;
            let v = i16::from_le_bytes([block[at], block[at + 1]]);
            t[at..at + 2].copy_from_slice(&(((v << 1) ^ (v >> 15)) as u16).to_le_bytes());
        }
    }
    let mut out = vec![0u8; n * w];
    for i in 0..n {
        for j in 0..w {
            out[j * n + i] = t[i * w + j];
        }
    }
    out
}

/// The inverse of [`columns_forward`].
pub fn columns_inverse(planes: &[u8], record_len: usize) -> Vec<u8> {
    let w = record_len;
    let n = planes.len() / w;
    let mut t = vec![0u8; n * w];
    for j in 0..w {
        let plane = &planes[j * n..(j + 1) * n];
        for (i, &b) in plane.iter().enumerate() {
            t[i * w + j] = b;
        }
    }
    if w % 4 == 0 {
        for col in 0..w / 4 {
            let mut prev = 0u32;
            for i in 0..n {
                let at = i * w + col * 4;
                let z = u32::from_le_bytes(t[at..at + 4].try_into().unwrap());
                let d = ((z >> 1) as i32) ^ -((z & 1) as i32);
                let v = prev.wrapping_add(d as u32);
                prev = v;
                t[at..at + 4].copy_from_slice(&v.to_le_bytes());
            }
        }
    } else if w >= 2 {
        for i in 0..n {
            let at = i * w;
            let z = u16::from_le_bytes([t[at], t[at + 1]]);
            let v = ((z >> 1) as i16) ^ -((z & 1) as i16);
            t[at..at + 2].copy_from_slice(&v.to_le_bytes());
        }
    }
    t
}

/// Records per zstd frame. 4096 × 12 B = 48 KiB nodes, 4096 × 7 B = 28 KiB
/// edges: small enough to inflate on a lookup, large enough to compress.
pub const BLOCK_RECORDS: u32 = 4096;
/// The zstd level every ZBLK frame is written at. 19 since planet5 (was 10): the planet's
/// nodes shrink 4.34 -> 3.40 GB and edge records 4.61 -> 4.24 GB, decoded by the same reader
/// at ~1.4x the per-block cost (cold blocks only; decoded blocks are cached).
pub const BLOCK_LEVEL: i32 = 19;

/// A parsed blocked section over bytes the caller keeps alive.
///
/// Holds the header + offset table only — no frames are inflated until
/// [`Blocked::block`] is called, so opening is O(table), not O(file).
pub struct Blocked<'a> {
    bytes: &'a [u8],
    flags: u32,
    record_len: usize,
    records_per_block: u64,
    unpacked_len: u64,
    offsets: &'a [u8],
    block_count: usize,
}

impl<'a> Blocked<'a> {
    /// Parse the header + offset table. Refuses bad magic, unknown flags, a
    /// table that runs past the file, or offsets that are unordered / out of
    /// bounds.
    pub fn parse(bytes: &'a [u8]) -> Result<Blocked<'a>> {
        if bytes.len() < 24 {
            return err("a blocked section ends before its header");
        }
        let u32_at =
            |o: usize| u32::from_le_bytes([bytes[o], bytes[o + 1], bytes[o + 2], bytes[o + 3]]);
        let u64_at = |o: usize| {
            u64::from_le_bytes([
                bytes[o],
                bytes[o + 1],
                bytes[o + 2],
                bytes[o + 3],
                bytes[o + 4],
                bytes[o + 5],
                bytes[o + 6],
                bytes[o + 7],
            ])
        };
        if u32_at(0) != BLOCKED_MAGIC {
            return err("not a blocked section (bad ZBLK magic)");
        }
        let flags = u32_at(4);
        if flags & !KNOWN_BLOCKED_FLAGS != 0 {
            return err("a blocked section sets unknown flags");
        }
        let record_len = u32_at(8) as usize;
        let records_per_block = u32_at(12) as u64;
        let unpacked_len = u64_at(16);
        if record_len == 0 || records_per_block == 0 {
            return err("a blocked section has a zero stride");
        }
        if bytes.len() < 28 {
            return err("a blocked section ends before its block count");
        }
        let block_count = u32_at(24) as usize;
        let table_at = 28usize;
        let table_end =
            table_at
                .checked_add((block_count + 1).checked_mul(8).ok_or_else(|| {
                    Error("a blocked section's offset table overflows".to_string())
                })?)
                .ok_or_else(|| Error("a blocked section's offset table overflows".to_string()))?;
        if table_end > bytes.len() {
            return err("a blocked section's offset table runs past the file");
        }
        // Offsets ascend within the section; the last is the records' end.
        // It is NOT required to equal the file end: a blocked record array
        // may share its file with trailing tables (`edges.bin`'s escapes and
        // names follow it), so callers that need an exact file shape check
        // the tail themselves. Truncation is still caught: an offset past the
        // available bytes refuses above.
        let mut prev = table_at as u64;
        for i in 0..=block_count {
            let o = u64::from_le_bytes(
                bytes[table_at + i * 8..table_at + i * 8 + 8].try_into().expect("8 bytes"),
            );
            if o < prev || o > bytes.len() as u64 {
                return err("a blocked section's offsets are unordered or out of bounds");
            }
            prev = o;
        }
        Ok(Blocked {
            bytes,
            flags,
            record_len,
            records_per_block,
            unpacked_len,
            offsets: &bytes[table_at..table_end],
            block_count,
        })
    }

    /// Unpacked byte length the header declares.
    pub fn unpacked_len(&self) -> u64 {
        self.unpacked_len
    }

    /// Start offset of block `b` (absolute from section start), or `None`
    /// when out of range. `offset(block_count)` is the section end.
    pub fn block_offset(&self, b: usize) -> Option<u64> {
        if b > self.block_count {
            return None;
        }
        Some(u64::from_le_bytes(self.offsets[b * 8..b * 8 + 8].try_into().ok()?))
    }

    /// Record stride.
    pub fn record_len(&self) -> usize {
        self.record_len
    }

    /// Records per block (the last block may hold fewer).
    pub fn records_per_block(&self) -> u64 {
        self.records_per_block
    }

    /// The header flags ([`BLOCKED_FLAG_COLUMNS`]).
    pub fn flags(&self) -> u32 {
        self.flags
    }

    /// How many blocks the file holds.
    pub fn block_count(&self) -> usize {
        self.block_count
    }

    fn offset(&self, i: usize) -> u64 {
        u64::from_le_bytes(self.offsets[i * 8..i * 8 + 8].try_into().expect("8 bytes"))
    }

    /// Inflate block `b` (0-based). Returns the unpacked block bytes.
    ///
    /// Pure-Rust decode (`ruzstd`), no C toolchain — same constraint as tile
    /// bodies. The caller caches: a routing lookup touches neighbouring
    /// records, so the same block serves many reads.
    pub fn block(&self, b: usize) -> Result<Vec<u8>> {
        if b >= self.block_count {
            return err(format!("block {b} past the {} in the section", self.block_count));
        }
        let (start, end) = (self.offset(b) as usize, self.offset(b + 1) as usize);
        let raw = inflate_frame(&self.bytes[start..end], 0)?;
        Ok(self.untransform(raw))
    }

    /// Undo the block transform the header flags declare (identity without one). Callers that
    /// inflate frames themselves ([`inflate_frame`]) run this on the result.
    pub fn untransform(&self, raw: Vec<u8>) -> Vec<u8> {
        if self.flags & BLOCKED_FLAG_COLUMNS != 0 {
            columns_inverse(&raw, self.record_len)
        } else {
            raw
        }
    }

    /// Copy record `id` into a caller buffer. Convenience over [`Blocked::block`]
    /// for tests; hot loaders cache the block and index it directly.
    pub fn record(&self, id: u64, cache: &mut BlockCache) -> Result<Vec<u8>> {
        let b = (id / self.records_per_block) as usize;
        let block = cache.get(self, b)?;
        let at = (id % self.records_per_block) as usize * self.record_len;
        if at + self.record_len > block.len() {
            return err("a blocked record runs past its block");
        }
        Ok(block[at..at + self.record_len].to_vec())
    }
}

/// Inflate one block's zstd frame, the one decode every reader of a ZBLK section
/// shares (the host tools through [`Blocked::block`], the app's lock-free cached
/// view in `maps/src/main/rust/src/graph_part1.rs` directly).
///
/// `capacity` is a size hint for the output (the block's expected unpacked length,
/// or 0 when unknown); callers that know the exact length check it themselves.
pub fn inflate_frame(frame: &[u8], capacity: usize) -> Result<Vec<u8>> {
    let mut decoder = ruzstd::decoding::StreamingDecoder::new(frame)
        .map_err(|e| Error(format!("a blocked section will not decode: {e:?}")))?;
    let mut out = Vec::with_capacity(capacity);
    use std::io::Read as _;
    decoder
        .read_to_end(&mut out)
        .map_err(|e| Error(format!("a blocked section will not decode: {e:?}")))?;
    Ok(out)
}

/// A tiny block cache: the last-inflated block plus an LRU spill.
///
/// Routing walks neighbouring records, so a one-block cache hits constantly;
/// the spill covers the working set without an unbounded map. Not thread-safe
/// by itself — the loader owns the locking.
pub struct BlockCache {
    last: Option<(usize, Vec<u8>)>,
    spill: std::collections::HashMap<usize, Vec<u8>>,
    spill_cap: usize,
}

impl BlockCache {
    /// An empty cache holding up to `spill_cap` older blocks besides the last.
    pub fn new(spill_cap: usize) -> BlockCache {
        BlockCache { last: None, spill: std::collections::HashMap::new(), spill_cap }
    }

    /// The bytes of block `b`, inflating once and caching after.
    pub fn get(&mut self, section: &Blocked<'_>, b: usize) -> Result<&Vec<u8>> {
        if self.last.as_ref().is_some_and(|(id, _)| *id == b) {
            return Ok(&self.last.as_ref().expect("checked").1);
        }
        if !self.spill.contains_key(&b) {
            let bytes = section.block(b)?;
            if self.spill.len() >= self.spill_cap {
                // Evict an arbitrary older block; routing locality makes the
                // exact policy second-order.
                if let Some(k) = self.spill.keys().next().copied() {
                    self.spill.remove(&k);
                }
            }
            self.spill.insert(b, bytes);
        }
        // Promote: the last block is the fast path.
        if let Some(prev) = self.last.take() {
            if self.spill.len() < self.spill_cap {
                self.spill.insert(prev.0, prev.1);
            }
        }
        let bytes = self.spill.remove(&b).expect("just inserted");
        self.last = Some((b, bytes));
        Ok(&self.last.as_ref().expect("just set").1)
    }
}

/// Write `records` (packed `record_len`-byte records) as a blocked section.
///
/// Behind the `write` feature: host tools only. Level 10 (measured: within
/// noise of 19 on 28–48 KiB blocks, much faster to build).
#[cfg(feature = "write")]
pub fn write_blocked(records: &[u8], record_len: usize) -> Vec<u8> {
    write_blocked_with(records, record_len, BLOCK_RECORDS)
}

/// [`write_blocked`] with every block column-transformed ([`BLOCKED_FLAG_COLUMNS`]).
#[cfg(feature = "write")]
pub fn write_blocked_columns(records: &[u8], record_len: usize) -> Vec<u8> {
    assert!(record_len > 0);
    assert_eq!(records.len() % record_len, 0, "whole records only");
    let per = BLOCK_RECORDS as usize * record_len;
    let frames: Vec<Vec<u8>> =
        records.chunks(per).map(|b| compress_block(&columns_forward(b, record_len))).collect();
    let mut out = assemble_blocked(record_len, BLOCK_RECORDS, records.len(), &frames);
    out[4..8].copy_from_slice(&BLOCKED_FLAG_COLUMNS.to_le_bytes());
    out
}

/// [`write_blocked`] with an explicit blocking, for tests.
#[cfg(feature = "write")]
pub fn write_blocked_with(records: &[u8], record_len: usize, per_block: u32) -> Vec<u8> {
    assert!(record_len > 0 && per_block > 0);
    assert_eq!(records.len() % record_len, 0, "whole records only");
    let count = records.len() / record_len;
    let block_count = count.div_ceil(per_block as usize);
    let cfg =
        zstd_rs::CompressionConfig { level: BLOCK_LEVEL, ..zstd_rs::CompressionConfig::DEFAULT };
    let mut enc = zstd_rs::Compressor::new(cfg).expect("valid zstd level");
    let mut frames: Vec<Vec<u8>> = Vec::with_capacity(block_count);
    for b in 0..block_count {
        let lo = b * per_block as usize * record_len;
        let hi = ((b + 1) * per_block as usize * record_len).min(records.len());
        let mut frame = Vec::new();
        enc.compress(&records[lo..hi], None, &mut frame)
            .expect("zstd encode of an in-memory block");
        frames.push(frame);
    }
    assemble_blocked(record_len, per_block, records.len(), &frames)
}

/// One block's zstd frame: a fresh [`BLOCK_LEVEL`] encoder over `block`, exactly what
/// [`BlockedStreamWriter`] writes for it. Public so a caller can compress
/// blocks on its own thread pool and hand the frames to
/// [`BlockedStreamWriter::push_frames`] in order.
#[cfg(feature = "write")]
pub fn compress_block(block: &[u8]) -> Vec<u8> {
    // One context per thread, reused for every block it compresses. A fresh
    // `Compressor` per block (what this used to do) allocates and zeroes the
    // [`BLOCK_LEVEL`] match tables — megabytes — for every 28-48 KiB block, which
    // dominated the cost of compressing a planet's nodes.bin/edges.bin. The
    // encoder is built for reuse: its tables are epoch-tagged, so entries from
    // an earlier frame are never matched, and a frame "depends only on the
    // configuration, the input and the dictionary, never on which context runs
    // it". `a_reused_context_frames_blocks_like_a_fresh_one` pins that.
    thread_local! {
        static ENC: std::cell::RefCell<Option<zstd_rs::Compressor>> =
            const { std::cell::RefCell::new(None) };
    }
    ENC.with(|cell| {
        let mut slot = cell.borrow_mut();
        let enc = slot.get_or_insert_with(|| {
            zstd_rs::Compressor::new(zstd_rs::CompressionConfig {
                level: BLOCK_LEVEL,
                ..zstd_rs::CompressionConfig::DEFAULT
            })
            .expect("valid zstd level")
        });
        let mut frame = Vec::new();
        enc.compress(block, None, &mut frame).expect("zstd encode of an in-memory block");
        frame
    })
}

include!("blocked_s1.rs");
