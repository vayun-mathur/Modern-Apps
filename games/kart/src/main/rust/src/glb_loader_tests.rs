//! Unit tests for the pure-Rust glTF 2.0 `.glb` loader and registry.

use super::*;

/// Construct a valid multi-node `.glb` binary in memory with smooth normals,
/// UV0, COLOR_0, u16 + u32 indices, hierarchical transforms, PBR factors, and
/// an embedded PNG texture buffer view.
fn build_test_glb() -> Vec<u8> {
    let mut bin: Vec<u8> = Vec::new();
    // 0: positions (3 verts)
    let pos_off = bin.len();
    for p in [[0.0f32, 0.0, 0.0], [1.0, 0.0, 0.0], [0.5, 1.0, 0.0]] {
        for f in p {
            bin.extend_from_slice(&f.to_le_bytes());
        }
    }
    let pos_len = bin.len() - pos_off;

    // 1: normals (3 verts)
    let nrm_off = bin.len();
    for n in [[0.0f32, 0.0, 1.0], [0.0, 0.0, 1.0], [0.0, 0.0, 1.0]] {
        for f in n {
            bin.extend_from_slice(&f.to_le_bytes());
        }
    }
    let nrm_len = bin.len() - nrm_off;

    // 2: uv0 (3 verts)
    let uv_off = bin.len();
    for uv in [[0.0f32, 0.0], [1.0, 0.0], [0.5, 1.0]] {
        for f in uv {
            bin.extend_from_slice(&f.to_le_bytes());
        }
    }
    let uv_len = bin.len() - uv_off;

    // 3: color0 (3 verts, VEC4 f32)
    let col_off = bin.len();
    for c in [[1.0f32, 0.2, 0.1, 1.0], [0.2, 1.0, 0.1, 1.0], [0.1, 0.2, 1.0, 1.0]] {
        for f in c {
            bin.extend_from_slice(&f.to_le_bytes());
        }
    }
    let col_len = bin.len() - col_off;

    // 4: u16 indices (3 entries, padded to 4-byte boundary)
    let idx16_off = bin.len();
    for i in [0u16, 1, 2] {
        bin.extend_from_slice(&i.to_le_bytes());
    }
    let idx16_len = bin.len() - idx16_off;
    while bin.len() % 4 != 0 {
        bin.push(0);
    }

    // 5: u32 indices (3 entries)
    let idx32_off = bin.len();
    for i in [0u32, 1, 2] {
        bin.extend_from_slice(&i.to_le_bytes());
    }
    let idx32_len = bin.len() - idx32_off;

    // 6: minimal PNG header with 16x8 IHDR
    let png_off = bin.len();
    bin.extend_from_slice(b"\x89PNG\r\n\x1a\n");
    bin.extend_from_slice(&13u32.to_be_bytes());
    bin.extend_from_slice(b"IHDR");
    bin.extend_from_slice(&16u32.to_be_bytes());
    bin.extend_from_slice(&8u32.to_be_bytes());
    bin.extend_from_slice(&[8, 6, 0, 0, 0, 0, 0, 0, 0]);
    let png_len = bin.len() - png_off;
    while bin.len() % 4 != 0 {
        bin.push(0);
    }

    let json = format!(
        r#"{{
          "asset": {{ "version": "2.0" }},
          "nodes": [
            {{ "name": "chassis", "mesh": 0, "translation": [0.0, 0.5, 0.0], "children": [1] }},
            {{ "name": "wheel_FL", "mesh": 1, "translation": [-0.9, -0.2, 0.8] }}
          ],
          "meshes": [
            {{
              "name": "chassis_mesh",
              "primitives": [{{
                "attributes": {{ "POSITION": 0, "NORMAL": 1, "TEXCOORD_0": 2, "COLOR_0": 3 }},
                "indices": 4,
                "material": 0
              }}]
            }},
            {{
              "name": "wheel_mesh",
              "primitives": [{{
                "attributes": {{ "POSITION": 0, "TEXCOORD_0": 2 }},
                "indices": 5,
                "material": 1
              }}]
            }}
          ],
          "materials": [
            {{
              "name": "paint_clearcoat",
              "pbrMetallicRoughness": {{
                "baseColorFactor": [0.9, 0.15, 0.15, 1.0],
                "metallicFactor": 0.75,
                "roughnessFactor": 0.22,
                "baseColorTexture": {{ "index": 0 }}
              }},
              "emissiveFactor": [0.05, 0.02, 0.0]
            }},
            {{
              "name": "glow_rim",
              "pbrMetallicRoughness": {{
                "baseColorFactor": [0.15, 0.88, 1.0, 1.0],
                "metallicFactor": 0.1,
                "roughnessFactor": 0.4
              }},
              "emissiveFactor": [0.1, 0.7, 0.9]
            }}
          ],
          "textures": [{{ "source": 0 }}],
          "images": [{{ "bufferView": 6, "mimeType": "image/png" }}],
          "bufferViews": [
            {{ "buffer": 0, "byteOffset": {pos_off}, "byteLength": {pos_len} }},
            {{ "buffer": 0, "byteOffset": {nrm_off}, "byteLength": {nrm_len} }},
            {{ "buffer": 0, "byteOffset": {uv_off}, "byteLength": {uv_len} }},
            {{ "buffer": 0, "byteOffset": {col_off}, "byteLength": {col_len} }},
            {{ "buffer": 0, "byteOffset": {idx16_off}, "byteLength": {idx16_len} }},
            {{ "buffer": 0, "byteOffset": {idx32_off}, "byteLength": {idx32_len} }},
            {{ "buffer": 0, "byteOffset": {png_off}, "byteLength": {png_len} }}
          ],
          "accessors": [
            {{ "bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3" }},
            {{ "bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC3" }},
            {{ "bufferView": 2, "componentType": 5126, "count": 3, "type": "VEC2" }},
            {{ "bufferView": 3, "componentType": 5126, "count": 3, "type": "VEC4" }},
            {{ "bufferView": 4, "componentType": 5123, "count": 3, "type": "SCALAR" }},
            {{ "bufferView": 5, "componentType": 5125, "count": 3, "type": "SCALAR" }}
          ]
        }}"#
    );
    let mut json_bytes = json.into_bytes();
    while json_bytes.len() % 4 != 0 {
        json_bytes.push(b' ');
    }
    let total_len = 12 + 8 + json_bytes.len() + 8 + bin.len();
    let mut glb = Vec::with_capacity(total_len);
    glb.extend_from_slice(&GLB_MAGIC.to_le_bytes());
    glb.extend_from_slice(&2u32.to_le_bytes());
    glb.extend_from_slice(&(total_len as u32).to_le_bytes());
    glb.extend_from_slice(&(json_bytes.len() as u32).to_le_bytes());
    glb.extend_from_slice(&CHUNK_JSON.to_le_bytes());
    glb.extend_from_slice(&json_bytes);
    glb.extend_from_slice(&(bin.len() as u32).to_le_bytes());
    glb.extend_from_slice(&CHUNK_BIN.to_le_bytes());
    glb.extend_from_slice(&bin);
    glb
}

#[test]
fn parses_multi_node_glb_with_hierarchy_normals_uv_materials_and_embedded_texture() {
    let glb = build_test_glb();
    let model = parse_glb("kart_classic", &glb).expect("valid glb must parse");
    assert_eq!(model.name, "kart_classic");
    assert_eq!(model.sub_meshes.len(), 2);
    assert_eq!(model.triangle_count(), 2);

    let chassis = model.find_node("chassis").expect("chassis node");
    assert_eq!(chassis.parent_index, None);
    assert_eq!(chassis.vertices.len(), 3);
    assert_eq!(chassis.indices, vec![0, 1, 2]);
    assert_eq!(chassis.vertices[0].normal, [0.0, 0.0, 1.0]);
    assert_eq!(chassis.vertices[2].uv, [0.5, 1.0]);
    assert!((chassis.vertices[0].color[0] - 1.0).abs() < 1e-5);
    assert!((chassis.material.metallic_factor - 0.75).abs() < 1e-5);
    assert!((chassis.material.roughness_factor - 0.22).abs() < 1e-5);
    let tex = chassis.material.base_color_texture.as_ref().expect("embedded png texture");
    assert_eq!(tex.mime_type, "image/png");
    assert_eq!((tex.width, tex.height), (Some(16), Some(8)));

    // Child node inherits parent translation (0, 0.5, 0) + (-0.9, -0.2, 0.8) = (-0.9, 0.3, 0.8).
    let wheel = model.find_node("wheel_FL").expect("wheel_FL node");
    assert_eq!(wheel.parent_index, Some(0));
    let world_origin = wheel.world_transform.transform_point3(Vec3::ZERO);
    assert!((world_origin - Vec3::new(-0.9, 0.3, 0.8)).length() < 1e-5, "got {world_origin:?}");
    // Wheel had no explicit NORMAL attribute: smooth normal computed automatically.
    assert!((wheel.vertices[0].normal[2] - 1.0).abs() < 1e-5);
    assert!((wheel.material.emissive_factor[2] - 0.9).abs() < 1e-5);
}

#[test]
fn rejects_malformed_and_truncated_glb_bytes_cleanly() {
    assert!(parse_glb("empty", &[]).is_err());
    assert!(parse_glb("short", b"glTF").is_err());
    assert!(parse_glb("bad_magic", b"NOPE\x02\x00\x00\x00\x14\x00\x00\x00\x00\x00\x00\x00JSON")
        .is_err());
    let mut bad_ver = build_test_glb();
    bad_ver[4] = 1;
    assert!(parse_glb("v1", &bad_ver).is_err());
    let truncated = &build_test_glb()[..40];
    assert!(parse_glb("trunc", truncated).is_err());
}

#[test]
fn registry_normalizes_keys_and_stores_models() {
    clear_glb_registry();
    let glb = build_test_glb();
    let tris = register_glb_bytes("models/Kado.GLB", &glb).expect("register ok");
    assert_eq!(tris, 2);
    assert!(registered_glb_count() >= 1);
    let found = with_registered_glb("kado", |m| m.sub_meshes.len());
    assert_eq!(found, Some(2));
    clear_glb_registry();
}

#[test]
fn bundled_glb_assets_parse_cleanly() {
    let models_dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .expect("main dir")
        .join("assets")
        .join("models");
    assert!(models_dir.is_dir(), "expected bundled models dir at {}", models_dir.display());

    let expected =
        ["kado.glb", "kart_classic.glb", "std_item_box.glb", "std_coin.glb", "std_boost_pad.glb"];
    let mut total_bytes = 0u64;
    for filename in expected {
        let path = models_dir.join(filename);
        let bytes = std::fs::read(&path)
            .unwrap_or_else(|e| panic!("failed to read bundled {}: {e}", path.display()));
        total_bytes += bytes.len() as u64;
        let model = parse_glb(filename, &bytes)
            .unwrap_or_else(|e| panic!("failed to parse bundled {filename}: {e}"));
        assert!(model.triangle_count() > 100, "{filename} should have real geometry");
        for sub in &model.sub_meshes {
            assert!(!sub.vertices.is_empty());
            assert_eq!(sub.indices.len() % 3, 0);
            assert!(sub.vertices.iter().all(|v| v.pos.iter().all(|c| c.is_finite())));
            assert!(sub.vertices.iter().all(|v| {
                let n2: f32 = v.normal.iter().map(|c| c * c).sum();
                (n2 - 1.0).abs() < 0.05
            }));
        }

        if filename == "kado.glb" {
            for required in ["torso", "head", "arm_L", "arm_R", "tail"] {
                assert!(model.has_node(required), "kado.glb missing articulated node {required}");
            }
            let pose =
                crate::driver_anim::compute_driver_pose(crate::driver_anim::DriverAnimInput {
                    steer: 0.75,
                    drift_dir: 1.0,
                    drift_tier: 2,
                    speed: 45.0,
                    trick_timer: 0.25,
                    ..Default::default()
                });
            let mut out = Vec::new();
            crate::glb_render::emit_glb_model(
                &mut out,
                &model,
                Mat4::IDENTITY,
                crate::glb_render::GlbAnimState {
                    tint: [1.0, 1.0, 1.0],
                    driver_pose: pose,
                    ..Default::default()
                },
            );
            assert_eq!(out.len(), model.triangle_count() * 3);
        }

        if filename == "kart_classic.glb" {
            for required in [
                "chassis",
                "wheel_FL",
                "wheel_FR",
                "wheel_RL",
                "wheel_RR",
                "steering_wheel",
                "propeller_assembly",
                "glider_wing",
            ] {
                assert!(
                    model.has_node(required),
                    "kart_classic.glb missing vehicle node {required}"
                );
            }
            let mut out = Vec::new();
            crate::glb_render::emit_glb_model(
                &mut out,
                &model,
                Mat4::IDENTITY,
                crate::glb_render::GlbAnimState {
                    tint: [1.0, 1.0, 1.0],
                    wheel_spin: 1.4,
                    steer: -0.5,
                    wheel_fold: 0.8,
                    propeller_fold: 1.0,
                    propeller_spin: 2.0,
                    gliding: true,
                    ..Default::default()
                },
            );
            assert_eq!(out.len(), model.triangle_count() * 3);
        }
    }

    assert!(
        total_bytes <= 2_500_000,
        "bundled .glb assets must stay <= 2.5 MB total, got {total_bytes} bytes"
    );
}
