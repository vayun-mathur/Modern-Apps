use super::codec::{compress_body, hash64};
use super::options::Options;
use super::spill::Spill;
use crate::mamaps::body::{self, Body};
use crate::mamaps::header::MAX_ZOOM;
use crate::mamaps::index::{self, LeafEntry, RootEntry};
use crate::proto::{err, Result};
use std::collections::HashMap;

/// Start value of the running tile digest.
const CONTENT_DIGEST_SEED: u64 = 0x6d61_6d61_7073_2f31; // "mamaps/1"

/// SplitMix64's finaliser: a full-avalanche 64-bit mix.
fn mix64(mut z: u64) -> u64 {
    z = (z ^ (z >> 30)).wrapping_mul(0xbf58_476d_1ce4_e5b9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94d0_49bb_1331_11eb);
    z ^ (z >> 31)
}

/// One tile into the running content digest: order-dependent, every field avalanched.
fn digest_step(digest: u64, tile_id: u64, stored_len: u64, body_hash: u64) -> u64 {
    let d = mix64(digest ^ tile_id);
    let d = mix64(d ^ stored_len.rotate_left(32));
    mix64(d ^ body_hash)
}

/// The header build id for [`Options::build_id_from_content`]: the generator's seed (its inputs
/// and parameters) mixed with the digest of every tile the archive holds. Public so a tool can
/// document and test the derivation.
pub fn content_build_id(seed: u64, content_digest: u64) -> u64 {
    mix64(mix64(seed ^ 0x6275_696c_645f_6964) ^ content_digest)
}

/// The dedup index's map: keyed by `(FNV-1a hash, length)`, which is already well mixed, so the
/// default SipHash only costs time on a lookup made for every appended tile. Never iterated for
/// output, so the hasher cannot move a byte.
type SeenMap = HashMap<(u64, u32), Vec<u64>, std::hash::BuildHasherDefault<KeyHasher>>;

/// A multiply-rotate mixer for [`SeenMap`]'s already-hashed keys.
#[derive(Default)]
struct KeyHasher(u64);

impl std::hash::Hasher for KeyHasher {
    fn finish(&self) -> u64 {
        self.0
    }
    fn write(&mut self, bytes: &[u8]) {
        for &b in bytes {
            self.write_u64(b as u64);
        }
    }
    fn write_u64(&mut self, v: u64) {
        self.0 = (self.0.rotate_left(5) ^ v).wrapping_mul(0x51_7c_c1_b7_27_22_0a_95);
    }
    fn write_u32(&mut self, v: u32) {
        self.write_u64(v as u64);
    }
}
use std::fs::File;
use std::io::Write;
use std::path::Path;

/// Builds an archive, appending bodies in ascending tile-id order.
///
/// Bodies go to a scratch file as they arrive rather than into a `Vec`, so what this holds is the
/// index and the dedup buckets — 16 bytes per stored body and a hash entry per distinct one, not the
/// bodies. See the module header for why, and for what that costs the two dedup compares.
pub struct StreamWriter {
    pub(crate) options: Options,
    /// The data section, being written.
    ///
    /// Named `data` because that is what it is: the same bytes, in the same order, that used to be
    /// accumulated in memory here.
    pub(crate) data: Spill,
    /// One per stored body, ascending by tile id, partitioned into leaves at `finish`.
    pub(crate) entries: Vec<Pending>,
    /// `(hash, stored length) -> offsets already written`. Several per key only on a collision,
    /// which is why it is a list. Probed, never iterated.
    seen: SeenMap,
    /// Every offset in `seen`, in the order it was added (which is ascending), with its key: what
    /// [`Self::sweep_dedup`] pops from instead of walking the whole map.
    seen_order: std::collections::VecDeque<(u64, (u64, u32))>,
    last_id: Option<u64>,
    /// The stored bytes of the body `entries.last()` points at, which is what a run-length compare
    /// is against.
    ///
    /// Kept so that compare stays in memory. It is *not* the last body appended: content dedup
    /// means the last entry may point at a body written for a much earlier tile, and this holds
    /// whatever those bytes are. A `debug_assert` in [`Self::append_encoded`] checks it against the
    /// spill on every append, which is how the shortcut is held to the file's answer rather than
    /// trusted to stay in step with it.
    last_body: std::sync::Arc<Vec<u8>>,
    /// Running digest of every appended tile, for [`Options::build_id_from_content`].
    content: u64,
    /// Distinct bodies appended since the last [`Self::sweep_dedup`] pass. Bounds how stale the
    /// dedup index may get between sweeps; see the sweep for why staleness is memory.
    distinct_since_sweep: u64,
    pub(crate) tiles_addressed: u64,
    /// Bodies actually appended to `data`, which is what dedup reduces. Distinct from
    /// `entries.len()`, which counts *index* entries: a body shared by two non-adjacent tiles is
    /// one body and two entries.
    pub(crate) distinct: u64,
    pub(crate) runs_used: bool,
}

/// One stored body's index entry, before it knows which leaf it belongs to.
///
/// Deliberately not a [`LeafEntry`]: that type's `offset_delta` is 32-bit *relative to its leaf's*
/// `base_data_offset`, which is exactly what makes the format hold a data section past 4 GiB. Holding
/// an absolute offset in that field meant the writer could not build one -- a north-america z13
/// archive stopped at `a .mamaps data section past 4 GiB needs a wider offset field` after 56 minutes
/// of work, on a limit the format does not actually have. The narrowing belongs at
/// [`StreamWriter::partition`], where the leaf base is known.
#[derive(Debug, Clone, Copy)]
pub(crate) struct Pending {
    pub(crate) tile_id: u64,
    /// Absolute within the data section.
    pub(crate) offset: u64,
    pub(crate) run_length: u32,
    pub(crate) length: u32,
}

/// A root index and its leaves, as [`StreamWriter::partition`] produces them.
type Split = (Vec<RootEntry>, Vec<Vec<LeafEntry>>);

/// How far back content dedup may point, in bytes of the data section.
///
/// [`LeafEntry::offset_delta`] is 32-bit relative to its leaf's `base_data_offset`, and that base is
/// the **minimum** offset in the leaf because dedup lets a tile reuse a body written for an earlier
/// one. So a leaf late in a large archive that reuses a body from the very beginning would need a
/// delta of the whole archive -- past 4 GiB on a north-america z13 build, which no `u32` holds.
///
/// Bounding the reach bounds the delta: every offset in a leaf is then within `MAX_DEDUP_REACH` of
/// the write head when that leaf was written, so the span cannot approach 4 GiB. The cost is a
/// re-appended body when a match is older than this, and it is small in practice because tile ids are
/// Hilbert-ordered -- tiles that share a body are neighbours, and neighbours are written close
/// together.
const MAX_DEDUP_REACH: u64 = 2 << 30;

/// How many new distinct bodies between dedup-index sweeps. A planet z14 writes tens of millions
/// of distinct bodies; sweeping every one would be quadratic in the map's own bookkeeping, and
/// never sweeping leaves hundreds of MB of `(hash, len) -> offsets` behind. One sweep per ~200 k
/// distinct bodies keeps each sweep's `retain` pass small against the bodies it reclaims.
const DEDUP_SWEEP_DISTINCT: u64 = 200_000;

/// How much of the data section the dedup index keeps entries for. Matches `MAX_DEDUP_REACH`:
/// bodies older than the reach can never match again (the `push` skip above refuses them), so
/// their entries are dead lookups. At planet z14 density ~2 GB of bodies covers millions of
/// recently-written tiles -- the whole neighbourhood that actually shares bodies -- while the
/// map stays tens of MB instead of hundreds.
const DEDUP_KEEP_REACH: u64 = 2 << 30;

include!("writer_s1.rs");
include!("writer_s2.rs");
