#[test]
fn a_layer_with_more_than_65535_features_round_trips_via_extended_encoding() {
    let mut layer = Layer::new(10);
    let n = 70000usize;
    for i in 0..n {
        layer.features.push(Feature {
            kind: 1,
            kind_detail: 0,
            geom_type: GEOM_LINE,
            flags: 0,
            name_idx: NAME_NONE,
            parts_offset: i as u32,
            part_count: 1,
            transit_color: 0,
            transit_ordinal: 0,
            transit_lanes: 0,
            transit_taper: 0,
            lane_count: 0,
        });
        layer.parts.push(Part {
            coord_start: (i * 2) as u32,
            point_count: 2,
            winding: WINDING_OUTER,
        });
        layer.coords.push((0, 0));
        layer.coords.push((1, 1));
    }
    let body = Body {
        extent: DEFAULT_EXTENT,
        layers: vec![layer],
        names: Vec::new(),
        ids: Vec::new(),
        turn_lanes: Vec::new(),
        buildings: Vec::new(),
        heightmap: None,
        carriageways: Vec::new(),
        convention: None,
        region_links: Vec::new(),
    };
    let bytes = serialize(&body).expect("extended tile must serialize");
    assert_eq!(bytes[11], BODY_FLAG_EXTENDED_COUNTS, "extended flag set");
    let parsed = Body::parse(&bytes).expect("must parse extended");
    assert_eq!(parsed.layers[0].features.len(), n);
    assert_eq!(parsed.layers[0].parts.len(), n);
    // Non-extended path stays byte-identical for common case.
    let small_body = Body {
        extent: DEFAULT_EXTENT,
        layers: vec![{
            let mut l = Layer::new(10);
            l.features.push(Feature {
                kind: 1,
                kind_detail: 0,
                geom_type: GEOM_LINE,
                flags: 0,
                name_idx: NAME_NONE,
                parts_offset: 0,
                part_count: 1,
                transit_color: 0,
                transit_ordinal: 0,
                transit_lanes: 0,
                transit_taper: 0,
                lane_count: 0,
            });
            l.parts.push(Part { coord_start: 0, point_count: 2, winding: WINDING_OUTER });
            l.coords.extend_from_slice(&[(0, 0), (1, 1)]);
            l
        }],
        names: Vec::new(),
        ids: Vec::new(),
        turn_lanes: Vec::new(),
        buildings: Vec::new(),
        heightmap: None,
        carriageways: Vec::new(),
        convention: None,
        region_links: Vec::new(),
    };
    let small_bytes = serialize(&small_body).expect("small tile");
    assert_eq!(small_bytes[11], 0, "common path no flag, byte-identical");
    assert_eq!(small_bytes[12..16], [0, 0, 0, 0], "reserved still zero for common path");
}

/// The S3DB building table rides beside the name and id tables, dense-parallel to the
/// `buildings` layer's features: a tagged building carries its height, roof and colours, a
/// plain one a default record, and both survive the round trip. This is the wire half of the
/// 3D building extrusion.
#[test]
fn the_building_table_round_trips_dense_parallel_to_features() {
    let mut buildings = Layer::new(dict::LAYER_BUILDINGS);
    for i in 0..3u32 {
        buildings.features.push(Feature {
            kind: 51,
            kind_detail: 0,
            geom_type: GEOM_POLYGON,
            flags: 0,
            name_idx: NAME_NONE,
            parts_offset: i,
            part_count: 1,
            transit_color: 0,
            transit_ordinal: 0,
            transit_lanes: 0,
            transit_taper: 0,
            lane_count: 0,
        });
        buildings.parts.push(Part { coord_start: i * 4, point_count: 4, winding: WINDING_OUTER });
        let b = i as i16;
        buildings.coords.extend_from_slice(&[(0, b), (10, b), (10, b + 10), (0, b + 10)]);
    }
    // A tall gabled tower with colours, a floating glass part, and a plain default building.
    let attrs = vec![
        BuildingAttrs {
            height: 1200,
            min_height: 0,
            roof_height: 300,
            roof_shape: ROOF_GABLED,
            roof_direction: 64,
            roof_orientation: ROOF_ORIENT_ACROSS,
            building_colour: 0xFF_C8_A0_78,
            roof_colour: 0xFF_80_20_20,
        },
        BuildingAttrs {
            height: 400,
            min_height: 250,
            roof_height: 0,
            roof_shape: ROOF_FLAT,
            roof_direction: 0,
            roof_orientation: ROOF_ORIENT_ALONG,
            building_colour: 0,
            roof_colour: 0,
        },
        BuildingAttrs::default(),
    ];
    let body = Body {
        extent: DEFAULT_EXTENT,
        layers: vec![buildings],
        names: Vec::new(),
        ids: Vec::new(),
        turn_lanes: Vec::new(),
        buildings: vec![(dict::LAYER_BUILDINGS, attrs.clone())],
        heightmap: None,
        carriageways: Vec::new(),
        convention: None,
        region_links: Vec::new(),
    };
    let bytes = serialize(&body).expect("serialize");
    // The body carries the reader's own version byte, so an older reader rejects it cleanly.
    // Asserted against the constant rather than a literal: this test is about the building
    // table, and pinning the number here made every later format bump fail here first.
    assert_eq!(bytes[3], crate::mamaps::header::FORMAT_VERSION, "the body's format version");
    assert_ne!(bytes[11] & BODY_FLAG_BUILDING_TABLE, 0, "the building flag is set");
    let parsed = Body::parse(&bytes).expect("parse");
    assert_eq!(parsed, body);
    assert_eq!(parsed.building_attrs(dict::LAYER_BUILDINGS, 0), Some(attrs[0]));
    assert_eq!(parsed.building_attrs(dict::LAYER_BUILDINGS, 1), Some(attrs[1]));
    assert_eq!(parsed.building_attrs(dict::LAYER_BUILDINGS, 2), Some(BuildingAttrs::default()),);
    assert_eq!(parsed.building_attrs(dict::LAYER_BUILDINGS, 3), None, "past the table");
    assert_eq!(parsed.building_attrs(dict::LAYER_ROADS, 0), None, "a layer with no table");
}
