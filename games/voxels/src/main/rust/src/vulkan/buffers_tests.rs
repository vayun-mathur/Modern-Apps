//! CPU-side buffer layout contract (no GPU needed).

use super::*;

#[test]
fn vertex_layout_matches_the_struct() {
    let bind = Vertex::binding_description();
    assert_eq!(bind.binding, 0);
    assert_eq!(bind.stride as usize, std::mem::size_of::<Vertex>());
    let attrs = Vertex::attribute_descriptions();
    assert_eq!(attrs.len(), 7);
    for (i, a) in attrs.iter().enumerate() {
        assert_eq!(a.location, i as u32);
        assert_eq!(a.binding, 0);
    }
    assert_eq!(attrs[0].offset as usize, std::mem::offset_of!(Vertex, pos));
    assert_eq!(attrs[1].offset as usize, std::mem::offset_of!(Vertex, uv));
    assert_eq!(attrs[5].offset as usize, std::mem::offset_of!(Vertex, normal));
    assert_eq!(attrs[6].offset as usize, std::mem::offset_of!(Vertex, light));
    // Vertex is a plain GPU record: no padding surprises beyond alignment.
    assert_eq!(std::mem::size_of::<Vertex>(), 4 * (3 + 2 + 3 + 1 + 1 + 3 + 1));
}

#[test]
fn ubo_default_is_the_daytime_identity() {
    assert_eq!(std::mem::size_of::<UboData>(), 288);
    let u = UboData::default();
    assert_eq!(u.view_proj, glam::Mat4::IDENTITY.to_cols_array_2d());
    assert_eq!(u.inv_view_proj, glam::Mat4::IDENTITY.to_cols_array_2d());
    assert_eq!(u.light_view_proj, glam::Mat4::IDENTITY.to_cols_array_2d());
    assert_eq!(u.day_factor, 1.0);
    assert_eq!(u.rain, 0.0);
    assert_eq!(u.player_pos, [0.0, 70.0, 0.0, 0.0]);
    assert!(u.fog_density > 0.0);
}

#[test]
fn vertex_to_bytes_matches_field_offsets() {
    let v = Vertex {
        pos: [1.0, 2.0, 3.0],
        uv: [4.0, 5.0],
        color: [6.0, 7.0, 8.0],
        ao: 9.0,
        tile_idx: 10.0,
        normal: [11.0, 12.0, 13.0],
        light: 14.0,
    };
    let bytes = v.to_bytes();
    assert_eq!(bytes.len(), std::mem::size_of::<Vertex>());
    let f_at = |off: usize| f32::from_ne_bytes(bytes[off..off + 4].try_into().unwrap());
    assert_eq!(f_at(std::mem::offset_of!(Vertex, pos)), 1.0);
    assert_eq!(f_at(std::mem::offset_of!(Vertex, pos) + 8), 3.0);
    assert_eq!(f_at(std::mem::offset_of!(Vertex, uv)), 4.0);
    assert_eq!(f_at(std::mem::offset_of!(Vertex, color)), 6.0);
    assert_eq!(f_at(std::mem::offset_of!(Vertex, ao)), 9.0);
    assert_eq!(f_at(std::mem::offset_of!(Vertex, tile_idx)), 10.0);
    assert_eq!(f_at(std::mem::offset_of!(Vertex, normal)), 11.0);
    assert_eq!(f_at(std::mem::offset_of!(Vertex, light)), 14.0);
}

#[test]
fn ubo_to_bytes_matches_field_offsets() {
    let u = UboData {
        view_proj: [[1.0, 2.0, 3.0, 4.0]; 4],
        sun_dir: [5.0, 6.0, 7.0],
        time: 8.0,
        fog_color: [9.0, 10.0, 11.0],
        fog_density: 12.0,
        player_pos: [13.0, 14.0, 15.0, 16.0],
        day_factor: 17.0,
        rain: 18.0,
        _pad: [19.0, 20.0],
        inv_view_proj: [[21.0, 22.0, 23.0, 24.0]; 4],
        sun_color: [25.0, 26.0, 27.0],
        cloud_shadow: 28.0,
        ambient_color: [29.0, 30.0, 31.0],
        _pad2: 32.0,
        light_view_proj: [[33.0, 34.0, 35.0, 36.0]; 4],
    };
    let bytes = u.to_bytes();
    assert_eq!(bytes.len(), std::mem::size_of::<UboData>());
    let f_at = |off: usize| f32::from_ne_bytes(bytes[off..off + 4].try_into().unwrap());
    assert_eq!(f_at(std::mem::offset_of!(UboData, view_proj)), 1.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, sun_dir)), 5.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, time)), 8.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, fog_color)), 9.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, fog_density)), 12.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, player_pos)), 13.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, day_factor)), 17.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, rain)), 18.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, _pad)), 19.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, inv_view_proj)), 21.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, sun_color)), 25.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, cloud_shadow)), 28.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, ambient_color)), 29.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, _pad2)), 32.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, light_view_proj)), 33.0);
    assert_eq!(f_at(std::mem::offset_of!(UboData, light_view_proj) + 60), 36.0);
}
