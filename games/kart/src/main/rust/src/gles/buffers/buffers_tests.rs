//! Pure-layout tests for the GLES stylized-PBR kart vertex buffer contract.
use super::*;

#[test]
fn kart_vertex_layout_and_bytes_match_shader_contract() {
    assert_eq!(std::mem::size_of::<KartVertex>(), 60);
    assert_eq!(std::mem::offset_of!(KartVertex, pos), 0);
    assert_eq!(std::mem::offset_of!(KartVertex, normal), 12);
    assert_eq!(std::mem::offset_of!(KartVertex, color), 24);
    assert_eq!(std::mem::offset_of!(KartVertex, uv), 36);
    assert_eq!(std::mem::offset_of!(KartVertex, mat), 44);
    assert!(bytes_of(&[]).is_empty());
    let mesh = vec![
        KartVertex::pbr(
            [1.0, 2.0, 3.0],
            [0.0, 1.0, 0.0],
            [0.5, 0.25, 1.0],
            [0.25, 0.75],
            [0.4, 0.8, 0.0, 1.0],
        );
        2
    ];
    let bytes = bytes_of(&mesh);
    assert_eq!(bytes.len(), 2 * 60);
    assert_eq!(&bytes[0..4], &1.0f32.to_le_bytes());
    assert_eq!(&bytes[16..20], &1.0f32.to_le_bytes(), "normal.y at 16");
    assert_eq!(&bytes[24..28], &0.5f32.to_le_bytes(), "color follows normal");
    assert_eq!(&bytes[36..40], &0.25f32.to_le_bytes(), "uv.u at 36");
    assert_eq!(&bytes[44..48], &0.4f32.to_le_bytes(), "mat.x at 44");
    assert_eq!(&bytes[56..60], &1.0f32.to_le_bytes(), "mat.w at 56");
}

#[test]
fn caps_are_documented_mesh_budgets() {
    assert_eq!(TRACK_VERT_CAP, 196_608);
    assert_eq!(DYNAMIC_VERT_CAP, 65_536);
}
