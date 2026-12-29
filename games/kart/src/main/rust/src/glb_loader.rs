//! Pure-Rust glTF 2.0 binary (`.glb`) asset loader and global runtime registry.
//!
//! Zero external glTF crate dependencies (`serde_json` + `glam` only, keeping
//! `Cargo.lock` untouched). Supports multi-node hierarchies with local/world
//! transforms, smooth vertex normals, `TEXCOORD_0`, `COLOR_0`, indexed
//! `u8`/`u16`/`u32` triangles, PBR material factors, and embedded baseColor
//! texture buffer views.

use crate::glb_decode::{
    read_color_rgba, read_indices, read_u32_le, read_vec2_f32, read_vec3_f32, GltfDoc, GltfImage,
    GltfMaterial, GltfNode, GltfPrimitive,
};
use glam::{Mat4, Quat, Vec3};
use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};

/// Magic header for glTF 2.0 binary containers (`"glTF"`).
pub const GLB_MAGIC: u32 = 0x4654_6C67;
/// Chunk type for JSON (`"JSON"`).
pub const CHUNK_JSON: u32 = 0x4E4F_534A;
/// Chunk type for binary buffer (`"BIN\0"`).
pub const CHUNK_BIN: u32 = 0x004E_4942;

/// An embedded baseColor image extracted from a `.glb` buffer view.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct GlbEmbeddedTexture {
    /// Image MIME type (e.g. `"image/png"`, `"image/jpeg"`).
    pub mime_type: String,
    /// Raw compressed image bytes from the BIN chunk.
    pub bytes: Vec<u8>,
    /// Parsed pixel width (available for PNG images via IHDR).
    pub width: Option<u32>,
    /// Parsed pixel height (available for PNG images via IHDR).
    pub height: Option<u32>,
}

/// PBR metallic-roughness material properties parsed from a `.glb` primitive.
#[derive(Debug, Clone, PartialEq)]
pub struct GlbMaterial {
    /// Material name (or `"default"`).
    pub name: String,
    /// Base color RGBA multiplier.
    pub base_color_factor: [f32; 4],
    /// Metallic factor in `[0, 1]`.
    pub metallic_factor: f32,
    /// Roughness factor in `[0, 1]`.
    pub roughness_factor: f32,
    /// Emissive RGB factor.
    pub emissive_factor: [f32; 3],
    /// Optional embedded baseColor texture from the GLB BIN chunk.
    pub base_color_texture: Option<GlbEmbeddedTexture>,
}

impl Default for GlbMaterial {
    fn default() -> Self {
        Self {
            name: "default".into(),
            base_color_factor: [1.0, 1.0, 1.0, 1.0],
            metallic_factor: 0.0,
            roughness_factor: 0.55,
            emissive_factor: [0.0, 0.0, 0.0],
            base_color_texture: None,
        }
    }
}

/// One parsed glTF vertex in node-local coordinates.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct GlbVertex {
    /// Node-local position.
    pub pos: [f32; 3],
    /// Unit smooth normal.
    pub normal: [f32; 3],
    /// Primary texture coordinates (`TEXCOORD_0`).
    pub uv: [f32; 2],
    /// Vertex color RGBA (`COLOR_0`, defaults to white).
    pub color: [f32; 4],
}

/// One named sub-mesh node inside a `.glb` hierarchy (e.g. `chassis`, `wheel_FL`, `head`).
#[derive(Debug, Clone)]
pub struct GlbSubMesh {
    /// Node name (used for independent animation: wheels, propeller, glider, head).
    pub name: String,
    /// Node index in the glTF document.
    pub node_index: usize,
    /// Optional parent node index in the glTF document.
    pub parent_index: Option<usize>,
    /// Local transform matrix (`matrix` or `T * R * S`).
    pub local_transform: Mat4,
    /// Accumulated bind-pose transform from root to this node.
    pub world_transform: Mat4,
    /// Node-local vertices.
    pub vertices: Vec<GlbVertex>,
    /// Triangle index list (`indices.len() % 3 == 0`).
    pub indices: Vec<u32>,
    /// PBR material for this sub-mesh.
    pub material: GlbMaterial,
}

/// Metadata for one node in a parsed `.glb` scene graph (supports hierarchical animation).
#[derive(Debug, Clone)]
pub struct GlbNodeInfo {
    /// Logical node name (e.g. `"torso"`, `"head"`, `"arm_L"`, `"steering_wheel"`).
    pub name: String,
    /// Optional parent node index inside [`GlbModel::nodes`].
    pub parent_index: Option<usize>,
    /// Bind-pose local transform matrix (`matrix` or `T * R * S`).
    pub local_transform: Mat4,
}

/// A parsed multi-node `.glb` model asset ready for runtime instancing.
#[derive(Debug, Clone)]
pub struct GlbModel {
    /// Logical asset key (e.g. `"kado"`, `"kart_classic"`).
    pub name: String,
    /// Full scene-graph node table in glTF node-index order (for hierarchical runtime animation).
    pub nodes: Vec<GlbNodeInfo>,
    /// All mesh-bearing nodes in hierarchy order.
    pub sub_meshes: Vec<GlbSubMesh>,
}

impl GlbModel {
    /// Find a sub-mesh by exact node name (or multi-primitive prefix `"{node_name}_0"`).
    pub fn find_node(&self, node_name: &str) -> Option<&GlbSubMesh> {
        self.sub_meshes.iter().find(|n| {
            n.name == node_name
                || n.name.strip_prefix(node_name).is_some_and(|rest| {
                    rest.starts_with('_') && rest[1..].chars().all(|c| c.is_ascii_digit())
                })
        })
    }

    /// True when the scene graph contains a node named `node_name` (exact match).
    pub fn has_node(&self, node_name: &str) -> bool {
        self.nodes.iter().any(|n| n.name == node_name) || self.find_node(node_name).is_some()
    }

    /// Total triangle count across all sub-meshes.
    pub fn triangle_count(&self) -> usize {
        self.sub_meshes.iter().map(|s| s.indices.len() / 3).sum()
    }
}

/// Global thread-safe registry of loaded `.glb` models keyed by normalized stem name.
static GLB_REGISTRY: OnceLock<Mutex<HashMap<String, GlbModel>>> = OnceLock::new();

fn registry_lock() -> &'static Mutex<HashMap<String, GlbModel>> {
    GLB_REGISTRY.get_or_init(|| Mutex::new(HashMap::new()))
}

/// Normalize an asset file path/name (`"models/kado.glb"` → `"kado"`).
pub fn normalize_asset_key(raw: &str) -> String {
    let base = raw.rsplit('/').next().unwrap_or(raw);
    let stem = base.strip_suffix(".glb").or_else(|| base.strip_suffix(".GLB")).unwrap_or(base);
    stem.trim().to_ascii_lowercase()
}

/// Parse and register a `.glb` model in the global asset store.
pub fn register_glb_bytes(name: &str, bytes: &[u8]) -> Result<usize, String> {
    let key = normalize_asset_key(name);
    if key.is_empty() {
        return Err("empty glb asset name".into());
    }
    let model = parse_glb(&key, bytes)?;
    let tri_count = model.triangle_count();
    let Ok(mut map) = registry_lock().lock() else {
        return Err("glb registry lock poisoned".into());
    };
    let _ = map.insert(key, model);
    Ok(tri_count)
}

/// Run `f` on a registered `.glb` model if present (avoids cloning vertex buffers per frame).
pub fn with_registered_glb<F, R>(key: &str, f: F) -> Option<R>
where
    F: FnOnce(&GlbModel) -> R,
{
    let norm = normalize_asset_key(key);
    let guard = registry_lock().lock().ok()?;
    let model = guard.get(&norm)?;
    Some(f(model))
}

/// Number of `.glb` assets currently registered.
pub fn registered_glb_count() -> usize {
    registry_lock().lock().map(|g| g.len()).unwrap_or(0)
}

/// Clear all registered `.glb` models (used by tests and teardown).
pub fn clear_glb_registry() {
    if let Ok(mut guard) = registry_lock().lock() {
        guard.clear();
    }
}

/// Parse a binary glTF 2.0 (`.glb`) buffer into a multi-node [`GlbModel`].
pub fn parse_glb(name: &str, bytes: &[u8]) -> Result<GlbModel, String> {
    if bytes.len() < 20 {
        return Err("glb too short for header".into());
    }
    let magic = read_u32_le(bytes, 0)?;
    if magic != GLB_MAGIC {
        return Err(format!("invalid glb magic 0x{magic:08x}"));
    }
    let version = read_u32_le(bytes, 4)?;
    if version != 2 {
        return Err(format!("unsupported glb version {version}"));
    }
    let total_len = read_u32_le(bytes, 8)? as usize;
    if total_len < 20 || total_len > bytes.len() {
        return Err(format!("glb length {total_len} out of bounds ({})", bytes.len()));
    }

    let mut cursor = 12usize;
    let mut json_slice: Option<&[u8]> = None;
    let mut bin_slice: &[u8] = &[];
    while cursor + 8 <= total_len {
        let chunk_len = read_u32_le(bytes, cursor)? as usize;
        let chunk_type = read_u32_le(bytes, cursor + 4)?;
        let data_start = cursor + 8;
        let data_end = data_start.checked_add(chunk_len).ok_or("chunk overflow")?;
        if data_end > total_len {
            return Err("glb chunk truncated".into());
        }
        let payload = &bytes[data_start..data_end];
        if chunk_type == CHUNK_JSON && json_slice.is_none() {
            json_slice = Some(payload);
        } else if chunk_type == CHUNK_BIN && bin_slice.is_empty() {
            bin_slice = payload;
        }
        cursor = data_end;
    }

    let json_bytes = json_slice.ok_or("glb missing JSON chunk")?;
    let doc: GltfDoc =
        serde_json::from_slice(json_bytes).map_err(|e| format!("glb json parse: {e}"))?;

    let node_count = doc.nodes.len();
    let mut parents: Vec<Option<usize>> = vec![None; node_count];
    for (idx, node) in doc.nodes.iter().enumerate() {
        for &child in &node.children {
            if let Some(slot) = parents.get_mut(child) {
                *slot = Some(idx);
            }
        }
    }
    let locals: Vec<Mat4> = doc.nodes.iter().map(node_local_matrix).collect();
    let worlds: Vec<Mat4> =
        (0..node_count).map(|idx| compute_world_matrix(idx, &parents, &locals)).collect();
    let nodes: Vec<GlbNodeInfo> = doc
        .nodes
        .iter()
        .enumerate()
        .map(|(idx, node)| GlbNodeInfo {
            name: node
                .name
                .as_deref()
                .filter(|s| !s.is_empty())
                .map(str::to_string)
                .unwrap_or_else(|| format!("node_{idx}")),
            parent_index: parents[idx],
            local_transform: locals[idx],
        })
        .collect();

    let mut sub_meshes = Vec::new();
    for (node_idx, node) in doc.nodes.iter().enumerate() {
        let Some(mesh_idx) = node.mesh else {
            continue;
        };
        let mesh = doc.meshes.get(mesh_idx).ok_or("node mesh index out of bounds")?;
        let base_name = node
            .name
            .as_deref()
            .or(mesh.name.as_deref())
            .filter(|s| !s.is_empty())
            .map(str::to_string)
            .unwrap_or_else(|| format!("node_{node_idx}"));
        for (prim_idx, prim) in mesh.primitives.iter().enumerate() {
            let (vertices, indices) = parse_primitive(&doc, bin_slice, prim)?;
            if indices.is_empty() {
                continue;
            }
            let material = prim
                .material
                .and_then(|mi| doc.materials.get(mi))
                .map(|m| parse_material(&doc, bin_slice, m))
                .unwrap_or_default();
            let sub_name = if mesh.primitives.len() == 1 {
                base_name.clone()
            } else {
                format!("{base_name}_{prim_idx}")
            };
            sub_meshes.push(GlbSubMesh {
                name: sub_name,
                node_index: node_idx,
                parent_index: parents[node_idx],
                local_transform: locals[node_idx],
                world_transform: worlds[node_idx],
                vertices,
                indices,
                material,
            });
        }
    }
    if sub_meshes.is_empty() {
        return Err("glb contains no drawable mesh primitives".into());
    }
    Ok(GlbModel { name: name.to_string(), nodes, sub_meshes })
}

fn node_local_matrix(node: &GltfNode) -> Mat4 {
    if let Some(m) = node.matrix {
        return Mat4::from_cols_array(&m);
    }
    let t = Vec3::from_array(node.translation.unwrap_or([0.0, 0.0, 0.0]));
    let r = node
        .rotation
        .map(|q| Quat::from_xyzw(q[0], q[1], q[2], q[3]).normalize())
        .unwrap_or(Quat::IDENTITY);
    let s = Vec3::from_array(node.scale.unwrap_or([1.0, 1.0, 1.0]));
    Mat4::from_scale_rotation_translation(s, r, t)
}

fn compute_world_matrix(mut idx: usize, parents: &[Option<usize>], locals: &[Mat4]) -> Mat4 {
    let mut chain = Vec::new();
    for _ in 0..parents.len().max(1) {
        if let Some(&m) = locals.get(idx) {
            chain.push(m);
        }
        match parents.get(idx).copied().flatten() {
            Some(p) if p != idx => idx = p,
            _ => break,
        }
    }
    let mut acc = Mat4::IDENTITY;
    for m in chain.into_iter().rev() {
        acc *= m;
    }
    acc
}

fn parse_material(doc: &GltfDoc, bin: &[u8], mat: &GltfMaterial) -> GlbMaterial {
    let pbr = mat.pbr_metallic_roughness.as_ref();
    let base_color_factor = pbr.and_then(|p| p.base_color_factor).unwrap_or([1.0, 1.0, 1.0, 1.0]);
    let metallic_factor = pbr.and_then(|p| p.metallic_factor).unwrap_or(1.0).clamp(0.0, 1.0);
    let roughness_factor = pbr.and_then(|p| p.roughness_factor).unwrap_or(1.0).clamp(0.0, 1.0);
    let emissive_factor = mat.emissive_factor.unwrap_or([0.0, 0.0, 0.0]);
    let base_color_texture = pbr
        .and_then(|p| p.base_color_texture.as_ref())
        .and_then(|ti| doc.textures.get(ti.index))
        .and_then(|tex| tex.source)
        .and_then(|src| doc.images.get(src))
        .and_then(|img| extract_embedded_texture(doc, bin, img));
    GlbMaterial {
        name: mat.name.clone().unwrap_or_else(|| "material".into()),
        base_color_factor,
        metallic_factor,
        roughness_factor,
        emissive_factor,
        base_color_texture,
    }
}

fn extract_embedded_texture(
    doc: &GltfDoc,
    bin: &[u8],
    img: &GltfImage,
) -> Option<GlbEmbeddedTexture> {
    let bv = doc.buffer_views.get(img.buffer_view?)?;
    let end = bv.byte_offset.checked_add(bv.byte_length)?;
    let slice = bin.get(bv.byte_offset..end)?;
    let (width, height) = parse_image_dimensions(slice);
    Some(GlbEmbeddedTexture {
        mime_type: img.mime_type.clone().unwrap_or_else(|| "image/png".into()),
        bytes: slice.to_vec(),
        width,
        height,
    })
}

fn parse_image_dimensions(bytes: &[u8]) -> (Option<u32>, Option<u32>) {
    const PNG_SIG: &[u8; 8] = b"\x89PNG\r\n\x1a\n";
    if bytes.len() >= 24 && &bytes[0..8] == PNG_SIG && &bytes[12..16] == b"IHDR" {
        let w = u32::from_be_bytes([bytes[16], bytes[17], bytes[18], bytes[19]]);
        let h = u32::from_be_bytes([bytes[20], bytes[21], bytes[22], bytes[23]]);
        return (Some(w), Some(h));
    }
    // JPEG SOF0/SOF1/SOF2 header scan for width/height.
    if bytes.len() >= 4 && bytes[0] == 0xFF && bytes[1] == 0xD8 {
        let mut i = 2usize;
        while i + 9 < bytes.len() {
            if bytes[i] != 0xFF {
                break;
            }
            let marker = bytes[i + 1];
            i += 2;
            if marker == 0xD9 || marker == 0xDA {
                break;
            }
            if i + 2 > bytes.len() {
                break;
            }
            let seg_len = u16::from_be_bytes([bytes[i], bytes[i + 1]]) as usize;
            if matches!(marker, 0xC0..=0xC2) && i + 7 < bytes.len() {
                let h = u16::from_be_bytes([bytes[i + 3], bytes[i + 4]]) as u32;
                let w = u16::from_be_bytes([bytes[i + 5], bytes[i + 6]]) as u32;
                return (Some(w), Some(h));
            }
            if seg_len < 2 {
                break;
            }
            i += seg_len;
        }
    }
    (None, None)
}

fn parse_primitive(
    doc: &GltfDoc,
    bin: &[u8],
    prim: &GltfPrimitive,
) -> Result<(Vec<GlbVertex>, Vec<u32>), String> {
    // Only triangle lists (mode 4 or omitted) are supported.
    if prim.mode.unwrap_or(4) != 4 {
        return Err(format!("unsupported primitive mode {:?}", prim.mode));
    }
    let pos_idx = *prim.attributes.get("POSITION").ok_or("primitive missing POSITION")?;
    let positions = read_vec3_f32(doc, bin, pos_idx)?;
    if positions.is_empty() {
        return Err("primitive has zero positions".into());
    }
    let indices = match prim.indices {
        Some(idx_acc) => read_indices(doc, bin, idx_acc)?,
        None => (0..positions.len() as u32).collect(),
    };
    if indices.len() % 3 != 0 {
        return Err("primitive index count not a multiple of 3".into());
    }
    if indices.iter().any(|&i| (i as usize) >= positions.len()) {
        return Err("primitive vertex index out of bounds".into());
    }

    let normals = match prim.attributes.get("NORMAL") {
        Some(&n_idx) => read_vec3_f32(doc, bin, n_idx)?,
        None => compute_smooth_normals(&positions, &indices),
    };
    let uvs = match prim.attributes.get("TEXCOORD_0") {
        Some(&u_idx) => read_vec2_f32(doc, bin, u_idx)?,
        None => vec![[0.0, 0.0]; positions.len()],
    };
    let colors = match prim.attributes.get("COLOR_0") {
        Some(&c_idx) => read_color_rgba(doc, bin, c_idx)?,
        None => vec![[1.0, 1.0, 1.0, 1.0]; positions.len()],
    };

    let mut vertices = Vec::with_capacity(positions.len());
    for (i, &pos) in positions.iter().enumerate() {
        let raw_n = normals.get(i).copied().unwrap_or([0.0, 1.0, 0.0]);
        let n = Vec3::from_array(raw_n).try_normalize().unwrap_or(Vec3::Y).to_array();
        vertices.push(GlbVertex {
            pos,
            normal: n,
            uv: uvs.get(i).copied().unwrap_or([0.0, 0.0]),
            color: colors.get(i).copied().unwrap_or([1.0, 1.0, 1.0, 1.0]),
        });
    }
    Ok((vertices, indices))
}

fn compute_smooth_normals(positions: &[[f32; 3]], indices: &[u32]) -> Vec<[f32; 3]> {
    let mut acc = vec![Vec3::ZERO; positions.len()];
    for tri in indices.chunks_exact(3) {
        let (i0, i1, i2) = (tri[0] as usize, tri[1] as usize, tri[2] as usize);
        let p0 = Vec3::from_array(positions[i0]);
        let p1 = Vec3::from_array(positions[i1]);
        let p2 = Vec3::from_array(positions[i2]);
        let fnrm = (p1 - p0).cross(p2 - p0);
        acc[i0] += fnrm;
        acc[i1] += fnrm;
        acc[i2] += fnrm;
    }
    acc.into_iter().map(|n| n.try_normalize().unwrap_or(Vec3::Y).to_array()).collect()
}

#[cfg(test)]
#[path = "glb_loader_tests.rs"]
mod glb_loader_tests;
