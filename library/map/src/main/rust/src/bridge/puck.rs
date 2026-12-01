//! The user-location puck.
//!
//! Pure move out of `bridge.rs`; no logic changes.
use super::handle::handle_mut;
use crate::vulkan::renderer::UserPuck;
use jni::objects::JClass;
use jni::sys::{jfloat, jlong};
use jni::EnvUnowned;
use jni_bridge::jni_direct;
jni_direct! { /// Show the user-location puck at `lon`/`lat`, drawn inside the renderer's own frame.
///
/// Free in the same sense as
/// [`setPalette`](Java_com_vayunmathur_library_map_MapNative_setPalette): pure state,
/// nothing re-tessellated and nothing re-uploaded. The quad is already on the GPU and
/// everything that varies about the puck is a push constant.
///
/// `bearing` is degrees clockwise from north and is only read when `has_bearing` is set;
/// without it the dot draws and the cone does not, which is what a fix with no heading
/// should look like rather than one pointing north.
Java_com_vayunmathur_library_map_MapNative_setUserPuck; (_class: JClass<'l>, handle: jlong, lon: jfloat, lat: jfloat, bearing: jfloat, has_bearing: bool) {
    if let Some(map) = handle_mut(handle) {
        map.renderer.set_user_puck(Some(UserPuck {
            lon: lon as f64,
            lat: lat as f64,
            bearing: has_bearing.then_some(bearing),
        }));
    }
} }

jni_direct! { /// Take the puck away: no fix, or a host that stopped asking for one.
Java_com_vayunmathur_library_map_MapNative_clearUserPuck; (_class: JClass<'l>, handle: jlong) {
    if let Some(map) = handle_mut(handle) {
        map.renderer.set_user_puck(None);
    }
} }
