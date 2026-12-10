//! The DEM-displaced ground grid for one tile.
use super::mesh::{TerrainMesh, EARTH_CIRCUMFERENCE_M};
use crate::tess::terrain;
use tilecodec::mamaps::body::{Body, Heightmap};
use tilecodec::mamaps::dict::{self, LAYER_LANDTYPE, NONE};

/// The `landtype` kinds the style paints as water — the same list the `water` style arm carries.
/// Terrain is never drawn under one: a water body's own fill (or the clear colour, when its fill is
/// zoom-gated away) owns those pixels, and relief bleeding out from under it is the grey the clip
/// exists to stop.
const WATER_KINDS: [&str; 12] = [
    "ocean", "sea", "lake", "water", "river", "stream", "bay", "strait", "fjord", "reef", "canal",
    "dock",
];

/// Whether a `landtype` feature `kind` is one the style paints as water. `kind` is a 1-based index
/// into [`dict::KINDS`] ([`NONE`] is 0), so it resolves back to a name and is matched against
/// [`WATER_KINDS`] — no hard-coded ids to drift when the dictionary grows.
fn is_water_kind(kind: u16) -> bool {
    kind != NONE
        && dict::KINDS.get((kind - 1) as usize).is_some_and(|name| WATER_KINDS.contains(name))
}

/// The DEM-displaced ground grid for this tile, or an empty mesh when the tile carries no
/// heightmap.
///
/// Driven off the archive's per-tile heightmap rather than the style: the ground is one grid for
/// the whole tile, sampled at the DEM's own resolution, and normalised against `ground_width_m` so
/// a metre of relief reads the same on screen as a metre across — the same tile-local unit the
/// building heights use. A tile with no heightmap (open ocean, off-DEM coverage) returns an empty
/// mesh and keeps drawing its flat `earth` fill instead.
///
/// The grid is clipped to the tile's land: a coastal tile carries a flat sea-level heightmap over
/// the water half, and drawing it there would bury the open sea — which is the clear colour, not a
/// fill, so nothing repaints over it — under shaded earth. [`land_mask`] marks which samples sit on
/// land (inside the coastline `earth` base), and [`terrain::tessellate_masked`] withholds the cells
/// and skirts that reach the sea.
pub(crate) fn terrain_mesh(tile: &Body, ground_width_m: f64) -> TerrainMesh {
    let Some(heightmap) = &tile.heightmap else {
        return TerrainMesh::default();
    };
    let dim = heightmap.dim as usize;
    if dim < 2 || dim.checked_mul(dim).is_none_or(|n| n > heightmap.samples.len()) {
        return TerrainMesh::default();
    }
    let mut vertices = Vec::new();
    let mut indices = Vec::new();
    let land = land_mask(tile, dim);
    terrain::tessellate_masked(heightmap, ground_width_m, Some(&land), &mut vertices, &mut indices);
    TerrainMesh { vertices, indices }
}

/// A `dim * dim` land mask over the tile's heightmap grid, row-major from the top-left — the same
/// order [`terrain::tessellate_masked`] emits vertices in.
///
/// `true` where the sample sits on drawable land: inside the coastline `earth` base (the `landtype`
/// features with kind [`NONE`], what the `stream_prepared` land product writes for the mainland and
/// islands) **and not** inside a water polygon ([`is_water_kind`]). Subtracting the water bodies is
/// what keeps relief off a lake or a harbour that sits on land the coastline still calls land: the
/// water's own fill owns those pixels, and if that fill is zoom-gated away the clear colour shows
/// instead — either way never the shaded earth underneath.
///
/// A tile with no `NONE` land base at all is open sea (or off the land product): every sample reads
/// as water, so the grid drops out completely.
fn land_mask(tile: &Body, dim: usize) -> Vec<bool> {
    let extent = tile.extent.max(1) as f32;
    // The coastline land rings and the water rings punched out of them, both in tile-local 0..1 —
    // the space the grid vertices live in.
    let mut land_rings: Vec<Vec<(f32, f32)>> = Vec::new();
    let mut water_rings: Vec<Vec<(f32, f32)>> = Vec::new();
    if let Some(layer) = tile.layer(LAYER_LANDTYPE) {
        for feature in &layer.features {
            let bucket = if feature.kind == NONE {
                &mut land_rings
            } else if is_water_kind(feature.kind) {
                &mut water_rings
            } else {
                continue;
            };
            for part in layer.parts_of(feature) {
                let ring: Vec<(f32, f32)> = layer
                    .points(part)
                    .iter()
                    .map(|&(px, py)| (px as f32 / extent, py as f32 / extent))
                    .collect();
                if ring.len() >= 3 {
                    bucket.push(ring);
                }
            }
        }
    }
    let mut mask = vec![false; dim * dim];
    if land_rings.is_empty() || dim < 2 {
        return mask;
    }
    let step = 1.0 / (dim as f32 - 1.0);
    // Nudge the sample off the tile edge: a land-only tile's ring runs exactly along the boundary,
    // and an even-odd test on the fence is a coin toss. A hair inside keeps the edge vertices land
    // (so the full grid draws) without pulling a genuine sea sample across the coastline.
    let eps = step * 1e-3;
    for row in 0..dim {
        let v = (row as f32 * step).clamp(eps, 1.0 - eps);
        for col in 0..dim {
            let u = (col as f32 * step).clamp(eps, 1.0 - eps);
            mask[row * dim + col] =
                point_in_rings(u, v, &land_rings) && !point_in_rings(u, v, &water_rings);
        }
    }
    // Erode one DEM cell: a sample stays land only when its 4-neighbours are land too.
    // Coarse tiles simplify the coastline aggressively, so a cell that is mostly ocean can
    // still test inside — and relief drawn there paints shaded earth over open sea, which in
    // the dark palette reads as a black ocean. Eroding the shore back by half a DEM cell
    // errs toward water, which is the safe direction: the flat `earth` fill still draws
    // underneath (so no hole opens), only the relief withholds, and at worst a shoreline
    // loses its shading for half a cell rather than the sea gaining a continent.
    //
    // Off-grid neighbours read as land, so a land-only tile keeps its full grid (its edge
    // ring would otherwise erode against nothing) and the erosion only ever bites where
    // in-tile water was actually seen.
    let raw = mask.clone();
    let at = |row: usize, col: usize| -> bool {
        if row >= dim || col >= dim {
            return true;
        }
        raw[row * dim + col]
    };
    for row in 0..dim {
        for col in 0..dim {
            if raw[row * dim + col]
                && !(at(row.saturating_sub(1), col)
                    && at(row + 1, col)
                    && at(row, col.saturating_sub(1))
                    && at(row, col + 1))
            {
                mask[row * dim + col] = false;
            }
        }
    }
    mask
}

/// Even-odd ray cast: is `(u, v)` inside the land the `rings` bound?
///
/// One counter across every ring so holes fall out for free — a point inside an exterior and its
/// hole crosses twice and reads as outside — which is how an enclosed sea within a land polygon
/// stays sea. Winding is irrelevant to the test, so it does not matter that the land product and
/// this pipeline disagree on it.
fn point_in_rings(u: f32, v: f32, rings: &[Vec<(f32, f32)>]) -> bool {
    let mut inside = false;
    for ring in rings {
        let n = ring.len();
        let mut j = n - 1;
        for i in 0..n {
            let (xi, yi) = ring[i];
            let (xj, yj) = ring[j];
            if (yi > v) != (yj > v) && u < (xj - xi) * (v - yi) / (yj - yi) + xi {
                inside = !inside;
            }
            j = i;
        }
    }
    inside
}

/// Bilinearly sample a tile's ground elevation at tile-local `(u, v)` in 0..1, in metres
/// above sea level.
///
/// Reads [`Heightmap::metres`] (the stored sample minus the 32768 bias) at the four grid
/// samples around the point and blends them along the rendered triangle plane, so a building
/// corner between DEM posts sits on the same surface the terrain grid draws rather than
/// stepping to the nearest post. `u`/`v` are clamped to `[0, 1]` and the grid edges
/// replicate outward — the border terrain verts sit exactly on the edge samples, so a
/// building touching the tile edge meets the same ground its half of the tile edge shows.
/// Returns `None` when the tile carries no heightmap, or the map is a degenerate
/// (`dim < 2`) grid with no cell to interpolate inside.
///
/// The blend follows the cell's diagonal fold exactly: each DEM cell renders as the two
/// triangles `[a, b, d]` and `[a, d, c]` (see `tess::terrain::tessellate`), and the sample
/// is the height of whichever triangle covers `(u, v)`. Plain bilinear would average the
/// four corners; on a saddle (opposite corners high, the other two low) the quad's centre
/// sags between the two triangle planes, so a bilinearly seated wall bottom would sit
/// below one fold and float above the other — buried on one side, daylighting on the
/// other. Sampling the triangle plane closes the datum gap against the surface drawn.
pub(crate) fn sample_ground_metres(heightmap: &Option<Heightmap>, u: f32, v: f32) -> Option<f32> {
    if !u.is_finite() || !v.is_finite() {
        return None;
    }
    let hm = heightmap.as_ref()?;
    let dim = hm.dim as usize;
    if dim < 2 || dim.checked_mul(dim).is_none_or(|n| n > hm.samples.len()) {
        return None;
    }
    let u = u.clamp(0.0, 1.0);
    let v = v.clamp(0.0, 1.0);
    // Grid position in sample units: the `dim` samples sit at 0, 1/(dim-1), ..., 1.
    let gx = u * (dim as f32 - 1.0);
    let gy = v * (dim as f32 - 1.0);
    let x0 = (gx.floor() as usize).min(dim - 2);
    let y0 = (gy.floor() as usize).min(dim - 2);
    let (fx, fy) = (gx - x0 as f32, gy - y0 as f32);
    let at = |col: usize, row: usize| -> f32 {
        hm.sample(col as u16, row as u16).map_or(0.0, |s| Heightmap::metres(s) as f32)
    };
    // The cell renders as triangles `[a, b, d]` (top-left, top-right, bottom-right) and
    // `[a, d, c]` (top-left, bottom-right, bottom-left): the fold runs from `a` to `d`
    // along `fx == fy`. Sample the covering triangle's plane — an affine blend of its
    // three corners, exact against the drawn surface — rather than the bilinear average,
    // which sags between the two planes on a saddle (diagonal-fold burial).
    let (a, b, c, d) = (at(x0, y0), at(x0 + 1, y0), at(x0, y0 + 1), at(x0 + 1, y0 + 1));
    if fx >= fy {
        // Triangle `[a, b, d]`: `(fx, fy) = a + (b - a) * s + (d - a) * t` with `s = fx - fy`
        // along the top edge and `t = fy` along the diagonal, so the fold endpoint `d`
        // is reached exactly at `(1, 1)`.
        Some(a + (b - a) * (fx - fy) + (d - a) * fy)
    } else {
        // Triangle `[a, d, c]`: `(fx, fy) = a + (d - a) * s + (c - a) * t` with `s = fx`
        // along the diagonal and `t = fy - fx` down the left edge, so the fold endpoint
        // `d` is reached exactly at `(1, 1)` from this side too — no seam along the fold.
        Some(a + (d - a) * fx + (c - a) * (fy - fx))
    }
}

/// Drape flat-layer vertices onto the relief: sample the tile's ground elevation under
/// each vertex's tile-local `(x, y)` and write it into the trailing `z` slot.
///
/// The tessellators emit `z = 0.0`, so this is a no-op without a heightmap — callers guard
/// with `tile.heightmap.is_some()` and skip the walk entirely, keeping no-DEM output
/// bit-identical. `z_index` is the trailing slot (2 for fill, 7 for stroke, 6 for ribbon).
/// The lift is a sub-metre tile-normalised epsilon (`0.5 m / ground_width_m`) so the
/// depth-off flat layers paint visibly above the depth-tested terrain grid under tilt
/// with no depth fight; at pitch 0 the z is ignored for x/y.
///
/// Same units as the buildings: metres over this tile's `ground_width_m`, via the same
/// `factor` normalisation `buildings.rs` uses, so a draped road meets a building's base
/// at the same height. Below-sea ground stays negative, matching the buildings.
pub(crate) fn drape_vertices(
    vertices: &mut [f32],
    floats_per_vertex: usize,
    z_index: usize,
    heightmap: &Option<Heightmap>,
    ground_width_m: f64,
) {
    let factor = if ground_width_m > 0.0 { 1.0 / ground_width_m } else { 0.0 };
    let lift = (0.5 / ground_width_m.max(f64::MIN_POSITIVE)) as f32;
    for c in vertices.chunks_exact_mut(floats_per_vertex) {
        // Without a sample the tessellator's z stands untouched — in particular the guarded
        // callers' no-DEM output is bit-identical, and even an unguarded call moves nothing.
        if let Some(m) = sample_ground_metres(heightmap, c[0], c[1]) {
            c[z_index] = (m as f64 * factor) as f32 + lift;
        }
    }
}

/// Metres of ground the tile spans east–west at its centre latitude — the horizontal unit the
/// building heights are normalised against, so a metre up reads the same on screen as a metre
/// across. Web Mercator, matching the projection the archive was cut with.
pub(crate) fn tile_ground_width_m(z: u8, y: u32) -> f64 {
    let scale = 2f64.powi(z as i32);
    let n = std::f64::consts::PI - 2.0 * std::f64::consts::PI * (y as f64 + 0.5) / scale;
    let lat = n.sinh().atan();
    EARTH_CIRCUMFERENCE_M * lat.cos() / scale
}
