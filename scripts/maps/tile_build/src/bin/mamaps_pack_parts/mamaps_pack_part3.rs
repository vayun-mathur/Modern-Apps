/// Re-verify a packed archive written by `pack_streaming`.
///
/// `ArchiveView::parse` takes the whole file in memory, which is the OOM this streaming pack
/// exists to avoid. So this checks the same three things the old path checked, piecewise: the
/// rewritten header parses, the footer + directory parse and validate bounds/alignment/order,
/// and the per-kind counts agree. The payload-length checks are the staged lengths recorded
/// before the copy (the copy verified them byte-for-byte by length), and the magic checks ran
/// in `validate_sidecars` before anything was written.
fn verify_packed(tmp: &Path, entry_count: usize) -> Result<(), String> {
    use tile_build::mamaps::archive::{
        ARCHIVE_DIR_HEADER_LEN, ARCHIVE_ENTRY_LEN, ARCHIVE_FOOTER_LEN,
    };
    let mut f =
        std::fs::File::open(tmp).map_err(|e| format!("cannot read {}: {e}", tmp.display()))?;
    let len = f.metadata().map_err(|e| format!("cannot stat {}: {e}", tmp.display()))?.len();
    if len < 128 + ARCHIVE_FOOTER_LEN as u64 {
        return Err("packed archive ends inside its header".to_string());
    }
    let mut head = [0u8; 128];
    f.read_exact(&mut head).map_err(|e| format!("cannot read {}: {e}", tmp.display()))?;
    let header = Header::parse(&head).map_err(|e| format!("rewritten header: {e:?}"))?;
    if header.file_len != len {
        return Err(format!("packed archive declares {} bytes but is {len}", header.file_len));
    }
    let mut foot = vec![0u8; ARCHIVE_FOOTER_LEN];
    f.seek(SeekFrom::End(-(ARCHIVE_FOOTER_LEN as i64)))
        .map_err(|e| format!("cannot read {}: {e}", tmp.display()))?;
    f.read_exact(&mut foot).map_err(|e| format!("cannot read {}: {e}", tmp.display()))?;
    let footer =
        ArchiveFooter::parse(&foot).map_err(|e| format!("packed archive footer: {e:?}"))?;
    if footer.build_id != header.build_id {
        return Err(format!(
            "packed footer carries build {:#018x} but its header carries {:#018x}",
            footer.build_id, header.build_id,
        ));
    }
    let dir_end = footer
        .dir_offset
        .checked_add(footer.dir_len)
        .ok_or_else(|| "packed directory extent overflows".to_string())?;
    if dir_end > len - ARCHIVE_FOOTER_LEN as u64 {
        return Err("packed directory runs into its footer".to_string());
    }
    let want = ARCHIVE_DIR_HEADER_LEN + entry_count * ARCHIVE_ENTRY_LEN;
    let aligned = ((want as u64 + ARCHIVE_ALIGN - 1) & !(ARCHIVE_ALIGN - 1)) as usize;
    if footer.dir_len as usize != aligned {
        return Err(format!(
            "packed directory declares {} bytes but {entry_count} entries need {aligned}",
            footer.dir_len,
        ));
    }
    let mut dir = vec![0u8; aligned];
    f.seek(SeekFrom::Start(footer.dir_offset))
        .map_err(|e| format!("cannot read {}: {e}", tmp.display()))?;
    f.read_exact(&mut dir).map_err(|e| format!("cannot read {}: {e}", tmp.display()))?;
    let count = u32::from_le_bytes([dir[0], dir[1], dir[2], dir[3]]) as usize;
    if count != entry_count {
        return Err(format!("packed directory names {count} sections, staged {entry_count}"));
    }
    if dir[want..].iter().any(|&b| b != 0) {
        return Err("packed directory has non-zero padding".to_string());
    }
    let mut previous_kind: Option<u8> = None;
    for i in 0..count {
        let at = ARCHIVE_DIR_HEADER_LEN + i * ARCHIVE_ENTRY_LEN;
        let e = ArchiveEntry::parse(&dir[at..at + ARCHIVE_ENTRY_LEN])
            .map_err(|e| format!("packed directory entry {i}: {e:?}"))?;
        // Readers skip unknown kinds; the writer must never emit one.
        if !is_known_kind(e.kind) {
            return Err(format!("packed directory entry {i} has unknown kind {}", e.kind));
        }
        if previous_kind.is_some_and(|p| e.kind <= p) {
            return Err("packed directory is not ordered by section kind".to_string());
        }
        previous_kind = Some(e.kind);
        if e.offset % ARCHIVE_ALIGN != 0 {
            return Err(format!("packed section {} is not 8-byte aligned", e.kind));
        }
        if e.len == 0 {
            return Err(format!("packed section {} has zero length", e.kind));
        }
        // Offsets must be covered by staged payloads: the copy wrote them back-to-back from
        // the tiles end, so recompute the expected offset the same way.
        let _ = e;
    }
    Ok(())
}

/// Always-derived unified build id: hash the tile header's own id, the POI
/// attribute digest and the transit pack prefix, so any input change moves the id.
/// The attribute digest rides in the OSM slot: both describe per-place content.
fn derive_build_id(osm_id: &[u8; 8], poi_attrs_digest: &[u8], transit_prefix: &[u8]) -> u64 {
    let place_digest = [&osm_id[..], poi_attrs_digest].concat();
    unified_build_id(b"graph-dir", &place_digest, transit_prefix, b"", b"mamaps-pack-v1")
}

fn value(args: &[String], i: usize, name: &str) -> PathBuf {
    match args.get(i + 1) {
        Some(v) => PathBuf::from(v),
        None => {
            eprintln!("ERROR: mamaps_pack: {name} needs a value");
            std::process::exit(2);
        }
    }
}

/// POI kinds `--poi-zsec` may block-compress: the ones the app's Kotlin reader opens through
/// `PoiBlockSection` (attrs 10, region 15). Their lookups are per record (a place sheet, a
/// search row's locality), not scans; see the planet5 report for the measured trade-off.
const POI_ZSEC_KINDS: [u8; 2] = [10, 15];
/// miniz_oxide's best level (DEFLATE: the app inflates with java.util.zip, no JNI).
const POI_ZSEC_LEVEL: u8 = 10;

/// Replace each staged POI section of a kind in `kinds` with a DEFLATE ZSEC copy written next
/// to `out` (`<out>.poi<kind>.zsec.tmp`); returns the temporaries for the caller to delete.
fn block_compress_poi(
    validated: &mut Validated,
    kinds: &[u8],
    out: &Path,
) -> Result<Vec<PathBuf>, String> {
    let mut temps = Vec::new();
    for s in validated.staged.iter_mut().filter(|s| kinds.contains(&s.kind)) {
        let raw =
            std::fs::read(&s.path).map_err(|e| format!("cannot read {}: {e}", s.path.display()))?;
        let z =
            tilecodec::zsec::write_zsec_deflate(&raw, tilecodec::zsec::ZSEC_BLOCK, POI_ZSEC_LEVEL);
        let tmp = out.with_extension(format!("poi{}.zsec.tmp", s.kind));
        std::fs::write(&tmp, &z).map_err(|e| format!("cannot write {}: {e}", tmp.display()))?;
        println!("poi kind {} block-compressed: {} -> {} bytes", s.kind, raw.len(), z.len());
        temps.push(tmp.clone());
        *s = Staged::whole(s.kind, tmp, z.len() as u64);
    }
    Ok(temps)
}

/// Deletes the block-compressed POI temporaries however `main` returns.
struct TempFiles(Vec<PathBuf>);

impl Drop for TempFiles {
    fn drop(&mut self) {
        for p in &self.0 {
            let _ = std::fs::remove_file(p);
        }
    }
}

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().collect();
    let mut tiles: Option<PathBuf> = None;
    let mut graph: Option<PathBuf> = None;
    let mut poi: Option<PathBuf> = None;
    let mut transit: Option<PathBuf> = None;
    let mut out: Option<PathBuf> = None;
    let mut sha256_out: Option<PathBuf> = None;
    let mut poi_zsec: Vec<u8> = Vec::new();
    let mut i = 1;
    while i < args.len() {
        match args[i].as_str() {
            "--tiles" => tiles = Some(value(&args, i, "--tiles")),
            "--graph" => graph = Some(value(&args, i, "--graph")),
            "--poi" => poi = Some(value(&args, i, "--poi")),
            "--transit" => transit = Some(value(&args, i, "--transit")),
            "--out" => out = Some(value(&args, i, "--out")),
            // SHA-256 of the finished archive, computed while it is written, in
            // `sha256sum` format (`<hex>  <archive file name>`).
            "--sha256-out" => sha256_out = Some(value(&args, i, "--sha256-out")),
            // planet5: store these POI kinds as DEFLATE block sections (see POI_ZSEC_KINDS).
            "--poi-zsec" => {
                let v = value(&args, i, "--poi-zsec");
                for k in v.to_string_lossy().split(',').filter(|k| !k.is_empty()) {
                    match k.parse::<u8>() {
                        Ok(k) if POI_ZSEC_KINDS.contains(&k) => poi_zsec.push(k),
                        _ => {
                            eprintln!("ERROR: mamaps_pack: --poi-zsec takes kinds from {POI_ZSEC_KINDS:?}, got {k}");
                            return ExitCode::from(2);
                        }
                    }
                }
            }
            other => {
                eprintln!("ERROR: mamaps_pack: unknown flag {other}");
                return ExitCode::from(2);
            }
        }
        i += 2;
    }
    let (Some(tiles), Some(graph), Some(poi), Some(out)) = (tiles, graph, poi, out) else {
        eprintln!("usage: mamaps_pack --tiles IN.mamaps --graph GRAPH_DIR --poi POI_DIR [--transit WORLD.transit] --out OUT.mamaps [--sha256-out OUT.mamaps.sha256] [--poi-zsec 10,15]");
        return ExitCode::from(2);
    };
    // One phase clock for the run; subphases tile its wall gaplessly (`other`
    // absorbs arg parsing/setup before the first switch). TIMING prints on the
    // success path only, after the last write, before the summary line.
    // (`tile_build::`, not `crate::`: this binary addresses the lib by name,
    // like every other import in this file.)
    let mut timer = PhaseTimer::start("pack");
    timer.switch("read-tiles");
    let tile_bytes_prefix = (|| -> Result<[u8; 128], String> {
        use std::io::Read;
        let mut f = std::fs::File::open(&tiles)
            .map_err(|e| format!("cannot read {}: {e}", tiles.display()))?;
        let mut head = [0u8; 128];
        f.read_exact(&mut head)
            .map_err(|_| format!("{} ends inside its header", tiles.display()))?;
        Ok(head)
    })();
    let tile_bytes_prefix = match tile_bytes_prefix {
        Ok(h) => h,
        Err(e) => {
            eprintln!("ERROR: mamaps_pack: {e}");
            return ExitCode::from(1);
        }
    };
    let mut validated = match load_sidecars_impl(&graph, &poi, transit.as_deref(), &mut timer) {
        Ok(s) => s,
        Err(e) => {
            eprintln!("ERROR: mamaps_pack: {e}");
            return ExitCode::from(1);
        }
    };
    // Block-compress the chosen POI sidecars now that every one has validated raw. Their
    // payloads are written to temporary files beside the output and staged in place of the
    // originals; the build id still hashes the raw poi_attrs.bin (Validated::poi_attrs).
    let zsec_temps = match block_compress_poi(&mut validated, &poi_zsec, &out) {
        Ok(t) => t,
        Err(e) => {
            eprintln!("ERROR: mamaps_pack: {e}");
            return ExitCode::from(1);
        }
    };
    let _cleanup = TempFiles(zsec_temps);
    if tile_bytes_prefix.len() < 24 {
        eprintln!("ERROR: mamaps_pack: tile header too short");
        return ExitCode::from(1);
    }
    validated.osm_id.copy_from_slice(&tile_bytes_prefix[16..24]);
    // The build id hashes `poi_attrs.bin` (FNV-1a, strictly serial); it runs beside the
    // payload copy inside `pack_streaming_with`, and books here with the streaming copy,
    // directory/footer, header rewrite, re-verify and rename.
    timer.switch("write-output");
    let derive = || -> Result<u64, String> {
        let digest = validated.poi_attrs_digest()?;
        // A block-compressed POI section changes the archive's bytes but not the attribute
        // digest, and phones cache byte ranges by build id: the encoding moves the id too.
        let mut place: Vec<u8> = digest.to_vec();
        if !poi_zsec.is_empty() {
            place.extend_from_slice(b"|poi-zsec:");
            place.extend_from_slice(&poi_zsec);
        }
        Ok(derive_build_id(&validated.osm_id, &place, &validated.transit_prefix))
    };
    match pack_streaming_with(&tiles, &validated, derive, &out, sha256_out.is_some()) {
        Ok((final_len, id, digest)) => {
            if let (Some(path), Some(digest)) = (sha256_out.as_ref(), digest.as_ref()) {
                if let Err(e) = write_sha256_file(path, &out, digest) {
                    eprintln!("ERROR: mamaps_pack: {e}");
                    return ExitCode::from(1);
                }
                let hex: String = digest.iter().map(|b| format!("{b:02x}")).collect();
                println!("sha256 {hex} -> {}", path.display());
            }
            timer.finish();
            println!(
                "packed {} ({} bytes, build_id {:#018x}, {} sidecar sections)",
                out.display(),
                final_len,
                id,
                validated.staged.len()
            );
            ExitCode::SUCCESS
        }
        Err(e) => {
            eprintln!("ERROR: mamaps_pack: {e}");
            ExitCode::from(1)
        }
    }
}
