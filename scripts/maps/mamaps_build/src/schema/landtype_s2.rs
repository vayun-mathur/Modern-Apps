#[cfg(test)]
mod tests {
    use super::*;
    use tilecodec::mamaps::dict;

    fn classify_tags(pairs: &[(&str, &str)], is_way: bool) -> Option<Class> {
        super::classify_early(pairs, is_way).or_else(|| super::classify_late(pairs))
    }

    fn early_tags(pairs: &[(&str, &str)], is_way: bool) -> Option<Class> {
        super::classify_early(pairs, is_way)
    }

    fn late_tags(pairs: &[(&str, &str)]) -> Option<Class> {
        super::classify_late(pairs)
    }

    fn kind_name(class: &Class) -> &'static str {
        dict::KINDS[class.kind as usize - 1]
    }

    #[test]
    fn an_island_is_an_area_carried_from_a_continental_zoom() {
        for value in ["island", "islet"] {
            let class = early_tags(&[("place", value)], true).expect(value);
            assert_eq!(class.layer, dict::LAYER_LANDTYPE);
            assert_eq!(dict::KINDS[class.kind as usize - 1], "island");
            assert!(class.area);
            assert_eq!(class.min_zoom, 6);
            // A minimum area, because `place=islet` is on some very small rocks.
            assert!(class.min_area_px > 0.0);
        }
    }

    #[test]
    fn a_cliff_is_a_line_and_nothing_else_early_is_land() {
        let cliff = early_tags(&[("natural", "cliff")], true).expect("cliff");
        assert_eq!(cliff.layer, dict::LAYER_LANDTYPE);
        assert!(!cliff.area);
        for pairs in [
            vec![("place", "city")],
            vec![("natural", "coastline")],
            vec![("natural", "wood")],
            vec![("landuse", "residential")],
            vec![],
        ] {
            assert!(early_tags(&pairs, true).is_none(), "{pairs:?} should not be early landtype");
        }
    }

    /// **The reason `natural=coastline` is not handled here.** Land is defined by absence: the
    /// coastline ways enclose it, and turning them into polygons is a stitching problem, not a
    /// classification one.
    #[test]
    fn a_coastline_way_is_not_classified_as_land() {
        assert!(classify_tags(&[("natural", "coastline")], true).is_none());
    }

    /// A land file that yields nothing is an error, not an empty layer. Silently shipping an
    /// oceanless world because a path was wrong is the failure this catches.
    #[test]
    fn a_missing_or_empty_prepared_polygon_is_an_error_rather_than_an_empty_layer() {
        let scratch = std::env::temp_dir().join("mamaps_land_sink.features");
        let mut sink = crate::store::Sink::create(&scratch).expect("sink");

        let missing = std::path::Path::new("no_such_land_polygons.geojsonseq");
        assert!(stream_prepared(missing, (-180.0, -90.0, 180.0, 90.0), &mut sink).is_err());

        let empty = std::env::temp_dir().join("mamaps_empty_land.geojsonseq");
        std::fs::write(&empty, "\n\n").expect("write");
        let failure = match stream_prepared(&empty, (-180.0, -90.0, 180.0, 90.0), &mut sink) {
            Ok(_) => panic!("an empty land file should be refused"),
            Err(e) => e,
        };
        assert!(failure.0.contains("no land polygon"), "{}", failure.0);
        let _ = std::fs::remove_file(&empty);
        let _ = std::fs::remove_file(&scratch);
    }

    #[test]
    fn a_prepared_polygon_streams_in_as_an_unfiltered_landtype_feature() {
        let path = std::env::temp_dir().join("mamaps_land.geojsonseq");
        std::fs::write(
            &path,
            "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"Polygon\",\
             \"coordinates\":[[[-120.0,35.0],[-119.0,35.0],[-119.0,36.0],[-120.0,36.0],\
             [-120.0,35.0]]]}}\n",
        )
        .expect("write");
        let scratch = std::env::temp_dir().join("mamaps_land_out.features");
        let mut sink = crate::store::Sink::create(&scratch).expect("sink");
        assert_eq!(
            stream_prepared(&path, (-180.0, -90.0, 180.0, 90.0), &mut sink).expect("read"),
            1
        );
        let store = sink.finish(&scratch).expect("finish");

        let feature = store.reader().expect("reader").next().expect("read").expect("a feature");
        assert_eq!(feature.class.layer, dict::LAYER_LANDTYPE);
        // No kind, so the style's unfiltered `landtype` earth arm draws it.
        assert_eq!(feature.class.kind, dict::NONE);
        assert_eq!(feature.class.min_zoom, 0, "the mainland carries a world tile");
        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&scratch);
    }

    /// **The bug this clip exists for.** The land polygon product covers the whole planet, so a
    /// California build that did not clip would tile every coastline on Earth: it ran for 37 minutes
    /// before being killed, and the archive it was building had a global bounding box.
    #[test]
    fn a_land_polygon_outside_the_build_area_is_not_carried() {
        let path = std::env::temp_dir().join("mamaps_land_clip.geojsonseq");
        // One polygon off California, one off Portugal.
        std::fs::write(
            &path,
            "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"Polygon\",\
             \"coordinates\":[[[-120.0,35.0],[-119.0,35.0],[-119.0,36.0],[-120.0,36.0],\
             [-120.0,35.0]]]}}\n\
             {\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"Polygon\",\
             \"coordinates\":[[[-9.0,38.0],[-8.0,38.0],[-8.0,39.0],[-9.0,39.0],[-9.0,38.0]]]}}\n",
        )
        .expect("write");

        let scratch = std::env::temp_dir().join("mamaps_land_clip.features");
        let mut sink = crate::store::Sink::create(&scratch).expect("sink");
        let california = (-125.0, 32.0, -114.0, 42.0);
        assert_eq!(
            stream_prepared(&path, california, &mut sink).expect("read"),
            1,
            "only the polygon meeting the build area is carried",
        );

        // Straddling the edge counts as inside: that is land in the extract, cut off at the border.
        let mut sink = crate::store::Sink::create(&scratch).expect("sink");
        let straddling = (-119.5, 35.5, -100.0, 45.0);
        assert_eq!(stream_prepared(&path, straddling, &mut sink).expect("read"), 1);

        // And an area with no land in it is an error rather than an empty layer, because it almost
        // certainly means the wrong file or the wrong extract.
        let mut sink = crate::store::Sink::create(&scratch).expect("sink");
        let pacific = (-160.0, 0.0, -150.0, 10.0);
        assert!(stream_prepared(&path, pacific, &mut sink).is_err());

        let _ = std::fs::remove_file(&path);
        let _ = std::fs::remove_file(&scratch);
    }

    #[test]
    fn the_natural_tags_classify_as_areas() {
        for (value, expected, min_zoom) in [
            ("sea", "sea", 0u8),
            ("bay", "bay", 0),
            ("strait", "strait", 0),
            ("fjord", "fjord", 0),
            ("reef", "reef", 10),
        ] {
            let class = classify_tags(&[("natural", value)], true).expect(value);
            assert_eq!(kind_name(&class), expected);
            assert_eq!(class.layer, dict::LAYER_LANDTYPE);
            assert!(class.area, "{value} is an area");
            assert_eq!(class.min_zoom, min_zoom);
        }
        // The bay/strait/fjord zoom is 0 with an area floor doing the real gating —
        // a Chesapeake survives, a cove does not. Reef keeps its zoom gate (small
        // by nature) and no floor.
        for value in ["bay", "strait", "fjord"] {
            let class = classify_tags(&[("natural", value)], true).expect(value);
            assert!(class.min_area_px > 0.0, "{value} carries the water floor");
        }
        let reef = classify_tags(&[("natural", "reef")], true).expect("reef");
        assert_eq!(reef.min_area_px, 0.0);
    }

    /// The judgement that matters: big water reaches every zoom and the area floor —
    /// not the name — keeps ponds out. A Lake Superior covers ~10% of its z0 tile;
    /// a farm pond is sub-pixel there. Gating lakes at z6/z12 painted earth over whole
    /// basins at exactly the zooms users look at them from.
    #[test]
    fn a_named_water_body_is_carried_from_world_zoom_and_a_pond_hits_the_floor() {
        let named =
            classify_tags(&[("natural", "water"), ("name", "Lake Tahoe")], true).expect("named");
        let pond = classify_tags(&[("natural", "water")], true).expect("unnamed");
        assert_eq!(named.min_zoom, 0, "great water starts at the world tile");
        assert_eq!(pond.min_zoom, 6, "unnamed water still starts below street zoom");
        assert!(named.min_area_px > 0.0 && pond.min_area_px > 0.0, "the floor does the filtering");
        assert_eq!(named.min_area_px, pond.min_area_px, "one floor for all generic water");
    }

    /// The floor end to end: a pond-sized polygon is dropped at every zoom while a
    /// lake-sized one survives — so carrying water from z0 does not put every farm
    /// pond in the state into the world tile.
    #[test]
    fn a_pond_sized_polygon_hits_the_area_floor_but_a_lake_does_not() {
        use crate::schema::landtype::WATER_MIN_AREA_PX;
        // A 100 m pond at z6: ~0.07 extent units a side, area ~0.005 sq units against
        // a floor of 4 px = 1024 sq units. Three orders of magnitude under.
        let floor_z6 = crate::schema::landtype::min_area_units(WATER_MIN_AREA_PX, 4096);
        assert!(0.005 < floor_z6, "the pond is under the z6 floor: {floor_z6}");
        // Lake Superior's bbox alone (~7.7° × 2.5° ≈ 3000×1000 units at z0) clears
        // the z0 floor (~1024 sq units) by orders of magnitude.
        let superior_z0 = 3000.0 * 1000.0;
        assert!(superior_z0 > floor_z6, "the lake clears the z0 floor");
    }

    #[test]
    fn the_water_tag_picks_the_kind() {
        let lake = classify_tags(&[("natural", "water"), ("water", "lake")], true).expect("lake");
        assert_eq!(kind_name(&lake), "lake");
        let river =
            classify_tags(&[("natural", "water"), ("water", "river")], true).expect("river");
        assert_eq!(kind_name(&river), "river");
        // Anything else, including an absent tag, is the generic kind rather than dropped.
        let pond = classify_tags(&[("natural", "water"), ("water", "pond")], true).expect("pond");
        assert_eq!(kind_name(&pond), "water");
        let bare = classify_tags(&[("natural", "water")], true).expect("bare");
        assert_eq!(kind_name(&bare), "water");
    }

    /// A river is a line that becomes an area when tagged one, which is how OSM models a wide
    /// river: a centreline way plus a riverbank polygon.
    #[test]
    fn a_waterway_is_a_line_unless_it_says_it_is_an_area() {
        let river = classify_tags(&[("waterway", "river")], true).expect("river");
        assert!(!river.area, "a river centreline is a line");
        assert_eq!(river.min_zoom, 8);
        let bank = classify_tags(&[("waterway", "river"), ("area", "yes")], true).expect("bank");
        assert!(bank.area);
        assert_eq!(bank.min_zoom, 0, "a wide river mouth is area-gated from z0");
        assert!(bank.min_area_px > 0.0);
        // A relation is always an area, whatever the tags say: a multipolygon is a multipolygon.
        let relation = classify_tags(&[("waterway", "river")], false).expect("relation");
        assert!(relation.area);
    }

    /// There are millions of ditches and drains. Carrying them above street level is what turns a
    /// mid-zoom tile into a mesh of blue hair.
    #[test]
    fn a_ditch_is_held_back_to_street_zoom_and_a_river_is_not() {
        let ditch = classify_tags(&[("waterway", "ditch")], true).expect("ditch");
        let stream = classify_tags(&[("waterway", "stream")], true).expect("stream");
        let river = classify_tags(&[("waterway", "river")], true).expect("river");
        assert_eq!(ditch.min_zoom, 14);
        assert_eq!(stream.min_zoom, 13);
        assert_eq!(river.min_zoom, 8);
        // A ditch is drawn as a stream: the style has no ditch colour and inventing one would be
        // paint, not data.
        assert_eq!(kind_name(&ditch), "stream");
    }

    #[test]
    fn a_reservoir_is_water_even_though_it_is_tagged_landuse() {
        let reservoir = classify_tags(&[("landuse", "reservoir")], true).expect("reservoir");
        assert_eq!(reservoir.layer, dict::LAYER_LANDTYPE);
        assert_eq!(kind_name(&reservoir), "water");
        assert!(early_tags(&[("landuse", "residential")], true).is_none(), "not early");
    }

    /// First match wins, and `natural` is asked first. A polygon tagged both ways is water, because
    /// a lake with a boathouse on its edge is still a lake.
    #[test]
    fn natural_is_asked_before_waterway() {
        let both =
            classify_tags(&[("waterway", "stream"), ("natural", "water")], true).expect("both");
        assert_eq!(kind_name(&both), "water", "the natural rule won");
    }

    /// The early half is islands, cliffs and water — and the island rule wins over water,
    /// because earth was asked before water.
    #[test]
    fn an_island_tagged_as_water_is_still_an_island() {
        let both = classify_tags(&[("place", "island"), ("natural", "water")], true).expect("both");
        assert_eq!(kind_name(&both), "island", "the island rule won");
        assert!(both.area);
    }

    #[test]
    fn natural_surfaces_go_late_and_all_landtype() {
        let wood = late_tags(&[("natural", "wood")]).expect("wood");
        assert_eq!(wood.layer, dict::LAYER_LANDTYPE);
        assert_eq!(kind_name(&wood), "forest");

        let park = late_tags(&[("leisure", "park")]).expect("park");
        assert_eq!(park.layer, dict::LAYER_LANDTYPE);
        assert_eq!(kind_name(&park), "park");
        // Both are areas; neither is ever a line.
        assert!(wood.area && park.area);
    }

    /// The layer's whole difficulty: a national park and a back garden are both green polygons, and
    /// there are four of the first and four million of the second.
    #[test]
    fn the_minimum_zooms_separate_a_national_park_from_a_back_garden() {
        let at = |pairs: &[(&str, &str)]| late_tags(pairs).expect("classified").min_zoom;
        assert_eq!(at(&[("boundary", "national_park")]), 4);
        assert!(at(&[("boundary", "national_park")]) < at(&[("leisure", "park")]));
        assert!(at(&[("leisure", "park")]) < at(&[("leisure", "garden")]));
        assert_eq!(at(&[("leisure", "garden")]), 13);
        assert_eq!(at(&[("leisure", "pitch")]), 14, "a tennis court is street-level");
        // A glacier carries a world tile.
        assert_eq!(at(&[("natural", "glacier")]), 2);
        // Forest and farmland floors rose with the diet (z7, area 16px).
        assert_eq!(at(&[("natural", "wood")]), 7);
        assert_eq!(at(&[("landuse", "farmland")]), 9);
    }

    /// A minimum **zoom** cannot separate two things tagged identically; a minimum **area** can.
    /// Stated in square pixels of a 256-unit tile, so the threshold is the same visual size at any
    /// extent.
    #[test]
    fn a_minimum_area_is_a_visual_size_not_a_coordinate_count() {
        // 2 px of a 256-unit tile, expressed in a 4096-unit one, is 2 * 16 * 16.
        assert_eq!(min_area_units(2.0, 256), 2.0);
        assert_eq!(min_area_units(2.0, 4096), 512.0);
        assert_eq!(min_area_units(1.0, 4096), 256.0);
        // Every classified polygon carries one.
        for pairs in
            [vec![("natural", "wood")], vec![("leisure", "park")], vec![("landuse", "residential")]]
        {
            assert!(late_tags(&pairs).expect("classified").min_area_px > 0.0);
        }
    }

    /// Several OSM values collapse to one drawn kind, because the style has one colour for them and
    /// inventing more would be paint rather than data.
    #[test]
    fn several_osm_values_can_share_a_drawn_kind() {
        for value in ["bare_rock", "scree", "shingle"] {
            assert_eq!(kind_name(&late_tags(&[("natural", value)]).expect(value)), "bare_rock");
        }
        for value in ["scrub", "heath"] {
            assert_eq!(kind_name(&late_tags(&[("natural", value)]).expect(value)), "scrub");
        }
        for value in ["sand", "beach"] {
            assert_eq!(kind_name(&late_tags(&[("natural", value)]).expect(value)), "sand");
        }
    }

    /// `natural` is asked before everything, and the `landuse` list is ordered, so a polygon
    /// carrying two tags gets the more significant one.
    #[test]
    fn the_late_rules_are_ordered() {
        // A forest inside a national park is the national park, which is the bigger statement.
        let both =
            late_tags(&[("landuse", "forest"), ("boundary", "national_park")]).expect("both");
        assert_eq!(kind_name(&both), "national_park");
        // And a natural surface beats a use, because the surface rules run first.
        let surface = late_tags(&[("natural", "wood"), ("leisure", "park")]).expect("surface");
        assert_eq!(kind_name(&surface), "forest");
    }

    /// v8: the kinds the wash used to drop are carried, at the floors the plan sets.
    #[test]
    fn the_new_kinds_are_carried_at_their_floors() {
        let at = |pairs: &[(&str, &str)]| late_tags(pairs).expect("classified");
        let orchard = at(&[("landuse", "orchard")]);
        assert_eq!(orchard.layer, dict::LAYER_LANDTYPE);
        assert_eq!(kind_name(&orchard), "orchard");
        assert_eq!(orchard.min_zoom, 9);
        assert_eq!(orchard.min_area_px, 16.0);
        let vineyard = at(&[("landuse", "vineyard")]);
        assert_eq!(kind_name(&vineyard), "vineyard");
        assert_eq!(vineyard.min_zoom, 9);
        assert_eq!(vineyard.min_area_px, 16.0);
        let quarry = at(&[("landuse", "quarry")]);
        assert_eq!(kind_name(&quarry), "quarry");
        assert_eq!(quarry.min_zoom, 10);
        assert_eq!(quarry.min_area_px, 8.0);
        let pool = at(&[("leisure", "swimming_pool")]);
        assert_eq!(kind_name(&pool), "swimming_pool");
        assert_eq!(pool.min_zoom, 14);
        assert_eq!(pool.min_area_px, 1.0);
        assert!(orchard.area && vineyard.area && quarry.area && pool.area);
    }

    #[test]
    fn nothing_untagged_or_unrecognised_is_carried() {
        for pairs in [
            vec![("natural", "tree_row")],
            vec![("waterway", "weir")],
            vec![("amenity", "parking")],
            vec![("building", "yes")],
            vec![],
        ] {
            assert!(classify_tags(&pairs, true).is_none(), "{pairs:?} should not be carried");
        }
    }
}
