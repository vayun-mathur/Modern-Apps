//! Pure-layout tests for the Vulkan stylized-PBR kart vertex/UBO contract.
use super::*;

#[test]
fn binding_and_attributes_match_shader_locations() {
    let b = KartVkVertex::binding_description();
    assert_eq!(b.binding, 0);
    assert_eq!(b.stride as usize, std::mem::size_of::<KartVkVertex>());
    assert!(b.input_rate == vk::VertexInputRate::VERTEX);
    let attrs = KartVkVertex::attribute_descriptions();
    assert_eq!(attrs.len(), 5);
    for (i, a) in attrs.iter().enumerate() {
        assert_eq!(a.location, i as u32);
    }
    assert!(attrs[0].format == vk::Format::R32G32B32_SFLOAT);
    assert!(attrs[1].format == vk::Format::R32G32B32_SFLOAT);
    assert!(attrs[2].format == vk::Format::R32G32B32_SFLOAT);
    assert!(attrs[3].format == vk::Format::R32G32_SFLOAT);
    assert!(attrs[4].format == vk::Format::R32G32B32A32_SFLOAT);
    assert_eq!(attrs[0].offset as usize, std::mem::offset_of!(KartVkVertex, pos));
    assert_eq!(attrs[1].offset as usize, std::mem::offset_of!(KartVkVertex, normal));
    assert_eq!(attrs[2].offset as usize, std::mem::offset_of!(KartVkVertex, color));
    assert_eq!(attrs[3].offset as usize, std::mem::offset_of!(KartVkVertex, uv));
    assert_eq!(attrs[4].offset as usize, std::mem::offset_of!(KartVkVertex, mat));
    // KartVkVertex mirrors KartVertex (pos+normal+color+uv+mat, 60 bytes, 4-byte aligned).
    assert_eq!(std::mem::size_of::<KartVkVertex>(), 60);
    assert_eq!(std::mem::size_of::<KartVkVertex>(), std::mem::size_of::<crate::mesh::KartVertex>());
    assert_eq!(KartVkVertex::default().pos, [0.0; 3]);
}

#[test]
fn ubo_default_is_identity_with_documented_defaults() {
    let u = KartUbo::default();
    assert_eq!(u.view_proj, glam::Mat4::IDENTITY.to_cols_array_2d());
    assert_eq!(u.sun_dir, [0.35, -1.0, 0.45]);
    assert_eq!(u.cam_pos, [0.0, 4.0, 20.0]);
    assert_eq!(u.time, 0.0);
    assert_eq!(u.underwater, 0.0);
    assert_eq!(u.sky_color, [0.45, 0.68, 0.94]);
    assert!(u.fog_density > 0.0);
    assert_eq!(std::mem::size_of::<KartUbo>(), 64 + 16 + 16 + 16);
    let bytes = u.to_le_bytes();
    assert_eq!(bytes.len(), std::mem::size_of::<KartUbo>());
    assert_eq!(&bytes[0..4], &1.0f32.to_le_bytes(), "identity [0][0]");
    assert_eq!(&bytes[64..68], &0.35f32.to_le_bytes(), "sun_dir.x at 64");
    assert_eq!(&bytes[76..80], &0.0f32.to_le_bytes(), "time at 76");
    assert_eq!(&bytes[80..84], &0.0f32.to_le_bytes(), "cam_pos.x at 80");
    assert_eq!(&bytes[84..88], &4.0f32.to_le_bytes(), "cam_pos.y at 84");
    assert_eq!(&bytes[92..96], &0.0f32.to_le_bytes(), "underwater at 92");
    assert_eq!(&bytes[96..100], &0.45f32.to_le_bytes(), "sky_color.r at 96");
    assert_eq!(&bytes[108..112], &0.0036f32.to_le_bytes(), "fog_density at 108");
}
