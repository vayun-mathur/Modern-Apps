/// [`compress_block`] of the block's column transform ([`columns_forward`]).
#[cfg(feature = "write")]
pub fn compress_block_columns(block: &[u8], record_len: usize) -> Vec<u8> {
    compress_block(&columns_forward(block, record_len))
}

/// Lay out header + offset table + frames. Shared by the whole-slice and
/// streaming writers so the two cannot drift.
#[cfg(feature = "write")]
fn assemble_blocked(
    record_len: usize,
    per_block: u32,
    unpacked_len: usize,
    frames: &[Vec<u8>],
) -> Vec<u8> {
    let block_count = frames.len();
    let mut out = Vec::new();
    out.extend_from_slice(&BLOCKED_MAGIC.to_le_bytes());
    out.extend_from_slice(&0u32.to_le_bytes());
    out.extend_from_slice(&(record_len as u32).to_le_bytes());
    out.extend_from_slice(&per_block.to_le_bytes());
    out.extend_from_slice(&(unpacked_len as u64).to_le_bytes());
    out.extend_from_slice(&(block_count as u32).to_le_bytes());
    let mut off = (28 + (block_count + 1) * 8) as u64;
    for f in frames {
        out.extend_from_slice(&off.to_le_bytes());
        off += f.len() as u64;
    }
    out.extend_from_slice(&off.to_le_bytes());
    for f in frames {
        out.extend_from_slice(f);
    }
    out
}

/// Streaming blocked writer: records in, frames to scratch, table in memory.
///
/// Whole-slice [`write_blocked`] holds every record at once (5 GB for planet
/// `nodes.bin`); the graph writers stream, so this matches them: one block
/// (4096 records) in memory, frames spilled to a scratch file beside the
/// output, the 8-bytes-per-block offset table in memory (524 KB for 268 M
/// planet bodies). [`BlockedStreamWriter::finish`] returns the assembled
/// section; the caller writes it to the final path.
#[cfg(feature = "write")]
pub struct BlockedStreamWriter {
    record_len: usize,
    flags: u32,
    per_block: u32,
    block: Vec<u8>,
    frames_path: std::path::PathBuf,
    frames_out: std::fs::File,
    frame_lens: Vec<u64>,
    records: u64,
}

#[cfg(feature = "write")]
impl BlockedStreamWriter {
    /// Stage frames in `scratch_path` (removed by [`BlockedStreamWriter::finish`]).
    pub fn create(
        record_len: usize,
        scratch_path: &std::path::Path,
    ) -> std::io::Result<BlockedStreamWriter> {
        Ok(BlockedStreamWriter {
            record_len,
            flags: 0,
            per_block: BLOCK_RECORDS,
            block: Vec::with_capacity(record_len * BLOCK_RECORDS as usize),
            frames_path: scratch_path.to_path_buf(),
            frames_out: std::fs::File::create(scratch_path)?,
            frame_lens: Vec::new(),
            records: 0,
        })
    }

    /// Column-transform every block ([`BLOCKED_FLAG_COLUMNS`]). Set before the first record;
    /// frames handed to [`BlockedStreamWriter::push_frames`] must then come from
    /// [`compress_block_columns`].
    pub fn with_columns(mut self) -> BlockedStreamWriter {
        assert_eq!(self.records, 0, "with_columns before any record");
        self.flags = BLOCKED_FLAG_COLUMNS;
        self
    }

    /// True when blocks are column-transformed.
    pub fn columns(&self) -> bool {
        self.flags & BLOCKED_FLAG_COLUMNS != 0
    }

    fn frame(&self, block: &[u8]) -> Vec<u8> {
        if self.flags & BLOCKED_FLAG_COLUMNS != 0 {
            compress_block_columns(block, self.record_len)
        } else {
            compress_block(block)
        }
    }

    /// Append whole records. Must be a multiple of the stride.
    pub fn push(&mut self, records: &[u8]) -> std::io::Result<()> {
        assert_eq!(records.len() % self.record_len, 0, "whole records only");
        self.block.extend_from_slice(records);
        self.records += (records.len() / self.record_len) as u64;
        while self.block.len() >= self.per_block as usize * self.record_len {
            self.flush_block()?;
        }
        Ok(())
    }

    fn flush_block(&mut self) -> std::io::Result<()> {
        use std::io::Write as _;
        let n = self.per_block as usize * self.record_len;
        let frame = self.frame(&self.block[..n]);
        self.frames_out.write_all(&frame)?;
        self.frame_lens.push(frame.len() as u64);
        self.block.drain(..n);
        Ok(())
    }

    /// Bytes in one full block (`records_per_block * record_len`): the unit
    /// [`compress_block`] frames for [`BlockedStreamWriter::push_frames`].
    pub fn block_bytes(&self) -> usize {
        self.per_block as usize * self.record_len
    }

    /// Append whole blocks the caller already compressed with
    /// [`compress_block`] — the parallel form of [`BlockedStreamWriter::push`].
    ///
    /// Byte-identical to pushing the same records: every frame is an
    /// independent zstd frame of exactly one block, compressed by a fresh
    /// encoder at the same level, so a frame is a pure function of its block
    /// whoever compresses it. Only valid on a block boundary (nothing staged
    /// by `push`), and every frame must hold a full block. The frames go out in
    /// one write, so the scratch file sees large sequential appends.
    pub fn push_frames(&mut self, frames: &[Vec<u8>]) -> std::io::Result<()> {
        use std::io::Write as _;
        assert!(self.block.is_empty(), "push_frames needs a block boundary");
        let total: usize = frames.iter().map(Vec::len).sum();
        let mut joined = Vec::with_capacity(total);
        for f in frames {
            joined.extend_from_slice(f);
            self.frame_lens.push(f.len() as u64);
        }
        self.frames_out.write_all(&joined)?;
        self.records += frames.len() as u64 * u64::from(self.per_block);
        Ok(())
    }

    /// [`BlockedStreamWriter::finish`], streamed: compress the tail block, then
    /// write header + offset table into `out` and copy the frames straight from
    /// the scratch file behind them, never holding the section in memory.
    /// Byte-identical to writing `finish()`'s bytes. Returns the section length.
    pub fn finish_into<W: std::io::Write>(mut self, out: &mut W) -> std::io::Result<u64> {
        use std::io::Write as _;
        if !self.block.is_empty() {
            let frame = self.frame(&self.block);
            self.frames_out.write_all(&frame)?;
            self.frame_lens.push(frame.len() as u64);
        }
        self.frames_out.flush()?;
        drop(self.frames_out);
        let block_count = self.frame_lens.len();
        let unpacked = self.records * self.record_len as u64;
        let mut head = Vec::with_capacity(28 + (block_count + 1) * 8);
        head.extend_from_slice(&BLOCKED_MAGIC.to_le_bytes());
        head.extend_from_slice(&self.flags.to_le_bytes());
        head.extend_from_slice(&(self.record_len as u32).to_le_bytes());
        head.extend_from_slice(&self.per_block.to_le_bytes());
        head.extend_from_slice(&unpacked.to_le_bytes());
        head.extend_from_slice(&(block_count as u32).to_le_bytes());
        let mut off = (28 + (block_count + 1) * 8) as u64;
        for len in &self.frame_lens {
            head.extend_from_slice(&off.to_le_bytes());
            off += len;
        }
        head.extend_from_slice(&off.to_le_bytes());
        out.write_all(&head)?;
        let frames_bytes: u64 = self.frame_lens.iter().sum();
        let mut f = std::fs::File::open(&self.frames_path)?;
        let copied = std::io::copy(&mut f, out)?;
        drop(f);
        let _ = std::fs::remove_file(&self.frames_path);
        if copied != frames_bytes {
            return Err(std::io::Error::new(
                std::io::ErrorKind::UnexpectedEof,
                format!("blocked scratch holds {copied} frame byte(s), expected {frames_bytes}"),
            ));
        }
        Ok(off)
    }

    /// Compress the tail block, assemble header + table + frames, remove the
    /// scratch file, and return the section bytes.
    pub fn finish(mut self) -> std::io::Result<Vec<u8>> {
        use std::io::Write as _;
        if !self.block.is_empty() {
            // Tail block: fewer than per_block records. Same framing; the
            // reader derives record counts from unpacked_len, never from drum-tight blocks.
            let frame = self.frame(&self.block);
            self.frames_out.write_all(&frame)?;
            self.frame_lens.push(frame.len() as u64);
        }
        drop(self.frames_out);
        let mut frames = Vec::with_capacity(self.frame_lens.len());
        let mut f = std::fs::File::open(&self.frames_path)?;
        use std::io::Read as _;
        for &len in &self.frame_lens {
            let mut frame = vec![0u8; len as usize];
            f.read_exact(&mut frame)?;
            frames.push(frame);
        }
        drop(f);
        let _ = std::fs::remove_file(&self.frames_path);
        let unpacked = self.records * self.record_len as u64;
        let mut out = assemble_blocked(self.record_len, self.per_block, unpacked as usize, &frames);
        out[4..8].copy_from_slice(&self.flags.to_le_bytes());
        Ok(out)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_column_transform_round_trips_every_stride() {
        for w in [2usize, 3, 7, 8, 12, 16, 20] {
            for n in [0usize, 1, 5, 4096] {
                let rows: Vec<u8> =
                    (0..n * w).map(|i| (i * 7919 % 251) as u8 ^ (i >> 5) as u8).collect();
                assert_eq!(columns_inverse(&columns_forward(&rows, w), w), rows, "w {w} n {n}");
            }
        }
    }

    #[cfg(feature = "write")]
    #[test]
    fn a_columns_section_reads_back_through_block_and_untransform() {
        let recs = pattern_records(10_000, 12);
        let sec = write_blocked_columns(&recs, 12);
        let v = Blocked::parse(&sec).expect("parse");
        assert_eq!(v.flags(), BLOCKED_FLAG_COLUMNS);
        let mut back = Vec::new();
        for b in 0..v.block_count() {
            back.extend_from_slice(&v.block(b).expect("block"));
        }
        assert_eq!(back, recs);
        // A stream writer with columns produces the same bytes.
        let dir = std::env::temp_dir().join(format!("zblkcols{}", std::process::id()));
        let mut w = BlockedStreamWriter::create(12, &dir).expect("scratch").with_columns();
        w.push(&recs).expect("push");
        assert_eq!(w.finish().expect("finish"), sec);
        // ...and it is smaller than the row layout on curve-ordered coordinates.
        assert!(sec.len() < write_blocked(&recs, 12).len());
    }

    fn pattern_records(n: usize, len: usize) -> Vec<u8> {
        // Coordinate-like: small ints LE plus a slow counter, like NodeRecs.
        // `len` bytes per record: the 12-byte pattern truncated (7-byte edge records)
        // or zero-padded, so any stride gets whole records.
        let mut out = Vec::with_capacity(n * len);
        for i in 0..n {
            let mut rec = Vec::with_capacity(12.max(len));
            rec.extend_from_slice(&(350_000_000 + i as i32 * 37).to_le_bytes());
            rec.extend_from_slice(&(-1_200_000_000 + i as i32 * 11).to_le_bytes());
            rec.extend_from_slice(&(i as u32 * 3).to_le_bytes());
            rec.resize(len, 0);
            out.extend_from_slice(&rec);
        }
        assert_eq!(out.len(), n * len);
        out
    }

    #[test]
    fn a_blocked_section_round_trips() {
        let records = pattern_records(10_000, 12);
        let bytes = write_blocked(&records, 12);
        let s = Blocked::parse(&bytes).expect("parse");
        assert_eq!(s.unpacked_len(), records.len() as u64);
        assert_eq!(s.block_count(), 3, "10000 / 4096 rounds up");
        let mut cache = BlockCache::new(4);
        let mut back = Vec::with_capacity(records.len());
        for id in 0..10_000u64 {
            back.extend_from_slice(&s.record(id, &mut cache).expect("record"));
        }
        assert_eq!(back, records);
    }

    #[test]
    fn a_blocked_section_refuses_garbage() {
        let records = pattern_records(100, 12);
        let mut bytes = write_blocked(&records, 12);
        assert!(Blocked::parse(&bytes).is_ok());
        bytes[0] = b'X';
        assert!(Blocked::parse(&bytes).is_err(), "bad magic");
        let mut bytes = write_blocked(&records, 12);
        bytes[4] = 2;
        assert!(Blocked::parse(&bytes).is_err(), "unknown flags");
        assert!(Blocked::parse(&bytes[..10]).is_err(), "truncated");
    }

    #[test]
    fn last_block_holds_the_remainder() {
        let records = pattern_records(4097, 7);
        let bytes = write_blocked(&records, 7);
        let s = Blocked::parse(&bytes).expect("parse");
        assert_eq!(s.block_count(), 2);
        let mut cache = BlockCache::new(0);
        // First record of the last block and the very last record.
        assert_eq!(s.record(4096, &mut cache).expect("first of last"), records[4096 * 7..4097 * 7]);
        assert_eq!(s.record(4096, &mut cache).expect("cached"), records[4096 * 7..4097 * 7]);
    }

    #[test]
    fn the_streaming_writer_matches_the_whole_slice_writer() {
        let records = pattern_records(10_000, 12);
        let dir = std::env::temp_dir();
        let scratch = dir.join("tilecodec_blocked_stream_test.tmp");
        let _ = std::fs::remove_file(&scratch);
        let mut w = BlockedStreamWriter::create(12, &scratch).expect("create");
        // Odd-sized pushes (417 whole records each — `push` takes whole records only),
        // including across block boundaries.
        for chunk in records.chunks(417 * 12) {
            w.push(chunk).expect("push");
        }
        let streamed = w.finish().expect("finish");
        assert!(!scratch.exists(), "scratch is removed");
        let whole = write_blocked(&records, 12);
        assert_eq!(streamed, whole, "streaming must be byte-identical to whole-slice");
        // And the streamed bytes read back.
        let s = Blocked::parse(&streamed).expect("parse");
        assert_eq!(s.block_count(), 3);
        let mut cache = BlockCache::new(4);
        assert_eq!(s.record(9999, &mut cache).expect("last"), records[9999 * 12..10_000 * 12]);
    }

    #[test]
    fn pushing_precompressed_frames_matches_pushing_records() {
        let records = pattern_records(10_000, 12);
        let dir = std::env::temp_dir();
        let a = dir.join("tilecodec_blocked_frames_a.tmp");
        let b = dir.join("tilecodec_blocked_frames_b.tmp");
        let mut plain = BlockedStreamWriter::create(12, &a).expect("create");
        plain.push(&records).expect("push");
        let plain = plain.finish().expect("finish");
        let mut framed = BlockedStreamWriter::create(12, &b).expect("create");
        let bb = framed.block_bytes();
        let full = records.len() / bb * bb;
        let frames: Vec<Vec<u8>> = records[..full].chunks(bb).map(compress_block).collect();
        framed.push_frames(&frames).expect("frames");
        framed.push(&records[full..]).expect("tail");
        let framed = framed.finish().expect("finish");
        assert_eq!(framed, plain, "frames compressed elsewhere must be byte-identical");
    }

    #[test]
    fn a_reused_context_frames_blocks_like_a_fresh_one() {
        // Blocks of varied size and content, large before small and back, so
        // any table state leaking from one frame into the next would show.
        let mut blocks: Vec<Vec<u8>> = Vec::new();
        for (n, seed) in [(4096usize, 1u32), (17, 2), (4096, 3), (1, 4), (2500, 5), (4096, 1)] {
            let mut b = pattern_records(n, 12);
            for (i, byte) in b.iter_mut().enumerate() {
                *byte ^= (seed.wrapping_mul(2654435761).rotate_left(i as u32 % 31)) as u8 & 3;
            }
            blocks.push(b);
        }
        let fresh = |b: &[u8]| {
            let mut enc = zstd_rs::Compressor::new(zstd_rs::CompressionConfig {
                level: BLOCK_LEVEL,
                ..zstd_rs::CompressionConfig::DEFAULT
            })
            .unwrap();
            let mut f = Vec::new();
            enc.compress(b, None, &mut f).unwrap();
            f
        };
        for b in &blocks {
            assert_eq!(compress_block(b), fresh(b), "reused context diverged");
        }
    }

    #[test]
    fn finishing_into_a_writer_matches_finish() {
        let records = pattern_records(10_000, 12);
        let dir = std::env::temp_dir();
        let a = dir.join("tilecodec_blocked_into_a.tmp");
        let b = dir.join("tilecodec_blocked_into_b.tmp");
        let mut w1 = BlockedStreamWriter::create(12, &a).expect("create");
        w1.push(&records).expect("push");
        let whole = w1.finish().expect("finish");
        let mut w2 = BlockedStreamWriter::create(12, &b).expect("create");
        w2.push(&records).expect("push");
        let mut streamed = Vec::new();
        let n = w2.finish_into(&mut streamed).expect("finish_into");
        assert_eq!(n as usize, streamed.len());
        assert_eq!(streamed, whole);
        assert!(!b.exists(), "scratch is removed");
    }
}
