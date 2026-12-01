//! `landtype`: the whole ground wash in one layer.
//!
//! v8 merges the four v7 wash layers — `earth`, `water`, `landcover`, `landuse` — into a
//! single layer capped at z14 at 1.0x sharpness, so parks, shorelines and desert stay crisp
//! under z14 roads and buildings instead of overzoom-stretching a z12 cap. Everything here
//! emits [`LAYER_LANDTYPE`](tilecodec::mamaps::dict::LAYER_LANDTYPE); the style tells kinds
//! apart by `kind`, not by layer.
//!
//! # Why two call sites
//!
//! First-match-wins order is load-bearing, and the old dispatch asked earth+water before
//! roads/buildings/boundaries and land after them. A single merged classifier called at one
//! site would move the land rules ahead of roads — a `building=yes` on a `leisure=park`
//! would become a park instead of a building. So this module exposes two halves and
//! [`super::classify`] calls them at the two old positions: [`classify_early`] (islands,
//! cliffs, water) first, [`classify_late`] (surfaces and human use) after boundaries.
//!
//! # The pieces, moved whole
//!
//! * `classify_early` is `earth::classify` then `water::classify`: islands (`place=island`/
//!   `islet`, z6 areas), cliffs (`natural=cliff`, z12 lines), then the water lookup
//!   (`natural` seas/bays/water, `waterway` rivers/canals/streams/docks, `landuse=reservoir`/
//!   `basin`). Island stays before lake exactly as before — earth was asked first.
//! * `classify_late` is `land::classify`: the `natural` surface table (`landcover`) then the
//!   ordered `landuse`/`leisure`/rest table (`landuse`), areas only, each with a minimum zoom
//!   and a minimum drawn area in square pixels of a 256-unit tile.
//! * [`stream_prepared`] is `earth::stream_prepared` unchanged: the mainland is still a
//!   pre-validated land polygon streamed in as `Class::area(LAYER_LANDTYPE, NONE, 0)`, because
//!   land is defined by the absence of coastline, not by a tag.
//! * [`min_area_units`] is `land::min_area_units` unchanged.
//!
//! # What v8 adds
//!
//! Three kinds the wash used to drop: `landuse=orchard`/`vineyard` (z9, 16px) and
//! `landuse=quarry` (z10, 4px), plus `leisure=swimming_pool` (z14, 1px) — whose id already
//! existed in the dictionary. `residential`/`commercial` already existed too: paint only.
//! There is no landcover-fallback `NONE` arm and never was: the only `NONE` emission is the
//! mainland synthesis above, so unclassified tags still classify to nothing.
//!
//! # `ocean` comes from the tiler, not from a tag
//!
//! There is no `natural=ocean` way in OpenStreetMap — water is defined by the absence of
//! land — so the sea cannot be classified here. The renderer paints the sea as its
//! background colour; the `ocean` kind stays in the dictionary so archives that name it
//! keep parsing, and the tiler synthesises it.

use std::path::Path;

use osm_ingest::proto::{err, Result};
use tile_build::geom::Geometry;
use tile_build::progress::Progress;
use tilecodec::mamaps::dict::LAYER_LANDTYPE;

use super::{kind, Class, TagSource};

/// The pre-screen: the union of what the early and late rules read. A superset of what the
/// rules accept, so a screen that lets something through is harmless and one that rejects
/// something is a bug.
pub const FILTERS: &[&str] = &[
    "place",
    "natural",
    "waterway",
    "landuse",
    "water",
    "leisure",
    "amenity",
    "tourism",
    "aeroway",
    "man_made",
    "boundary",
    "public_transport",
];

/// Every `kind` this module can emit, for the dictionary-closure test.
///
/// `ocean` is here although [`classify_early`] never returns it: the tiler synthesises it
/// into this layer, and the closure test is what keeps the name in step with the dictionary.
#[cfg_attr(not(test), allow(dead_code))]
pub const KINDS: &[&str] = &[
    // earth
    "island",
    "earth",
    "cliff",
    // water
    "bay",
    "fjord",
    "lake",
    "ocean",
    "river",
    "sea",
    "strait",
    "stream",
    "water",
    "canal",
    "dock",
    "reef",
    // landcover
    "grassland",
    "barren",
    "urban_area",
    "farmland",
    "glacier",
    "scrub",
    "forest",
    "wetland",
    "sand",
    "bare_rock",
    // landuse
    "national_park",
    "park",
    "cemetery",
    "protected_area",
    "nature_reserve",
    "golf_course",
    "wood",
    "grass",
    "meadow",
    "military",
    "naval_base",
    "airfield",
    "allotments",
    "village_green",
    "playground",
    "garden",
    "dog_park",
    "pitch",
    "recreation_ground",
    "hospital",
    "industrial",
    "commercial",
    "residential",
    "railway",
    "school",
    "university",
    "college",
    "kindergarten",
    "beach",
    "zoo",
    "aerodrome",
    "runway",
    "taxiway",
    "pedestrian",
    "dam",
    "pier",
    "platform",
    // v8: what the wash used to drop (`swimming_pool` already had an id — paint only).
    "orchard",
    "vineyard",
    "quarry",
    "swimming_pool",
];

/// The early half: islands, cliffs, then water. Called before roads/buildings/boundaries.
pub fn classify_early(tags: &(impl TagSource + ?Sized), is_way: bool) -> Option<Class> {
    // `place=island`/`islet` are real tags on real ways and relations. An island is an area
    // whatever its geometry says, carried from z6: an island big enough to be tagged is big
    // enough to see, and the minimum area filters the rest.
    if matches!(tags.get("place"), Some("island" | "islet")) {
        return Some(Class { min_area_px: 1.0, ..Class::area(LAYER_LANDTYPE, kind("island"), 6) });
    }
    // A cliff is a line in this layer, and it is what makes a coastal relief map read as relief.
    if tags.get("natural") == Some("cliff") {
        return Some(Class::line(LAYER_LANDTYPE, kind("cliff"), 12));
    }
    classify_water(tags, is_way)
}

/// The late half: natural surfaces, then human use. Called after boundaries, last among
/// geometry — it is the layer everything else is drawn on top of.
pub fn classify_late(tags: &(impl TagSource + ?Sized)) -> Option<Class> {
    if let Some(natural) = tags.get("natural") {
        if let Some((_, name, min_zoom, area)) =
            LANDCOVER.iter().find(|(value, _, _, _)| *value == natural)
        {
            return Some(with_area(kind(name), *min_zoom, *area));
        }
    }
    for (key, value, name, min_zoom, area) in LANDUSE {
        if tags.get(key) == Some(value) {
            return Some(with_area(kind(name), *min_zoom, *area));
        }
    }
    None
}

/// Classify a water feature.
///
/// First match wins. `is_way` decides whether a closed way is a ring or a line, which for water is
/// almost always a ring — a `waterway=river` is the exception, and it is a line even when it closes
/// around an island.
fn classify_water(tags: &(impl TagSource + ?Sized), is_way: bool) -> Option<Class> {
    // `natural=*`, the bulk of it. Areas, every one.
    if let Some(natural) = tags.get("natural") {
        let class = match natural {
            // A sea and a bay carry a whole world tile; a strait or a fjord is a coastal
            // feature that only reads once the coast is on screen.
            "sea" => Some(Class::area(LAYER_LANDTYPE, kind("sea"), 0)),
            // Bays, straits and fjords are gated by area, not zoom: a Chesapeake Bay
            // is visible from orbit while a tidal cove is not, and gating them at z6
            // painted earth over whole inlets — land visibly extending into the sea.
            // Same floor as generic water (see `WATER_MIN_AREA_PX`).
            "bay" | "strait" | "fjord" => Some(with_area(kind(natural), 0, WATER_MIN_AREA_PX)),
            "reef" => Some(Class::area(LAYER_LANDTYPE, kind("reef"), 10)),
            // The generic one, and by far the most common. A lake if `water` says so.
            // Carried from z0 with an area floor: the floor (not the zoom) is what keeps
            // ponds out — a Lake Superior covers ~10% of its z0 tile while a farm pond
            // is sub-pixel, and gating the lakes at z6/z12 painted earth over the whole
            // basin at every zoom a user actually looks at them from. See
            // `WATER_MIN_AREA_PX` and `water_min_zoom`.
            "water" => Some(with_area(water_kind(tags), water_min_zoom(tags), WATER_MIN_AREA_PX)),
            _ => None,
        };
        if class.is_some() {
            return class;
        }
    }

    // `waterway=*`. Rivers and canals are lines that widen into areas when tagged
    // `area=yes`; a stream is a line and stays one.
    if let Some(waterway) = tags.get("waterway") {
        let area = tags.get("area") == Some("yes") || !is_way;
        let (name, min_zoom) = match waterway {
            // A river is the only waterway a continent-scale map draws.
            "river" => ("river", 8),
            "canal" => ("canal", 10),
            "stream" => ("stream", 13),
            // A ditch or a drain is street-level detail at best, and there are millions.
            "ditch" | "drain" => ("stream", 14),
            "dock" => ("dock", 12),
            _ => return None,
        };
        let id = kind(name);
        // A wide river (the Amazon mouth, the Río de la Plata) is area-gated like a
        // lake: from z0 with the water floor, so great river mouths read as water
        // instead of earth jutting into the sea. Narrow reaches fail the floor.
        if area && name == "river" {
            return Some(with_area(id, 0, WATER_MIN_AREA_PX));
        }
        return Some(if area {
            Class::area(LAYER_LANDTYPE, id, min_zoom)
        } else {
            Class::line(LAYER_LANDTYPE, id, min_zoom)
        });
    }

    // A reservoir or a basin is tagged on `landuse`, not `natural`.
    if let Some(landuse) = tags.get("landuse") {
        if matches!(landuse, "reservoir" | "basin") {
            return Some(Class::area(LAYER_LANDTYPE, kind("water"), 8));
        }
    }
    None
}

/// Which kind a `natural=water` polygon is, from its `water` tag.
///
/// Upstream distinguishes a lake from the generic `water`, and the style gives them the same colour
/// today — but the distinction is in the schema, so it is carried rather than flattened. A restyle
/// that wants lakes bluer than reservoirs then needs no rebuild.
fn water_kind(tags: &(impl TagSource + ?Sized)) -> u16 {
    match tags.get("water") {
        Some("lake") => kind("lake"),
        Some("river" | "canal") => kind("river"),
        Some("lagoon" | "oxbow" | "pond" | "reservoir" | "basin") => kind("water"),
        _ => kind("water"),
    }
}

/// How shallow a `natural=water` polygon is worth carrying.
///
/// The zoom is deliberately shallow for everything (the area floor below does the real
/// filtering): a Great Lake is bigger than some countries and must survive to z0, while
/// a farm pond is sub-pixel there. Gating lakes at z6/z12 painted earth over whole
/// basins — the renderer draws `earth` wherever no water feature exists, and no
/// renderer fallback can invent geometry the archive never carried.
fn water_min_zoom(tags: &(impl TagSource + ?Sized)) -> u8 {
    // A name still buys shallower carriage where the floor is ambiguous: at the
    // margin (a lake of exactly floor size) the landmark wins over the speck.
    if tags.has("name") {
        0
    } else {
        6
    }
}

/// The smallest drawn water area worth carrying, in square pixels of a 256-unit tile.
///
/// The same unit — and the same philosophy — as every `landuse` floor: a shape smaller
/// than a couple of pixels is not detail, it is a speck. 4 px admits a Lake Superior
/// (~10% of its z0 tile) at every zoom while dropping farm ponds everywhere: a 100 m
/// pond is ~0.07 extent units at z6, three orders of magnitude under the floor. Without
/// this, carrying water from z0 would put every pond in the state into the world tile.
pub const WATER_MIN_AREA_PX: f64 = 4.0;

/// `natural=*`, the surface of the world rather than what is done with it.
///
/// `(OSM value, kind, min_zoom, min_area_px)`. The areas are in square pixels of a 256-unit tile,
/// which is how a threshold stays meaningful across zooms — see [`min_area_units`].
const LANDCOVER: &[(&str, &str, u8, f64)] = &[
    // A glacier or an ice sheet is a continental feature and there are few of them.
    ("glacier", "glacier", 2, 4.0),
    ("wood", "forest", 7, 16.0),
    ("scrub", "scrub", 7, 16.0),
    ("grassland", "grassland", 7, 16.0),
    ("heath", "scrub", 7, 16.0),
    ("wetland", "wetland", 7, 16.0),
    ("sand", "sand", 8, 4.0),
    ("beach", "sand", 10, 2.0),
    ("bare_rock", "bare_rock", 8, 8.0),
    ("scree", "bare_rock", 9, 8.0),
    ("shingle", "bare_rock", 10, 4.0),
    ("desert", "barren", 3, 8.0),
];

/// `landuse=*`, `leisure=*` and the rest: what people do with a patch of ground.
///
/// `(key, OSM value, kind, min_zoom, min_area_px)`. Ordered, and the order is the tie-break for a
/// polygon carrying two of them.
const LANDUSE: &[(&str, &str, &str, u8, f64)] = &[
    // The big protected areas, which carry a continent.
    ("boundary", "national_park", "national_park", 4, 2.0),
    ("boundary", "protected_area", "protected_area", 5, 2.0),
    ("leisure", "nature_reserve", "nature_reserve", 6, 2.0),
    ("landuse", "forest", "forest", 6, 4.0),
    ("landuse", "military", "military", 6, 4.0),
    ("military", "naval_base", "naval_base", 8, 4.0),
    ("aeroway", "aerodrome", "aerodrome", 8, 2.0),
    ("landuse", "farmland", "farmland", 9, 16.0),
    ("landuse", "orchard", "orchard", 9, 16.0),
    ("landuse", "vineyard", "vineyard", 9, 16.0),
    ("landuse", "meadow", "meadow", 8, 16.0),
    ("landuse", "grass", "grass", 10, 8.0),
    ("landuse", "residential", "residential", 10, 8.0),
    ("landuse", "commercial", "commercial", 11, 8.0),
    ("landuse", "industrial", "industrial", 10, 8.0),
    ("landuse", "quarry", "quarry", 10, 8.0),
    ("landuse", "railway", "railway", 12, 4.0),
    ("landuse", "cemetery", "cemetery", 11, 2.0),
    ("landuse", "allotments", "allotments", 12, 2.0),
    ("landuse", "village_green", "village_green", 12, 2.0),
    ("landuse", "recreation_ground", "recreation_ground", 12, 2.0),
    ("leisure", "park", "park", 8, 2.0),
    ("leisure", "golf_course", "golf_course", 10, 2.0),
    ("leisure", "garden", "garden", 13, 2.0),
    ("leisure", "swimming_pool", "swimming_pool", 14, 1.0),
    ("leisure", "dog_park", "dog_park", 14, 1.0),
    ("leisure", "playground", "playground", 14, 1.0),
    ("leisure", "pitch", "pitch", 14, 1.0),
    ("amenity", "hospital", "hospital", 12, 2.0),
    ("amenity", "school", "school", 13, 2.0),
    ("amenity", "university", "university", 11, 2.0),
    ("amenity", "college", "college", 12, 2.0),
    ("amenity", "kindergarten", "kindergarten", 14, 1.0),
    ("tourism", "zoo", "zoo", 12, 2.0),
    ("aeroway", "runway", "runway", 11, 2.0),
    ("aeroway", "taxiway", "taxiway", 13, 2.0),
    ("highway", "pedestrian", "pedestrian", 13, 2.0),
    ("man_made", "pier", "pier", 13, 2.0),
    ("waterway", "dam", "dam", 12, 1.0),
    ("public_transport", "platform", "platform", 14, 1.0),
];

/// A polygon with a minimum drawn area.
///
/// The area is smuggled through the `Class` in the only place it fits — see [`Class::min_area_px`].
fn with_area(kind: u16, min_zoom: u8, min_area_px: f64) -> Class {
    Class { min_area_px, ..Class::area(LAYER_LANDTYPE, kind, min_zoom) }
}

/// The minimum area a polygon needs at `extent`, in that tile's own square units.
///
/// Stated in square pixels of a 256-unit tile because that is the only scale that means anything: a
/// shape smaller than a couple of pixels is not detail, it is a speck, and there are millions of
/// them. Converted to the tile's extent here so the threshold is the same *visual* size whatever the
/// extent is.
pub fn min_area_units(min_area_px: f64, extent: u32) -> f64 {
    let scale = extent as f64 / 256.0;
    min_area_px * scale * scale
}

include!("landtype_s1.rs");
include!("landtype_s2.rs");
