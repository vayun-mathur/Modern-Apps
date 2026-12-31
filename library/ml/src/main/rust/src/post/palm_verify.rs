//! Pure-Rust canonical-frame open-palm verification (port of Aspicio-Camera's `PalmDetector::verify`).
//!
//! Resamples a detected hand into an 80x88 canonical frame (fingers pointing up, 32 px per palm
//! length, wrist at `(40, 72)`, knuckles at `y = 40`), then verifies:
//! 1. **Frontal geometry**: index-to-pinky MCP span relative to palm length is in `0.45..=0.95`.
//! 2. **Extended fingers by CIELAB color**: comparing each pixel against median palm skin vs rim
//!    background (`L` weighted `0.35`, `a`/`b` weighted `1.0`), at least 40% of the finger band
//!    above the knuckles matches palm color, and not just 1-2 narrow fingers (`<=2` runs with
//!    `<55%` coverage).
//! 3. **Finger vertical edges**: 3x3 Sobel `mean(|gx|) / mean(|gy|)` over the finger band exceeds
//!    `1.6` (or `1.25` when `>= 3` separate finger runs cross the band).

use super::palm::{PalmDetection, KP_INDEX_BASE, KP_MIDDLE_BASE, KP_PINKY_BASE, KP_WRIST};

const UNIT: f32 = 32.0;
const CANVAS_W: usize = 80;
const CANVAS_H: usize = 88;
const CENTER_X: f32 = 40.0;
const WRIST_Y: f32 = 72.0;
const BASE_Y: usize = 40; // WRIST_Y - UNIT

const MIN_WIDTH: f32 = 0.45;
const MAX_WIDTH: f32 = 0.95;
const MIN_FINGERS: f32 = 0.40;
const MIN_EDGES: f32 = 1.60;
const MIN_EDGES_WITH_RUNS: f32 = 1.25;

/// Sample ARGB `pixels` (`0xAARRGGBB`) at `(sx, sy)` with bilinear interpolation and border
/// replication, returning `(r, g, b)` in `0..255`.
fn sample_bilinear(pixels: &[i32], w: usize, h: usize, sx: f32, sy: f32) -> [f32; 3] {
    let x = sx.clamp(0.0, (w - 1) as f32);
    let y = sy.clamp(0.0, (h - 1) as f32);
    let x0 = x.floor() as usize;
    let y0 = y.floor() as usize;
    let x1 = (x0 + 1).min(w - 1);
    let y1 = (y0 + 1).min(h - 1);
    let fx = x - x0 as f32;
    let fy = y - y0 as f32;
    let px = |ix: usize, iy: usize| -> [f32; 3] {
        let argb = pixels[iy * w + ix] as u32;
        [((argb >> 16) & 0xFF) as f32, ((argb >> 8) & 0xFF) as f32, (argb & 0xFF) as f32]
    };
    let c00 = px(x0, y0);
    let c10 = px(x1, y0);
    let c01 = px(x0, y1);
    let c11 = px(x1, y1);
    let mut out = [0.0f32; 3];
    for c in 0..3 {
        let top = c00[c] + (c10[c] - c00[c]) * fx;
        let bot = c01[c] + (c11[c] - c01[c]) * fx;
        out[c] = top + (bot - top) * fy;
    }
    out
}

/// 3x3 separable Gaussian blur (`[1, 2, 1] / 4` each axis) with replicate borders.
fn blur_3x3(src: &[[f32; 3]]) -> Vec<[f32; 3]> {
    let mut tmp = vec![[0.0f32; 3]; CANVAS_W * CANVAS_H];
    for y in 0..CANVAS_H {
        for x in 0..CANVAS_W {
            let xm = x.saturating_sub(1);
            let xp = (x + 1).min(CANVAS_W - 1);
            let mut acc = [0.0f32; 3];
            for c in 0..3 {
                acc[c] = 0.25 * src[y * CANVAS_W + xm][c]
                    + 0.50 * src[y * CANVAS_W + x][c]
                    + 0.25 * src[y * CANVAS_W + xp][c];
            }
            tmp[y * CANVAS_W + x] = acc;
        }
    }
    let mut dst = vec![[0.0f32; 3]; CANVAS_W * CANVAS_H];
    for y in 0..CANVAS_H {
        let ym = y.saturating_sub(1);
        let yp = (y + 1).min(CANVAS_H - 1);
        for x in 0..CANVAS_W {
            let mut acc = [0.0f32; 3];
            for c in 0..3 {
                acc[c] = 0.25 * tmp[ym * CANVAS_W + x][c]
                    + 0.50 * tmp[y * CANVAS_W + x][c]
                    + 0.25 * tmp[yp * CANVAS_W + x][c];
            }
            dst[y * CANVAS_W + x] = acc;
        }
    }
    dst
}

/// Convert sRGB `[0..255]` to OpenCV's 8-bit CIELAB scale (`L*2.55, a+128, b+128`).
fn rgb_to_lab8(rgb: [f32; 3]) -> [f32; 3] {
    let lin = |u: f32| -> f32 {
        let s = (u / 255.0).clamp(0.0, 1.0);
        if s <= 0.04045 {
            s / 12.92
        } else {
            ((s + 0.055) / 1.055).powf(2.4)
        }
    };
    let (r, g, b) = (lin(rgb[0]), lin(rgb[1]), lin(rgb[2]));
    // D65 sRGB -> XYZ normalized by reference white (0.950456, 1.0, 1.088754).
    let x = (0.412453 * r + 0.357580 * g + 0.180423 * b) / 0.950456;
    let y = 0.212671 * r + 0.715160 * g + 0.072169 * b;
    let z = (0.019334 * r + 0.119193 * g + 0.950227 * b) / 1.088754;
    let f = |t: f32| -> f32 {
        if t > 0.008856 {
            t.cbrt()
        } else {
            7.787 * t + 16.0 / 116.0
        }
    };
    let (fx, fy, fz) = (f(x), f(y), f(z));
    let l = (116.0 * fy - 16.0).clamp(0.0, 100.0) * 2.55;
    let a = (500.0 * (fx - fy) + 128.0).clamp(0.0, 255.0);
    let bb = (200.0 * (fy - fz) + 128.0).clamp(0.0, 255.0);
    [l, a, bb]
}

fn median3(samples: &[[f32; 3]]) -> [f32; 3] {
    if samples.is_empty() {
        return [0.0; 3];
    }
    let mut out = [0.0f32; 3];
    let mut buf = Vec::with_capacity(samples.len());
    let mid = samples.len() / 2;
    for ch in 0..3 {
        buf.clear();
        buf.extend(samples.iter().map(|p| p[ch]));
        buf.select_nth_unstable_by(mid, f32::total_cmp);
        out[ch] = buf[mid];
    }
    out
}

fn collect_rect(
    lab: &[[f32; 3]],
    rx: usize,
    ry: usize,
    rw: usize,
    rh: usize,
    out: &mut Vec<[f32; 3]>,
) {
    for y in ry..(ry + rh) {
        let row = y * CANVAS_W;
        out.extend_from_slice(&lab[(row + rx)..(row + rx + rw)]);
    }
}

fn share_rect(mask: &[u8], rx: usize, ry: usize, rw: usize, rh: usize) -> f32 {
    let mut count = 0usize;
    for y in ry..(ry + rh) {
        let row = y * CANVAS_W;
        for x in rx..(rx + rw) {
            if mask[row + x] != 0 {
                count += 1;
            }
        }
    }
    count as f32 / (rw * rh) as f32
}

fn runs_on_row(mask: &[u8], y: usize) -> usize {
    let row = y * CANVAS_W;
    let mut runs = 0usize;
    let mut len = 0usize;
    for x in 4..(CANVAS_W - 4) {
        if mask[row + x] != 0 {
            len += 1;
            if len == 3 {
                runs += 1;
            }
        } else {
            len = 0;
        }
    }
    runs
}

/// Evaluate whether `palm` in ARGB `pixels` (`width` x `height`) is an open frontal palm.
/// Updates `palm.palm_px`, `palm.upright`, and `palm.open`.
pub fn verify_open_palm(pixels: &[i32], width: u32, height: u32, palm: &mut PalmDetection) {
    palm.open = false;
    let (w, h) = (width as usize, height as usize);
    if w == 0 || h == 0 || pixels.len() < w * h {
        return;
    }
    let (wf, hf) = (width as f32, height as f32);
    let px = |kp: [f32; 2]| -> (f32, f32) { (kp[0] * wf, kp[1] * hf) };
    let (wx, wy) = px(palm.keypoints[KP_WRIST]);
    let (mx, my) = px(palm.keypoints[KP_MIDDLE_BASE]);
    let (ax, ay) = (mx - wx, my - wy);
    let len = ax.hypot(ay);
    palm.palm_px = len;
    if len < 6.0 {
        return;
    }
    let (up_x, up_y) = (ax / len, ay / len);
    let (ac_x, ac_y) = (-up_y, up_x);
    palm.upright = -up_y;

    let (ix, iy) = px(palm.keypoints[KP_INDEX_BASE]);
    let (pkx, pky) = px(palm.keypoints[KP_PINKY_BASE]);
    let palm_width = (ix - pkx).hypot(iy - pky) / len;
    if !(MIN_WIDTH..=MAX_WIDTH).contains(&palm_width) {
        return;
    }

    // Canonical (X, Y) -> source pixel: P = wrist + (X - CENTER_X)/s * across + (WRIST_Y - Y)/s * up.
    let inv_s = len / UNIT;
    let mut rgb = vec![[0.0f32; 3]; CANVAS_W * CANVAS_H];
    for y in 0..CANVAS_H {
        let dy = (WRIST_Y - y as f32) * inv_s;
        for x in 0..CANVAS_W {
            let dx = (x as f32 - CENTER_X) * inv_s;
            let sx = wx + dx * ac_x + dy * up_x;
            let sy = wy + dx * ac_y + dy * up_y;
            rgb[y * CANVAS_W + x] = sample_bilinear(pixels, w, h, sx, sy);
        }
    }

    let blurred = blur_3x3(&rgb);
    let lab: Vec<[f32; 3]> = blurred.into_iter().map(rgb_to_lab8).collect();

    let mut palm_samples = Vec::with_capacity(400);
    let mut rim_samples = Vec::with_capacity(1200);
    collect_rect(&lab, 30, 46, 20, 20, &mut palm_samples); // kPalmSample
    collect_rect(&lab, 0, 0, 5, CANVAS_H, &mut rim_samples);
    collect_rect(&lab, CANVAS_W - 5, 0, 5, CANVAS_H, &mut rim_samples);
    collect_rect(&lab, 0, 0, CANVAS_W, 4, &mut rim_samples);
    let hand_col = median3(&palm_samples);
    let rim_col = median3(&rim_samples);
    let weights = [0.35f32, 1.0, 1.0];

    let mut mask = vec![0u8; CANVAS_W * CANVAS_H];
    for (i, p) in lab.iter().enumerate() {
        let mut dh = 0.0f32;
        let mut db = 0.0f32;
        for c in 0..3 {
            let a = (p[c] - hand_col[c]) * weights[c];
            let b = (p[c] - rim_col[c]) * weights[c];
            dh += a * a;
            db += b * b;
        }
        if dh < db {
            mask[i] = 255;
        }
    }

    let fingers = share_rect(&mask, 21, BASE_Y - 24, 38, 19);
    let finger_runs = runs_on_row(&mask, BASE_Y - 18).max(runs_on_row(&mask, BASE_Y - 12));

    // Grayscale Sobel 3x3 over kEdgeBand (14, BASE_Y - 24, 52, 19).
    let gray: Vec<f32> = rgb.iter().map(|c| 0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]).collect();
    let mut sum_gx = 0.0f64;
    let mut sum_gy = 0.0f64;
    let (ex0, ey0, ew, eh) = (14usize, BASE_Y - 24, 52usize, 19usize);
    for y in ey0..(ey0 + eh) {
        let ym = y.saturating_sub(1);
        let yp = (y + 1).min(CANVAS_H - 1);
        for x in ex0..(ex0 + ew) {
            let xm = x.saturating_sub(1);
            let xp = (x + 1).min(CANVAS_W - 1);
            let tl = gray[ym * CANVAS_W + xm];
            let tc = gray[ym * CANVAS_W + x];
            let tr = gray[ym * CANVAS_W + xp];
            let ml = gray[y * CANVAS_W + xm];
            let mr = gray[y * CANVAS_W + xp];
            let bl = gray[yp * CANVAS_W + xm];
            let bc = gray[yp * CANVAS_W + x];
            let br = gray[yp * CANVAS_W + xp];
            let gx = (tr + 2.0 * mr + br) - (tl + 2.0 * ml + bl);
            let gy = (bl + 2.0 * bc + br) - (tl + 2.0 * tc + tr);
            sum_gx += f64::from(gx.abs());
            sum_gy += f64::from(gy.abs());
        }
    }
    let edges = (sum_gx / (sum_gy + 1e-6)) as f32;
    let edgy = edges >= MIN_EDGES || (finger_runs >= 3 && edges >= MIN_EDGES_WITH_RUNS);
    let two_fingers = finger_runs <= 2 && fingers < 0.55;
    palm.open = fingers >= MIN_FINGERS && edgy && !two_fingers;
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::post::palm::Rect;

    fn argb(r: u8, g: u8, b: u8) -> i32 {
        (0xFF00_0000u32 | ((r as u32) << 16) | ((g as u32) << 8) | (b as u32)) as i32
    }

    fn base_palm() -> PalmDetection {
        let mut keypoints = [[0.5f32, 0.5f32]; 7];
        keypoints[KP_WRIST] = [0.50, 0.72];
        keypoints[KP_MIDDLE_BASE] = [0.50, 0.40];
        keypoints[KP_INDEX_BASE] = [0.40, 0.42];
        keypoints[KP_PINKY_BASE] = [0.62, 0.44];
        PalmDetection {
            score: 0.92,
            palm: Rect { left: 0.35, top: 0.38, right: 0.65, bottom: 0.74 },
            hand: Rect { left: 0.30, top: 0.10, right: 0.70, bottom: 0.74 },
            keypoints,
            palm_px: 0.0,
            upright: 0.0,
            open: false,
        }
    }

    #[test]
    fn synthetic_open_hand_with_four_spread_fingers_passes() {
        let (w, h) = (200usize, 200usize);
        let bg = argb(30, 50, 90);
        let skin = argb(220, 170, 140);
        let mut pixels = vec![bg; w * h];
        // Palm region (x: 70..130, y: 80..150).
        for y in 80..150 {
            for x in 70..130 {
                pixels[y * w + x] = skin;
            }
        }
        // Four separated upright fingers above the knuckles (y: 20..82).
        for &(x0, x1) in &[(72, 82), (88, 98), (104, 114), (120, 130)] {
            for y in 20..82 {
                for x in x0..x1 {
                    pixels[y * w + x] = skin;
                }
            }
        }
        let mut palm = base_palm();
        verify_open_palm(&pixels, w as u32, h as u32, &mut palm);
        assert!(palm.open, "four spread upright fingers should verify as open");
        assert!(palm.upright > 0.95);
    }

    #[test]
    fn synthetic_closed_fist_fails_open_hand_check() {
        let (w, h) = (200usize, 200usize);
        let bg = argb(30, 50, 90);
        let skin = argb(220, 170, 140);
        let mut pixels = vec![bg; w * h];
        // Only the palm / fist block, nothing extended above knuckles (y < 80 is background).
        for y in 80..150 {
            for x in 70..130 {
                pixels[y * w + x] = skin;
            }
        }
        let mut palm = base_palm();
        verify_open_palm(&pixels, w as u32, h as u32, &mut palm);
        assert!(!palm.open, "closed fist must not verify as an open palm");
    }
}
