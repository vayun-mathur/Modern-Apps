//! MediaPipe `palm_detection_full` post-processing: 2,016 SSD anchors, weighted NMS, and
//! mapping detections back into normalized source-frame coordinates.

use crate::nets::palm_detector::SIZE;
use crate::preprocess::Letterbox;

/// Number of palm keypoints predicted per anchor: wrist, index/middle/ring/pinky MCPs,
/// thumb CMC and thumb MCP.
pub const KEYPOINTS: usize = 7;
/// Regression coordinates per anchor: `cx, cy, w, h` plus 7 `(x, y)` keypoints.
pub const COORDS: usize = 18;
/// Default minimum palm score logit threshold (`sigmoid >= 0.5`).
pub const DEFAULT_MIN_SCORE: f32 = 0.5;
/// Weighted NMS IoU merge threshold (MediaPipe Hands default).
pub const NMS_IOU_THRESHOLD: f32 = 0.3;
/// Floats emitted per palm by [`flatten`].
pub const FLOATS_PER_PALM: usize = 12;

/// Keypoint indices in MediaPipe's palm detector order.
pub const KP_WRIST: usize = 0;
pub const KP_INDEX_BASE: usize = 1;
pub const KP_MIDDLE_BASE: usize = 2;
pub const KP_PINKY_BASE: usize = 4;

/// One normalized `[left, top, right, bottom]` rectangle in `0..1` source coordinates.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Rect {
    pub left: f32,
    pub top: f32,
    pub right: f32,
    pub bottom: f32,
}

impl Rect {
    pub fn width(self) -> f32 {
        (self.right - self.left).max(0.0)
    }

    pub fn height(self) -> f32 {
        (self.bottom - self.top).max(0.0)
    }

    pub fn area(self) -> f32 {
        self.width() * self.height()
    }
}

/// One decoded palm candidate, normalized to source-image `0..1` coordinates.
#[derive(Clone, Copy, Debug)]
pub struct PalmDetection {
    /// Post-sigmoid detector confidence (`0..1`).
    pub score: f32,
    /// Palm bounding box (wrist + metacarpals).
    pub palm: Rect,
    /// Estimated whole-hand bounding box (palm extended by finger length).
    pub hand: Rect,
    /// Seven palm keypoints in normalized `0..1` source coordinates.
    pub keypoints: [[f32; 2]; KEYPOINTS],
    /// Palm length (wrist to middle finger base) in source-frame pixels.
    pub palm_px: f32,
    /// Cosine of wrist->middle-base against straight up (`1.0` = fingers pointing straight up).
    pub upright: f32,
    /// True when canonical-frame geometry + color + edge verification confirms an open frontal palm.
    pub open: bool,
}

#[derive(Clone, Copy)]
struct Candidate {
    score: f32,
    palm: Rect,
    keypoints: [[f32; 2]; KEYPOINTS],
}

fn sigmoid(logit: f32) -> f32 {
    1.0 / (1.0 + (-logit.clamp(-100.0, 100.0)).exp())
}

fn iou(a: Rect, b: Rect) -> f32 {
    let il = a.left.max(b.left);
    let it = a.top.max(b.top);
    let ir = a.right.min(b.right);
    let ib = a.bottom.min(b.bottom);
    let inter = (ir - il).max(0.0) * (ib - it).max(0.0);
    let uni = a.area() + b.area() - inter;
    if uni > 0.0 {
        inter / uni
    } else {
        0.0
    }
}

/// Decode one SSD head level (`grid` x `grid`, `anchors_per_cell` anchors per cell) from NCHW
/// score logits and raw regression maps.
#[allow(clippy::too_many_arguments)]
fn decode_level(
    scores: &[f32],
    boxes: &[f32],
    grid: usize,
    anchors_per_cell: usize,
    min_logit: f32,
    fit: &Letterbox,
    src_w: f32,
    src_h: f32,
    out: &mut Vec<Candidate>,
) -> Result<(), String> {
    let cells = grid * grid;
    if scores.len() != anchors_per_cell * cells {
        return Err(format!(
            "palm score map length {}, expected {}",
            scores.len(),
            anchors_per_cell * cells
        ));
    }
    if boxes.len() != anchors_per_cell * COORDS * cells {
        return Err(format!(
            "palm box map length {}, expected {}",
            boxes.len(),
            anchors_per_cell * COORDS * cells
        ));
    }
    let input = SIZE as f32;
    let inv_grid = 1.0 / grid as f32;
    let pad_x = fit.offset.0 as f32;
    let pad_y = fit.offset.1 as f32;
    let inv_scale_w = 1.0 / (fit.scale * src_w);
    let inv_scale_h = 1.0 / (fit.scale * src_h);
    let to_source = |u: f32, v: f32| -> [f32; 2] {
        [(u * input - pad_x) * inv_scale_w, (v * input - pad_y) * inv_scale_h]
    };

    for y in 0..grid {
        let ay = (y as f32 + 0.5) * inv_grid;
        for x in 0..grid {
            let ax = (x as f32 + 0.5) * inv_grid;
            let cell = y * grid + x;
            for a in 0..anchors_per_cell {
                let logit = scores[a * cells + cell].clamp(-100.0, 100.0);
                if logit < min_logit {
                    continue;
                }
                let base_c = a * COORDS;
                let reg = |k: usize| boxes[(base_c + k) * cells + cell];
                let cx = reg(0) / input + ax;
                let cy = reg(1) / input + ay;
                let bw = reg(2) / input;
                let bh = reg(3) / input;
                if bw <= 0.0 || bh <= 0.0 {
                    continue;
                }
                let tl = to_source(cx - bw * 0.5, cy - bh * 0.5);
                let br = to_source(cx + bw * 0.5, cy + bh * 0.5);
                let mut keypoints = [[0.0f32; 2]; KEYPOINTS];
                for (k, kp) in keypoints.iter_mut().enumerate() {
                    *kp = to_source(reg(4 + 2 * k) / input + ax, reg(5 + 2 * k) / input + ay);
                }
                out.push(Candidate {
                    score: sigmoid(logit),
                    palm: Rect { left: tl[0], top: tl[1], right: br[0], bottom: br[1] },
                    keypoints,
                });
            }
        }
    }
    Ok(())
}

/// MediaPipe weighted non-maximum suppression: overlapping detections (`IoU > threshold`) merge
/// into a score-weighted average box and keypoints, keeping the highest confidence score.
fn weighted_nms(mut candidates: Vec<Candidate>, iou_threshold: f32) -> Vec<Candidate> {
    candidates.sort_by(|a, b| b.score.total_cmp(&a.score));
    let mut used = vec![false; candidates.len()];
    let mut merged = Vec::new();
    for i in 0..candidates.len() {
        if used[i] {
            continue;
        }
        let mut total = 0.0f32;
        let (mut l, mut t, mut r, mut b) = (0.0f32, 0.0f32, 0.0f32, 0.0f32);
        let mut kp = [[0.0f32; 2]; KEYPOINTS];
        for j in i..candidates.len() {
            if used[j] || iou(candidates[i].palm, candidates[j].palm) <= iou_threshold {
                continue;
            }
            used[j] = true;
            let w = candidates[j].score;
            total += w;
            l += w * candidates[j].palm.left;
            t += w * candidates[j].palm.top;
            r += w * candidates[j].palm.right;
            b += w * candidates[j].palm.bottom;
            for (acc, src) in kp.iter_mut().zip(candidates[j].keypoints.iter()) {
                acc[0] += w * src[0];
                acc[1] += w * src[1];
            }
        }
        if total > 0.0 {
            let inv = 1.0 / total;
            for k in &mut kp {
                k[0] *= inv;
                k[1] *= inv;
            }
            merged.push(Candidate {
                score: candidates[i].score,
                palm: Rect { left: l * inv, top: t * inv, right: r * inv, bottom: b * inv },
                keypoints: kp,
            });
        }
    }
    merged
}

/// Extend a palm box by one palm length past the finger bases to estimate the whole hand box.
fn expand_hand_box(c: &Candidate, src_w: f32, src_h: f32) -> Rect {
    let wx = c.keypoints[KP_WRIST][0] * src_w;
    let wy = c.keypoints[KP_WRIST][1] * src_h;
    let bx = c.keypoints[KP_MIDDLE_BASE][0] * src_w;
    let by = c.keypoints[KP_MIDDLE_BASE][1] * src_h;
    let mut l = c.palm.left * src_w;
    let mut t = c.palm.top * src_h;
    let mut r = c.palm.right * src_w;
    let mut b = c.palm.bottom * src_h;
    let ax = bx - wx;
    let ay = by - wy;
    let len = ax.hypot(ay);
    if len > 0.0 {
        let across_x = -ay;
        let across_y = ax;
        let tip_x = bx + ax;
        let tip_y = by + ay;
        for (qx, qy) in [
            (tip_x, tip_y),
            (tip_x + across_x * 0.7, tip_y + across_y * 0.7),
            (tip_x - across_x * 0.7, tip_y - across_y * 0.7),
        ] {
            l = l.min(qx);
            t = t.min(qy);
            r = r.max(qx);
            b = b.max(qy);
        }
    }
    let left = (l / src_w).clamp(0.0, 1.0);
    let top = (t / src_h).clamp(0.0, 1.0);
    let right = (r / src_w).clamp(left, 1.0);
    let bottom = (b / src_h).clamp(top, 1.0);
    Rect { left, top, right, bottom }
}

/// Decode all 2,016 anchors from the four output maps (`score_24, box_24, score_12, box_12`),
/// run weighted NMS, and populate normalized palm & whole-hand rectangles.
pub fn decode_and_suppress(
    maps: &[Vec<f32>],
    fit: &Letterbox,
    width: u32,
    height: u32,
    min_score: f32,
) -> Result<Vec<PalmDetection>, String> {
    if maps.len() != 4 {
        return Err(format!("expected 4 palm output maps, got {}", maps.len()));
    }
    if width == 0 || height == 0 {
        return Err("zero-sized source image".into());
    }
    let clamped = min_score.clamp(0.01, 0.99);
    let min_logit = (clamped / (1.0 - clamped)).ln();
    let (src_w, src_h) = (width as f32, height as f32);
    let mut raw = Vec::new();
    decode_level(&maps[0], &maps[1], 24, 2, min_logit, fit, src_w, src_h, &mut raw)?;
    decode_level(&maps[2], &maps[3], 12, 6, min_logit, fit, src_w, src_h, &mut raw)?;

    Ok(weighted_nms(raw, NMS_IOU_THRESHOLD)
        .into_iter()
        .map(|c| {
            let ax = (c.keypoints[KP_MIDDLE_BASE][0] - c.keypoints[KP_WRIST][0]) * src_w;
            let ay = (c.keypoints[KP_MIDDLE_BASE][1] - c.keypoints[KP_WRIST][1]) * src_h;
            let len = ax.hypot(ay);
            PalmDetection {
                score: c.score,
                palm: c.palm,
                hand: expand_hand_box(&c, src_w, src_h),
                keypoints: c.keypoints,
                palm_px: len,
                upright: if len > 0.0 { -ay / len } else { 0.0 },
                open: false,
            }
        })
        .collect())
}

/// Flatten detections for JNI (`FLOATS_PER_PALM` = 12 floats per palm):
/// `[score, palmL, palmT, palmR, palmB, handL, handT, handR, handB, palmPx, upright, open(0/1)]`.
pub fn flatten(palms: &[PalmDetection]) -> Vec<f32> {
    let mut out = Vec::with_capacity(palms.len() * FLOATS_PER_PALM);
    for p in palms {
        out.extend_from_slice(&[
            p.score,
            p.palm.left,
            p.palm.top,
            p.palm.right,
            p.palm.bottom,
            p.hand.left,
            p.hand.top,
            p.hand.right,
            p.hand.bottom,
            p.palm_px,
            p.upright,
            if p.open { 1.0 } else { 0.0 },
        ]);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn weighted_nms_merges_overlapping_boxes() {
        let fit = Letterbox::square(192, 192, SIZE).expect("square fit");
        let mut s24 = vec![-10.0f32; 2 * 24 * 24];
        let mut b24 = vec![0.0f32; 36 * 24 * 24];
        let s12 = vec![-10.0f32; 6 * 12 * 12];
        let b12 = vec![0.0f32; 108 * 12 * 12];
        // Two anchors at the exact same cell (12, 12) should merge into one palm.
        let cell = 12 * 24 + 12;
        for a in 0..2 {
            s24[a * 576 + cell] = if a == 0 { 3.0 } else { 2.0 };
            b24[(a * COORDS + 2) * 576 + cell] = 48.0; // w
            b24[(a * COORDS + 3) * 576 + cell] = 48.0; // h
                                                       // Wrist below middle base so upright ~ +1.0.
            b24[(a * COORDS + 4) * 576 + cell] = 0.0;
            b24[(a * COORDS + 5) * 576 + cell] = 20.0;
            b24[(a * COORDS + 8) * 576 + cell] = 0.0;
            b24[(a * COORDS + 9) * 576 + cell] = -20.0;
        }
        let palms = decode_and_suppress(&[s24, b24, s12, b12], &fit, 192, 192, 0.5)
            .expect("decode succeeds");
        assert_eq!(palms.len(), 1);
        assert!(palms[0].score > 0.94);
        assert!((palms[0].upright - 1.0).abs() < 1e-4);
        assert!((palms[0].palm_px - 40.0).abs() < 1e-3);
        assert_eq!(flatten(&palms).len(), FLOATS_PER_PALM);
    }
}
