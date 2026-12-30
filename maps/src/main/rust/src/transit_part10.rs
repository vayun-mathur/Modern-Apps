// `TransitIndex::load_archive`: the single-archive (`MAMA8`) loader.
//
// The transit pack (`<feed>.transit` bytes) lives as section kind 13 of the
// one `.mamaps` file. This maps that one file once and parses the pack
// in place — no copy — via a subslice [`RegionView`] over the shared archive
// mapping. `parse` runs its TRIX magic/version check and section-directory fit
// on the pack bytes exactly as from the pack's own file.
use tilecodec::mamaps::archive::{ArchiveView, ARCHIVE_KIND_TRANSIT};
use tilecodec::mamaps::header::Header;

impl TransitIndex {
    /// Whether `path` is a single-archive (`.mamaps`) carrying a transit
    /// section (kind 13).
    ///
    /// A pure presence probe for the Kotlin discovery gate: it maps the
    /// container and reads its section directory, without parsing the TRIX
    /// pack itself, so it is cheap and safe to call on every transit entry.
    /// False when the file is missing, the container is corrupt, or the
    /// archive simply has no transit section (a tiles-only build).
    pub fn has_archive_transit(path: &str) -> bool {
        let Some(region) = MmapRegion::map(path) else {
            return false;
        };
        // The mapping must cover the whole file: ArchiveView::parse checks
        // `bytes.len() == header.file_len`, and a short mapping would refuse
        // a good archive rather than read past it.
        let bytes = region.as_bytes();
        let Ok(header) = Header::parse(bytes) else {
            return false;
        };
        let Ok(view) = ArchiveView::parse(bytes, &header) else {
            return false;
        };
        view.location(ARCHIVE_KIND_TRANSIT).is_some()
    }

    /// Load the transit pack from a single-archive `.mamaps` file.
    ///
    /// Returns `None` when the container is corrupt, the build id disagrees,
    /// the archive carries no transit section, or the pack itself is not a
    /// known TRIX version — the same refusals as the multi-file path, with
    /// the container's own checks first.
    pub fn load_archive(path: &str) -> Option<TransitIndex> {
        let region = RegionView::from_mmap(MmapRegion::map(path)?);
        // The mapping must cover the whole file: ArchiveView::parse checks
        // `bytes.len() == header.file_len`, and a short mapping would refuse
        // a good archive rather than read past it.
        let bytes = region.as_bytes();
        let header = Header::parse(bytes).ok()?;
        let view = ArchiveView::parse(bytes, &header).ok()?;
        let (offset, len) = view.location(ARCHIVE_KIND_TRANSIT)?;
        let start = usize::try_from(offset).ok()?;
        let end = start.checked_add(usize::try_from(len).ok()?)?;
        TransitIndex::parse(region.subslice(start..end)?)
    }
}
