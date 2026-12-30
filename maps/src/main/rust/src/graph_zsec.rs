// Planet5 graph v9: `intermediate.bin`'s blob and `road_names.bin` are tilecodec ZSEC sections
// (64 KiB zstd blocks). Bytes are read by raw position through a per-thread block cache, so a
// lookup inflates at most the one or two blocks it spans, and a route's or a snap's
// neighbouring edges -- stored next to each other, the nodes being curve-sorted -- hit it.

static NEXT_GRAPH_ZSEC_UID: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);

/// Decoded bytes a thread keeps across every graph region (16 MiB).
const GRAPH_ZSEC_CACHE_BYTES: usize = 16 << 20;

/// One ZSEC region backed by a reference-counted [`RegionView`].
pub(crate) struct ZsecRegion {
    data: RegionView,
    block_size: usize,
    raw_len: usize,
    uid: u64,
}

type GraphBlockKey = (u64, u32);
type CachedGraphBlock = (GraphBlockKey, std::rc::Rc<Vec<u8>>);

struct GraphZsecCache {
    map: std::collections::HashMap<GraphBlockKey, std::rc::Rc<Vec<u8>>>,
    order: std::collections::VecDeque<GraphBlockKey>,
    bytes: usize,
    last: Option<CachedGraphBlock>,
}

thread_local! {
    static GRAPH_ZSEC_BLOCKS: std::cell::RefCell<GraphZsecCache> = std::cell::RefCell::new(GraphZsecCache {
        map: std::collections::HashMap::new(),
        order: std::collections::VecDeque::new(),
        bytes: 0,
        last: None,
    });
}

impl ZsecRegion {
    /// Graph v9's intermediate blob (`data[..blob_bytes]`) as a ZSEC region; `None` inside the
    /// `Some` for v6-v8 (raw blob). The outer `None` is a corrupt section.
    pub(crate) fn v9_blob(
        data: &RegionView,
        blob_bytes: u64,
        v9: bool,
    ) -> Option<Option<ZsecRegion>> {
        if !v9 {
            return Some(None);
        }
        let len = usize::try_from(blob_bytes).ok()?;
        let blob = data.subslice(0..len)?;
        ZsecRegion::parse(blob).map(Some)
    }

    /// Graph v9's road-name pool as a ZSEC region, with the raw pool length the name lookups bound
    /// against; v6-v8 (or no pool): `(None, len)`.
    pub(crate) fn v9_names(
        pool: Option<&RegionView>,
        v9: bool,
    ) -> Option<(Option<ZsecRegion>, usize)> {
        let Some(pool) = pool else {
            return Some((None, 0));
        };
        if !v9 || pool.is_empty() {
            return Some((None, pool.len()));
        }
        let z = ZsecRegion::parse(pool.clone())?;
        let raw = z.raw_len();
        Some((Some(z), raw))
    }

    /// `edges.bin`'s name-offset table (from `name_off_off` to the end of `edges`): a ZSEC section
    /// of `named * 4` raw bytes under v9, exactly `named * 4` raw bytes before it.
    pub(crate) fn v9_name_offsets(
        edges: &RegionView,
        name_off_off: u64,
        named: u64,
        v9: bool,
    ) -> Option<Option<ZsecRegion>> {
        let raw_bytes = named.checked_mul(4)?;
        if v9 && named > 0 {
            let off = usize::try_from(name_off_off).ok()?;
            let tail = edges.slice_from(off)?;
            let z = ZsecRegion::parse(tail)?;
            return (z.raw_len() as u64 == raw_bytes).then_some(Some(z));
        }
        let expected = name_off_off.checked_add(raw_bytes)?;
        (edges.len() as u64 == expected).then_some(None)
    }

    /// Validate `data` as a whole ZSEC section (header, codec, full offset table).
    pub(crate) fn parse(data: RegionView) -> Option<ZsecRegion> {
        let z = tilecodec::zsec::ZSec::parse(data.as_bytes()).ok()?;
        let block_size = z.block_size();
        if block_size == 0 {
            return None;
        }
        let raw_len = usize::try_from(z.raw_len()).ok()?;
        Some(ZsecRegion {
            data,
            block_size,
            raw_len,
            uid: NEXT_GRAPH_ZSEC_UID.fetch_add(1, std::sync::atomic::Ordering::Relaxed),
        })
    }

    pub(crate) fn raw_len(&self) -> usize {
        self.raw_len
    }

    fn block(&self, b: u32) -> std::rc::Rc<Vec<u8>> {
        let key = (self.uid, b);
        GRAPH_ZSEC_BLOCKS.with(|cell| {
            let mut c = cell.borrow_mut();
            if let Some((k, v)) = &c.last {
                if *k == key {
                    return v.clone();
                }
            }
            if let Some(v) = c.map.get(&key).cloned() {
                c.last = Some((key, v.clone()));
                return v;
            }
            let bytes = self.data.as_bytes();
            // Validated at open; a failure here is corruption the open could not see.
            let v = std::rc::Rc::new(tilecodec::zsec::block_of(bytes, b as usize).unwrap_or_default());
            c.bytes += v.len();
            while c.bytes > GRAPH_ZSEC_CACHE_BYTES {
                let Some(old) = c.order.pop_front() else {
                    break;
                };
                if let Some(o) = c.map.remove(&old) {
                    c.bytes -= o.len();
                }
            }
            c.order.push_back(key);
            c.map.insert(key, v.clone());
            c.last = Some((key, v.clone()));
            v
        })
    }

    /// `len` raw bytes at `pos` appended to `out` (clamped to the raw length).
    pub(crate) fn read_into(&self, pos: usize, len: usize, out: &mut Vec<u8>) {
        let end = pos.saturating_add(len).min(self.raw_len);
        let mut p = pos;
        while p < end {
            let blk = self.block((p / self.block_size) as u32);
            let off = p % self.block_size;
            let n = (end - p).min(blk.len().saturating_sub(off));
            if n == 0 {
                break;
            }
            if let Some(slice) = blk.get(off..off + n) {
                out.extend_from_slice(slice);
            } else {
                break;
            }
            p += n;
        }
    }

    /// The NUL-terminated string at raw position `pos`.
    pub(crate) fn cstr_at(&self, pos: usize) -> Vec<u8> {
        let mut out = Vec::new();
        let mut p = pos;
        while p < self.raw_len {
            let blk = self.block((p / self.block_size) as u32);
            let off = p % self.block_size;
            let Some(tail) = blk.get(off..) else {
                break;
            };
            if tail.is_empty() {
                break;
            }
            match tail.iter().position(|&b| b == 0) {
                Some(i) => {
                    if let Some(head) = tail.get(..i) {
                        out.extend_from_slice(head);
                    }
                    return out;
                }
                None => {
                    out.extend_from_slice(tail);
                    p += tail.len();
                }
            }
        }
        out
    }
}
