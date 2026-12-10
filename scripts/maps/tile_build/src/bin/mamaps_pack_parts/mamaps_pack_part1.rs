/// Validate each staged sidecar the way its loader checks it, without holding payloads.
///
/// Small files (metadata, POI index/names/attrs/spatial/words, transit head) are read whole --
/// they are kilobytes to low megabytes. The large graph payloads (`nodes.bin`, `edges.bin`,
/// `intermediate.bin`) are checked by length against the metadata counts, plus a streaming
/// magic spot-check is unnecessary: their first bytes are fixed strides the length check
/// already covers, and the packed archive is re-validated by `ArchiveView` below.
fn validate_sidecars(
    graph: &Path,
    poi: &Path,
    staged: &[Staged],
    timer: &mut PhaseTimer,
) -> Result<(), String> {
    // Repeat visits: `finish` merges these with the staging switches above, so
    // each directory's staging + validation report as one subphase.
    timer.switch("read-graph");
    let g = |name: &str| read_file(&graph.join(name));
    // Graph meta first: it carries the counts every other graph check is sized from.
    let meta = g("metadata.bin")?;
    if meta.len() != 40 {
        return Err(format!("metadata.bin is {} bytes, a v6 MARG header is 40", meta.len()));
    }
    let u32_at = |b: &[u8], at: usize| u32::from_le_bytes([b[at], b[at + 1], b[at + 2], b[at + 3]]);
    let u64_at = |b: &[u8], at: usize| {
        u64::from_le_bytes([
            b[at],
            b[at + 1],
            b[at + 2],
            b[at + 3],
            b[at + 4],
            b[at + 5],
            b[at + 6],
            b[at + 7],
        ])
    };
    if u32_at(&meta, 0) != 0x4752_414D {
        return Err("metadata.bin is not a MARG graph header".to_string());
    }
    let graph_version = u32_at(&meta, 4);
    // v8 (planet5) differs from v7 only inside intermediate.bin (varint shape points), which
    // is validated below by its trailer like any other version.
    // v9 adds column ZBLK blocks and ZSEC intermediate blob / road names / name-offset table.
    if !(6..=9).contains(&graph_version) {
        return Err(format!("the graph is version {graph_version}, this pack reads v6..=v9"));
    }
    let blocked_v7 = graph_version >= 7;
    let (node_count, edge_count) = (u64_at(&meta, 8), u64_at(&meta, 16));
    if node_count == 0 {
        return Err("the graph has 0 nodes -- road_graph wrote nothing?".to_string());
    }
    let len_of = |kind: u8| staged.iter().find(|s| s.kind == kind).map(|s| s.len);
    // Overlay: `MOVL` v1, built for exactly this graph's node and edge counts.
    // The router re-checks and ignores a mismatch, but a stale overlay in a
    // fresh pack is a build mistake worth failing on.
    if len_of(ARCHIVE_KIND_GRAPH_OVERLAY).is_some() {
        let path = graph.join("overlay.bin");
        let mut head = [0u8; 56];
        std::fs::File::open(&path)
            .and_then(|mut f| f.read_exact(&mut head))
            .map_err(|e| format!("cannot read {}: {e}", path.display()))?;
        if u32_at(&head, 0) != 0x4C56_4F4D || u32_at(&head, 4) != 1 {
            return Err("overlay.bin is not a MOVL v1 overlay".to_string());
        }
        if (u64_at(&head, 8), u64_at(&head, 16)) != (node_count, edge_count) {
            return Err(format!(
                "overlay.bin was built for {} nodes / {} edges, the graph has {node_count} / {edge_count} -- rerun road_overlay",
                u64_at(&head, 8),
                u64_at(&head, 16),
            ));
        }
    }
    // Nodes: (N+1) 12-byte records (the sentinel) — or a ZBLK section
    // unpacking to exactly that under v7. Length-checked only (nodes.bin is
    // ~5 GB on planet): the packed archive is re-validated by `ArchiveView`.
    if let Some(len) = len_of(ARCHIVE_KIND_GRAPH_NODES) {
        let want = (node_count + 1) * 12;
        if blocked_v7 {
            let path = graph.join("nodes.bin");
            let mut f = std::fs::File::open(&path)
                .map_err(|e| format!("cannot read {}: {e}", path.display()))?;
            let mut head = [0u8; 28];
            use std::io::Read as _;
            f.read_exact(&mut head).map_err(|e| format!("cannot read {}: {e}", path.display()))?;
            let unpacked = u64::from_le_bytes(head[16..24].try_into().unwrap());
            if unpacked != want {
                return Err(format!("nodes.bin unpacks to {unpacked} bytes, expected {want}"));
            }
        } else if len != want {
            return Err(format!(
                "nodes.bin is {len} bytes, expected {want} for {node_count}+1 records"
            ));
        }
    }
    // Edges: records + escape index + escape rows + name bitmap + name offs (mirrors
    // `ArchiveView::check_counts`). Length-checked only: edges.bin is ~8 GB on planet, so
    // its bytes stream at pack time rather than loading here. Under v7 the
    // records are a ZBLK prefix: validate its unpacked length from the header,
    // then the tail formula from its end.
    if let Some(len) = len_of(ARCHIVE_KIND_GRAPH_EDGES) {
        let escape_count = u64_at(&meta, 24);
        let named_edges = u64_at(&meta, 32);
        let escape_blocks = edge_count.div_ceil(1024) + 1;
        let (rec_end, rec_ok) = if blocked_v7 {
            let path = graph.join("edges.bin");
            let mut f = std::fs::File::open(&path)
                .map_err(|e| format!("cannot read {}: {e}", path.display()))?;
            let mut head = [0u8; 28];
            use std::io::Read as _;
            f.read_exact(&mut head).map_err(|e| format!("cannot read {}: {e}", path.display()))?;
            let unpacked = u64::from_le_bytes(head[16..24].try_into().unwrap());
            if unpacked != edge_count * 7 {
                return Err(format!(
                    "edges.bin unpacks to {unpacked} bytes, expected {} 7-byte records",
                    edge_count
                ));
            }
            // Block count -> table end -> last offset = records end.
            let blocks = u32::from_le_bytes(head[24..28].try_into().unwrap()) as u64;
            let table_bytes = blocks
                .checked_add(1)
                .and_then(|n| n.checked_mul(8))
                .ok_or_else(|| "edges.bin block table overflows".to_string())?;
            if table_bytes > len.saturating_sub(28) {
                return Err(format!("edges.bin block table ({table_bytes} B) exceeds file size"));
            }
            let mut offbytes = vec![0u8; table_bytes as usize];
            f.read_exact(&mut offbytes)
                .map_err(|e| format!("cannot read {}: {e}", path.display()))?;
            let end = u64::from_le_bytes(
                offbytes[blocks as usize * 8..(blocks as usize + 1) * 8].try_into().unwrap(),
            );
            (end, true)
        } else {
            (edge_count * 7, true)
        };
        if !rec_ok {
            return Err("edges.bin records section failed validation".to_string());
        }
        let first_off = (rec_end + 7) & !7;
        let escapes_off = first_off + escape_blocks * 4;
        let names_off = (escapes_off + escape_count * 12 + 7) & !7;
        let rank = (edge_count.div_ceil(512) + 1) * 8;
        let present = edge_count.div_ceil(8);
        let name_off_off = names_off + rank + present;
        let want = name_off_off + named_edges * 4;
        if graph_version >= 9 && named_edges > 0 {
            // v9: the name-offset table is a ZSEC section (header: magic, block, raw_len).
            let path = graph.join("edges.bin");
            let mut f = std::fs::File::open(&path)
                .map_err(|e| format!("cannot read {}: {e}", path.display()))?;
            f.seek(SeekFrom::Start(name_off_off))
                .map_err(|e| format!("cannot read {}: {e}", path.display()))?;
            let mut zh = [0u8; 24];
            f.read_exact(&mut zh)
                .map_err(|e| format!("edges.bin ends before its name-offset table: {e}"))?;
            if &zh[..4] != b"ZSEC"
                || u64::from_le_bytes(zh[8..16].try_into().unwrap()) != named_edges * 4
            {
                return Err("edges.bin (v9) name-offset table is not a ZSEC section of the table"
                    .to_string());
            }
        } else if len != want {
            return Err(format!("edges.bin is {len} bytes, want {want}"));
        }
    }
    // Intermediate: at least the trailing G, and G <= E (stream the 8-byte trailer).
    if staged.iter().any(|s| s.kind == ARCHIVE_KIND_GRAPH_INTERMEDIATE) {
        let path = graph.join("intermediate.bin");
        let len = std::fs::metadata(&path)
            .map_err(|e| format!("cannot stat {}: {e}", path.display()))?
            .len();
        if len < 8 {
            return Err(format!("intermediate.bin is {len} bytes"));
        }
        let mut f = std::fs::File::open(&path)
            .map_err(|e| format!("cannot read {}: {e}", path.display()))?;
        f.seek(SeekFrom::End(-8)).map_err(|e| format!("cannot read {}: {e}", path.display()))?;
        let mut tail = [0u8; 8];
        f.read_exact(&mut tail).map_err(|e| format!("cannot read {}: {e}", path.display()))?;
        let trailer_g = u64::from_le_bytes(tail);
        if trailer_g > edge_count {
            return Err(format!("intermediate names {trailer_g} geometry edges of {edge_count}"));
        }
    }
    // POI index/names/attrs/spatial/words: small, read whole and cross-check counts.
    //
    // Every check below needs a file's length and at most its first 16 bytes, so that is
    // all that is read. These files were read whole before — ~3 GB serially on a planet —
    // for exactly the same decisions.
    timer.switch("read-poi");
    let poi_index_len = file_len(&poi.join("poi_index.bin"))?;
    if poi_index_len % 14 != 0 {
        return Err("poi_index.bin is not whole 14-byte records".to_string());
    }
    let poi_count = poi_index_len / 14;
    let poi_names_len = file_len(&poi.join("poi_names.bin"))?;
    if poi_names_len == 0 && poi_count > 0 {
        return Err("poi carries an index but no names".to_string());
    }
    for name in ["poi_attrs.bin", "poi_spatial.bin", "poi_name_index.bin", "poi_region.bin"] {
        let path = poi.join(name);
        if path.exists() {
            let (magic, want, kind) = match name {
                "poi_attrs.bin" => (&b"MAPA"[..], 12usize, "attrs"),
                "poi_spatial.bin" => (&b"PSP1"[..], 32usize, "grid"),
                "poi_region.bin" => (&b"PRG1"[..], 12usize, "region"),
                _ => (&b"PNI1"[..], 16usize, "word index"),
            };
            // Shorter than `want` exactly when the file is.
            let b = read_head(&path, want)?;
            if b.len() < want {
                return Err(format!("{name} ends before its header"));
            }
            if &b[0..4] != magic {
                return Err(format!("{name} has bad magic"));
            }
            let n = u32::from_le_bytes([b[8], b[9], b[10], b[11]]) as u64;
            if n != poi_count {
                return Err(format!(
                    "{name} covers {n} records for {poi_count} index records ({kind} mismatch)"
                ));
            }
        }
    }
    validate_poi_admin(&poi.join("poi_admin.bin"))
}

/// `poi_admin.bin`, when present: `PAD1`, version 1, and a length that is exactly the header,
/// `entry_count` 32-byte entries and `names_len` pool bytes. It is keyed by boundary id, not by
/// index ordinal, so there is no record count to cross-check.
fn validate_poi_admin(path: &Path) -> Result<(), String> {
    if !path.exists() {
        return Ok(());
    }
    let b = read_head(path, 16)?;
    if b.len() < 16 {
        return Err("poi_admin.bin ends before its header".to_string());
    }
    if &b[0..4] != b"PAD1" {
        return Err("poi_admin.bin has bad magic".to_string());
    }
    let word = |at: usize| u32::from_le_bytes([b[at], b[at + 1], b[at + 2], b[at + 3]]) as u64;
    if word(4) != 1 {
        return Err(format!("poi_admin.bin is version {}, expected 1", word(4)));
    }
    let want = 16 + 32 * word(8) + word(12);
    let got = file_len(path)?;
    if got != want {
        return Err(format!("poi_admin.bin is {got} bytes, its header declares {want}"));
    }
    Ok(())
}

/// One byte range to copy: `len` bytes from `src` at `src_off` to the output at `dst_off`.
struct CopyTask<'a> {
    src: &'a Path,
    src_off: u64,
    dst_off: u64,
    len: u64,
}

/// Copy one range.
///
/// `std::io::copy` from a `Take<&File>` to a `&File` is `copy_file_range(2)` on Linux: on
/// btrfs/XFS that first tries to share the extents (a reflink) and otherwise copies inside
/// the kernel; elsewhere std falls back to a plain read/write loop. All three put the same
/// bytes at the same offsets; only the cost differs.
fn run_copy(t: &CopyTask, dst: &mut std::fs::File, out_path: &Path) -> Result<(), String> {
    let mut src =
        std::fs::File::open(t.src).map_err(|e| format!("cannot read {}: {e}", t.src.display()))?;
    src.seek(SeekFrom::Start(t.src_off))
        .map_err(|e| format!("cannot seek {}: {e}", t.src.display()))?;
    dst.seek(SeekFrom::Start(t.dst_off))
        .map_err(|e| format!("cannot seek {}: {e}", out_path.display()))?;
    let n = std::io::copy(&mut (&src).take(t.len), dst)
        .map_err(|e| format!("cannot copy {} -> {}: {e}", t.src.display(), out_path.display()))?;
    if n != t.len {
        return Err(format!(
            "cannot read {}: {} bytes at {} ended after {n}",
            t.src.display(),
            t.len,
            t.src_off
        ));
    }
    Ok(())
}

/// `bytes` at `offset` of the output.
fn write_at(
    out: &mut std::fs::File,
    offset: u64,
    bytes: &[u8],
    out_path: &Path,
) -> Result<(), String> {
    out.seek(SeekFrom::Start(offset))
        .map_err(|e| format!("cannot write {}: {e}", out_path.display()))?;
    out.write_all(bytes).map_err(|e| format!("cannot write {}: {e}", out_path.display()))
}

/// [`pack_streaming_with`] for a build id already known and no inline hash (the unit tests).
#[cfg(test)]
fn pack_streaming(
    tiles_path: &Path,
    validated: &Validated,
    build_id: u64,
    out: &Path,
) -> Result<u64, String> {
    pack_streaming_with(tiles_path, validated, || Ok(build_id), out, false).map(|(len, _, _)| len)
}
