impl Graph {
    /// Load the graph from `base` (a directory path, trailing slash optional).
    /// Returns `None` if any mandatory file is absent, if `metadata.bin` is not a
    /// [`GRAPH_VERSION`] header, or if **any** file's length is not exactly what
    /// `metadata.bin`'s counts say it should be.
    ///
    /// # Why the lengths are checked, and checked exactly
    ///
    /// The version lives in `metadata.bin` while the layouts live in `nodes.bin`
    /// and `edges.bin`, so a matching version field cannot catch a pack directory
    /// assembled from two vintages — only the lengths can.
    ///
    /// Exactly, not "at least", because a file that is too *long* is just as much a
    /// vintage mismatch as one that is too short, and one comparison catches both.
    ///
    /// `road_names.bin` is the one file with no count to check against: it is a
    /// byte pool whose size is its own, and [`Graph::road_name`] bounds every read
    /// on it instead.
    ///
    /// `intermediate.bin` is mandatory, not optional. The generator collapses
    /// degree-2 chains, so an edge is a whole road between junctions and its
    /// polyline is the only record of the road's shape. Without the file,
    /// `find_nearest_edge` would project onto a straight chord spanning an entire
    /// street: snapping and drawn geometry would both be wrong, not merely
    /// coarse. Refusing to load says so instead of routing badly.
    pub fn load(base: &str) -> Option<Graph> {
        let mut base = base.to_string();
        if !base.is_empty() && !base.ends_with('/') {
            base.push('/');
        }

        // Validate metadata.bin early before mapping the large data files.
        let meta = RegionView::from_mmap(MmapRegion::map(&format!("{base}metadata.bin"))?);
        let _ = parse_meta_header(meta.as_bytes())?;

        let nodes = RegionView::from_mmap(MmapRegion::map(&format!("{base}nodes.bin"))?);
        let edges = RegionView::from_mmap(MmapRegion::map(&format!("{base}edges.bin"))?);
        let intermediate =
            RegionView::from_mmap(MmapRegion::map(&format!("{base}intermediate.bin"))?);
        let road_names = MmapRegion::map(&format!("{base}road_names.bin")).map(RegionView::from_mmap);
        let lanes = MmapRegion::map(&format!("{base}lanes.bin")).map(RegionView::from_mmap);
        let elevation = MmapRegion::map(&format!("{base}elevation.bin")).map(RegionView::from_mmap);

        Graph::assemble(GraphSections {
            meta,
            nodes,
            edges,
            intermediate,
            road_names,
            lanes,
            elevation,
        })
    }
}
