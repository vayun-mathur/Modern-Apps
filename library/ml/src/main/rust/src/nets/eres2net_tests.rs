use std::collections::HashSet;

use super::super::tests::Shapes;
use super::super::{Kind, Op};
use super::*;

fn plan(frames: u32) -> Plan {
    let source = Shapes::new(TENSORS);
    build(&source, frames).expect("eres2net builds")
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
fn consumes_entire_195_tensor_table() {
    let source = Shapes::new(TENSORS);
    assert!(build(&source, DEFAULT_FRAMES).is_ok());
    let unique: HashSet<usize> = source.asked.borrow().iter().map(|(i, _)| *i).collect();
    assert_eq!(unique.len(), TENSORS);
}

#[test]
fn rejects_too_few_frames() {
    let source = Shapes::new(TENSORS);
    assert!(build(&source, MIN_FRAMES - 1).is_err());
    assert!(build(&source, MIN_FRAMES).is_ok());
}

#[test]
fn op_inventory_matches_onnx_graph() {
    let p = plan(DEFAULT_FRAMES);
    assert_eq!(dispatches(&p, Kind::Conv), 96);
    assert_eq!(dispatches(&p, Kind::Clamp), 64);
    assert_eq!(dispatches(&p, Kind::Softcap), 12);
    assert_eq!(dispatches(&p, Kind::Affine), 24);
    assert_eq!(dispatches(&p, Kind::Mul), 24);
    let swish = p
        .ops
        .iter()
        .filter(|op| matches!(op, Op::Dispatch { push, .. } if push.act == Act::Swish.code()))
        .count();
    assert_eq!(swish, 12);
    let relu = p
        .ops
        .iter()
        .filter(|op| matches!(op, Op::Dispatch { push, .. } if push.act == Act::Relu.code()))
        .count();
    assert_eq!(relu, 1);
}

#[test]
fn layer_shapes_match_onnx_export() {
    let source = Shapes::new(TENSORS);
    let _ = build(&source, DEFAULT_FRAMES).unwrap();
    let asked = source.asked.borrow();
    let shape_at = |index: usize| -> Vec<u32> {
        asked.iter().find(|(i, _)| *i == index).map(|(_, dims)| dims.clone()).unwrap_or_default()
    };
    assert_eq!(shape_at(0), vec![2]);
    assert_eq!(shape_at(1), vec![32, 1, 3, 3]);
    assert_eq!(shape_at(2), vec![32]);
    assert_eq!(shape_at(3), vec![32, 32, 1, 1]);
    assert_eq!(shape_at(HEAD_WEIGHT_INDEX), vec![EMBEDDING_DIM, POOL_DIM as u32]);
    assert_eq!(shape_at(HEAD_BIAS_INDEX), vec![EMBEDDING_DIM]);
}

#[test]
fn input_and_output_shapes_track_dynamic_frames() {
    for &(t, want_t4) in &[(9, 2), (100, 13), (300, 38), (662, 83)] {
        let p = plan(t);
        assert_eq!(out_frames(t), want_t4);
        assert_eq!(p.input().unwrap().shape, Shape::new(1, FEATURE_DIM, t));
        assert_eq!(p.output().unwrap().shape, Shape::new(POOL_CHANNELS, POOL_FREQ, want_t4));
    }
}

#[test]
fn no_aliasing_and_bounded_arena() {
    let p = plan(DEFAULT_FRAMES);
    super::super::tests::assert_no_aliasing(&p);
    let bytes = p.arena_elems as u64 * 2;
    assert!(bytes < 8 * 1024 * 1024, "1 s arena is {bytes} bytes");
}

#[test]
fn prepare_fbank_applies_global_mean_and_transposes() {
    let frames = 10usize;
    let mut fbank = vec![0.0f32; frames * FEATURE_DIM as usize];
    for t in 0..frames {
        for m in 0..FEATURE_DIM as usize {
            fbank[t * FEATURE_DIM as usize + m] = (m as f32) * 10.0 + (t as f32);
        }
    }
    let out = prepare_fbank(&fbank, frames).unwrap();
    assert_eq!(out.len(), frames * FEATURE_DIM as usize);
    for m in 0..FEATURE_DIM as usize {
        let row = &out[m * frames..(m + 1) * frames];
        let mean: f32 = row.iter().sum::<f32>() / frames as f32;
        assert!(mean.abs() < 1e-5, "bin {m} mean not zeroed: {mean}");
        for (t, &v) in row.iter().enumerate() {
            assert!((v - (t as f32 - 4.5)).abs() < 1e-5);
        }
    }
}

#[test]
fn stats_pool_and_project_uses_bessel_corrected_std() {
    let out_t = 3usize;
    let rows = (POOL_CHANNELS * POOL_FREQ) as usize;
    let mut trunk = vec![0.0f32; rows * out_t];
    // Row 0 = [1.0, 2.0, 3.0] -> mean = 2.0, unbiased var = 1.0, std = sqrt(1 + 1e-8)
    trunk[0] = 1.0;
    trunk[1] = 2.0;
    trunk[2] = 3.0;

    let mut w = vec![0.0f32; EMBEDDING_DIM as usize * POOL_DIM];
    w[0] = 1.0; // emb[0] picks mean[0]
    w[POOL_DIM + rows] = 1.0; // emb[1] picks std[0]
    let mut b = vec![0.0f32; EMBEDDING_DIM as usize];
    b[0] = 0.5;
    let head = SpeakerHead::from_parts(w, b).unwrap();
    let emb = head.stats_pool_and_project(&trunk, out_t).unwrap();
    assert!((emb[0] - 2.5).abs() < 1e-5, "emb[0] = {}", emb[0]);
    assert!((emb[1] - (1.0f64 + STATS_EPS).sqrt() as f32).abs() < 1e-5, "emb[1] = {}", emb[1]);
}

fn cosine(a: &[f32], b: &[f32]) -> f64 {
    let mut dot = 0.0f64;
    let mut na = 0.0f64;
    let mut nb = 0.0f64;
    for (&x, &y) in a.iter().zip(b.iter()) {
        dot += f64::from(x) * f64::from(y);
        na += f64::from(x) * f64::from(x);
        nb += f64::from(y) * f64::from(y);
    }
    dot / (na.sqrt() * nb.sqrt())
}

fn read_wav_f32(path: &std::path::Path) -> Vec<f32> {
    let bytes = std::fs::read(path).expect("read wav");
    assert_eq!(&bytes[0..4], b"RIFF");
    let mut pos = 12usize;
    while pos + 8 <= bytes.len() {
        let id = &bytes[pos..pos + 4];
        let size = u32::from_le_bytes(bytes[pos + 4..pos + 8].try_into().unwrap()) as usize;
        pos += 8;
        if id == b"data" {
            return bytes[pos..pos + size]
                .chunks_exact(2)
                .map(|c| i16::from_le_bytes([c[0], c[1]]) as f32 / 32768.0)
                .collect();
        }
        pos += size + (size & 1);
    }
    panic!("no data chunk in {}", path.display());
}

// Golden 192-dim embeddings from `sherpa_onnx.SpeakerEmbeddingExtractor` on
// `/tmp/rewind-models/test_0.wav` (`[..48_000]` = first 3.0 s, `[48_000..]` = last 3.625 s).
#[rustfmt::skip]
#[allow(clippy::excessive_precision)]
const SHERPA_FIRST_3S: [f32; 192] = [
    -0.489022, 0.342579, -0.813991, -2.556377, 0.545769, -0.353249, -1.810765, 0.118730,
    3.165308, -2.635252, 3.576824, -3.991575, -0.820756, -2.174677, 1.351206, 1.282735,
    -2.251776, 0.165212, 1.046485, -1.196297, -0.388615, -2.241834, -2.231034, 2.843225,
    0.645608, -0.913067, -5.464247, -2.623769, 0.468580, 0.231917, -1.155845, 2.150436,
    3.129199, -1.943716, 1.303438, -0.503162, 2.504515, -1.843543, -0.065340, 2.886036,
    -1.088840, -1.594982, 1.916022, 0.564613, 2.276228, -3.049159, 1.566320, -1.278960,
    0.224358, -2.451724, -1.177450, 0.143934, -1.139119, 1.511175, 1.420033, 2.915326,
    -0.419135, 0.161888, -3.284971, 1.392253, 2.609247, -1.222836, -2.783969, -0.691798,
    2.131383, -0.535251, -0.031767, 1.214595, -3.458618, -0.204280, -0.365640, -2.154042,
    2.536763, 3.009722, 1.535054, 1.687198, 0.665061, -0.526976, 1.244638, 2.222878,
    -1.004930, 4.284687, 0.477280, 1.918211, -5.577844, 2.362783, -0.286397, -1.352184,
    -0.816410, 0.448713, -1.359041, -0.002806, 4.410472, -4.094486, 5.395028, 1.380750,
    -1.175482, -3.098860, 1.507202, 1.561526, -1.911572, -3.004996, -1.205790, 0.523843,
    4.770664, 0.938258, 0.040350, 2.525505, -1.448329, -0.065223, 0.839008, -0.671628,
    0.111248, 2.424382, 0.941839, 2.084962, 1.273332, 1.858231, 2.114753, -0.792095,
    0.195686, 4.995643, 2.813720, -2.259618, -1.315811, 1.125112, 1.282015, -0.751623,
    1.359932, 1.453605, -0.512568, -0.021972, 2.044407, 2.305869, 0.658984, -2.182316,
    -4.577457, 3.167101, 2.672919, -0.386701, -0.646146, -2.070961, -1.713060, 2.462193,
    0.510751, -2.300092, 0.547931, -2.832711, 0.343914, 0.440859, 4.020722, -2.862743,
    -1.162272, -2.903114, 0.237694, -0.871938, -2.473630, -0.673264, -1.711029, -2.476218,
    -0.350959, -2.498758, -2.981598, -0.606116, -4.198040, 1.633381, -1.662753, 0.255820,
    2.890615, -0.533182, 1.079433, 0.747871, 0.267886, 0.448346, 2.278682, -0.900441,
    -0.081865, 0.964607, 3.228567, -1.427382, -0.995825, -3.425204, 0.499619, 0.302364,
    1.904392, 1.530636, 1.467902, 0.640915, 1.683372, -1.748699, 0.274172, 1.639102,
];

#[rustfmt::skip]
#[allow(clippy::excessive_precision)]
const SHERPA_LAST_3S: [f32; 192] = [
    0.339484, 1.918760, -0.427856, -1.422293, 0.009575, 0.749041, -3.965426, -0.551214,
    3.016249, -1.692979, 1.188087, -3.908745, -1.636106, -2.504194, 2.111135, 1.297576,
    -1.383580, -1.346910, -0.300022, 0.082144, -0.941767, -0.961024, -1.082651, 0.367279,
    1.032574, -1.634539, -4.744304, -4.080061, 1.297346, 0.691445, -0.655109, 1.451460,
    2.775094, -2.294931, 1.306469, -0.493138, 2.056135, -0.382256, -0.198434, 0.170735,
    -0.922618, -3.365429, 2.031184, -1.568762, 0.159580, -4.144408, -0.690718, -0.490087,
    0.697106, -1.985075, -0.280798, 0.336584, -2.289326, 1.226728, 0.799453, 2.487619,
    0.993096, 0.048639, -4.018002, 1.286690, 1.200120, -1.280496, -1.784195, -1.238419,
    1.137646, 1.272904, -1.887519, 0.761869, -2.696172, 0.140481, -0.574467, -1.633988,
    3.753735, 1.265776, 0.580060, 2.509640, 1.288881, 2.393971, 0.498161, 2.423498,
    -1.215466, 2.605718, 1.654209, 0.825254, -3.510271, -0.444368, 0.069187, -0.638397,
    -0.146116, -1.448688, -0.692551, -1.582477, 2.954284, -3.081808, 2.950863, 0.177960,
    -0.380110, -2.451941, 1.381958, 1.608756, -1.368697, -3.032419, 0.154943, 1.813308,
    2.865247, 0.677301, -0.435383, 3.341299, -2.340803, -1.647959, 1.450696, -0.867944,
    -2.834367, 1.673803, 1.596680, 1.198003, 2.516919, 0.138104, 2.150657, -1.620461,
    -1.579491, 2.100408, 1.731652, -4.232705, 0.627760, -0.359802, 0.554428, -0.542277,
    0.578951, 1.030620, 1.495846, -0.040522, 1.476125, 0.184615, 0.277598, -1.114867,
    -2.050231, 2.570622, 1.476849, -0.351688, -0.797209, -1.503545, -1.828544, 3.438724,
    1.507897, -1.484996, -0.189906, -2.959761, -0.184515, 0.030735, 4.261028, -1.410242,
    -0.256368, -4.315573, -0.006536, -1.414208, -2.119857, 1.395636, -0.785467, -1.659464,
    -1.582316, -1.446450, -0.050660, -0.988512, -1.969915, 1.088602, -3.063879, 1.023208,
    1.541897, 1.684213, -1.402766, 0.252428, 0.634119, 1.705310, 1.492314, -1.922673,
    0.776029, 0.228729, 1.437649, -1.413019, -0.274195, -1.384980, -2.056381, 0.899904,
    0.729733, 0.647354, 0.969863, 1.588026, 0.487117, -0.283485, -1.437348, 1.118353,
];

#[test]
fn parity_against_sherpa_onnx_on_test_audio() {
    let maml_path = std::path::Path::new("/tmp/rewind-models/eres2net.maml");
    let wav_path = std::path::Path::new("/tmp/rewind-models/test_0.wav");
    if !maml_path.is_file() || !wav_path.is_file() {
        return;
    }
    // Full CPU reference pass takes ~40 s in --release; run in release builds or ERES2NET_E2E=1.
    if cfg!(debug_assertions) && std::env::var_os("ERES2NET_E2E").is_none() {
        return;
    }

    let raw = std::fs::read(maml_path).expect("read eres2net.maml");
    let weights = crate::weights::Weights::parse(&raw, crate::weights::graph::ERES2NET)
        .expect("parse eres2net.maml");
    let head = SpeakerHead::from_reader(&weights.reader()).expect("read seg_1 head");
    let pcm = read_wav_f32(wav_path);

    let run_clip = |samples: &[f32]| -> Vec<f32> {
        let mut fbank = crate::kaldi_fbank::KaldiFbank::zipformer().unwrap();
        let mut feats = Vec::new();
        let frames = fbank.extract(samples, &mut feats);
        let input = prepare_fbank(&feats, frames).unwrap();
        let plan = build(&weights, frames as u32).unwrap();
        let out = crate::nets::reference::run(&plan, weights.data(), &input).unwrap();
        head.stats_pool_and_project(&out, out_frames(frames as u32) as usize).unwrap()
    };

    let emb_first = run_clip(&pcm[..48_000]);
    let emb_last = run_clip(&pcm[48_000..]);
    let cos_first = cosine(&emb_first, &SHERPA_FIRST_3S);
    let cos_last = cosine(&emb_last, &SHERPA_LAST_3S);
    let cos_same_speaker = cosine(&emb_first, &emb_last);
    assert!(cos_first > 0.999, "first3s cosine {cos_first} <= 0.999");
    assert!(cos_last > 0.999, "last3.6s cosine {cos_last} <= 0.999");
    assert!(cos_same_speaker > 0.70, "same-speaker cosine {cos_same_speaker} <= 0.70");
}
