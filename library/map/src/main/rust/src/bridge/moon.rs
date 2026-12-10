//! Body raster upload (maps-only non-Earth globes).
//!
//! Pure JNI entry points; the GPU work lives in `Renderer::set_moon_textures`
//! (upload path) and the Moon record branch (draw path).
use super::handle::handle_mut;
use super::log::log;
use crate::body_params::BodyParams;
use jni::objects::{JByteArray, JClass};
use jni::sys::{jfloat, jint, jlong};
use jni::EnvUnowned;
use jni_bridge::jni_direct;

/// Read a Java byte array into a fresh buffer of exactly `len` bytes.
fn read_array(env: &mut EnvUnowned, array: &JByteArray, len: usize) -> Option<Vec<u8>> {
    if array.is_null() {
        return None;
    }
    let mut buf = vec![0u8; len];
    env.with_env(|env| {
        let actual = match env.get_array_length(array) {
            Ok(n) if n >= 0 => n as usize,
            _ => return Ok::<bool, jni::errors::Error>(false),
        };
        if actual != len {
            return Ok(false);
        }
        Ok(env.get_byte_array_region(array, 0, bytemuck_cast(&mut buf)).is_ok())
    })
    .resolve::<jni::errors::LogErrorAndDefault>()
    .then_some(buf)
}

/// Reinterpret a `&mut [u8]` as `&mut [i8]` for the JNI byte-array read.
///
/// `get_byte_array_region` takes `&mut [i8]` (Java bytes are signed); the bit
/// pattern is what matters and the cast keeps it. Sound: `u8` and `i8` share
/// size and alignment, and the length is preserved.
fn bytemuck_cast(bytes: &mut [u8]) -> &mut [i8] {
    unsafe { std::slice::from_raw_parts_mut(bytes.as_mut_ptr() as *mut i8, bytes.len()) }
}

#[allow(clippy::too_many_arguments)]
fn upload_body(
    env: EnvUnowned,
    handle: jlong,
    color_rgba: JByteArray,
    width: jint,
    height: jint,
    dem_rg: JByteArray,
    dem_width: jint,
    dem_height: jint,
    params: BodyParams,
    ring_rgba: Option<(JByteArray, jint)>,
) {
    let Some(map) = handle_mut(handle) else {
        return;
    };
    let (width, height) = (width.max(0) as usize, height.max(0) as usize);
    let (dem_width, dem_height) = (dem_width.max(0) as usize, dem_height.max(0) as usize);
    if width == 0 || height == 0 || dem_width == 0 || dem_height == 0 {
        log("body textures: refusing a zero-sized upload");
        return;
    }
    if width.checked_mul(height).and_then(|n| n.checked_mul(4)).is_none()
        || dem_width.checked_mul(dem_height).and_then(|n| n.checked_mul(2)).is_none()
    {
        log("body textures: refusing an overflowing size");
        return;
    }
    let color_len = width * height * 4;
    let dem_len = dem_width * dem_height * 2;
    // Cap the crossing at the converted asset sizes (32MB + 4MB colour/DEM,
    // 4KB ring strip): anything larger is a caller bug, and the transient
    // allocation lands on the frame thread's host heap.
    if color_len > 64 * 1024 * 1024 || dem_len > 16 * 1024 * 1024 {
        log("body textures: refusing an oversized upload");
        return;
    }
    let mut env = env;
    let Some(color_buf) = read_array(&mut env, &color_rgba, color_len) else {
        log("body textures: colour array could not be read; leaving the body unchanged");
        return;
    };
    let Some(dem_buf) = read_array(&mut env, &dem_rg, dem_len) else {
        log("body textures: DEM array could not be read; leaving the body unchanged");
        return;
    };
    let ring = match ring_rgba {
        Some((array, ring_width)) if ring_width > 0 => {
            let Some(ring_len) = (ring_width as usize).checked_mul(4) else {
                log("body textures: refusing an overflowing ring strip");
                return;
            };
            if ring_len > 1024 * 1024 {
                log("body textures: refusing an oversized ring strip");
                return;
            }
            match read_array(&mut env, &array, ring_len) {
                Some(buf) => Some((buf, ring_width as u32)),
                None => {
                    log("body textures: ring array could not be read; leaving the body unchanged");
                    return;
                }
            }
        }
        _ => None,
    };
    if let Err(e) = map.renderer.set_moon_textures(
        &color_buf,
        width as u32,
        height as u32,
        &dem_buf,
        dem_width as u32,
        dem_height as u32,
        params,
        ring.as_ref().map(|(buf, w)| (buf.as_slice(), *w)),
    ) {
        log(&format!("body textures: upload failed: {e}"));
    }
}

/// Upload the Moon raster pair: the converted LROC color (RGBA8) and the
/// converted LDEM (RG8 packed uint16, see `analysis/convert_moon.py`).
///
/// Two bulk byte arrays plus their dimensions — the same convention as the
/// marker/route pushes: one crossing, no per-pixel traffic. The renderer copies
/// them to GPU textures (replacing any previous pair, retiring the old images
/// through the frames-in-flight grace queue); unreadable arrays leave the
/// previous pair unchanged rather than blanking the Moon.
#[no_mangle]
pub extern "system" fn Java_com_vayunmathur_library_map_MapNative_setMoonTextures<'l>(
    env: EnvUnowned<'l>,
    _class: JClass<'l>,
    handle: jlong,
    color_rgba: JByteArray<'l>,
    width: jint,
    height: jint,
    dem_rg: JByteArray<'l>,
    dem_width: jint,
    dem_height: jint,
) {
    upload_body(
        env,
        handle,
        color_rgba,
        width,
        height,
        dem_rg,
        dem_width,
        dem_height,
        BodyParams::MOON,
        None,
    );
}

/// Upload any non-Earth body's raster set: colour + packed DEM (1x1 dummy for
/// DEM-less bodies), the DEM packing and relief, and an optional ring strip.
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_vayunmathur_library_map_MapNative_setBodyTextures<'l>(
    env: EnvUnowned<'l>,
    _class: JClass<'l>,
    handle: jlong,
    color_rgba: JByteArray<'l>,
    width: jint,
    height: jint,
    dem_rg: JByteArray<'l>,
    dem_width: jint,
    dem_height: jint,
    dem_offset: jfloat,
    dem_unit_metres: jfloat,
    relief: jfloat,
    ring_rgba: JByteArray<'l>,
    ring_width: jint,
    ring_inner: jfloat,
    ring_outer: jfloat,
    ring_opacity: jfloat,
) {
    let params =
        BodyParams { dem_offset, dem_unit_metres, relief, ring_inner, ring_outer, ring_opacity };
    let ring = if ring_width > 0 { Some((ring_rgba, ring_width)) } else { None };
    upload_body(
        env, handle, color_rgba, width, height, dem_rg, dem_width, dem_height, params, ring,
    );
}

jni_direct! { /// Drop the body raster set (~40 MB of GPU images) when the host leaves the body; a later
/// upload pushes it again.
Java_com_vayunmathur_library_map_MapNative_clearMoonTextures; (_class: JClass<'l>, handle: jlong) {
    if let Some(map) = handle_mut(handle) {
        map.renderer.clear_moon_textures();
    }
} }
