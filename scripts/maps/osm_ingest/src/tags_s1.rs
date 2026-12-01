#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn highway_ids_cover_the_routable_set() {
        assert_eq!(get_hw_id(Some("motorway")), 1);
        assert_eq!(get_hw_id(Some("steps")), 15);
        assert_eq!(get_hw_id(Some("residential")), 7);
        // Slip roads are routable as their parent class.
        assert_eq!(get_hw_id(Some("motorway_link")), 1);
        assert_eq!(get_hw_id(Some("tertiary_link")), 5);
        assert_eq!(get_hw_id(Some("raceway_link")), 0);
        // Unroutable / absent -> 0, which makes the caller skip the way.
        assert_eq!(get_hw_id(Some("proposed")), 0);
        assert_eq!(get_hw_id(Some("")), 0);
        assert_eq!(get_hw_id(None), 0);
    }

    #[test]
    fn maxspeed_units_convert() {
        assert_eq!(parse_maxspeed(Some("50")), 50);
        assert_eq!(parse_maxspeed(Some("30 mph")), 48); // 30 * 1.60934 = 48.28
        assert_eq!(parse_maxspeed(Some("65mph")), 105); // 104.6 rounds to 105
        assert_eq!(parse_maxspeed(Some("10 knots")), 19); // 18.52 rounds to 19
        assert_eq!(parse_maxspeed(Some("50.5")), 50); // truncates like the C++ cast
        assert_eq!(parse_maxspeed(Some("50; 30")), 50); // leading number wins
    }

    #[test]
    fn maxspeed_non_numeric_values_are_zero() {
        for v in ["none", "signals", "walk", "RU:urban", "", "-20", "0"] {
            assert_eq!(parse_maxspeed(Some(v)), 0, "value {v:?}");
        }
        assert_eq!(parse_maxspeed(None), 0);
    }

    #[test]
    fn int_tag_takes_the_leading_digits() {
        assert_eq!(parse_int_tag(Some("3")), 3);
        assert_eq!(parse_int_tag(Some(" 4 ")), 4);
        assert_eq!(parse_int_tag(Some("2;3")), 2);
        assert_eq!(parse_int_tag(Some("unknown")), 0);
        assert_eq!(parse_int_tag(Some("-1")), 0);
        assert_eq!(parse_int_tag(None), 0);
    }

    #[test]
    fn turn_lanes_splits_on_pipe_and_semicolon() {
        assert_eq!(
            parse_turn_lanes(Some("left|through|through;right")),
            vec![LANE_LEFT, LANE_THROUGH, LANE_THROUGH | LANE_RIGHT]
        );
        assert_eq!(
            parse_turn_lanes(Some("none||merge_to_left")),
            vec![LANE_NONE, LANE_NONE, LANE_MERGE_TO_LEFT]
        );
        // Unknown indications degrade to LANE_NONE rather than dropping the lane.
        assert_eq!(parse_turn_lanes(Some("wat")), vec![LANE_NONE]);
        assert!(parse_turn_lanes(Some("")).is_empty());
        assert!(parse_turn_lanes(None).is_empty());
    }

    #[test]
    fn lane_count_hint_pads_and_truncates() {
        assert_eq!(
            build_dir_lanes(Some("left|through"), 4),
            vec![LANE_LEFT, LANE_THROUGH, LANE_NONE, LANE_NONE]
        );
        assert_eq!(build_dir_lanes(Some("left|through|right"), 2), vec![LANE_LEFT, LANE_THROUGH]);
        assert_eq!(build_dir_lanes(Some("left|through"), 0), vec![LANE_LEFT, LANE_THROUGH]);
        // No turn:lanes means no lane data at all, hint or not.
        assert!(build_dir_lanes(None, 3).is_empty());
    }

    #[test]
    fn lane_count_hint_is_clamped() {
        // A mistagged lanes=* must not become a multi-GB allocation, and the
        // result must stay within the u16 count the lane record stores.
        assert_eq!(build_dir_lanes(Some("left|through"), u32::MAX).len(), MAX_LANES as usize);
        // A pathological turn:lanes value is capped the same way.
        let wide = vec!["through"; 500].join("|");
        assert_eq!(build_dir_lanes(Some(&wide), 0).len(), MAX_LANES as usize);
    }

    fn tags(pairs: &[(&str, &str)]) -> PoiTags<'static> {
        // Leak is fine in a test; keeps the helper's signature simple.
        let get = |k: &str| -> Option<&'static str> {
            pairs
                .iter()
                .find(|(pk, _)| *pk == k)
                .map(|(_, v)| Box::leak(v.to_string().into_boxed_str()) as &'static str)
        };
        PoiTags {
            railway: get("railway"),
            public_transport: get("public_transport"),
            amenity: get("amenity"),
            shop: get("shop"),
            tourism: get("tourism"),
            leisure: get("leisure"),
            healthcare: get("healthcare"),
            office: get("office"),
            place: get("place"),
        }
    }

    #[test]
    fn classify_follows_key_precedence() {
        // amenity beats shop beats tourism beats leisure beats office.
        assert_eq!(classify(&tags(&[("amenity", "cafe"), ("shop", "bakery")])), Some(1));
        assert_eq!(classify(&tags(&[("shop", "bakery"), ("tourism", "hotel")])), Some(29));
        assert_eq!(classify(&tags(&[("tourism", "museum"), ("leisure", "park")])), Some(38));
        assert_eq!(classify(&tags(&[("leisure", "park"), ("office", "company")])), Some(12));
        assert_eq!(classify(&tags(&[("healthcare", "dentist")])), Some(34));
        assert_eq!(classify(&tags(&[("office", "company")])), Some(39));
        assert_eq!(classify(&tags(&[("office", "government")])), Some(23));
    }

    #[test]
    fn classify_stations_win_and_bare_transit_values_are_not_pois() {
        assert_eq!(classify(&tags(&[("railway", "station")])), Some(50));
        assert_eq!(classify(&tags(&[("public_transport", "station")])), Some(50));
        // A station tag outranks amenity.
        assert_eq!(classify(&tags(&[("railway", "halt"), ("amenity", "cafe")])), Some(50));
        // Bare transit infrastructure is not a POI at all.
        assert_eq!(classify(&tags(&[("railway", "rail")])), None);
        assert_eq!(classify(&tags(&[("public_transport", "platform")])), None);
        assert_eq!(classify(&tags(&[("highway", "bus_stop")])), None);
    }

    #[test]
    fn classify_unmapped_but_recognised_key_is_other() {
        assert_eq!(classify(&tags(&[("amenity", "bbq")])), Some(TYPE_OTHER));
        assert_eq!(classify(&tags(&[("shop", "anime")])), Some(TYPE_OTHER));
        assert_eq!(classify(&tags(&[("place", "island")])), Some(TYPE_OTHER));
        // `no` and empty values do not count as recognised.
        assert_eq!(classify(&tags(&[("amenity", "no")])), None);
        assert_eq!(classify(&tags(&[("shop", "")])), None);
        assert_eq!(classify(&tags(&[("place", "no")])), None);
        assert_eq!(classify(&tags(&[])), None);
    }

    #[test]
    fn classify_place_labels_are_type_51() {
        for v in [
            "country",
            "state",
            "province",
            "city",
            "town",
            "village",
            "hamlet",
            "suburb",
            "borough",
            "neighbourhood",
            "quarter",
            "macrohood",
        ] {
            assert_eq!(classify(&tags(&[("place", v)])), Some(TYPE_PLACE), "place {v:?}");
        }
        assert_eq!(classify(&tags(&[("place", "city")])), Some(51));
        // Stations still win over place; place wins over amenity.
        assert_eq!(classify(&tags(&[("railway", "station"), ("place", "town")])), Some(50));
        assert_eq!(classify(&tags(&[("place", "town"), ("amenity", "cafe")])), Some(TYPE_PLACE));
    }
}
