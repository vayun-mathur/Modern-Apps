// Planet5 (TRIX v8) block-compressed sections: typed reads through a per-thread block cache.
//
// A v8 section flagged ZSEC in its directory length is a `tilecodec::zsec` section. A read of
// `T::SIZE` bytes at a byte position decodes the one (or, straddling a boundary, two)
// 64 KiB blocks it touches and keeps them in a small per-thread cache, with a per-section
// last-block fast path for sequential walks (varint streams, polylines). The writer flags only
// the sections a plan reads to describe its result; the RAPTOR tables stay raw, because their
// random access across a world pack ran ~35x slower through the cache. Raw sections, and every
// v3..v7 section, take the direct slice path untouched.

static NEXT_TRANSIT_UID: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);

/// Decoded bytes a thread keeps across all indexes (16 MiB per thread, whatever the block size).
const TRANSIT_CACHE_BYTES: usize = 16 << 20;

type TransitBlockKey = (u64, u8, u32);
type CachedTransitBlock = (TransitBlockKey, std::rc::Rc<Vec<u8>>);

struct TransitBlockCache {
    map: std::collections::HashMap<TransitBlockKey, std::rc::Rc<Vec<u8>>>,
    order: std::collections::VecDeque<TransitBlockKey>,
    /// Decoded bytes held in `map`.
    bytes: usize,
    /// The last block each section touched: sequential walks (a varint stream, a polyline)
    /// stay in one block for thousands of reads, interleaved across sections.
    last: Vec<Option<CachedTransitBlock>>,
}

thread_local! {
    static TRANSIT_BLOCKS: std::cell::RefCell<TransitBlockCache> = std::cell::RefCell::new(TransitBlockCache {
        map: std::collections::HashMap::new(),
        order: std::collections::VecDeque::new(),
        bytes: 0,
        last: vec![None; 32],
    });
}

impl TransitIndex {
    /// Decoded block `b` of ZSEC section `section`, from the per-thread cache.
    fn zblock(&self, section: usize, b: u32) -> std::rc::Rc<Vec<u8>> {
        let key = (self.uid, section as u8, b);
        let slot_idx = section % 32;
        TRANSIT_BLOCKS.with(|cell| {
            let mut c = cell.borrow_mut();
            if let Some(Some((k, v))) = c.last.get(slot_idx) {
                if *k == key {
                    return v.clone();
                }
            }
            if let Some(v) = c.map.get(&key).cloned() {
                if let Some(slot) = c.last.get_mut(slot_idx) {
                    *slot = Some((key, v.clone()));
                }
                return v;
            }
            let Some((off, len, _)) = self.zsec.get(section).copied().flatten() else {
                return std::rc::Rc::new(Vec::new());
            };
            let Some(end) = off.checked_add(len) else {
                return std::rc::Rc::new(Vec::new());
            };
            let bytes = self.data.as_bytes().get(off..end).unwrap_or(&[]);
            // Validated at open; a decode failure here is corruption the open could not see.
            let block = tilecodec::zsec::block_of(bytes, b as usize).unwrap_or_default();
            let v = std::rc::Rc::new(block);
            c.bytes += v.len();
            while c.bytes > TRANSIT_CACHE_BYTES {
                let Some(old) = c.order.pop_front() else {
                    break;
                };
                if let Some(o) = c.map.remove(&old) {
                    c.bytes -= o.len();
                }
            }
            c.order.push_back(key);
            c.map.insert(key, v.clone());
            if let Some(slot) = c.last.get_mut(slot_idx) {
                *slot = Some((key, v.clone()));
            }
            v
        })
    }

    /// One byte at raw position `pos` of a ZSEC section (0 past the end, as a raw read past a
    /// section's length would never be asked for: callers bound-check against `sec[i].1`).
    fn byte(&self, section: usize, pos: usize) -> u8 {
        let Some((_, _, bs)) = self.zsec.get(section).copied().flatten() else {
            return 0;
        };
        if bs == 0 {
            return 0;
        }
        let blk = self.zblock(section, (pos / bs) as u32);
        blk.get(pos % bs).copied().unwrap_or(0)
    }

    /// A `T` at raw byte position `pos` of `section`, either layout.
    fn rd_at<T: TransitRecord>(&self, section: usize, pos: usize) -> T {
        let n = T::SIZE;
        let Some((_, _, bs)) = self.zsec.get(section).copied().flatten() else {
            let Some(&(sec_off, _)) = self.sec.get(section) else {
                return T::default();
            };
            let Some(start) = sec_off.checked_add(pos) else {
                return T::default();
            };
            let Some(end) = start.checked_add(n) else {
                return T::default();
            };
            return self
                .data
                .as_bytes()
                .get(start..end)
                .and_then(T::from_le_slice)
                .unwrap_or_default();
        };
        if bs == 0 || n > 64 {
            return T::default();
        }
        let mut buf = [0u8; 64];
        let mut got = 0usize;
        while got < n {
            let p = pos.saturating_add(got);
            let blk = self.zblock(section, (p / bs) as u32);
            let at = p % bs;
            let take = (n - got).min(blk.len().saturating_sub(at));
            if take == 0 {
                break;
            }
            if let (Some(dst), Some(src)) = (buf.get_mut(got..got + take), blk.get(at..at + take)) {
                dst.copy_from_slice(src);
            } else {
                break;
            }
            got += take;
        }
        buf.get(..n).and_then(T::from_le_slice).unwrap_or_default()
    }

    /// The `idx`-th `T` of `section` (the typed record reads every accessor goes through).
    #[inline]
    fn rd<T: TransitRecord>(&self, section: usize, idx: usize) -> T {
        let Some(pos) = idx.checked_mul(T::SIZE) else {
            return T::default();
        };
        self.rd_at::<T>(section, pos)
    }
}
