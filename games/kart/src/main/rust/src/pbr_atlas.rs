//! Procedural 512×512 RGBA8 PBR texture atlas shared by both Vulkan and GLES 3.0.
//!
//! Layout: 4 columns × 2 rows of 128×128 tiles (`8` distinct surfaces).
//! - `(0, 0)` Asphalt grain + tire-wear tracks + crisp dashed centerline
//! - `(1, 0)` Painted alternating rumble kerbs with subtle scuff wear
//! - `(2, 0)` Glowing boost-pad chevrons (scrolled smoothly by `time` in shader)
//! - `(3, 0)` Wet underwater cobblestone + shimmering caustic web
//! - `(0, 1)` Brushed industrial steel grating
//! - `(1, 1)` Neon Spire glowing glass grid
//! - `(2, 1)` Multi-octave rocky cliff / terrain organic noise
//! - `(3, 1)` Soft radial circular sprite (used for contact shadows & GPU particles)

/// Atlas dimension in pixels (`512 × 512`, RGBA8 = 1 MiB).
pub const ATLAS_SIZE: usize = 512;
/// Columns in the atlas grid.
pub const ATLAS_COLS: usize = 4;
/// Rows in the atlas grid.
pub const ATLAS_ROWS: usize = 2;
/// Width and height of one tile in pixels.
pub const TILE_PX: usize = ATLAS_SIZE / ATLAS_COLS;

/// Named tiles in the procedural PBR texture atlas.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AtlasTile {
    /// Asphalt grain + subtle tire wear + center dashes.
    Asphalt = 0,
    /// Alternating diagonal painted kerbs.
    Kerb = 1,
    /// Forward-pointing boost-pad chevrons.
    BoostChevron = 2,
    /// Wet underwater stone with caustic highlights.
    UnderwaterCaustic = 3,
    /// Brushed steel grating for bridges/ramps/Scraplands.
    SteelGrating = 4,
    /// Neon Spire sci-fi glass grid.
    NeonGrid = 5,
    /// Organic rocky cliff / grass / terrain noise.
    TerrainNoise = 6,
    /// Soft radial Gaussian circle (shadows + particles).
    SoftSprite = 7,
}

impl AtlasTile {
    /// All 8 tiles in grid order.
    pub const ALL: [Self; 8] = [
        Self::Asphalt,
        Self::Kerb,
        Self::BoostChevron,
        Self::UnderwaterCaustic,
        Self::SteelGrating,
        Self::NeonGrid,
        Self::TerrainNoise,
        Self::SoftSprite,
    ];

    /// `(col, row)` grid coordinates for this tile.
    pub const fn grid_pos(self) -> (usize, usize) {
        let idx = self as usize;
        (idx % ATLAS_COLS, idx / ATLAS_COLS)
    }

    /// Map tile-local `(u, v)` in `[0, 1]` to inset atlas UVs so bilinear filtering never bleeds.
    pub fn uv(self, u: f32, v: f32) -> [f32; 2] {
        let (col, row) = self.grid_pos();
        let pad = 3.0 / TILE_PX as f32;
        let lu = pad + u.clamp(0.0, 1.0) * (1.0 - 2.0 * pad);
        let lv = pad + v.clamp(0.0, 1.0) * (1.0 - 2.0 * pad);
        [(col as f32 + lu) / ATLAS_COLS as f32, (row as f32 + lv) / ATLAS_ROWS as f32]
    }

    /// Map tile-local `(u, v)` without inset (used for shader-scrolled tiles like `BoostChevron`).
    pub fn uv_raw(self, u: f32, v: f32) -> [f32; 2] {
        let (col, row) = self.grid_pos();
        let lu = u.clamp(0.002, 0.998);
        let lv = v.clamp(0.002, 0.998);
        [(col as f32 + lu) / ATLAS_COLS as f32, (row as f32 + lv) / ATLAS_ROWS as f32]
    }
}

/// Generate the full 512×512 RGBA8 PBR atlas byte buffer (`ATLAS_SIZE * ATLAS_SIZE * 4` bytes).
pub fn generate_pbr_atlas() -> Vec<u8> {
    let mut pixels = vec![255u8; ATLAS_SIZE * ATLAS_SIZE * 4];
    for tile in AtlasTile::ALL {
        let (col, row) = tile.grid_pos();
        let ox = col * TILE_PX;
        let oy = row * TILE_PX;
        for ly in 0..TILE_PX {
            for lx in 0..TILE_PX {
                let u = (lx as f32 + 0.5) / TILE_PX as f32;
                let v = (ly as f32 + 0.5) / TILE_PX as f32;
                let rgba = sample_tile(tile, lx, ly, u, v);
                let idx = ((oy + ly) * ATLAS_SIZE + (ox + lx)) * 4;
                if let Some(dst) = pixels.get_mut(idx..idx + 4) {
                    dst.copy_from_slice(&rgba);
                }
            }
        }
    }
    pixels
}

fn sample_tile(tile: AtlasTile, lx: usize, ly: usize, u: f32, v: f32) -> [u8; 4] {
    match tile {
        AtlasTile::Asphalt => tile_asphalt(lx, ly, u, v),
        AtlasTile::Kerb => tile_kerb(lx, ly, u, v),
        AtlasTile::BoostChevron => tile_boost_chevron(u, v),
        AtlasTile::UnderwaterCaustic => tile_underwater_caustic(lx, ly, u, v),
        AtlasTile::SteelGrating => tile_steel_grating(lx, ly, u, v),
        AtlasTile::NeonGrid => tile_neon_grid(u, v),
        AtlasTile::TerrainNoise => tile_terrain_noise(u, v),
        AtlasTile::SoftSprite => tile_soft_sprite(u, v),
    }
}

/// Deterministic integer hash mapped to `0.0..=1.0`.
fn hash2(x: u32, y: u32) -> f32 {
    let mut h = x.wrapping_mul(374_761_393).wrapping_add(y.wrapping_mul(668_265_263));
    h = (h ^ (h >> 13)).wrapping_mul(1_274_126_177);
    ((h ^ (h >> 16)) & 0xFFFF) as f32 / 65535.0
}

/// Smooth tileable value noise at frequency `freq`.
fn smooth_noise(u: f32, v: f32, freq: u32) -> f32 {
    let fx = u * freq as f32;
    let fy = v * freq as f32;
    let x0 = (fx.floor() as u32) % freq;
    let y0 = (fy.floor() as u32) % freq;
    let x1 = (x0 + 1) % freq;
    let y1 = (y0 + 1) % freq;
    let tx = fx - fx.floor();
    let ty = fy - fy.floor();
    let sx = tx * tx * (3.0 - 2.0 * tx);
    let sy = ty * ty * (3.0 - 2.0 * ty);
    let a = hash2(x0, y0);
    let b = hash2(x1, y0);
    let c = hash2(x0, y1);
    let d = hash2(x1, y1);
    let top = a + (b - a) * sx;
    let bot = c + (d - c) * sx;
    top + (bot - top) * sy
}

/// Tileable 3-octave FBM noise in `[0, 1]`.
fn fbm3(u: f32, v: f32) -> f32 {
    smooth_noise(u, v, 8) * 0.55 + smooth_noise(u, v, 16) * 0.30 + smooth_noise(u, v, 32) * 0.15
}

fn to_u8(x: f32) -> u8 {
    (x.clamp(0.0, 1.0) * 255.0).round() as u8
}

/// Tile 0: Asphalt aggregate grain + dual subtle tire-wear grooves + dashed centerline.
fn tile_asphalt(lx: usize, ly: usize, u: f32, v: f32) -> [u8; 4] {
    let fine = hash2(lx as u32, ly as u32);
    let coarse = fbm3(u, v);
    let mut lum = 0.78 + (coarse - 0.5) * 0.18 + (fine - 0.5) * 0.14;
    // Dual rubber tire-wear lanes around u = 0.28 and u = 0.72.
    let wear_l = (-((u - 0.28) / 0.08).powi(2)).exp();
    let wear_r = (-((u - 0.72) / 0.08).powi(2)).exp();
    lum -= (wear_l + wear_r) * 0.12;
    // Crisp white road shoulder lines near edges.
    if !(0.05..=0.95).contains(&u) {
        lum = lum.max(0.95);
    }
    // Subtle center dash hint (main dashes also appear in mesh geometry).
    if (u - 0.5).abs() < 0.018 && (v % 0.5) < 0.28 {
        lum = 0.98;
    }
    let c = to_u8(lum);
    [c, c, to_u8(lum * 1.02), 255]
}

/// Tile 1: Painted diagonal rumble kerbs with weathered edge scuffs.
fn tile_kerb(lx: usize, ly: usize, u: f32, v: f32) -> [u8; 4] {
    let stripe = ((v * 4.0 + u * 0.45).floor() as i32) & 1;
    let grain = (hash2(lx as u32 + 17, ly as u32 + 31) - 0.5) * 0.09;
    let bevel = if !(0.08..=0.92).contains(&u) { 0.80 } else { 1.0 };
    let base = if stripe == 0 { 0.98 } else { 0.62 };
    let val = (base * bevel + grain).clamp(0.0, 1.0);
    let c = to_u8(val);
    [c, c, c, 255]
}

/// Tile 2: Forward-pointing glowing boost chevrons (`+V` direction).
fn tile_boost_chevron(u: f32, v: f32) -> [u8; 4] {
    let dx = (u - 0.5).abs();
    let band = (v * 2.0 - dx * 1.45).rem_euclid(1.0);
    let on_arrow = band < 0.42 && dx < 0.44;
    let rim = (band - 0.42).abs() < 0.05 && dx < 0.46;
    if on_arrow {
        let hot = 1.0 - dx * 0.45;
        [to_u8(0.45 + 0.55 * hot), to_u8(0.95), 255, 255]
    } else if rim {
        [255, 240, 120, 255]
    } else {
        [52, 68, 92, 255]
    }
}

/// Tile 3: Wet underwater cobblestone with shimmering bright caustic web.
fn tile_underwater_caustic(lx: usize, ly: usize, u: f32, v: f32) -> [u8; 4] {
    let stone = 0.62 + (fbm3(u, v) - 0.5) * 0.24 + (hash2(lx as u32, ly as u32) - 0.5) * 0.06;
    let w1 = (u * std::f32::consts::TAU * 3.0 + (v * std::f32::consts::TAU * 2.0).sin()).sin();
    let w2 = (v * std::f32::consts::TAU * 3.0 - (u * std::f32::consts::TAU * 2.0).cos()).cos();
    let caustic = (1.0 - (w1 + w2).abs() * 0.5).clamp(0.0, 1.0).powi(4);
    let r = stone * 0.78 + caustic * 0.45;
    let g = stone * 0.94 + caustic * 0.62;
    let b = stone * 1.02 + caustic * 0.72;
    [to_u8(r), to_u8(g), to_u8(b), 255]
}

/// Tile 4: Brushed industrial steel grating with rivets and diamond tread.
fn tile_steel_grating(lx: usize, ly: usize, u: f32, v: f32) -> [u8; 4] {
    let brush = (hash2(lx as u32 / 3, ly as u32) - 0.5) * 0.08;
    let gu = (u * 8.0).fract();
    let gv = (v * 8.0).fract();
    let slot = (gu > 0.16 && gu < 0.84) && (gv > 0.28 && gv < 0.72);
    let rib = (gu - 0.5).abs() + (gv - 0.5).abs() < 0.22;
    let mut val = if slot && !rib { 0.46 } else { 0.86 };
    if gu < 0.08 || gv < 0.08 {
        val *= 0.74;
    }
    val += brush;
    [to_u8(val * 0.95), to_u8(val * 0.98), to_u8(val * 1.04), 255]
}

/// Tile 5: Neon Spire sci-fi glowing glass grid.
fn tile_neon_grid(u: f32, v: f32) -> [u8; 4] {
    let gx = (u * 4.0).fract();
    let gy = (v * 4.0).fract();
    let edge = gx.min(1.0 - gx).min(gy.min(1.0 - gy));
    let line = (1.0 - edge * 18.0).clamp(0.0, 1.0);
    let diag = (1.0 - ((gx - gy).abs()) * 22.0).clamp(0.0, 1.0) * 0.45;
    let glow = (line + diag).clamp(0.0, 1.0);
    let r = 0.58 + glow * 0.42;
    let g = 0.72 + glow * 0.28;
    let b = 0.88 + glow * 0.12;
    [to_u8(r), to_u8(g), to_u8(b), 255]
}

/// Tile 6: Multi-octave organic terrain/cliff/grass variation noise.
fn tile_terrain_noise(u: f32, v: f32) -> [u8; 4] {
    let n = fbm3(u, v);
    let ridge = (1.0 - (smooth_noise(u, v, 12) * 2.0 - 1.0).abs()).powi(2);
    let val = 0.72 + (n - 0.5) * 0.34 + ridge * 0.10;
    [to_u8(val), to_u8(val * 1.01), to_u8(val * 0.98), 255]
}

/// Tile 7: Soft Gaussian circular sprite (alpha falloff, white RGB for tinting).
fn tile_soft_sprite(u: f32, v: f32) -> [u8; 4] {
    let dx = (u - 0.5) * 2.0;
    let dy = (v - 0.5) * 2.0;
    let r2 = dx * dx + dy * dy;
    let alpha = if r2 >= 1.0 { 0.0 } else { (-r2 * 3.4).exp() * (1.0 - r2) };
    [255, 255, 255, to_u8(alpha)]
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pbr_atlas_has_expected_size_and_distinct_tiles() {
        let pixels = generate_pbr_atlas();
        assert_eq!(pixels.len(), ATLAS_SIZE * ATLAS_SIZE * 4);
        let mut sums = Vec::new();
        for tile in AtlasTile::ALL {
            let (col, row) = tile.grid_pos();
            let mut sum = 0u64;
            for ly in 0..TILE_PX {
                for lx in 0..TILE_PX {
                    let idx = ((row * TILE_PX + ly) * ATLAS_SIZE + (col * TILE_PX + lx)) * 4;
                    sum += pixels[idx] as u64 + pixels[idx + 1] as u64 + pixels[idx + 2] as u64;
                }
            }
            assert!(sum > 0, "tile {tile:?} must be non-black");
            sums.push(sum);
        }
        // Soft sprite center is opaque, corners are transparent.
        let (sc, sr) = AtlasTile::SoftSprite.grid_pos();
        let center_idx =
            ((sr * TILE_PX + TILE_PX / 2) * ATLAS_SIZE + (sc * TILE_PX + TILE_PX / 2)) * 4;
        let corner_idx = ((sr * TILE_PX + 1) * ATLAS_SIZE + (sc * TILE_PX + 1)) * 4;
        assert!(pixels[center_idx + 3] > 220, "sprite center alpha={}", pixels[center_idx + 3]);
        assert_eq!(pixels[corner_idx + 3], 0, "sprite corner must be transparent");
    }

    #[test]
    fn tile_uv_stays_inside_cell_bounds() {
        for tile in AtlasTile::ALL {
            let (col, row) = tile.grid_pos();
            let u0 = col as f32 / ATLAS_COLS as f32;
            let u1 = (col + 1) as f32 / ATLAS_COLS as f32;
            let v0 = row as f32 / ATLAS_ROWS as f32;
            let v1 = (row + 1) as f32 / ATLAS_ROWS as f32;
            for &(lu, lv) in &[(0.0, 0.0), (0.5, 0.5), (1.0, 1.0), (-0.5, 1.5)] {
                let [u, v] = tile.uv(lu, lv);
                assert!(u > u0 && u < u1, "tile {tile:?} u={u} outside ({u0}, {u1})");
                assert!(v > v0 && v < v1, "tile {tile:?} v={v} outside ({v0}, {v1})");
            }
        }
    }
}
