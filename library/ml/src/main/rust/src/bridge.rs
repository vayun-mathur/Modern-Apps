//! The JNI surface: three entry points per network, and nothing per-pixel.
//!
//! Kotlin creates a segmenter, hands it a bitmap's pixels, gets a mask back, and closes
//! it. Preprocessing, the whole forward pass and the readback all happen on this side, so
//! the boundary is crossed three times per inference rather than once per element.
//!
//! # Why pixels and not the `Bitmap`
//!
//! `AndroidBitmap_lockPixels` from `libjnigraphics` would avoid copying the pixel array
//! across, but it also means handling every `Bitmap.Config` the platform might hand over
//! — including `HARDWARE`, which cannot be locked at all — and both call sites already
//! hold an ARGB_8888 copy. So Kotlin does `getPixels` into a reused `IntArray` and passes
//! that, which is one copy of at most 512x512 ints and no `libjnigraphics` dependency.
//!
//! # Threading
//!
//! Neither entry point is thread-safe, and neither needs to be: `BokehAnalyzer` holds its
//! segmenter behind a `synchronized(lock)` and `MlSegmentation` behind `segLock`. That
//! discipline is what the comments in `BokehAnalyzer.kt` are about — a use-after-free
//! tombstone with the ncnn net — and the hazard is identical with a Vulkan handle, which
//! is why the Kotlin side keeps it.
//!
//! # Handles
//!
//! Each handle family lives in its own typed [`HandleTable`], handed to Kotlin as an opaque
//! `jlong`. `0` means failure, and every entry point tolerates `0` or an already-destroyed id,
//! so a device without fp16 compute degrades to "no bokeh" rather than to a crash.

use std::fs::File;
use std::os::fd::FromRawFd;

use jni::objects::{
    JByteArray, JByteBuffer, JClass, JFloatArray, JIntArray, JLongArray, JObjectArray, JShortArray,
    JString,
};
use jni::sys::{jfloatArray, jint, jintArray, jlong, jstring};
use jni::{Env, EnvUnowned};
use jni_bridge::{jni_direct, jni_fn};

use crate::bridge_handles::HandleTable;

use crate::kaldi_fbank::{self, KaldiFbank};
use crate::nets::{
    eres2net, gemma4, gemma4_audio, gemma4_vision, madlad, madlad_part1, maia, mobilefacenet,
    modnet, nllb, nnfp, ppocr_det, ppocr_rec, scrfd, selfie, silero_vad, supertonic_duration,
    supertonic_sampler, supertonic_text, supertonic_vocoder, tinyclip, u2netp, whisper, zipformer,
    Plan,
};
use crate::ocr_guard::ocr_use_guard;
use crate::post::ctc::Dictionary;
use crate::post::madlad as madlad_post;
use crate::post::nms::{self, Face, Maps};
use crate::post::ocr::{self, Line};
use crate::post::sentencepiece::Table;
use crate::post::sentencepiece_flavours::{GEMMA, T5};
use crate::post::supertonic;
use crate::post::translate;
use crate::post::whisper as whisper_post;
use crate::post::zipformer as zipformer_post;
use crate::preprocess::{
    Letterbox, FACE_EMBED, IMAGENET, MODNET, PPOCR_DET, PPOCR_REC, RESCALE_ONLY, SCRFD,
};
use crate::vulkan::context;
use crate::vulkan::reshape::Reshaped;
use crate::vulkan::run::{Net, StepParams};
use crate::weights::{graph, Offsets, Streamed, Weights};

static HANDLES: HandleTable<Handle> = HandleTable::new();
static OCR_HANDLES: HandleTable<OcrHandle> = HandleTable::new();
static SUPERTONIC_HANDLES: HandleTable<SupertonicHandle> = HandleTable::new();
static NLLB_HANDLES: HandleTable<NllbHandle> = HandleTable::new();
static TINYCLIP_HANDLES: HandleTable<TinyclipHandle> = HandleTable::new();
static MAIA_HANDLES: HandleTable<MaiaHandle> = HandleTable::new();
static NNFP_HANDLES: HandleTable<NnfpHandle> = HandleTable::new();
static MUSIC_GATE_HANDLES: HandleTable<crate::gate::MusicGate> = HandleTable::new();
static WHISPER_HANDLES: HandleTable<WhisperHandle> = HandleTable::new();
static GEMMA4_HANDLES: HandleTable<Gemma4Handle> = HandleTable::new();
static GEMMA4_VISION_HANDLES: HandleTable<Gemma4VisionHandle> = HandleTable::new();
static GEMMA4_AUDIO_HANDLES: HandleTable<Gemma4AudioHandle> = HandleTable::new();
static MADLAD_HANDLES: HandleTable<MadladHandle> = HandleTable::new();
static SILERO_VAD_HANDLES: HandleTable<silero_vad::SileroVad> = HandleTable::new();
static ZIPFORMER_HANDLES: HandleTable<ZipformerHandle> = HandleTable::new();
static SPEAKER_EMBEDDER_HANDLES: HandleTable<SpeakerEmbedderHandle> = HandleTable::new();

/// Adopt a detached native file descriptor from Kotlin into an owning [`File`].
///
/// Returns `None` for negative (unopened) descriptors.
fn adopt_fd(fd: jint) -> Option<File> {
    if fd < 0 {
        return None;
    }
    // SAFETY: the caller detached the descriptor (`detachFd()`), so nothing else owns it,
    // and `File` closes it on drop on every success and failure path.
    Some(unsafe { File::from_raw_fd(fd) })
}

/// Backend backing a vision [`Handle`]: Vulkan GPU by default, or pure-Rust CPU on devices with
/// crashing Mali Bifrost compilers (`#1047`), no Vulkan compute, or `debug.modelrunner.cpu_vision=1`.
enum VisionRunner {
    Gpu(Box<Net>),
    Cpu(crate::cpu_vision::CpuVisionNet),
}

impl VisionRunner {
    fn infer(&mut self, pixels: &[i32], width: u32, height: u32) -> Result<Vec<f32>, String> {
        match self {
            VisionRunner::Gpu(net) => net.infer(pixels, width, height),
            VisionRunner::Cpu(net) => net.infer(pixels, width, height),
        }
    }

    fn infer_letterboxed(
        &mut self,
        pixels: &[i32],
        width: u32,
        height: u32,
        fit: &Letterbox,
    ) -> Result<Vec<Vec<f32>>, String> {
        match self {
            VisionRunner::Gpu(net) => net.infer_letterboxed(pixels, width, height, fit),
            VisionRunner::Cpu(net) => net.infer_letterboxed(pixels, width, height, fit),
        }
    }

    fn output_size(&self) -> Result<(u32, u32), String> {
        match self {
            VisionRunner::Gpu(net) => net.output_size(),
            VisionRunner::Cpu(net) => net.output_size(),
        }
    }

    fn output_shapes(&self) -> &[crate::nets::Binding] {
        match self {
            VisionRunner::Gpu(net) => net.output_shapes(),
            VisionRunner::Cpu(net) => net.output_shapes(),
        }
    }
}

/// One segmenter. Handed to Kotlin as an opaque `jlong`.
struct Handle {
    net: VisionRunner,
    /// The pixel array, reused across calls.
    ///
    /// `:camera` runs this ~15 times a second on frames of up to 512x512, so a fresh
    /// `Vec<i32>` per call would be a megabyte of allocation and free per second on the
    /// preview path for nothing.
    pixels: Vec<i32>,
}

jni_fn! { /// `SelfieSegmenter`'s constructor. Returns 0 on failure, having logged why.
///
/// # Safety
///
/// Called only by the JVM, with a valid `env` and a `weights` array it owns.
Java_com_vayunmathur_library_ml_MlNative_createSelfie -> jlong; (_class: JClass<'l>, weights: JByteArray<'l>) |env| {
    Ok(open(env, weights, graph::SELFIE, "selfie"))
} }

jni_fn! { /// `SubjectSegmenter`'s constructor. Returns 0 on failure, having logged why.
///
/// # Safety
///
/// Called only by the JVM, with a valid `env` and a `weights` array it owns.
Java_com_vayunmathur_library_ml_MlNative_createU2netp -> jlong; (_class: JClass<'l>, weights: JByteArray<'l>) |env| {
    Ok(open(env, weights, graph::U2NETP, "u2netp"))
} }

jni_fn! { /// `FaceDetector`'s constructor: SCRFD 500M at a fixed square. Returns 0 on failure.
///
/// # Safety
///
/// Called only by the JVM, with a valid `env` and a `weights` array it owns.
Java_com_vayunmathur_library_ml_MlNative_createScrfd -> jlong; (_class: JClass<'l>, weights: JByteArray<'l>) |env| {
    Ok(open(env, weights, graph::SCRFD, "scrfd"))
} }

jni_fn! { /// `FaceEmbedder`'s constructor: MobileFaceNet at 112x112. Returns 0 on failure.
///
/// # Safety
///
/// Called only by the JVM, with a valid `env` and a `weights` array it owns.
Java_com_vayunmathur_library_ml_MlNative_createMobilefacenet -> jlong; (_class: JClass<'l>, weights: JByteArray<'l>) |env| {
    Ok(open(env, weights, graph::MOBILEFACENET, "mobilefacenet"))
} }

jni_fn! { /// `ModnetSegmenter`'s constructor: MODNet photographic-portrait matting at a
/// fixed 512x512. Returns 0 on failure.
///
/// # Safety
///
/// Called only by the JVM, with a valid `env` and a `weights` array it owns.
Java_com_vayunmathur_library_ml_MlNative_createModnet -> jlong; (_class: JClass<'l>, weights: JByteArray<'l>) |env| {
    Ok(open(env, weights, graph::MODNET, "modnet"))
} }

fn open<'l>(env: &Env, weights: JByteArray<'l>, graph_id: u32, name: &str) -> jlong {
    match build(env, weights, graph_id) {
        Ok(handle) => HANDLES.insert(handle),
        Err(e) => {
            log(&format!("{name} is unavailable: {e}"));
            0
        }
    }
}

fn build<'l>(env: &Env, weights: JByteArray<'l>, graph_id: u32) -> Result<Handle, String> {
    // The blob arrives as bytes rather than a path because an asset lives inside the APK
    // and has no filesystem path unless it is extracted first. Both `.maml` files are
    // `noCompress`, so Kotlin's read is a straight copy out of the mapped APK.
    let bytes = env
        .convert_byte_array(&weights)
        .map_err(|e| format!("cannot read the weights array: {e}"))?;
    let parsed = Weights::parse(&bytes, graph_id)?;
    let (plan, normalise) = match graph_id {
        graph::SELFIE => (selfie::build(&parsed)?, RESCALE_ONLY),
        graph::U2NETP => (u2netp::build(&parsed)?, IMAGENET),
        // A fixed square rather than the tight multiple-of-32 letterbox `scrfd.cpp` uses;
        // see `preprocess::Letterbox::square` for why, and what it costs.
        graph::SCRFD => (scrfd::build(&parsed, scrfd::LONG_SIDE, scrfd::LONG_SIDE)?, SCRFD),
        graph::MOBILEFACENET => (mobilefacenet::build(&parsed)?, FACE_EMBED),
        graph::MODNET => (modnet::build(&parsed)?, MODNET),
        graph::PALM_DETECTION => (crate::nets::palm_detector::build(&parsed)?, RESCALE_ONLY),
        other => return Err(format!("no forward pass for graph {other}")),
    };
    // Inspect device quirks before touching `vkCreateComputePipelines`: Mali-G71 Bifrost r26p0
    // crashes inside `libGLES_mali.so` (`CannotYetSelect`) before Vulkan can return an error.
    let runner = if let Some(shared) = crate::vulkan::quirks::vision_context() {
        match Net::new(shared, plan.clone(), &parsed, normalise) {
            Ok(net) => VisionRunner::Gpu(Box::new(net)),
            Err(gpu_err) => {
                log(&format!("vision Vulkan init failed ({gpu_err}); falling back to CPU"));
                VisionRunner::Cpu(crate::cpu_vision::CpuVisionNet::new(plan, &parsed, normalise)?)
            }
        }
    } else {
        VisionRunner::Cpu(crate::cpu_vision::CpuVisionNet::new(plan, &parsed, normalise)?)
    };
    Ok(Handle { net: runner, pixels: Vec::new() })
}

jni_fn! { /// Run the network over `pixels` and return the mask as a `float[]`.
///
/// Returns null on failure or on an invalid/zero handle, which the Kotlin wrapper turns into "no
/// mask this frame" rather than an exception.
Java_com_vayunmathur_library_ml_MlNative_segment -> jfloatArray; (_class: JClass<'l>, handle: jlong, pixels: JIntArray<'l>, width: jint, height: jint) |env| {
    let null = std::ptr::null_mut();
    if handle == 0 || width <= 0 || height <= 0 {
        return Ok(null);
    }
    let count = match pixels.len(env) {
        Ok(n) => n,
        Err(e) => {
            log(&format!("cannot size the pixel array: {e}"));
            return Ok(null);
        }
    };
    let expected = (width as usize).checked_mul(height as usize);
    if expected != Some(count) {
        log(&format!("{count} pixels for a {width}x{height} bitmap"));
        return Ok(null);
    }
    let Some(mask) = HANDLES.with(handle, |state| {
        state.pixels.resize(count, 0);
        if let Err(e) = pixels.get_region(env, 0, &mut state.pixels) {
            log(&format!("cannot read the pixel array: {e}"));
            return None;
        }
        match state.net.infer(&state.pixels, width as u32, height as u32) {
            Ok(m) => Some(m),
            Err(e) => {
                log(&format!("inference failed: {e}"));
                None
            }
        }
    }) else {
        return Ok(null);
    };
    let Some(mask) = mask else {
        return Ok(null);
    };
    Ok(match new_float_array(env, &mask) {
        Ok(array) => array,
        Err(e) => {
            log(&format!("cannot return the mask: {e}"));
            null
        }
    })
} }

jni_fn! { /// Detect faces in `pixels` and return them flattened, fifteen floats each.
///
/// The layout per face is `left, top, right, bottom, leftEyeX, leftEyeY, rightEyeX,
/// rightEyeY, score, noseX, noseY, mouthLeftX, mouthLeftY, mouthRightX, mouthRightY`.
/// Every coordinate is a fraction of the source bitmap, so it survives the caller
/// resizing.
///
/// A flat `float[]` rather than an array of objects: constructing `n` Java objects across
/// JNI is `n` class lookups and `n` constructor calls, and the Kotlin side has to allocate
/// its own data class anyway.
///
/// Returns null on failure or on an invalid/zero handle. An empty array means no faces, which is
/// the common case and not an error.
Java_com_vayunmathur_library_ml_MlNative_detectFaces -> jfloatArray; (_class: JClass<'l>, handle: jlong, pixels: JIntArray<'l>, width: jint, height: jint) |env| {
    let null = std::ptr::null_mut();
    if handle == 0 || width <= 0 || height <= 0 {
        return Ok(null);
    }
    let Some(result) = HANDLES.with(handle, |state| {
        if let Err(e) = read_pixels(env, &pixels, width, height, &mut state.pixels) {
            log(&e);
            return None;
        }
        match detect(state, width as u32, height as u32) {
            Ok(flat) => Some(flat),
            Err(e) => {
                log(&format!("face detection failed: {e}"));
                None
            }
        }
    }) else {
        return Ok(null);
    };
    let Some(flat) = result else {
        return Ok(null);
    };
    Ok(match new_float_array(env, &flat) {
        Ok(array) => array,
        Err(e) => {
            log(&format!("cannot return the detections: {e}"));
            null
        }
    })
} }

/// Letterbox, run, decode, suppress, and flatten.
fn detect(state: &mut Handle, width: u32, height: u32) -> Result<Vec<f32>, String> {
    let fit = Letterbox::square(width, height, scrfd::LONG_SIDE)?;
    let maps = state.net.infer_letterboxed(&state.pixels, width, height, &fit)?;
    let shapes: Vec<crate::nets::Shape> =
        state.net.output_shapes().iter().map(|b| b.shape).collect();
    if maps.len() != shapes.len() || maps.len() != scrfd::STRIDES.len() * 3 {
        return Err(format!("{} output maps, expected {}", maps.len(), scrfd::STRIDES.len() * 3));
    }

    let mut faces: Vec<Face> = Vec::new();
    for (level, stride) in scrfd::STRIDES.iter().enumerate() {
        let at = level * 3;
        let (score, bbox, keypoints) = match (maps.get(at), maps.get(at + 1), maps.get(at + 2)) {
            (Some(s), Some(b), Some(k)) => (s, b, k),
            _ => return Err(format!("stride {stride} is missing a map")),
        };
        let shape = shapes.get(at).copied().ok_or("a map with no shape")?;
        nms::decode(
            &Maps { score, bbox, keypoints, shape },
            *stride,
            nms::SCORE_THRESHOLD,
            &mut faces,
        )?;
    }
    nms::suppress(&mut faces, nms::IOU_THRESHOLD);
    nms::to_source(&mut faces, &fit, width, height);

    Ok(nms::flatten(&faces))
}

/// Both PP-OCRv5 networks and the dictionary between them. A separate handle type from
/// [`Handle`] because it owns two `Net`s, and separately destroyed for the same reason:
/// one `destroy` that guessed which kind of pointer it had been given would be a
/// type-confusion bug waiting for a caller to mix them up.
struct OcrHandle {
    det: Net,
    rec: Net,
    rec_batches: RecBatches,
    dictionary: Dictionary,
    pixels: Vec<i32>,
}

jni_fn! { /// `TextRecognizer`'s constructor: detection at a fixed square, recognition at a fixed
/// width, and the character table. Returns 0 on failure, having logged why.
///
/// Three assets rather than one because they are three files in the APK, and the dictionary
/// arrives as a `String` rather than bytes because Kotlin already has to decode it as UTF-8
/// to know it is text.
///
/// # Safety
///
/// Called only by the JVM, with a valid `env` and arrays it owns.
Java_com_vayunmathur_library_ml_MlNative_createPpocr -> jlong; (_class: JClass<'l>, detection: JByteArray<'l>, recognition: JByteArray<'l>, keys: JString<'l>) |env| {
    Ok(match build_ocr(env, detection, recognition, keys) {
        Ok(handle) => OCR_HANDLES.insert(handle),
        Err(e) => {
            log(&format!("ppocr is unavailable: {e}"));
            0
        }
    })
} }

fn build_ocr<'l>(
    env: &Env,
    detection: JByteArray<'l>,
    recognition: JByteArray<'l>,
    keys: JString<'l>,
) -> Result<OcrHandle, String> {
    let det_bytes = env
        .convert_byte_array(&detection)
        .map_err(|e| format!("cannot read the detection weights: {e}"))?;
    let rec_bytes = env
        .convert_byte_array(&recognition)
        .map_err(|e| format!("cannot read the recognition weights: {e}"))?;
    let text: String =
        keys.try_to_string(env).map_err(|e| format!("cannot read the dictionary: {e}"))?;
    let dictionary = Dictionary::parse(&text)?;

    let det_weights = Weights::parse(&det_bytes, graph::PPOCR_DET)?;
    let rec_weights = Weights::parse(&rec_bytes, graph::PPOCR_REC)?;
    let shared = context::shared()?;
    // Both at fixed shapes so each records its command buffer once; see `post::ocr`.
    let det_plan = ppocr_det::build(&det_weights, ppocr_det::LONG_SIDE, ppocr_det::LONG_SIDE)?;
    let rec_plan = ppocr_rec::build(&rec_weights, ocr::REC_WIDTH)?;
    Ok(OcrHandle {
        det: Net::new(shared.clone(), det_plan, &det_weights, PPOCR_DET)?,
        rec: Net::new(shared.clone(), rec_plan, &rec_weights, PPOCR_REC)?,
        rec_batches: RecBatches { shared, weights: rec_weights, nets: Vec::new() },
        dictionary,
        pixels: Vec::new(),
    })
}

include!("bridge_part1.rs");
include!("bridge_part2.rs");
include!("bridge_part3.rs");
include!("bridge_part4.rs");
include!("bridge_part5.rs");
include!("bridge_part6.rs");
include!("bridge_part7.rs");
include!("bridge_part8.rs");
include!("bridge_part9.rs");
include!("bridge_part10.rs");
include!("bridge_part11.rs");
include!("bridge_part12.rs");
include!("bridge_silero_vad.rs");
include!("bridge_zipformer.rs");
include!("bridge_eres2net.rs");
include!("bridge_palm.rs");
