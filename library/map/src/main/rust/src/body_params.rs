//! Per-body raster parameters for the non-Earth globes (host-testable).
//!
//! DEM packing mirrors the asset sidecars: the shader decodes a packed uint16
//! as `(packed - dem_offset) * dem_unit_metres`. Ring radii are in planetary
//! radii; `ring_outer <= ring_inner` means the body has no rings.

/// Per-body raster parameters pushed with a body's texture set.
///
/// DEM packing mirrors the asset sidecars: the shader decodes a packed uint16
/// as `(packed - dem_offset) * dem_unit_metres`. Ring radii are in planetary
/// radii; `ring_outer <= ring_inner` means the body has no rings.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct BodyParams {
    pub dem_offset: f32,
    pub dem_unit_metres: f32,
    pub relief: f32,
    pub ring_inner: f32,
    pub ring_outer: f32,
    pub ring_opacity: f32,
}

impl BodyParams {
    /// The Moon's historical packing (half-metres + 20000, SVS 4720 LDEM).
    pub const MOON: Self = Self {
        dem_offset: 20_000.0,
        dem_unit_metres: 0.5,
        relief: 0.02,
        ring_inner: 0.0,
        ring_outer: 0.0,
        ring_opacity: 0.0,
    };

    pub fn has_rings(&self) -> bool {
        self.ring_outer > self.ring_inner && self.ring_inner >= 1.0 && self.ring_opacity > 0.0
    }
}

/// Validate a body upload's byte counts against its declared dimensions.
#[allow(clippy::too_many_arguments)]
pub fn check_body_upload(
    color_len: usize,
    width: u32,
    height: u32,
    dem_len: usize,
    dem_width: u32,
    dem_height: u32,
    ring_len: usize,
    ring_width: u32,
    params: &BodyParams,
) -> Result<(), String> {
    let expected_color =
        (width as usize).checked_mul(height as usize).and_then(|n| n.checked_mul(4));
    if expected_color != Some(color_len) {
        return Err(format!("body color is {color_len} bytes for a {width}x{height} RGBA image"));
    }
    let expected_dem =
        (dem_width as usize).checked_mul(dem_height as usize).and_then(|n| n.checked_mul(2));
    if expected_dem != Some(dem_len) {
        return Err(format!("body dem is {dem_len} bytes for a {dem_width}x{dem_height} RG image"));
    }
    let expected_ring = (ring_width as usize).checked_mul(4);
    if params.has_rings() {
        if ring_width == 0 || expected_ring != Some(ring_len) {
            return Err(format!("body ring is {ring_len} bytes for a {ring_width}x1 RGBA strip"));
        }
    } else if ring_len != 0 && expected_ring != Some(ring_len) {
        return Err(format!("body ring is {ring_len} bytes for a {ring_width}x1 RGBA strip"));
    }
    if !params.dem_offset.is_finite()
        || !params.dem_unit_metres.is_finite()
        || !params.relief.is_finite()
        || !params.ring_inner.is_finite()
        || !params.ring_outer.is_finite()
        || !params.ring_opacity.is_finite()
        || params.dem_unit_metres < 0.0
        || params.relief < 0.0
        || !(0.0..=1.0).contains(&params.ring_opacity)
    {
        return Err("body params out of range".to_string());
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::{check_body_upload, BodyParams};

    #[test]
    fn moon_packing_validates() {
        assert!(check_body_upload(
            32 * 1024 * 1024,
            4096,
            2048,
            4 * 1024 * 1024,
            2048,
            1024,
            0,
            0,
            &BodyParams::MOON
        )
        .is_ok());
        assert!(check_body_upload(
            100,
            4096,
            2048,
            4 * 1024 * 1024,
            2048,
            1024,
            0,
            0,
            &BodyParams::MOON
        )
        .is_err());
    }

    #[test]
    fn ringed_body_requires_matching_strip() {
        let saturn = BodyParams {
            ring_inner: 1.24,
            ring_outer: 2.27,
            ring_opacity: 1.0,
            ..BodyParams::MOON
        };
        assert!(saturn.has_rings());
        assert!(
            check_body_upload(8 * 1024 * 1024, 2048, 1024, 2, 1, 1, 4096, 1024, &saturn).is_ok()
        );
        assert!(
            check_body_upload(8 * 1024 * 1024, 2048, 1024, 2, 1, 1, 100, 1024, &saturn).is_err()
        );
        assert!(!BodyParams::MOON.has_rings());
    }

    #[test]
    fn out_of_range_params_rejected() {
        let bad = BodyParams { ring_opacity: 2.0, ..BodyParams::MOON };
        assert!(check_body_upload(4, 1, 1, 2, 1, 1, 0, 0, &bad).is_err());
        let nan_relief = BodyParams { relief: f32::NAN, ..BodyParams::MOON };
        assert!(check_body_upload(4, 1, 1, 2, 1, 1, 0, 0, &nan_relief).is_err());
        let inf_unit = BodyParams { dem_unit_metres: f32::INFINITY, ..BodyParams::MOON };
        assert!(check_body_upload(4, 1, 1, 2, 1, 1, 0, 0, &inf_unit).is_err());
        assert!(check_body_upload(0, u32::MAX, u32::MAX, 2, 1, 1, 0, 0, &BodyParams::MOON).is_err());
    }
}
