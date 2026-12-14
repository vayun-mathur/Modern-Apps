//! Sphere global-orientation alignment: anchoring a stitched sphere's
//! up direction (and longitude origin) to the capture-time sensor
//! pitches, since image-only estimation has no absolute up.

use crate::camera::{rodrigues_to_mat, CameraParams};
use crate::linalg::{Matrix3, Vector3};
use crate::sphere::orthonormalize;

/// Re-levels a sphere's cameras to the world, in place; false (no change)
/// when the sensor pitches cannot define an up direction.
///
/// Image-only orientation has no absolute up: the estimator's global frame
/// is whatever its root camera happened to be, and wave correction
/// recovers "up" as the smallest-eigenvalue axis of the camera-right
/// scatter — degenerate when the kept frames cluster in one direction
/// (a partial sweep, or registration dropping most of the grid): two
/// eigenvalues are then near-zero and the picked axis can be the
/// *forward* axis, so the finished sphere spins around the camera's
/// forward direction instead of the vertical in a viewer.
///
/// The gyro pitch of every kept frame says where world-up sits in
/// estimator coordinates: an unrolled camera at pitch `p` (positive =
/// looking up, the guide's own convention) has image-up equal to world
/// north rotated by `p` about its right axis, so rotating its image-up
/// back by `-p` about that same axis recovers north. Averaging that over
/// the kept frames gives north; the first kept frame's forward (almost
/// always the equator start, held upright) fixes the longitude origin.
/// Sphere coordinates here are x = right, y = south, z = forward, so
/// north is `(0, -1, 0)` and the correction is the single global rotation
/// taking (first-right, south, first-forward) onto the canonical axes.
pub(crate) fn align_sphere_orientation(
    cams: &mut [CameraParams],
    kept: &[usize],
    pitch: &[f32],
) -> bool {
    if cams.is_empty() || kept.len() != cams.len() {
        return false;
    }
    let mut north = Vector3::zeros();
    for (cam, &orig) in cams.iter().zip(kept.iter()) {
        let Some(&p_deg) = pitch.get(orig) else { return false };
        if !p_deg.is_finite() {
            return false;
        }
        let r = cam.r;
        let right = r.column(0).into_owned();
        let image_up = -r.column(1).into_owned();
        let back = rodrigues_to_mat(right * (-(p_deg as f64).to_radians()));
        north += back * image_up;
    }
    let n_len = north.norm();
    if !n_len.is_finite() || n_len < 1e-6 {
        return false;
    }
    let north = north / n_len;
    let south = -north;

    // Longitude origin + handed basis from the first kept frame.
    let first = cams[0].r;
    let fwd0 = first.column(2).into_owned();
    let fwd = fwd0 - south * south.dot(&fwd0);
    let f_len = fwd.norm();
    if !f_len.is_finite() || f_len < 1e-6 {
        return false;
    }
    let fwd = fwd / f_len;
    let right = south.cross(&fwd);
    // Source basis (old sphere coords) as columns [right, south, forward];
    // the correction is its transpose, orthonormalized for hygiene.
    let basis = Matrix3::new(
        right.x, south.x, fwd.x, //
        right.y, south.y, fwd.y, //
        right.z, south.z, fwd.z,
    );
    let q = orthonormalize(&basis.transpose());
    for cam in cams.iter_mut() {
        cam.r = orthonormalize(&(q * cam.r));
    }
    true
}
