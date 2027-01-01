//! Unit tests for WGS-84 SGP4, Deep-Space SDP4, Station-Kept J2/J4 long-horizon
//! propagation, conical Earth shadow, visual magnitude, sky arc, and pass prediction.

use std::f64::consts::PI;

use crate::satellites::{SatElements, Sgp4Model, ELEMENT_STRIDE};
use crate::satellites_query::{
    batch_propagate_satellites, next_satellite_passes, satellite_track, PASS_STRIDE,
    PROPAGATE_STRIDE, TRACK_STRIDE,
};
use crate::satellites_topo::{
    eci_to_topocentric, is_satellite_sunlit, sun_eci_unit, MIN_PER_DAY, R_E, TWO_PI,
};

/// Minimal TLE parser for tests (matches `SatellitePropagator.parseTle` in Kotlin).
fn parse_tle(line1: &str, line2: &str, std_mag: f64, station_kept: bool) -> [f64; ELEMENT_STRIDE] {
    let yy: i32 = line1[18..20].trim().parse().unwrap();
    let year = if yy < 57 { 2000 + yy } else { 1900 + yy };
    let doy: f64 = line1[20..32].trim().parse().unwrap();
    // Julian Date of Jan 0.0 UT of `year`
    let y = year - 1;
    let a = y / 100;
    let b = 2 - a + a / 4;
    let jd_jan0 =
        (365.25 * (y + 4716) as f64).floor() + (30.6001 * 14.0_f64).floor() + b as f64 - 1524.5;
    let epoch_jd = jd_jan0 + doy;

    let bstar = parse_tle_exp(&line1[53..61]);
    let inclo = line2[8..16].trim().parse::<f64>().unwrap().to_radians();
    let nodeo = line2[17..25].trim().parse::<f64>().unwrap().to_radians();
    let ecco: f64 = format!("0.{}", line2[26..33].trim()).parse().unwrap();
    let argpo = line2[34..42].trim().parse::<f64>().unwrap().to_radians();
    let mo = line2[43..51].trim().parse::<f64>().unwrap().to_radians();
    let rev_per_day: f64 = line2[52..63].trim().parse().unwrap();
    let no_kozai = rev_per_day * TWO_PI / MIN_PER_DAY;
    [
        epoch_jd,
        inclo,
        nodeo,
        ecco,
        argpo,
        mo,
        no_kozai,
        bstar,
        std_mag,
        if station_kept { 1.0 } else { 0.0 },
    ]
}

fn parse_tle_exp(field: &str) -> f64 {
    let s = field.trim();
    if s.is_empty() {
        return 0.0;
    }
    let (sign, rest) = if let Some(r) = s.strip_prefix('-') {
        (-1.0, r)
    } else if let Some(r) = s.strip_prefix('+') {
        (1.0, r)
    } else {
        (1.0, s)
    };
    let split = rest.rfind(['+', '-']).unwrap_or(rest.len());
    let mant: f64 = format!("0.{}", &rest[..split]).parse().unwrap_or(0.0);
    let exp: i32 = rest[split..].parse().unwrap_or(0);
    sign * mant * 10.0_f64.powi(exp)
}

// Live Jan 2027 CelesTrak TLEs bundled with :astronomy.
const ISS_L1: &str = "1 25544U 98067A   26365.95635041  .00007205  00000+0  13367-3 0  9991";
const ISS_L2: &str = "2 25544  51.6329  41.1918 0006380 189.2133 170.8740 15.50086949602413";

const CSS_L1: &str = "1 48274U 21035A   26365.04557779  .00329729  00000+0  38735-2 0  9991";
const CSS_L2: &str = "2 48274  41.4685 205.6682 0006085 176.0161 184.0726 15.59539226323918";

const GOES18_L1: &str = "1 51850U 22021A   26365.91701179 -.00000237  00000+0  00000+0 0  9995";
const GOES18_L2: &str = "2 51850   0.0831  50.1070 0000682 141.7204 191.1583  1.00272431 17758";

const GPS3_L1: &str = "1 43873U 18109A   26365.43072874 -.00000049  00000+0  00000+0 0  9994";
const GPS3_L2: &str = "2 43873  55.8167 166.9683 0021536 227.6742 330.7224  2.00568519 58623";

// Vallado / NORAD Spacetrack Report #3 reference TLE (Vanguard 1, NORAD 00005).
const VANGUARD_L1: &str = "1 00005U 58002B   00179.78495062  .00000023  00000-0  28098-4 0  4753";
const VANGUARD_L2: &str = "2 00005  34.2682 348.7242 1859667 331.7664  19.3264 10.82419157413667";

#[test]
fn sgp4_vanguard1_matches_vallado_reference() {
    // Vallado 2006 SGP4 verification for 00005 at tsince = 0.0 and 360.0 min (WGS-84):
    // tsince=0:   r = [7022.465, -1400.083, 0.03995] km, v = [1.8938, 6.4059, 4.5348] km/s
    // tsince=360: r = [-7154.031, -3783.177, -3536.194] km
    let arr = parse_tle(VANGUARD_L1, VANGUARD_L2, 6.0, false);
    let model = Sgp4Model::new(SatElements::from_slice(&arr).unwrap());

    let (r0, v0) = model.propagate_eci(0.0).expect("t=0 valid");
    assert!((r0[0] - 7022.465).abs() < 1.5, "x0={}", r0[0]);
    assert!((r0[1] - (-1400.083)).abs() < 1.5, "y0={}", r0[1]);
    assert!((r0[2] - 0.03995).abs() < 1.5, "z0={}", r0[2]);
    assert!((v0[0] - 1.8938).abs() < 0.02, "vx0={}", v0[0]);
    assert!((v0[1] - 6.4059).abs() < 0.02, "vy0={}", v0[1]);
    assert!((v0[2] - 4.5348).abs() < 0.02, "vz0={}", v0[2]);

    let (r360, _) = model.propagate_eci(360.0).expect("t=360 valid");
    assert!((r360[0] - (-7154.031)).abs() < 3.0, "x360={}", r360[0]);
    assert!((r360[1] - (-3783.177)).abs() < 3.0, "y360={}", r360[1]);
    assert!((r360[2] - (-3536.194)).abs() < 3.0, "z360={}", r360[2]);
}

#[test]
fn iss_altitude_speed_and_period_realistic() {
    let arr = parse_tle(ISS_L1, ISS_L2, -1.8, true);
    let model = Sgp4Model::new(SatElements::from_slice(&arr).unwrap());
    let jd = arr[0];
    let st = model
        .topocentric_at(jd, 37.7749_f64.to_radians(), (-122.4194_f64).to_radians(), 0.0)
        .expect("iss state");
    assert!(
        (405.0..=435.0).contains(&st.altitude_km),
        "ISS altitude out of range: {} km",
        st.altitude_km
    );
    assert!(
        (7.60..=7.72).contains(&st.speed_km_s),
        "ISS speed out of range: {} km/s",
        st.speed_km_s
    );
    assert!((model.period_min() - 92.9).abs() < 1.0, "period={}", model.period_min());
}

#[test]
fn geo_satellite_altitude_and_stationary_sky_position() {
    let arr = parse_tle(GOES18_L1, GOES18_L2, 11.5, true);
    let model = Sgp4Model::new(SatElements::from_slice(&arr).unwrap());
    assert!(model.is_geostationary());
    let jd0 = arr[0];
    let lat = 37.7749_f64.to_radians();
    let lon = (-122.4194_f64).to_radians();
    let st0 = model.topocentric_at(jd0, lat, lon, 0.0).expect("goes t0");
    assert!(
        (35_500.0..=36_100.0).contains(&st0.altitude_km),
        "GEO altitude out of range: {} km",
        st0.altitude_km
    );
    // Over 24 hours, a geostationary satellite stays within ~1 deg of the same sky az/alt
    for hour in [3.0, 6.0, 12.0, 18.0, 24.0] {
        let st = model.topocentric_at(jd0 + hour / 24.0, lat, lon, 0.0).expect("goes later");
        assert!(
            (st.alt_rad - st0.alt_rad).abs().to_degrees() < 1.0,
            "GEO alt drifted at +{hour}h: {} vs {}",
            st.alt_rad.to_degrees(),
            st0.alt_rad.to_degrees()
        );
        let mut daz = (st.az_rad - st0.az_rad).abs();
        if daz > PI {
            daz = TWO_PI - daz;
        }
        assert!(daz.to_degrees() < 1.0, "GEO az drifted at +{hour}h: {} deg", daz.to_degrees());
    }
}

#[test]
fn meo_gps_altitude_around_20200_km() {
    let arr = parse_tle(GPS3_L1, GPS3_L2, 6.0, false);
    let model = Sgp4Model::new(SatElements::from_slice(&arr).unwrap());
    assert!(!model.is_geostationary());
    let st = model
        .topocentric_at(arr[0] + 10.0, 37.7749_f64.to_radians(), (-122.4194_f64).to_radians(), 0.0)
        .expect("gps state");
    assert!(
        (19_800.0..=20_600.0).contains(&st.altitude_km),
        "GPS altitude out of range: {} km",
        st.altitude_km
    );
}

#[test]
fn station_kept_long_horizon_180_and_365_days_never_decays_or_nans() {
    for (name, l1, l2, lo_km, hi_km) in
        [("ISS", ISS_L1, ISS_L2, 400.0, 440.0), ("CSS", CSS_L1, CSS_L2, 375.0, 425.0)]
    {
        let arr = parse_tle(l1, l2, -1.5, true);
        let model = Sgp4Model::new(SatElements::from_slice(&arr).unwrap());
        let lat = 37.7749_f64.to_radians();
        let lon = (-122.4194_f64).to_radians();

        for days in [-180.0, 25.0, 60.0, 180.0, 365.0, 730.0] {
            let st = model
                .topocentric_at(arr[0] + days, lat, lon, 0.0)
                .unwrap_or_else(|| panic!("{name} failed at +{days}d"));
            assert!(st.az_rad.is_finite() && st.alt_rad.is_finite());
            assert!(
                (lo_km..=hi_km).contains(&st.altitude_km),
                "{name} at {days}d decayed/diverged: alt={} km",
                st.altitude_km
            );
            assert!(st.speed_km_s > 7.4 && st.speed_km_s < 7.9);
        }

        // Continuity across the 14-day transition boundary
        let (r_before, _) = model.propagate_eci(14.0 * MIN_PER_DAY - 0.01).unwrap();
        let (r_after, _) = model.propagate_eci(14.0 * MIN_PER_DAY + 0.01).unwrap();
        let jump_km = ((r_after[0] - r_before[0]).powi(2)
            + (r_after[1] - r_before[1]).powi(2)
            + (r_after[2] - r_before[2]).powi(2))
        .sqrt();
        // 0.02 min = 1.2 sec -> ISS moves ~9.2 km; zero discontinuity means jump < 12 km.
        assert!(jump_km < 12.0, "{name} discontinuity at 14d boundary: {jump_km} km");
    }
}

#[test]
fn earth_shadow_sunlit_and_eclipsed_test() {
    let jd = 2461406.5; // 2027-01-01 00:00 UTC
    let sun = sun_eci_unit(jd);
    let r_orb = R_E + 420.0;

    // Directly sunward -> sunlit
    let r_day = [sun[0] * r_orb, sun[1] * r_orb, sun[2] * r_orb];
    assert!(is_satellite_sunlit(r_day, sun));

    // Directly anti-solar inside Earth's umbra -> eclipsed
    let r_night = [-sun[0] * r_orb, -sun[1] * r_orb, -sun[2] * r_orb];
    assert!(!is_satellite_sunlit(r_night, sun));

    // Eclipsed topocentric state yields NaN magnitude; sunlit state yields finite magnitude
    let st_day = eci_to_topocentric(r_day, [0.0, 7.66, 0.0], jd, 0.0, 0.0, 0.0, -1.8);
    assert!(st_day.sunlit && st_day.est_mag.is_finite());

    let st_night = eci_to_topocentric(r_night, [0.0, 7.66, 0.0], jd, 0.0, 0.0, 0.0, -1.8);
    assert!(!st_night.sunlit && st_night.est_mag.is_nan());
}

#[test]
fn batch_propagate_and_sky_track_and_pass_predictor() {
    let iss = parse_tle(ISS_L1, ISS_L2, -1.8, true);
    let goes = parse_tle(GOES18_L1, GOES18_L2, 11.5, true);
    let mut batch_in = Vec::new();
    batch_in.extend_from_slice(&iss);
    batch_in.extend_from_slice(&goes);

    let jd = iss[0] + 0.5;
    let lat = 37.7749_f64.to_radians();
    let lon = (-122.4194_f64).to_radians();

    let res = batch_propagate_satellites(&batch_in, jd, lat, lon, 0.0);
    assert_eq!(res.len(), 2 * PROPAGATE_STRIDE);
    assert!(res[5] > 400.0 && res[5] < 440.0); // ISS altitude
    assert!(res[PROPAGATE_STRIDE + 5] > 35_000.0); // GOES-18 altitude

    // Sky arc track: t - 5 min to t + 10 min (60 steps -> 61 points)
    let track = satellite_track(&iss, jd, lat, lon, 0.0, 5.0, 10.0, 60);
    assert_eq!(track.len(), 61 * TRACK_STRIDE);
    assert!((track[0] - (jd - 5.0 / MIN_PER_DAY)).abs() < 1e-9);
    assert!((track[60 * TRACK_STRIDE] - (jd + 10.0 / MIN_PER_DAY)).abs() < 1e-9);

    // 7-day pass predictor for ISS above 10 deg
    let passes = next_satellite_passes(&iss, jd, lat, lon, 0.0, 7.0, 10.0, 5);
    let count = passes.len() / PASS_STRIDE;
    assert!(count >= 2, "expected multiple ISS passes in 7 days, got {count}");
    let model = Sgp4Model::new(SatElements::from_slice(&iss).unwrap());
    for i in 0..count {
        let rise_jd = passes[i * PASS_STRIDE];
        let peak_jd = passes[i * PASS_STRIDE + 1];
        let peak_deg = passes[i * PASS_STRIDE + 2];
        let set_jd = passes[i * PASS_STRIDE + 3];
        assert!(rise_jd < peak_jd && peak_jd < set_jd, "invalid pass order");
        assert!((10.0..=90.0).contains(&peak_deg), "invalid peak_deg={peak_deg}");
        let set_alt = model.topocentric_at(set_jd, lat, lon, 0.0).unwrap().alt_rad.to_degrees();
        assert!((set_alt - 10.0).abs() < 0.3, "set_alt={set_alt}");
    }

    // GEO satellite produces no discrete rise/set passes
    assert!(next_satellite_passes(&goes, jd, lat, lon, 0.0, 7.0, 10.0, 5).is_empty());
}
