/// A corrupt body must fail here, not by indexing past a slice or allocating on a count it
/// read out of the same corrupt bytes.
#[test]
fn a_corrupt_body_is_refused_rather_than_decoded() {
    let good = serialize(&sample()).expect("serialize");
    assert!(Body::parse(&good[..BODY_HEADER_LEN - 1]).is_err(), "shorter than the header");
    assert!(Body::parse(&good[..good.len() - 4]).is_err(), "declares more than it is");

    let cases: &[(&str, BodyMutator)] = &[
        ("bad magic", |b| b[0] = b'X'),
        ("a newer body version", |b| b[3] = 99),
        ("a zero extent", |b| b[8..10].copy_from_slice(&0u16.to_le_bytes())),
        ("a dirty reserved word", |b| b[12] = 1),
        ("a layer count past the index", |b| b[10] = 200),
        ("a layer payload outside the body", |b| {
            b[20..24].copy_from_slice(&999_999u32.to_le_bytes())
        }),
        ("a layer payload starting inside the index", |b| {
            b[20..24].copy_from_slice(&0u32.to_le_bytes())
        }),
    ];
    for (what, break_it) in cases {
        let mut bytes = good.clone();
        break_it(&mut bytes);
        assert!(Body::parse(&bytes).is_err(), "{what} should be refused");
    }
}

/// Geometry type is validated on parse, and points genuinely round-trip (`places` and `poi`
/// labels are the only features that carry them).
#[test]
fn an_unknown_geometry_type_is_refused_but_points_round_trip() {
    let mut bytes = serialize(&sample()).expect("serialize");
    // The first layer's first feature record: water, at the aligned payload start.
    let at = align4(BODY_HEADER_LEN + 2 * LAYER_INDEX_LEN);
    bytes[at + 4] = 0;
    assert!(Body::parse(&bytes).is_err(), "geometry type 0");
    bytes[at + 4] = 7;
    assert!(Body::parse(&bytes).is_err(), "an unknown geometry type");
    bytes[at + 4] = GEOM_POLYGON;
    assert!(Body::parse(&bytes).is_ok(), "and the sample is otherwise fine");

    // A point genuinely round-trips: one feature, one single-point part, and a name.
    let mut poi = Layer::new(dict::LAYER_POI);
    poi.features.push(Feature {
        kind: 1,
        kind_detail: dict::NONE,
        geom_type: GEOM_POINT,
        flags: 0,
        name_idx: 1,
        parts_offset: 0,
        part_count: 1,
        transit_color: 0,
        transit_ordinal: 0,
        transit_lanes: 0,
        transit_taper: 0,
        lane_count: 0,
    });
    poi.parts.push(Part { coord_start: 0, point_count: 1, winding: WINDING_OUTER });
    poi.coords = vec![(100, 200)];
    let body = Body {
        extent: DEFAULT_EXTENT,
        layers: vec![poi],
        names: vec!["Cafe".to_string()],
        ids: Vec::new(),
        turn_lanes: Vec::new(),
        buildings: Vec::new(),
        heightmap: None,
        carriageways: Vec::new(),
        convention: None,
        region_links: Vec::new(),
    };
    let parsed = Body::parse(&serialize(&body).expect("serialize")).expect("parse");
    assert_eq!(parsed, body);
    let feature = &parsed.layer(dict::LAYER_POI).expect("poi").features[0];
    assert_eq!(feature.name(&parsed), Some("Cafe"));
}

/// v1 is gone. A body carrying that version byte is a body from an archive this reader no
/// longer speaks, and reading it with 24-byte records would silently misparse every field.
#[test]
fn a_v1_body_is_refused_outright() {
    let mut bytes = serialize(&sample()).expect("serialize");
    bytes[3] = 1;
    assert!(Body::parse(&bytes).is_err(), "a v1 body version");
    bytes[3] = 2;
    assert!(Body::parse(&bytes).is_err(), "a v2 body version");
    bytes[3] = crate::mamaps::header::FORMAT_VERSION;
    assert!(Body::parse(&bytes).is_ok(), "and v3 is otherwise fine");
}

/// The id table is parallel to a layer's features and survives a round trip alongside the
/// name table, which is the case that matters: `poi` carries both.
#[test]
fn the_id_table_round_trips_beside_the_name_table() {
    let mut poi = Layer::new(dict::LAYER_POI);
    for name_idx in 1..=2u16 {
        poi.features.push(Feature {
            kind: 1,
            kind_detail: dict::NONE,
            geom_type: GEOM_POINT,
            flags: 0,
            name_idx,
            parts_offset: u32::from(name_idx) - 1,
            part_count: 1,
            transit_color: 0,
            transit_ordinal: 0,
            transit_lanes: 0,
            transit_taper: 0,
            lane_count: 0,
        });
        poi.parts.push(Part {
            coord_start: u32::from(name_idx) - 1,
            point_count: 1,
            winding: WINDING_OUTER,
        });
    }
    poi.coords = vec![(10, 20), (30, 40)];
    let body = Body {
        extent: DEFAULT_EXTENT,
        layers: vec![poi],
        names: vec!["Cafe".to_string(), "Bar".to_string()],
        // A real OSM id and ID_NONE for a feature the generator could not attribute.
        ids: vec![(dict::LAYER_POI, vec![12_345_678_901, ID_NONE])],
        turn_lanes: Vec::new(),
        buildings: Vec::new(),
        heightmap: None,
        carriageways: Vec::new(),
        convention: None,
        region_links: Vec::new(),
    };
    let bytes = serialize(&body).expect("serialize");
    let parsed = Body::parse(&bytes).expect("parse");
    assert_eq!(parsed, body);
    assert_eq!(parsed.feature_id(dict::LAYER_POI, 0), Some(12_345_678_901));
    assert_eq!(parsed.feature_id(dict::LAYER_POI, 1), Some(ID_NONE));
    assert_eq!(parsed.feature_id(dict::LAYER_POI, 2), None, "past the table");
    assert_eq!(parsed.feature_id(dict::LAYER_ROADS, 0), None, "a layer with no ids");
}
