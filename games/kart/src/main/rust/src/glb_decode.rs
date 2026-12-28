//! glTF 2.0 JSON schema structs and binary buffer-view / accessor readers for [`crate::glb_loader`].

use serde::Deserialize;
use std::collections::HashMap;

#[derive(Deserialize, Default)]
pub(crate) struct GltfDoc {
    #[serde(default)]
    pub nodes: Vec<GltfNode>,
    #[serde(default)]
    pub meshes: Vec<GltfMesh>,
    #[serde(default)]
    pub accessors: Vec<GltfAccessor>,
    #[serde(default, rename = "bufferViews")]
    pub buffer_views: Vec<GltfBufferView>,
    #[serde(default)]
    pub materials: Vec<GltfMaterial>,
    #[serde(default)]
    pub textures: Vec<GltfTexture>,
    #[serde(default)]
    pub images: Vec<GltfImage>,
}

#[derive(Deserialize, Default)]
pub(crate) struct GltfNode {
    pub name: Option<String>,
    pub mesh: Option<usize>,
    #[serde(default)]
    pub children: Vec<usize>,
    pub matrix: Option<[f32; 16]>,
    pub translation: Option<[f32; 3]>,
    pub rotation: Option<[f32; 4]>,
    pub scale: Option<[f32; 3]>,
}

#[derive(Deserialize, Default)]
pub(crate) struct GltfMesh {
    pub name: Option<String>,
    #[serde(default)]
    pub primitives: Vec<GltfPrimitive>,
}

#[derive(Deserialize, Default)]
pub(crate) struct GltfPrimitive {
    #[serde(default)]
    pub attributes: HashMap<String, usize>,
    pub indices: Option<usize>,
    pub material: Option<usize>,
    pub mode: Option<u32>,
}

#[derive(Deserialize, Default)]
pub(crate) struct GltfAccessor {
    #[serde(rename = "bufferView")]
    pub buffer_view: Option<usize>,
    #[serde(default, rename = "byteOffset")]
    pub byte_offset: usize,
    #[serde(rename = "componentType")]
    pub component_type: u32,
    pub count: usize,
    #[serde(rename = "type")]
    pub kind: String,
}

#[derive(Deserialize, Default)]
pub(crate) struct GltfBufferView {
    #[serde(default, rename = "byteOffset")]
    pub byte_offset: usize,
    #[serde(rename = "byteLength")]
    pub byte_length: usize,
    #[serde(rename = "byteStride")]
    pub byte_stride: Option<usize>,
}

#[derive(Deserialize, Default)]
pub(crate) struct GltfMaterial {
    pub name: Option<String>,
    #[serde(rename = "pbrMetallicRoughness")]
    pub pbr_metallic_roughness: Option<GltfPbr>,
    #[serde(rename = "emissiveFactor")]
    pub emissive_factor: Option<[f32; 3]>,
}

#[derive(Deserialize, Default)]
pub(crate) struct GltfPbr {
    #[serde(rename = "baseColorFactor")]
    pub base_color_factor: Option<[f32; 4]>,
    #[serde(rename = "metallicFactor")]
    pub metallic_factor: Option<f32>,
    #[serde(rename = "roughnessFactor")]
    pub roughness_factor: Option<f32>,
    #[serde(rename = "baseColorTexture")]
    pub base_color_texture: Option<GltfTexInfo>,
}

#[derive(Deserialize, Default)]
pub(crate) struct GltfTexInfo {
    pub index: usize,
}

#[derive(Deserialize, Default)]
pub(crate) struct GltfTexture {
    pub source: Option<usize>,
}

#[derive(Deserialize, Default)]
pub(crate) struct GltfImage {
    #[serde(rename = "bufferView")]
    pub buffer_view: Option<usize>,
    #[serde(rename = "mimeType")]
    pub mime_type: Option<String>,
}

pub(crate) fn accessor_slice<'a>(
    doc: &GltfDoc,
    bin: &'a [u8],
    acc_idx: usize,
    elem_size: usize,
) -> Result<(&'a [u8], usize, usize, u32, String), String> {
    let acc = doc.accessors.get(acc_idx).ok_or("accessor out of bounds")?;
    let bv_idx = acc.buffer_view.ok_or("sparse accessors not supported")?;
    let bv = doc.buffer_views.get(bv_idx).ok_or("bufferView out of bounds")?;
    let stride = bv.byte_stride.unwrap_or(elem_size).max(elem_size);
    let start = bv.byte_offset.checked_add(acc.byte_offset).ok_or("accessor offset overflow")?;
    let span = if acc.count == 0 {
        0
    } else {
        (acc.count - 1)
            .checked_mul(stride)
            .and_then(|s| s.checked_add(elem_size))
            .ok_or("accessor byte span overflow")?
    };
    let end = start.checked_add(span).ok_or("accessor end overflow")?;
    if end > bin.len() || acc.byte_offset.saturating_add(span) > bv.byte_length {
        return Err("accessor data out of bounds".into());
    }
    Ok((&bin[start..end], acc.count, stride, acc.component_type, acc.kind.clone()))
}

pub(crate) fn read_vec3_f32(
    doc: &GltfDoc,
    bin: &[u8],
    acc_idx: usize,
) -> Result<Vec<[f32; 3]>, String> {
    let (data, count, stride, ctype, kind) = accessor_slice(doc, bin, acc_idx, 12)?;
    if ctype != 5126 || kind != "VEC3" {
        return Err(format!("expected VEC3 f32, got {kind}/{ctype}"));
    }
    let mut out = Vec::with_capacity(count);
    for i in 0..count {
        let o = i * stride;
        out.push([read_f32_le(data, o)?, read_f32_le(data, o + 4)?, read_f32_le(data, o + 8)?]);
    }
    Ok(out)
}

pub(crate) fn read_vec2_f32(
    doc: &GltfDoc,
    bin: &[u8],
    acc_idx: usize,
) -> Result<Vec<[f32; 2]>, String> {
    let acc = doc.accessors.get(acc_idx).ok_or("uv accessor OOB")?;
    let elem = match acc.component_type {
        5126 => 8,
        5123 => 4,
        5121 => 2,
        other => return Err(format!("unsupported UV componentType {other}")),
    };
    let (data, count, stride, ctype, kind) = accessor_slice(doc, bin, acc_idx, elem)?;
    if kind != "VEC2" {
        return Err(format!("expected VEC2 UV, got {kind}"));
    }
    let mut out = Vec::with_capacity(count);
    for i in 0..count {
        let o = i * stride;
        let uv = match ctype {
            5126 => [read_f32_le(data, o)?, read_f32_le(data, o + 4)?],
            5123 => {
                [read_u16_le(data, o)? as f32 / 65535.0, read_u16_le(data, o + 2)? as f32 / 65535.0]
            }
            _ => [data[o] as f32 / 255.0, data[o + 1] as f32 / 255.0],
        };
        out.push(uv);
    }
    Ok(out)
}

pub(crate) fn read_color_rgba(
    doc: &GltfDoc,
    bin: &[u8],
    acc_idx: usize,
) -> Result<Vec<[f32; 4]>, String> {
    let acc = doc.accessors.get(acc_idx).ok_or("color accessor OOB")?;
    let comps: usize = match acc.kind.as_str() {
        "VEC3" => 3,
        "VEC4" => 4,
        other => return Err(format!("unsupported COLOR_0 type {other}")),
    };
    let csize: usize = match acc.component_type {
        5126 => 4,
        5123 => 2,
        5121 => 1,
        other => return Err(format!("unsupported COLOR_0 componentType {other}")),
    };
    let (data, count, stride, ctype, _) = accessor_slice(doc, bin, acc_idx, comps * csize)?;
    let mut out = Vec::with_capacity(count);
    for i in 0..count {
        let o = i * stride;
        let mut rgba = [1.0f32; 4];
        for (c, slot) in rgba.iter_mut().take(comps).enumerate() {
            let co = o + c * csize;
            *slot = match ctype {
                5126 => read_f32_le(data, co)?,
                5123 => read_u16_le(data, co)? as f32 / 65535.0,
                _ => data[co] as f32 / 255.0,
            };
        }
        out.push(rgba);
    }
    Ok(out)
}

pub(crate) fn read_indices(doc: &GltfDoc, bin: &[u8], acc_idx: usize) -> Result<Vec<u32>, String> {
    let acc = doc.accessors.get(acc_idx).ok_or("index accessor OOB")?;
    let elem = match acc.component_type {
        5121 => 1,
        5123 => 2,
        5125 => 4,
        other => return Err(format!("unsupported index componentType {other}")),
    };
    let (data, count, stride, ctype, kind) = accessor_slice(doc, bin, acc_idx, elem)?;
    if kind != "SCALAR" {
        return Err(format!("expected SCALAR indices, got {kind}"));
    }
    let mut out = Vec::with_capacity(count);
    for i in 0..count {
        let o = i * stride;
        let v = match ctype {
            5121 => data[o] as u32,
            5123 => read_u16_le(data, o)? as u32,
            _ => read_u32_le(data, o)?,
        };
        out.push(v);
    }
    Ok(out)
}

pub(crate) fn read_u16_le(b: &[u8], o: usize) -> Result<u16, String> {
    let s = b.get(o..o + 2).ok_or("u16 read OOB")?;
    Ok(u16::from_le_bytes([s[0], s[1]]))
}

pub(crate) fn read_u32_le(b: &[u8], o: usize) -> Result<u32, String> {
    let s = b.get(o..o + 4).ok_or("u32 read OOB")?;
    Ok(u32::from_le_bytes([s[0], s[1], s[2], s[3]]))
}

pub(crate) fn read_f32_le(b: &[u8], o: usize) -> Result<f32, String> {
    let s = b.get(o..o + 4).ok_or("f32 read OOB")?;
    Ok(f32::from_le_bytes([s[0], s[1], s[2], s[3]]))
}
