// `Graph::assemble`: shared validation and construction for both multi-file
// (`Graph::load`) and single-archive (`Graph::load_archive`) layouts.
//
// Each payload arrives as a reference-counted [`RegionView`] (backed by per-file
// mmaps, a single shared archive mmap, or owned test vectors). Every table view
// inside `Graph` is a checked subslice of those views, keeping its backing alive
// with zero raw pointers.

use tilecodec::mamaps::archive::{
    ArchiveView, ARCHIVE_KIND_GRAPH_EDGES, ARCHIVE_KIND_GRAPH_ELEVATION,
    ARCHIVE_KIND_GRAPH_INTERMEDIATE, ARCHIVE_KIND_GRAPH_LANES, ARCHIVE_KIND_GRAPH_META,
    ARCHIVE_KIND_GRAPH_NAMES, ARCHIVE_KIND_GRAPH_NODES, ARCHIVE_KIND_GRAPH_OVERLAY,
};
use tilecodec::mamaps::header::Header;

/// The single-archive filename inside the base dir, mirroring
/// `MapTileCache.BASEMAP_ARCHIVE_FILE` on the Kotlin side. The two must agree:
/// Kotlin downloads to that name, Rust opens it. Kept as a const beside the
/// loader (rather than passed through JNI) so every entry point resolves the
/// same file without a new parameter on each.
pub const BASEMAP_ARCHIVE_FILE: &str = "basemap.mamaps";

/// `<base>/basemap.mamaps`, tolerating a trailing slash on `base`.
pub fn archive_path(base: &str) -> String {
    if base.ends_with('/') {
        format!("{base}{BASEMAP_ARCHIVE_FILE}")
    } else {
        format!("{base}/{BASEMAP_ARCHIVE_FILE}")
    }
}

/// The seven graph payloads as reference-counted byte views, in either layout.
pub(crate) struct GraphSections {
    pub meta: RegionView,
    pub nodes: RegionView,
    pub edges: RegionView,
    pub intermediate: RegionView,
    pub road_names: Option<RegionView>,
    pub lanes: Option<RegionView>,
    pub elevation: Option<RegionView>,
}

struct MetaHeader {
    node_count: u32,
    edge_count: u64,
    escape_count: u64,
    named_edges: u64,
    blocked_v7: bool,
    varint_v8: bool,
    zsec_v9: bool,
}

fn parse_meta_header(meta: &[u8]) -> Option<MetaHeader> {
    if meta.len() < 40 {
        return None;
    }
    let magic = read_u32_le(meta, 0)?;
    let version = read_u32_le(meta, 4)?;
    if magic != GRAPH_MAGIC || !(GRAPH_VERSION_MIN..=GRAPH_VERSION).contains(&version) {
        return None;
    }
    let nodes_u64 = read_u64_le(meta, 8)?;
    let edges = read_u64_le(meta, 16)?;
    let escapes = read_u64_le(meta, 24)?;
    let named = read_u64_le(meta, 32)?;
    // `edge_ptr` is a `u32`, so an edge count past that ceiling would have
    // wrapped in the writer and pointed a node at another node's range. The
    // generator refuses to produce one; this refuses to read one. Neither
    // sparse table can describe more edges than exist.
    if u32::try_from(edges).is_err() || escapes > edges || named > edges {
        return None;
    }
    Some(MetaHeader {
        node_count: u32::try_from(nodes_u64).ok()?,
        edge_count: edges,
        escape_count: escapes,
        named_edges: named,
        blocked_v7: version >= tilecodec::mamaps::archive::GRAPH_VERSION_BLOCKED,
        varint_v8: version >= tilecodec::mamaps::archive::GRAPH_VERSION_VARINT,
        zsec_v9: version >= tilecodec::mamaps::archive::GRAPH_VERSION_ZSEC,
    })
}

impl Graph {
    /// Validate `sections` and build the graph.
    ///
    /// Both `load` and `load_archive` funnel through here so every length check,
    /// index-total tie, sentinel bound, optional degradation, and derived cost
    /// table runs identically on both layouts.
    pub(crate) fn assemble(sections: GraphSections) -> Option<Graph> {
        let MetaHeader {
            node_count,
            edge_count,
            escape_count,
            named_edges,
            blocked_v7,
            varint_v8,
            zsec_v9,
        } = parse_meta_header(sections.meta.as_bytes())?;
        let intermediate_block = if varint_v8 {
            INTERMEDIATE_BLOCK_V8
        } else {
            INTERMEDIATE_BLOCK
        };

        // nodes payload is `NodeRec[node_count + 1]`: one sentinel record past
        // the real nodes, whose `edge_ptr` is `edge_count`. Eight call sites
        // read it.
        let want_nodes = (u64::from(node_count) + 1).checked_mul(NodeRec::LEN as u64)?;
        let nodes_view = if blocked_v7 {
            let view = BlockedView::parse(sections.nodes.clone())?;
            if view.unpacked_len != want_nodes || view.record_len != NodeRec::LEN {
                return None;
            }
            Some(view)
        } else {
            if sections.nodes.len() as u64 != want_nodes {
                return None;
            }
            None
        };

        // Edges payload's five sections, computed forwards from the metadata
        // counts. Under v7 the record array is a ZBLK section whose end the view
        // reports; the escapes and names follow it raw.
        let escape_blocks = edge_count.div_ceil(ESCAPE_BLOCK) + 1;
        let (escape_first_off, edges_view) = if blocked_v7 {
            let view = BlockedView::parse(sections.edges.clone())?;
            if view.unpacked_len != edge_count.checked_mul(EdgeRec::LEN as u64)?
                || view.record_len != EdgeRec::LEN
            {
                return None;
            }
            let &rec_end = view.offsets.last()?;
            (align_up(rec_end, SECTION_ALIGN), Some(view))
        } else {
            (
                align_up(edge_count.checked_mul(EdgeRec::LEN as u64)?, SECTION_ALIGN),
                None,
            )
        };
        let escape_first_bytes = escape_blocks.checked_mul(std::mem::size_of::<u32>() as u64)?;
        let escapes_off = escape_first_off.checked_add(escape_first_bytes)?;
        let escapes_bytes = escape_count.checked_mul(EscapeRow::LEN as u64)?;
        let escapes_end_u64 = escapes_off.checked_add(escapes_bytes)?;
        let names_off = align_up(escapes_end_u64, SECTION_ALIGN);
        let name_off_off = names_off.checked_add(EdgeBitmap::bytes(edge_count))?;
        // Graph v9: the name-offset table (the payload's tail) is a ZSEC section of that table.
        let name_off_zsec =
            ZsecRegion::v9_name_offsets(&sections.edges, name_off_off, named_edges, zsec_v9)?;

        let ef_start = usize::try_from(escape_first_off).ok()?;
        let esc_start = usize::try_from(escapes_off).ok()?;
        let esc_end = usize::try_from(escapes_end_u64).ok()?;
        let names_start = usize::try_from(names_off).ok()?;
        let name_off_start = usize::try_from(name_off_off).ok()?;

        let escape_first = sections.edges.subslice(ef_start..esc_start)?;
        let escapes = sections.edges.subslice(esc_start..esc_end)?;
        let names = EdgeBitmap::parse(&sections.edges, names_start, edge_count)?;
        let name_off = sections.edges.slice_from(name_off_start)?;

        // The block index's last entry is the row total, and the rank index's
        // is the named-edge total.
        let last_block_idx = usize::try_from(escape_blocks - 1).ok()?;
        if u64::from(read_u32_idx(escape_first.as_bytes(), last_block_idx)?) != escape_count
            || names.total(edge_count) != named_edges
        {
            return None;
        }
        // Rows ascend, so bounding the last one bounds them all.
        if escape_count > 0 {
            let last_idx = usize::try_from(escape_count - 1).ok()?;
            let last = EscapeRow::read_at(escapes.as_bytes(), last_idx)?;
            if u64::from(last.edge_idx) >= edge_count {
                return None;
            }
        }

        // Intermediate payload:
        //   [ blob ][ u64 rank[..] ][ u8 present[..] ][ u64 coarse[..] ]
        //   [ u16 within[..] ][ u64 G ]
        let inter_len = sections.intermediate.len() as u64;
        if inter_len < 8 {
            return None;
        }
        let geometry_edges = read_u64_le(
            sections.intermediate.as_bytes(),
            sections.intermediate.len() - 8,
        )?;
        if geometry_edges > edge_count {
            return None;
        }
        let bitmap_bytes = EdgeBitmap::bytes(edge_count);
        let coarse_bytes = (geometry_edges.div_ceil(intermediate_block) + 1)
            .checked_mul(std::mem::size_of::<u64>() as u64)?;
        let within_bytes = geometry_edges
            .checked_add(1)?
            .checked_mul(std::mem::size_of::<u16>() as u64)?;
        let trailer = bitmap_bytes
            .checked_add(coarse_bytes)?
            .checked_add(within_bytes)?
            .checked_add(8)?;
        if inter_len < trailer {
            return None;
        }
        let blob_bytes = inter_len - trailer;
        let blob_len = usize::try_from(blob_bytes).ok()?;
        let bitmap_len = usize::try_from(bitmap_bytes).ok()?;
        let coarse_len = usize::try_from(coarse_bytes).ok()?;
        let within_len = usize::try_from(within_bytes).ok()?;

        let intermediate_data = sections.intermediate.subslice(0..blob_len)?;
        let geometry = EdgeBitmap::parse(&sections.intermediate, blob_len, edge_count)?;
        let coarse_start = blob_len.checked_add(bitmap_len)?;
        let within_start = coarse_start.checked_add(coarse_len)?;
        let within_end = within_start.checked_add(within_len)?;
        let intermediate_coarse = sections.intermediate.subslice(coarse_start..within_start)?;
        let intermediate_within = sections.intermediate.subslice(within_start..within_end)?;

        // The two halves of the trailer have to agree with each other and with
        // the blob: the sentinel offset is the blob's length, and the rank
        // total is `G`.
        let coarse_sentinel = read_u64_idx(
            intermediate_coarse.as_bytes(),
            usize::try_from(geometry_edges / intermediate_block).ok()?,
        )?;
        let within_sentinel = read_u16_idx(
            intermediate_within.as_bytes(),
            usize::try_from(geometry_edges).ok()?,
        )?;
        let sentinel = coarse_sentinel.checked_add(u64::from(within_sentinel))?;
        // Graph v9: the blob is a ZSEC section of the raw blob the trailer addresses.
        let intermediate_zsec = ZsecRegion::v9_blob(&intermediate_data, blob_bytes, zsec_v9)?;
        let raw_blob = intermediate_zsec
            .as_ref()
            .map_or(blob_bytes, |z| z.raw_len() as u64);
        if sentinel != raw_blob || geometry.total(edge_count) != geometry_edges {
            return None;
        }

        let (road_names_zsec, road_names_size) =
            ZsecRegion::v9_names(sections.road_names.as_ref(), zsec_v9)?;
        let road_names = sections.road_names.unwrap_or_else(RegionView::empty);

        // Lanes payload: [ u32 n ][ LaneEntry[n + 1] ][ u16 lane-mask blob ].
        // A truncated/mismatched payload disables real lanes so routing falls
        // back to topology inference.
        let lanes = sections.lanes.and_then(|lanes_view| {
            let b = lanes_view.as_bytes();
            let n = read_u32_le(b, 0)?;
            let index_len = u64::from(n)
                .checked_add(1)?
                .checked_mul(LaneEntry::LEN as u64)?;
            let index_bytes = 4u64.checked_add(index_len)?;
            let index_end = usize::try_from(index_bytes).ok()?;
            let index = lanes_view.subslice(4..index_end)?;
            let sentinel = LaneEntry::read_at(index.as_bytes(), n as usize)?;
            if b.len() as u64 != index_bytes.checked_add(u64::from(sentinel.blob_off))? {
                return None;
            }
            if n > 0 {
                let last = LaneEntry::read_at(index.as_bytes(), (n - 1) as usize)?;
                if u64::from(last.edge_idx) >= edge_count {
                    return None;
                }
            }
            let data = lanes_view.slice_from(index_end)?;
            Some((index, n, data))
        });
        let (lane_index, lane_edges, lane_data) = match lanes {
            Some((idx, n, data)) => (Some(idx), n, Some(data)),
            None => (None, 0, None),
        };

        // Elevation payload: `i16[node_count]`, one per real node in node-id
        // order. Optional and validated by length alone — a stale-vintage
        // payload whose node_count differs is disabled and dropped.
        let want_elev = u64::from(node_count).checked_mul(std::mem::size_of::<i16>() as u64)?;
        let (elevation, elevation_view) = match sections.elevation {
            Some(elev_view) if blocked_v7 => match BlockedView::parse(elev_view) {
                Some(view) if view.unpacked_len == want_elev && view.record_len == 2 => {
                    (None, Some(view))
                }
                _ => (None, None),
            },
            Some(elev_view) if elev_view.len() as u64 == want_elev => (Some(elev_view), None),
            _ => (None, None),
        };

        // --- Derived tables (identical formulas to the C++ init) ---
        let mut lon_to_mm_scale = [0u32; 4096];
        for (i, scale) in lon_to_mm_scale.iter_mut().enumerate() {
            let lat_deg = (((i as i64 - 2048) << 19) as f64) / 1e7;
            *scale = ((111_139_000.0 / 1e7) * (lat_deg * DEG_TO_RAD).cos() * 1024.0) as u32;
        }

        let calc_scale =
            |speed_m_s: f64| -> u64 { ((100.0 / (speed_m_s * 1000.0)) * 4_294_967_296.0) as u64 };

        // Heuristic speed MUST be >= the fastest achievable edge speed (clamped
        // to MAX_DRIVING_KMH in get_edge_time_10ms) so the heuristic stays
        // consistent for the monotonic radix heap. PUBLIC_TRANSIT only walks in
        // the road graph, so it uses walk speed.
        const _: () = {
            assert!(DRIVING == 0);
            assert!(PUBLIC_TRANSIT == 1);
            assert!(WALK == 2);
            assert!(BICYCLE == 3);
        };
        let time_scale_fixed = [
            calc_scale(MAX_DRIVING_KMH / 3.6), // DRIVING
            calc_scale(WALK_SPEED_M_S),        // PUBLIC_TRANSIT
            calc_scale(WALK_SPEED_M_S),        // WALK
            calc_scale(BICYCLE_SPEED_M_S),     // BICYCLE
        ];

        let mut edge_time_multipliers = [[0u64; 16]; 4];
        for (m, row) in edge_time_multipliers.iter_mut().enumerate() {
            for (r, multiplier) in row.iter_mut().enumerate() {
                let speed_m_s = if m == DRIVING as usize {
                    match r as u8 {
                        1 => 105.0 / 3.6, // MOTORWAY
                        2 => 85.0 / 3.6,  // TRUNK
                        3 => 65.0 / 3.6,  // PRIMARY
                        4 => 55.0 / 3.6,  // SECONDARY
                        5 => 45.0 / 3.6,  // TERTIARY
                        _ => 30.0 / 3.6,
                    }
                } else if m == BICYCLE as usize {
                    BICYCLE_SPEED_M_S
                } else {
                    WALK_SPEED_M_S
                };
                let speed_m_s = if m != DRIVING as usize && r as u8 == MOTORWAY {
                    speed_m_s / ACTIVE_MOTORWAY_PENALTY
                } else {
                    speed_m_s
                };
                *multiplier = ((100.0 / (speed_m_s * 1000.0)) * 4_294_967_296.0) as u64;
            }
        }

        Some(Graph {
            nodes: sections.nodes,
            node_count,
            edge_count,
            edges: sections.edges,
            escape_first,
            escapes,
            escape_count,
            names,
            name_off,
            name_off_zsec,
            named_edges,
            intermediate_data,
            geometry,
            intermediate_coarse,
            intermediate_within,
            intermediate_varint: varint_v8,
            intermediate_block,
            intermediate_zsec,
            lane_index,
            lane_edges,
            lane_data,
            road_names,
            road_names_size,
            road_names_zsec,
            elevation,
            nodes_view,
            edges_view,
            elevation_view,
            overlay: None,
            lon_to_mm_scale,
            time_scale_fixed,
            edge_time_multipliers,
        })
    }
}
