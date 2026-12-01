use super::helpers::{decompress_with, zdict_extent};
use super::leaf_cache::LeafCache;
use crate::mamaps::body::Body;
use crate::mamaps::dict::Dictionary;
use crate::mamaps::header::Header;
use crate::mamaps::index::{self, LeafEntry, RootEntry};
use crate::pmtiles::tile_id;
use crate::proto::{err, Error, Result};
use crate::stream::{RangeReader, OPEN_PREFIX_BYTES};
use std::sync::Arc;

/// An open archive.
///
/// The parsed-leaf cache is shared across every reader of one archive: open
/// each worker's view with
/// [`open_with_cache`](MamapsArchive::open_with_cache) over the same
/// [`LeafCache`], and a cold leaf is fetched once no matter how many tiles
/// need it. That is the MapLibre-parity half of issue 815 — with a private
/// cache per worker, four workers covering one viewport fetched the same cold
/// leaves up to four times.
///
/// [`open`](MamapsArchive::open) keeps the old shape — a private cache — for
/// single-reader tools and tests, where sharing buys nothing.
pub struct MamapsArchive<R: RangeReader> {
    /// Reachable from the crate so the request-counting tests in [`super`] can assert on the
    /// number of round trips, which is the contract this whole layout exists to hold.
    pub(crate) reader: R,
    pub header: Header,
    pub dictionary: Dictionary,
    root: Vec<RootEntry>,
    leaves: Arc<LeafCache>,
    /// The archive's trained dictionaries (planet5 v10 headers), fetched once on open.
    zdicts: Option<Arc<crate::mamaps::zdict::ZDicts>>,
}

/// Where one tile's bytes live, decided from the root index plus the shared leaf cache.
///
/// Pure data — no I/O. `Ready` means the leaf is already cached and the body range is known;
/// `Cold` means the leaf is not cached yet and carries the root entry plus the leaf-relative
/// offset, which is everything the batch path needs to fetch the leaf in the same wave as
/// every other cold leaf and resolve the tile afterwards.
enum TileAddress {
    Absent,
    Ready { body_offset: u64, body_length: u32 },
    Cold { root: RootEntry, offset: u32 },
}

include!("archive_s1.rs");
