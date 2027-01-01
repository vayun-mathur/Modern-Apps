//! Unit & asset parity tests for [`CpuVisionNet`].

use std::cell::RefCell;
use std::path::PathBuf;

use super::CpuVisionNet;
use crate::nets::{modnet, reference, selfie, Act, Builder, Shape, WeightSource};
use crate::preprocess::{f32_to_f16, MODNET, RESCALE_ONLY};
use crate::weights::{graph, Weights};

/// Deterministic fp16 weight generator for synthetic multi-op tests.
struct SynthWeights {
    data: RefCell<Vec<u8>>,
    count: usize,
}

impl SynthWeights {
    fn new(count: usize) -> Self {
        Self { data: RefCell::new(Vec::new()), count }
    }

    fn into_data(self) -> Vec<u8> {
        self.data.into_inner()
    }
}

impl WeightSource for SynthWeights {
    fn shaped(&self, index: usize, dims: &[u32]) -> Result<u32, String> {
        let len: usize = dims.iter().map(|&d| d as usize).product();
        let mut data = self.data.borrow_mut();
        while data.len() % 16 != 0 {
            data.push(0);
        }
        let offset = (data.len() / 2) as u32;
        for i in 0..len {
            let phase = ((index * 31 + i * 17) % 97) as f32 / 97.0 - 0.5;
            let val = phase * 0.25;
            data.extend_from_slice(&f32_to_f16(val).to_le_bytes());
        }
        Ok(offset)
    }

    fn shaped_words(&self, index: usize, dims: &[u32]) -> Result<u32, String> {
        self.shaped(index, dims).map(|o| o / 2)
    }

    fn count(&self) -> usize {
        self.count
    }
}

fn asset_path(rel: &str) -> Option<PathBuf> {
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../../../..").join(rel);
    path.is_file().then_some(path)
}

#[test]
fn cpu_vision_matches_reference_across_all_vision_ops() {
    // Covers dense conv (stride 1 & 2, asymmetric pad), depthwise conv, grouped conv,
    // ConvPoint, ConvTranspose 2x2, MaxPool, AvgPool, GlobalAvgPool, MulBroadcast, Resize,
    // ResizeNearest, InstanceNorm, Add, Activate, and Op::Copy (via slice + concat).
    let weights = SynthWeights::new(15);
    let mut b = Builder::new(&weights);
    b.spatial_tiling();
    let x = b.input(Shape::new(4, 16, 16));
    let c1 = b.conv(x, 0, 8, (3, 3), (2, 2), (1, 1), (0, 0, 1, 1), 1, Act::HardSwish);
    let dw = b.conv(c1, 2, 8, (3, 3), (1, 1), (1, 1), (1, 1, 1, 1), 8, Act::Relu6);
    let gp = b.conv(dw, 4, 8, (3, 3), (1, 1), (1, 1), (1, 1, 1, 1), 4, Act::PRelu(6));
    let pw = b.conv_same(gp, 7, 8, 1, 1, Act::None);
    let res = b.add(c1, pw);
    let a = b.slice_channels(res, 0, 4);
    let c = b.slice_channels(res, 4, 4);
    let c_in = b.instance_norm(c, 1e-5);
    let cat = b.concat(&[a, c_in]);
    let act = b.activate(cat, Act::Relu);
    let pool = b.global_avg_pool(act);
    let gate = b.conv_same(pool, 9, 8, 1, 1, Act::Sigmoid);
    let gated = b.mul_channel(act, gate);
    let mp = b.max_pool_2x2(gated);
    let up_bi = b.resize_to(mp, 8, 8);
    let up_nn = b.resize_nearest_like(mp, gated);
    let merged = b.add(up_bi, up_nn);
    let ap = b.avg_pool(merged, (2, 2), (2, 2));
    let up2 = b.resize_to(ap, 8, 8);
    let fused = b.conv_same(up2, 11, 4, 1, 1, Act::Relu);
    let out = b.conv_transpose(fused, 13, 1, (2, 2), (2, 2), (0, 0, 0, 0), Act::Sigmoid);
    let plan = b.finish(&[out]).expect("synthetic vision plan builds");
    let data = weights.into_data();

    let input: Vec<f32> = (0..(4 * 16 * 16)).map(|i| ((i * 13 % 53) as f32 / 53.0) - 0.5).collect();
    let expected = reference::run(&plan, &data, &input).expect("reference runs");
    let mut cpu = CpuVisionNet::from_data(plan, &data, RESCALE_ONLY).expect("cpu vision builds");
    let actual = cpu.infer_raw(&input).expect("cpu vision runs");

    assert_eq!(actual.len(), expected.len());
    let max_diff = actual.iter().zip(&expected).map(|(a, b)| (a - b).abs()).fold(0.0f32, f32::max);
    assert!(max_diff < 5e-3, "max diff {max_diff} exceeds tolerance");
}

#[test]
fn selfie_and_modnet_cpu_fallback_produce_valid_mattes_matching_reference() {
    // Shipped SelfieSegmenter (256x256) asset parity check.
    if let Some(path) = asset_path("camera/src/main/assets/selfie_segmentation.maml") {
        let bytes = std::fs::read(&path).expect("read selfie asset");
        let weights = Weights::parse(&bytes, graph::SELFIE).expect("parse selfie");
        let plan = selfie::build(&weights).expect("build selfie");
        let pixels: Vec<i32> = (0..(64 * 64))
            .map(|i| {
                let x = i % 64;
                let y = i / 64;
                let r = ((x * 4) & 0xFF) << 16;
                let g = ((y * 4) & 0xFF) << 8;
                let b = ((x + y) * 2) & 0xFF;
                (0xFF << 24) | r | g | b
            })
            .collect();
        let mut cpu =
            CpuVisionNet::new(plan.clone(), &weights, RESCALE_ONLY).expect("selfie cpu builds");
        assert_eq!(cpu.output_size().expect("size"), (selfie::SIZE, selfie::SIZE));
        let start = std::time::Instant::now();
        let matte = cpu.infer(&pixels, 64, 64).expect("selfie cpu infers");
        let elapsed_ms = start.elapsed().as_secs_f64() * 1e3;
        assert_eq!(matte.len(), (selfie::SIZE * selfie::SIZE) as usize);
        assert!(matte.iter().all(|&v| v.is_finite() && (0.0..=1.0).contains(&v)));

        // Compare directly against `nets::reference::run` on the same preprocessed input.
        let mut staged = vec![0u16; plan.input().unwrap().shape.len() as usize];
        crate::preprocess::to_planar_f16(
            &pixels,
            64,
            64,
            plan.input().unwrap().shape,
            &RESCALE_ONLY,
            &mut staged,
        )
        .expect("preprocess");
        let feed: Vec<f32> = staged.iter().map(|&h| crate::preprocess::f16_to_f32(h)).collect();
        let ref_matte = reference::run(&plan, weights.data(), &feed).expect("selfie ref runs");
        let max_diff =
            matte.iter().zip(&ref_matte).map(|(a, b)| (a - b).abs()).fold(0.0f32, f32::max);
        let mean_diff: f32 = matte.iter().zip(&ref_matte).map(|(a, b)| (a - b).abs()).sum::<f32>()
            / matte.len() as f32;
        eprintln!(
            "selfie cpu: {elapsed_ms:.1} ms, max_diff={max_diff:.5}, mean_diff={mean_diff:.5}"
        );
        assert!(mean_diff < 5e-3, "selfie mean diff {mean_diff} too large");
        assert!(max_diff < 3e-2, "selfie max diff {max_diff} too large");
    }

    // Shipped ModnetSegmenter (512x512) asset parity check.
    if let Some(path) = asset_path("camera/src/main/assets/modnet.maml") {
        let bytes = std::fs::read(&path).expect("read modnet asset");
        let weights = Weights::parse(&bytes, graph::MODNET).expect("parse modnet");
        let plan = modnet::build(&weights).expect("build modnet");
        let pixels: Vec<i32> = (0..(64 * 64))
            .map(|i| {
                let x = i % 64;
                let y = i / 64;
                // Bright foreground oval on dark background so the matte has real structure.
                let dx = x - 32;
                let dy = y - 32;
                let c = if dx * dx + dy * dy < 16 * 16 { 220 } else { 25 };
                (0xFF << 24) | (c << 16) | (c << 8) | c
            })
            .collect();
        let mut cpu = CpuVisionNet::new(plan.clone(), &weights, MODNET).expect("modnet cpu builds");
        assert_eq!(cpu.output_size().expect("size"), (modnet::SIZE, modnet::SIZE));
        let start = std::time::Instant::now();
        let matte = cpu.infer(&pixels, 64, 64).expect("modnet cpu infers");
        let elapsed_ms = start.elapsed().as_secs_f64() * 1e3;
        assert_eq!(matte.len(), (modnet::SIZE * modnet::SIZE) as usize);
        assert!(matte.iter().all(|&v| v.is_finite() && (0.0..=1.0).contains(&v)));

        // Compare against Vulkan (when available) or `nets::reference::run`.
        let mut staged = vec![0u16; plan.input().unwrap().shape.len() as usize];
        crate::preprocess::to_planar_f16(
            &pixels,
            64,
            64,
            plan.input().unwrap().shape,
            &MODNET,
            &mut staged,
        )
        .expect("preprocess");
        let feed: Vec<f32> = staged.iter().map(|&h| crate::preprocess::f16_to_f32(h)).collect();
        let ref_matte = if let Ok(ctx) = crate::vulkan::context::shared() {
            let mut gpu =
                crate::vulkan::run::Net::new(ctx, plan, &weights, MODNET).expect("modnet gpu");
            gpu.infer(&pixels, 64, 64).expect("modnet gpu infer")
        } else {
            reference::run(&plan, weights.data(), &feed).expect("modnet ref runs")
        };
        let max_diff =
            matte.iter().zip(&ref_matte).map(|(a, b)| (a - b).abs()).fold(0.0f32, f32::max);
        let mean_diff: f32 = matte.iter().zip(&ref_matte).map(|(a, b)| (a - b).abs()).sum::<f32>()
            / matte.len() as f32;
        eprintln!(
            "modnet cpu: {elapsed_ms:.1} ms, max_diff={max_diff:.5}, mean_diff={mean_diff:.5}"
        );
        assert!(mean_diff < 5e-3, "modnet mean diff {mean_diff} too large");
        assert!(max_diff < 5e-2, "modnet max diff {max_diff} too large");
    }
}
