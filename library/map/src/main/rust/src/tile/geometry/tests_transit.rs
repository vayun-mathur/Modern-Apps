use super::build::build_toggled;
use super::transit::effective_color;
use crate::style;
use crate::style::{KindFilter, LayerToggles};
use tilecodec::mamaps::body::{
    Body, Feature, Layer as BodyLayer, Part, GEOM_LINE, NAME_NONE, WINDING_OUTER,
};
use tilecodec::mamaps::dict;

fn transit_body(lines: &[(u32, u16, i16, i16)]) -> Body {
    // (color, kind_detail, y, x_end) — a horizontal line from (0, y) to (x_end, y).
    let mut body = Body::new(4096);
    let mut source = BodyLayer::new(dict::LAYER_TRANSIT);
    for &(color, detail, y, x_end) in lines {
        let parts_offset = source.parts.len() as u32;
        source.parts.push(Part {
            coord_start: source.coords.len() as u32,
            point_count: 2,
            winding: WINDING_OUTER,
        });
        source.coords.extend_from_slice(&[(0, y), (x_end, y)]);
        source.features.push(Feature {
            kind: crate::style::kind_id_for_test("rail"),
            kind_detail: detail,
            geom_type: GEOM_LINE,
            flags: 0,
            name_idx: NAME_NONE,
            parts_offset,
            part_count: 1,
            transit_color: color,
            transit_ordinal: 0,
            transit_lanes: 1,
            transit_taper: 255,
            lane_count: 0,
        });
    }
    body.layers.push(source);
    body
}

fn transit_meshes(body: &Body) -> Vec<(Option<u32>, usize)> {
    let all = style::layers();
    let at = all.iter().position(|l| l.id == "transit-rail").expect("the transit layer");
    let only = &all[at..=at];
    let on = LayerToggles { poi: false, transit: true, traffic: false, safety: false };
    // z14 at the equator: the tile spans ~2.4 km, so the 30 m corridor
    // tolerance is ~50 tile units and a 5-unit offset is the same line.
    let mesh = build_toggled(body, only, 14, 0, 8192, false, on, &KindFilter::all(), 0);
    mesh.meshes.iter().map(|m| (m.color_override, m.indices.len())).collect()
}

fn detail(name: &str) -> u16 {
    dict::DETAILS.iter().position(|d| *d == name).map(|i| i as u16 + 1).unwrap_or(0)
}

#[test]
fn a_duplicate_line_in_the_same_colour_draws_once() {
    // The same alignment republished a few tile units apart (two surveys of
    // one route): one rendered path, not a parallel pair.
    let body = transit_body(&[(0x0000FF, 0, 100, 3000), (0x0000FF, 0, 105, 3000)]);
    let colours = transit_meshes(&body);
    assert_eq!(colours.len(), 1, "one blue mesh: {colours:?}");
    assert_eq!(colours[0].0, Some(0xFF00_00FF));
    // And it holds one line's indices, not two stroked copies of it.
    let single = transit_meshes(&transit_body(&[(0x0000FF, 0, 100, 3000)]));
    assert_eq!(colours[0].1, single[0].1, "the duplicate added no geometry");
}

#[test]
fn a_duplicate_line_in_another_colour_still_draws() {
    // Two operators over one track are two services: dedup is per colour.
    let body = transit_body(&[(0x0000FF, 0, 100, 3000), (0xFF0000, 0, 105, 3000)]);
    let colours = transit_meshes(&body);
    assert_eq!(colours.len(), 2, "both colours draw: {colours:?}");
}

#[test]
fn a_colourless_line_takes_its_mode_fallback_colour() {
    // No GTFS route_color: the feature must not fall into the generic grey
    // mesh — a subway draws subway red, a train draws train blue.
    let body = transit_body(&[(0, detail("subway"), 100, 3000), (0, detail("train"), 500, 3000)]);
    let colours: Vec<Option<u32>> = transit_meshes(&body).into_iter().map(|(c, _)| c).collect();
    assert_eq!(
        colours,
        vec![Some(0xFFE4_002B), Some(0xFF00_57A8)],
        "mode fallback colours, not basemap grey: {colours:?}"
    );
}

#[test]
fn effective_color_prefers_the_gtfs_route_color() {
    assert_eq!(effective_color(0x0054A5, detail("subway")), 0x0054A5);
    assert_eq!(effective_color(0, detail("subway")), 0xE4002B);
    assert_eq!(effective_color(0, detail("light_rail")), 0x00985F);
    assert_eq!(effective_color(0, detail("tram")), 0xFFD200);
    assert_eq!(effective_color(0, detail("train")), 0x0057A8);
    assert_eq!(effective_color(0, detail("intercity")), 0x0057A8);
    assert_eq!(effective_color(0, detail("monorail")), 0x9D9D9D);
    assert_eq!(effective_color(0, 0), 0x666666, "unknown mode keeps the neutral fallback");
}
