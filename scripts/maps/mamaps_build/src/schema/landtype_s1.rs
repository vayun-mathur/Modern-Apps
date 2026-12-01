/// Stream a prepared land polygon into the feature sink, clipped to `bbox`.
///
/// Streamed rather than returned, because the planet product is 1.26 GB of geometry and collecting it
/// would undo the change this signature exists to serve.
///
/// `bbox` is `(min_lon, min_lat, max_lon, max_lat)` in degrees, and is **required**: the land polygon
/// product covers the whole planet, so a regional build that did not clip would tile every coastline
/// on Earth. That is not a slow build, it is a wrong one — the archive's bounding box would be the
/// globe and its tile count would be planetary.
///
/// Two formats, told apart by extension: an ESRI `.shp`, which is what the OSMCoastline product ships
/// as, and GeoJSON-seq, which is what a hand-made test fixture is easiest to write.
pub fn stream_prepared(
    path: &Path,
    bbox: (f64, f64, f64, f64),
    sink: &mut crate::store::Sink,
) -> Result<u64> {
    let class = Class::area(LAYER_LANDTYPE, tilecodec::mamaps::dict::NONE, 0);
    let is_shapefile =
        path.extension().and_then(|e| e.to_str()).is_some_and(|e| e.eq_ignore_ascii_case("shp"));

    let mut written = 0u64;
    if is_shapefile {
        let mut reader = crate::shapefile::ShapeReader::open(path)?;
        reader.clip_to(bbox);
        // The `.shp` cursor is single-threaded by construction — one
        // sequential record stream — so this stays serial and the bar is
        // the fix: a planet coastline product is ~1 GB of records with
        // nothing on stdout today. Ticked per record read, kept or not, so
        // it spans the whole file.
        let mut bar =
            Progress::new("Land: coastline".to_string(), reader.records(), "record(s)", true);
        while let Some(rings) = reader.next()? {
            bar.tick("record(s)");
            // One mamaps feature per polygon, not per record: a record can hold several islands, and
            // the tessellator wants one exterior with its own holes.
            for polygon in crate::shapefile::group(rings) {
                sink.push(
                    &class,
                    &crate::store::EncodedGeom::live(&Geometry::Polygons(vec![polygon]))?,
                )?;
                written += 1;
            }
        }
        bar.finish("record(s)");
        println!("  {} land polygon(s) kept, {} outside the extract", written, reader.skipped,);
    } else {
        let text = std::fs::read_to_string(path).map_err(|e| {
            osm_ingest::proto::Error(format!("cannot read {}: {e}", path.display()))
        })?;
        // GeoJSON-seq is line-delimited, so the count is known up front and
        // the bar spans the file. Lines still parse serially in file order:
        // a malformed line is a fail-fast error naming its line, and
        // parallel parse would reorder that diagnostic.
        let total_lines = text.lines().filter(|line| !line.trim().is_empty()).count();
        let mut bar = Progress::new("Land: coastline".to_string(), total_lines, "line(s)", true);
        for (line_number, line) in text.lines().enumerate() {
            if line.trim().is_empty() {
                continue;
            }
            bar.tick("line(s)");
            let Some(feature) = tile_build::geojson::parse_feature(line) else {
                return err(format!(
                    "{}:{}: not a GeoJSON feature",
                    path.display(),
                    line_number + 1,
                ));
            };
            // Polygons only. A prepared land product has nothing else in it, and a line in there
            // would be a sign the wrong file was handed over.
            let Geometry::Polygons(polygons) = feature.geometry else { continue };
            for polygon in polygons {
                if polygon.is_empty() || !meets(&polygon, bbox) {
                    continue;
                }
                sink.push(
                    &class,
                    &crate::store::EncodedGeom::live(&Geometry::Polygons(vec![polygon]))?,
                )?;
                written += 1;
            }
        }
        bar.finish("line(s)");
    }
    if written == 0 {
        return err(format!(
            "{} holds no land polygon meeting {bbox:?}; is it the right area?",
            path.display(),
        ));
    }
    Ok(written)
}

/// Does a polygon's exterior meet `bbox`? Intersection, not containment: a polygon straddling the
/// extract's edge is land inside it.
fn meets(polygon: &[Vec<(f64, f64)>], bbox: (f64, f64, f64, f64)) -> bool {
    let Some(exterior) = polygon.first() else { return false };
    let (mut min_x, mut min_y) = (f64::MAX, f64::MAX);
    let (mut max_x, mut max_y) = (f64::MIN, f64::MIN);
    for &(x, y) in exterior {
        min_x = min_x.min(x);
        min_y = min_y.min(y);
        max_x = max_x.max(x);
        max_y = max_y.max(y);
    }
    !(max_x < bbox.0 || min_x > bbox.2 || max_y < bbox.1 || min_y > bbox.3)
}

