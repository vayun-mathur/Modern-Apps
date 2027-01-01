//! WGS-84 constants, GMST/obliquity matching `TimeEngine`, Sun ECI & conical
//! Earth-shadow test, diffuse-sphere visual magnitude, and TEME ECI -> topocentric
//! sky coordinate conversion.

use std::f64::consts::PI;

pub const TWO_PI: f64 = 2.0 * PI;
pub const MIN_PER_DAY: f64 = 1440.0;
pub const R_E: f64 = 6378.137; // WGS-84 equatorial radius (km)
pub const F_EARTH: f64 = 1.0 / 298.257223563; // WGS-84 flattening
pub const J2: f64 = 0.00108262998905;
pub const J3: f64 = -0.00000253215306;
pub const J4: f64 = -0.00000161098761;
pub const J3OJ2: f64 = J3 / J2;
/// `60.0 / sqrt(R_E^3 / MU)` in rad/min (WGS-84).
pub const XKE: f64 = 0.07436691613317341;
pub const VKM_PER_SEC: f64 = R_E * XKE / 60.0;

const J2000: f64 = 2451545.0;
const SUN_HALF_ANGLE_TAN: f64 = 0.004653; // tan(0.2666 deg) solar angular radius

#[inline]
pub fn normalize_2pi(x: f64) -> f64 {
    let mut v = x % TWO_PI;
    if v < 0.0 {
        v += TWO_PI;
    }
    v
}

#[inline]
pub fn normalize_pi(x: f64) -> f64 {
    let mut v = (x + PI) % TWO_PI;
    if v < 0.0 {
        v += TWO_PI;
    }
    v - PI
}

/// Greenwich Mean Sidereal Time (radians), matching `TimeEngine.gmstRad(jd)`.
pub fn gmst_rad(jd: f64) -> f64 {
    let t = (jd - J2000) / 36525.0;
    let gmst_deg = 280.46061837 + 360.98564736629 * (jd - J2000) + 0.000387933 * t * t
        - t * t * t / 38_710_000.0;
    normalize_2pi(gmst_deg.to_radians())
}

/// Mean obliquity of the ecliptic (radians), matching `TimeEngine.meanObliquityRad(jd)`.
pub fn mean_obliquity_rad(jd: f64) -> f64 {
    let t = (jd - J2000) / 36525.0;
    let eps0_deg = 23.0 + 26.0 / 60.0 + 21.448 / 3600.0
        - (46.8150 * t + 0.00059 * t * t - 0.001813 * t * t * t) / 3600.0;
    eps0_deg.to_radians()
}

/// Geocentric ECI unit vector pointing toward the Sun, matching `SolarCalculator.calc(jd)`.
pub fn sun_eci_unit(jd: f64) -> [f64; 3] {
    let n = jd - J2000;
    let mut l_deg = (280.460 + 0.9856474 * n) % 360.0;
    if l_deg < 0.0 {
        l_deg += 360.0;
    }
    let mut g_deg = (357.528 + 0.9856003 * n) % 360.0;
    if g_deg < 0.0 {
        g_deg += 360.0;
    }
    let g_rad = g_deg.to_radians();
    let lambda =
        normalize_2pi((l_deg + 1.915 * g_rad.sin() + 0.020 * (2.0 * g_rad).sin()).to_radians());
    let eps = mean_obliquity_rad(jd);
    let sin_l = lambda.sin();
    [lambda.cos(), eps.cos() * sin_l, eps.sin() * sin_l]
}

/// Topocentric solar altitude (radians) for observer twilight checks.
pub fn sun_topocentric_alt_rad(jd: f64, lat_rad: f64, lon_rad: f64) -> f64 {
    let s = sun_eci_unit(jd);
    let dec = s[2].clamp(-1.0, 1.0).asin();
    let ra = normalize_2pi(s[1].atan2(s[0]));
    let lst = normalize_2pi(gmst_rad(jd) + lon_rad);
    let ha = normalize_pi(lst - ra);
    let sin_alt = dec.sin() * lat_rad.sin() + dec.cos() * lat_rad.cos() * ha.cos();
    sin_alt.clamp(-1.0, 1.0).asin()
}

/// Conical Earth-shadow test: returns `true` if satellite at `r_eci` (km) is sunlit.
pub fn is_satellite_sunlit(r_eci: [f64; 3], sun_unit: [f64; 3]) -> bool {
    let proj = r_eci[0] * sun_unit[0] + r_eci[1] * sun_unit[1] + r_eci[2] * sun_unit[2];
    if proj >= 0.0 {
        return true;
    }
    let r_sq = r_eci[0] * r_eci[0] + r_eci[1] * r_eci[1] + r_eci[2] * r_eci[2];
    let perp_sq = (r_sq - proj * proj).max(0.0);
    let r_umbra = (R_E - (-proj) * SUN_HALF_ANGLE_TAN).max(0.0);
    perp_sq > r_umbra * r_umbra
}

/// Topocentric & visibility output for one satellite at one instant.
#[derive(Clone, Copy, Debug)]
pub struct TopocentricState {
    pub az_rad: f64,
    pub alt_rad: f64,
    pub ra_rad: f64,
    pub dec_rad: f64,
    pub slant_range_km: f64,
    pub altitude_km: f64,
    pub speed_km_s: f64,
    pub sunlit: bool,
    pub visible: bool,
    pub est_mag: f64,
}

/// Convert satellite ECI (TEME) position/velocity (km, km/s) to topocentric sky state.
#[allow(clippy::too_many_arguments)]
pub fn eci_to_topocentric(
    r_eci: [f64; 3],
    v_eci: [f64; 3],
    jd: f64,
    lat_rad: f64,
    lon_rad: f64,
    alt_km: f64,
    std_mag: f64,
) -> TopocentricState {
    let gmst = gmst_rad(jd);
    let cos_g = gmst.cos();
    let sin_g = gmst.sin();

    // TEME ECI -> ECEF
    let x_ecef = r_eci[0] * cos_g + r_eci[1] * sin_g;
    let y_ecef = -r_eci[0] * sin_g + r_eci[1] * cos_g;
    let z_ecef = r_eci[2];

    // Observer WGS-84 ECEF
    let e2 = F_EARTH * (2.0 - F_EARTH);
    let sin_lat = lat_rad.sin();
    let cos_lat = lat_rad.cos();
    let sin_lon = lon_rad.sin();
    let cos_lon = lon_rad.cos();
    let n_obs = R_E / (1.0 - e2 * sin_lat * sin_lat).sqrt();
    let ox = (n_obs + alt_km) * cos_lat * cos_lon;
    let oy = (n_obs + alt_km) * cos_lat * sin_lon;
    let oz = (n_obs * (1.0 - e2) + alt_km) * sin_lat;

    let dx = x_ecef - ox;
    let dy = y_ecef - oy;
    let dz = z_ecef - oz;

    // ECEF -> ENU (East, North, Up)
    let east = -sin_lon * dx + cos_lon * dy;
    let north = -sin_lat * cos_lon * dx - sin_lat * sin_lon * dy + cos_lat * dz;
    let up = cos_lat * cos_lon * dx + cos_lat * sin_lon * dy + sin_lat * dz;

    let slant_range_km = (east * east + north * north + up * up).sqrt().max(1e-6);
    let alt_rad = (up / slant_range_km).clamp(-1.0, 1.0).asin();
    let az_rad = normalize_2pi(east.atan2(north));

    // Topocentric RA/Dec matching CoordinateTransforms.altAzToRaDec
    let lst = normalize_2pi(gmst + lon_rad);
    let sin_dec = alt_rad.sin() * sin_lat + alt_rad.cos() * cos_lat * az_rad.cos();
    let dec_rad = sin_dec.clamp(-1.0, 1.0).asin();
    let ha = (-az_rad.sin() * alt_rad.cos())
        .atan2(alt_rad.sin() * cos_lat - alt_rad.cos() * az_rad.cos() * sin_lat);
    let ra_rad = normalize_2pi(lst - ha);

    // WGS-84 geodetic altitude above sea level (Bowring / 3 iterations)
    let r_xy = x_ecef.hypot(y_ecef);
    let altitude_km = if r_xy < 1e-6 {
        z_ecef.abs() - R_E * (1.0 - F_EARTH)
    } else {
        let mut lat_g = z_ecef.atan2(r_xy * (1.0 - e2));
        let mut n_g = R_E;
        for _ in 0..3 {
            let sg = lat_g.sin();
            n_g = R_E / (1.0 - e2 * sg * sg).sqrt();
            lat_g = (z_ecef + e2 * n_g * sg).atan2(r_xy);
        }
        let cg = lat_g.cos();
        if cg.abs() > 1e-4 {
            r_xy / cg - n_g
        } else {
            z_ecef.abs() / lat_g.sin().abs() - n_g * (1.0 - e2)
        }
    };

    let speed_km_s = (v_eci[0] * v_eci[0] + v_eci[1] * v_eci[1] + v_eci[2] * v_eci[2]).sqrt();

    let sun_unit = sun_eci_unit(jd);
    let sunlit = is_satellite_sunlit(r_eci, sun_unit);
    let sun_alt = sun_topocentric_alt_rad(jd, lat_rad, lon_rad);
    let visible = sunlit && sun_alt < (-6.0_f64).to_radians() && alt_rad > 0.0;

    let est_mag = if sunlit {
        let obs_eci_x = ox * cos_g - oy * sin_g;
        let obs_eci_y = ox * sin_g + oy * cos_g;
        let obs_eci_z = oz;
        let rx = r_eci[0] - obs_eci_x;
        let ry = r_eci[1] - obs_eci_y;
        let rz = r_eci[2] - obs_eci_z;
        let r_len = (rx * rx + ry * ry + rz * rz).sqrt().max(1e-6);
        let cos_phase = ((sun_unit[0] * (-rx) + sun_unit[1] * (-ry) + sun_unit[2] * (-rz)) / r_len)
            .clamp(-1.0, 1.0);
        let phase = cos_phase.acos();
        let phase_fn = (phase.sin() + (PI - phase) * cos_phase).max(1e-4);
        std_mag + 5.0 * (slant_range_km / 1000.0).log10() - 2.5 * phase_fn.log10()
    } else {
        f64::NAN
    };

    TopocentricState {
        az_rad,
        alt_rad,
        ra_rad,
        dec_rad,
        slant_range_km,
        altitude_km,
        speed_km_s,
        sunlit,
        visible,
        est_mag,
    }
}
