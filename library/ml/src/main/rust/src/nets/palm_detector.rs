//! MediaPipe Hands palm detector ("full" variant), for `:camera`'s offline open-palm selfie timer.
//!
//! # Shape of the network
//!
//! A BlazeFace-style 5x5 depthwise-separable SSD at a fixed 192x192 RGB input (`[0, 1]`):
//!
//! * A **stem** 5x5 stride-2 convolution (`pads = [1, 1, 2, 2]`) with fused `PRelu` (192 -> 96, 32ch).
//! * Five **BlazeBlock stages** (4 blocks each) separated by stride-2 transitions (`MaxPool 2x2` +
//!   channel zero-padding on the skip path when channels double, 32 -> 64 -> 128 -> 256 -> 256)
//!   reaching 6x6.
//! * A two-level **FPN decoder** (6 -> 12 -> 24) with bilinear upsampling, 1x1 lateral projection +
//!   `PRelu`, skip add, and two BlazeBlocks per level.
//! * Four **SSD head outputs** emitted directly as NCHW maps without ONNX's trailing `Transpose` /
//!   `Reshape` / `Concat`: stride-8 (`[2, 24, 24]` score logits, `[36, 24, 24]` boxes+keypoints =
//!   1,152 anchors) and stride-16 (`[6, 12, 12]` score logits, `[108, 12, 12]` boxes+keypoints =
//!   864 anchors; 2,016 anchors total).
//!
//! Preprocessing is `RESCALE_ONLY` (`rgb / 255.0`) inside a 192x192 zero-padded letterbox square.

use super::{Act, Builder, Id, Plan, Shape, WeightSource};

/// Square input side length the network expects.
pub const SIZE: u32 = 192;
/// Tensors in the `.maml` file: 63 convolutions (weight + bias) and 31 `PRelu` slopes.
pub const TENSORS: usize = 157;

struct Layers {
    next: usize,
}

impl Layers {
    fn conv(&mut self) -> usize {
        let index = self.next;
        self.next += 2;
        index
    }

    fn slope(&mut self) -> usize {
        let index = self.next;
        self.next += 1;
        index
    }
}

/// Depthwise 5x5 + pointwise 1x1 residual BlazeBlock at unchanged resolution and channels.
fn blaze_block(b: &mut Builder, l: &mut Layers, x: Id) -> Id {
    let channels = b.shape(x).c;
    let dw =
        b.conv(x, l.conv(), channels, (5, 5), (1, 1), (1, 1), (2, 2, 2, 2), channels, Act::None);
    let pw = b.conv_same(dw, l.conv(), channels, 1, 1, Act::None);
    let sum = b.add(x, pw);
    b.prelu(sum, l.slope())
}

/// Stride-2 BlazeBlock transition: asymmetric 5x5 depthwise (`pads = [1, 1, 2, 2]`) + 1x1
/// projection on the main path, `MaxPool 2x2` (plus channel zero-pad when `out > in`) on the skip.
fn blaze_downsample(b: &mut Builder, l: &mut Layers, x: Id, out_c: u32) -> Id {
    let in_c = b.shape(x).c;
    let dw = b.conv(x, l.conv(), in_c, (5, 5), (2, 2), (1, 1), (1, 1, 2, 2), in_c, Act::None);
    let pw = b.conv_same(dw, l.conv(), out_c, 1, 1, Act::None);
    let pool = b.max_pool_2x2(x);
    let sum = if out_c == in_c {
        b.add(pool, pw)
    } else {
        // ONNX zero-pads `pool` from `in_c` to `out_c` along channels before adding `pw`:
        // channels `0..in_c` add `pool + pw_lo`; channels `in_c..out_c` keep `pw_hi` verbatim.
        let pw_lo = b.slice_channels(pw, 0, in_c);
        let pw_hi = b.slice_channels(pw, in_c, out_c - in_c);
        let lo_sum = b.add(pool, pw_lo);
        b.concat(&[lo_sum, pw_hi])
    };
    b.prelu(sum, l.slope())
}

/// Compile the whole MediaPipe `palm_detection_full` forward pass.
pub fn build(weights: &dyn WeightSource) -> Result<Plan, String> {
    let mut b = Builder::new(weights);
    b.spatial_tiling();
    let mut layers = Layers { next: 0 };
    let l = &mut layers;
    let input = b.input(Shape::new(3, SIZE, SIZE));

    // Stem: 192 -> 96, 3 -> 32, asymmetric 5x5 stride-2 + fused PRelu.
    let stem_w = l.conv();
    let stem_slope = l.slope();
    let mut x =
        b.conv(input, stem_w, 32, (5, 5), (2, 2), (1, 1), (1, 1, 2, 2), 1, Act::PRelu(stem_slope));

    // Stage 1: 4 blocks at 96x96, 32ch.
    for _ in 0..4 {
        x = blaze_block(&mut b, l, x);
    }

    // Stage 2: 96 -> 48 (32 -> 64ch), then 4 blocks.
    x = blaze_downsample(&mut b, l, x, 64);
    for _ in 0..4 {
        x = blaze_block(&mut b, l, x);
    }

    // Stage 3: 48 -> 24 (64 -> 128ch), then 4 blocks; keep `skip_24` for the FPN.
    x = blaze_downsample(&mut b, l, x, 128);
    for _ in 0..4 {
        x = blaze_block(&mut b, l, x);
    }
    let skip_24 = x;

    // Stage 4: 24 -> 12 (128 -> 256ch), then 4 blocks; keep `skip_12` for the FPN.
    x = blaze_downsample(&mut b, l, x, 256);
    for _ in 0..4 {
        x = blaze_block(&mut b, l, x);
    }
    let skip_12 = x;

    // Stage 5: 12 -> 6 (256 -> 256ch, no channel pad), then 4 blocks.
    x = blaze_downsample(&mut b, l, x, 256);
    for _ in 0..4 {
        x = blaze_block(&mut b, l, x);
    }

    // FPN 6 -> 12: bilinear upsample, 1x1 + PRelu, add skip_12, 2 BlazeBlocks.
    let up12 = b.resize_like(x, skip_12);
    let lat12_w = l.conv();
    let lat12_s = l.slope();
    let lat12 = b.conv_same(up12, lat12_w, 256, 1, 1, Act::PRelu(lat12_s));
    let mut fpn12 = b.add(skip_12, lat12);
    for _ in 0..2 {
        fpn12 = blaze_block(&mut b, l, fpn12);
    }

    // Stride-16 heads (12x12, 6 anchors/cell = 864 anchors).
    let score_12 = b.conv_same(fpn12, l.conv(), 6, 1, 1, Act::None);
    let box_12 = b.conv_same(fpn12, l.conv(), 108, 1, 1, Act::None);

    // FPN 12 -> 24: bilinear upsample, 1x1 256->128 + PRelu, add skip_24, 2 BlazeBlocks.
    let up24 = b.resize_like(fpn12, skip_24);
    let lat24_w = l.conv();
    let lat24_s = l.slope();
    let lat24 = b.conv_same(up24, lat24_w, 128, 1, 1, Act::PRelu(lat24_s));
    let mut fpn24 = b.add(skip_24, lat24);
    for _ in 0..2 {
        fpn24 = blaze_block(&mut b, l, fpn24);
    }

    // Stride-8 heads (24x24, 2 anchors/cell = 1,152 anchors).
    let score_24 = b.conv_same(fpn24, l.conv(), 2, 1, 1, Act::None);
    let box_24 = b.conv_same(fpn24, l.conv(), 36, 1, 1, Act::None);

    b.finish(&[score_24, box_24, score_12, box_12])
}

#[cfg(test)]
mod tests {
    use super::super::reference;
    use super::super::tests::Shapes;
    use super::super::{Kind, Op};
    use super::*;
    use crate::weights::{graph, Blob, Weights};

    fn plan() -> Plan {
        let source = Shapes::new(TENSORS);
        build(&source).expect("palm_detector builds")
    }

    fn same_op(found: Kind, wanted: Kind) -> bool {
        let fold = |k: Kind| if matches!(k, Kind::ConvPoint) { Kind::Conv } else { k };
        fold(found) == fold(wanted)
    }

    fn dispatches(plan: &Plan, kind: Kind) -> usize {
        plan.ops
            .iter()
            .filter(|op| matches!(op, Op::Dispatch { kind: k, .. } if same_op(*k, kind)))
            .count()
    }

    #[test]
    fn the_op_inventory_matches_the_onnx() {
        let plan = plan();
        assert_eq!(dispatches(&plan, Kind::Conv), 63);
        assert_eq!(dispatches(&plan, Kind::MaxPool), 4);
        assert_eq!(dispatches(&plan, Kind::Resize), 2);
        // 31 PRelus: 3 fused into Conv (stem + 2 FPN laterals) and 28 standalone after Add.
        assert_eq!(dispatches(&plan, Kind::Activate), 28);
        assert_eq!(dispatches(&plan, Kind::ResizeNearest), 0);
        assert_eq!(dispatches(&plan, Kind::ConvTranspose), 0);
    }

    #[test]
    fn the_pass_consumes_the_whole_tensor_table() {
        let source = Shapes::new(TENSORS);
        assert!(build(&source).is_ok());
        assert_eq!(source.asked.borrow().len(), TENSORS);
    }

    #[test]
    fn output_shapes_match_mediapipe_ssd_heads() {
        let plan = plan();
        assert_eq!(plan.input().expect("one input").shape, Shape::new(3, SIZE, SIZE));
        let shapes: Vec<Shape> = plan.outputs.iter().map(|b| b.shape).collect();
        assert_eq!(
            shapes,
            vec![
                Shape::new(2, 24, 24),
                Shape::new(36, 24, 24),
                Shape::new(6, 12, 12),
                Shape::new(108, 12, 12),
            ]
        );
    }

    #[test]
    fn no_op_reads_a_region_it_also_writes() {
        super::super::tests::assert_no_aliasing(&plan());
    }

    #[test]
    fn the_arena_is_bounded() {
        let plan = plan();
        let bytes = plan.arena_elems as u64 * 2;
        assert!(bytes < 16 * 1024 * 1024, "arena is {bytes} bytes");
    }

    #[test]
    fn asset_loads_and_matches_onnx_runtime_parity() {
        let path = concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../../../../../camera/src/main/assets/palm_detection.maml"
        );
        let bytes = std::fs::read(path).expect("camera/src/main/assets/palm_detection.maml exists");
        let weights = Weights::parse(&bytes, graph::PALM_DETECTION).expect("valid palm maml");
        assert_eq!(weights.tensors().len(), TENSORS);
        let plan = build(&weights).expect("palm plan builds against real weights");

        // 1. Uniform 0.5 grey frame: must match ONNX Runtime (max_prob ~ 0.012) and never trigger.
        let blank = vec![0.5f32; (3 * SIZE * SIZE) as usize];
        let out_b = reference::run_multi(&plan, weights.data(), &[&blank])
            .expect("host reference executes palm_detection.maml on blank");
        assert_eq!(out_b.len(), 4);
        let max_prob_b = out_b[0]
            .iter()
            .chain(out_b[2].iter())
            .map(|&logit| 1.0f32 / (1.0 + (-logit.clamp(-100.0, 100.0)).exp()))
            .fold(0.0f32, f32::max);
        assert!(max_prob_b < 0.05, "blank frame max palm prob was {max_prob_b}");

        // 2. Deterministic textured gradient frame: verify bit-level architecture parity against
        // ONNX Runtime fp32 golden logits (tolerance accounts for fp16 arena rounding).
        let s = SIZE as usize;
        let mut grad = vec![0.0f32; 3 * s * s];
        for y in 0..s {
            let yf = y as f32 / (s - 1) as f32;
            for x in 0..s {
                let xf = x as f32 / (s - 1) as f32;
                let idx = y * s + x;
                grad[idx] = 0.5 + 0.4 * (6.0 * xf + 3.0 * yf).sin();
                grad[s * s + idx] = 0.5 + 0.4 * (5.0 * xf - 4.0 * yf).cos();
                grad[2 * s * s + idx] = 0.3 + 0.6 * (xf * yf);
            }
        }
        let out_g = reference::run_multi(&plan, weights.data(), &[&grad])
            .expect("host reference executes palm_detection.maml on gradient");
        // NCHW layout: anchor `a` at cell `(0, 0)` is index `a * cells + 0`; cell `(0, 1)` is `a * cells + 1`.
        // ONNX flattens cell-major then anchor-major: [cell0_a0, cell0_a1, cell1_a0, cell1_a1, cell2_a0].
        let got_s24 = [out_g[0][0], out_g[0][576], out_g[0][1], out_g[0][577], out_g[0][2]];
        let want_s24 = [-9.48617f32, -14.09744, -12.22666, -15.73388, -11.63345];
        for (i, (&got, &want)) in got_s24.iter().zip(want_s24.iter()).enumerate() {
            assert!(
                (got - want).abs() < 0.08,
                "score_24[{i}]: got {got}, want {want} (diff {})",
                (got - want).abs()
            );
        }
        // Stride-16 cell (0, 0), anchors 0..5:
        let got_s12 = [out_g[2][0], out_g[2][144], out_g[2][288], out_g[2][432], out_g[2][576]];
        let want_s12 = [-11.28324f32, -11.79353, -12.41799, -11.32758, -8.71973];
        for (i, (&got, &want)) in got_s12.iter().zip(want_s12.iter()).enumerate() {
            assert!(
                (got - want).abs() < 0.08,
                "score_12[{i}]: got {got}, want {want} (diff {})",
                (got - want).abs()
            );
        }
        // Box regressions at cell (0, 0), anchor 0 for both strides:
        let want_b24 = [-4.63257f32, -3.98875, 18.98691, 18.98546, -17.95388, 9.62947];
        for (k, &want) in want_b24.iter().enumerate() {
            let got = out_g[1][k * 576];
            assert!(
                (got - want).abs() < 0.15,
                "box_24[0, {k}]: got {got}, want {want} (diff {})",
                (got - want).abs()
            );
        }
        let want_b12 = [23.19451f32, 8.21947, 36.34388, 36.40751, 8.1904, 28.08967];
        for (k, &want) in want_b12.iter().enumerate() {
            let got = out_g[3][k * 144];
            assert!(
                (got - want).abs() < 0.25,
                "box_12[0, {k}]: got {got}, want {want} (diff {})",
                (got - want).abs()
            );
        }

        // 3. Procedurally rendered open palm: must score > 0.90, decode to 1 upright palm,
        // and pass canonical-frame open-palm verification (`palm.open == true`).
        let (palm_nchw, palm_argb) = render_synthetic_open_palm();
        let out_p = reference::run_multi(&plan, weights.data(), &[&palm_nchw])
            .expect("host reference executes palm_detection.maml on synthetic palm");
        let fit = crate::preprocess::Letterbox::square(SIZE, SIZE, SIZE).expect("square fit");
        let mut palms = crate::post::palm::decode_and_suppress(&out_p, &fit, SIZE, SIZE, 0.5)
            .expect("palm decode succeeds");
        assert!(!palms.is_empty(), "synthetic open palm should produce at least one detection");
        assert!(
            palms[0].score > 0.90,
            "synthetic open palm top score should exceed 0.90, got {}",
            palms[0].score
        );
        crate::post::palm_verify::verify_open_palm(&palm_argb, SIZE, SIZE, &mut palms[0]);
        assert!(palms[0].upright > 0.85, "expected upright palm, got {}", palms[0].upright);
        assert!(palms[0].open, "synthetic open palm should verify as open");
    }

    fn render_synthetic_open_palm() -> (Vec<f32>, Vec<i32>) {
        let s = SIZE as usize;
        let mut nchw = vec![0.0f32; 3 * s * s];
        let mut argb = vec![0i32; s * s];
        let fingers = [
            (73.0f32, 128.0f32, 48.0f32, 98.0f32, 7.2f32),
            (78.0, 96.0, 70.0, 44.0, 6.2),
            (93.0, 92.0, 94.0, 34.0, 6.5),
            (108.0, 95.0, 115.0, 42.0, 6.0),
            (120.0, 104.0, 134.0, 62.0, 5.2),
        ];
        let seg_dist = |px: f32, py: f32, ax: f32, ay: f32, bx: f32, by: f32| -> (f32, f32) {
            let (vx, vy) = (bx - ax, by - ay);
            let l2 = vx * vx + vy * vy + 1e-6;
            let t = (((px - ax) * vx + (py - ay) * vy) / l2).clamp(0.0, 1.0);
            ((px - (ax + t * vx)).hypot(py - (ay + t * vy)), t)
        };
        for y in 0..s {
            let yf = y as f32;
            for x in 0..s {
                let xf = x as f32;
                let bg = [
                    0.15 + 0.05 * (yf / s as f32),
                    0.17 + 0.04 * (xf / s as f32),
                    0.20 + 0.05 * ((s as f32 - yf) / s as f32),
                ];
                let d_palm = (((xf - 96.0) / 26.0).hypot((yf - 118.0) / 28.0) - 1.0) * 26.0;
                let (d_arm_raw, _) = seg_dist(xf, yf, 96.0, 140.0, 96.0, 192.0);
                let mut d_hand = d_palm.min(d_arm_raw - 17.0);
                for &(ax, ay, bx, by, r) in &fingers {
                    let (df, t) = seg_dist(xf, yf, ax, ay, bx, by);
                    d_hand = d_hand.min(df - r * (1.0 - 0.18 * t));
                }
                let alpha = (0.5 - d_hand * 0.45).clamp(0.0, 1.0);
                let shade = (0.75 + 0.25 * (-d_hand / 12.0).tanh()).clamp(0.5, 1.05);
                let crease = if d_palm < -4.0 {
                    let dy = (yf - 112.0 - 0.15 * (xf - 96.0)) * 0.5;
                    1.0 - 0.08 * (-dy * dy).exp()
                } else {
                    1.0
                };
                let skin = [
                    (0.86 * shade * crease).clamp(0.0, 1.0),
                    (0.67 * shade * crease).clamp(0.0, 1.0),
                    (0.55 * shade * crease).clamp(0.0, 1.0),
                ];
                let r = bg[0] * (1.0 - alpha) + skin[0] * alpha;
                let g = bg[1] * (1.0 - alpha) + skin[1] * alpha;
                let b = bg[2] * (1.0 - alpha) + skin[2] * alpha;
                let idx = y * s + x;
                nchw[idx] = r;
                nchw[s * s + idx] = g;
                nchw[2 * s * s + idx] = b;
                let ru = (r * 255.0).round() as u32;
                let gu = (g * 255.0).round() as u32;
                let bu = (b * 255.0).round() as u32;
                argb[idx] = (0xFF00_0000u32 | (ru << 16) | (gu << 8) | bu) as i32;
            }
        }
        (nchw, argb)
    }
}
