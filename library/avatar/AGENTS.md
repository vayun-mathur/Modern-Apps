# AGENTS.md — library/avatar/ (':library:avatar')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/avatar/` + allowed shared modules. Do not root-scan.

_Install: dev by default (library, no launcher)._
- Gradle: :library:avatar / dir: library/avatar/
- Package roots present: `com.vayunmathur.library.avatar` (bridge), `...avatar.components` (surface/composable), `...avatar.yuu` (pose contract)
- Entry files: YuuAvatarNative.kt (JNI bridge), components/YuuAvatar3D.kt (hero composable)
- Deps: :library:ui (permission-free), :library:log, androidx.lifecycle.runtime.compose
- Rust: yes (`src/main/rust/`, crate `yuu_avatar`, glTF + stylized procedural character + skinning)
- Metadata: none (library, no listing)

## Overview
**Purpose:** Shared 3D Yuu avatar engine: Theme #3 chibi parametric sculpted upper-body character mesh (with glTF base mesh handoff), tactile procedural atlas with glossy bead-eye facial features, skeletal skinning, continuous skeletal pose animations, spring-damped overshoot pose blending, periodic double-blinking, toon-rim shading, and Vulkan-first + GLES fallback rendering. First consumer: `:games:hub` Yuu Studio, Plaza, Profile, and Dashboard surfaces; future 3D games reuse the same bridge.
**Key features:** 13-joint upper-body rig, 8 continuously animated preset poses (`idle`, `wave`, `cheer`, `peace`, `think`, `shrug`, `laugh`, `hero`) with ~6% spring-damped overshoot slerp transitions, periodic single/double eye blinking, Theme #3 2.4-head chibi squircle-oval head (8 face shapes) with cute button nose & glossy oval bead eyes + compact bell/pill tunic torso & stubby mitten arms, 12 chunky stylized 3D hairstyles, 6 swept-tube/torus glasses styles + frame colors, 5 contoured facial hair styles, 5 sculpted headwear styles + accent colors, 4 lofted outfit styles + shirt/accent colors, smooth toon-rim lighting in Vulkan & GLES shaders, per-surface multi-renderer engine, and interactive 360-degree touch-drag turntable rotation (`setYaw` / `dragYaw`).
**Architecture:** Rust crate (`src/main/rust/`: `avatar.rs` skeleton/FK/blending, `anim.rs` continuous 8-pose animation loops & spring overshoot easing, `traits.rs` JSON trait mapping, `pose.rs` 8 presets + double-blink schedule, `atlas.rs` + `atlas_features.rs` 512×512 tactile material & seamless baked chibi head/face atlas, `mesh.rs` + `mesh_param.rs` + `mesh_procedural.rs` + `mesh_hair.rs` + `mesh_accessories.rs` + `mesh_outfit.rs` + `mesh_gltf.rs` + `mesh_attachments.rs` → `engine.rs` per-surface lifecycle → `renderer.rs` dispatch → `vulkan/` + `gles/`) ↔ JNI (`YuuAvatarNative`, `internal object`) ↔ Compose (`YuuAvatar3D` + `YuuAvatarSurfaceView`).
**Entry points:** `YuuAvatar3D(configJson, poseId, surfaceId, modifier, fallback, enableDragRotate, yawRadians, onDragYaw)` → `YuuAvatarNative` → Rust `lib.rs`.

## Gotchas
- Rust `preset_poses` (`src/main/rust/src/pose.rs`) is authoritative; `yuu/YuuPose.kt` `YUU_POSES` is the hand-kept mirror — update both. Legacy ids (`cheering`, `thinking`, `thumbs_up`) map via `normalize_pose_id` / `normalizeYuuPoseId`.
- Vulkan `new()` brings up the swapchain; GLES is the fallback via `Renderer::select`. Layoutlib can't render either — callers pass a 2D vector portrait fallback.
- Surface ids are Kotlin-owned ints; the engine routes config/pose/turntable/lifecycle per id. Dispose must call `surfaceDestroyed(id)`.
- Every `.rs` file in `src/main/rust/` must stay ≤ 500 lines (`:library:avatar:rustFileLength`).

## Base mesh asset (`src/main/assets/models/base_upperbody.glb`)
- Handoff: `YuuAvatarAssets.adoptBundledMesh` (detached fd, `noCompress ".glb"`) → `nativeSetBundledMesh` → `Engine::set_bundled_mesh` → parsed on next surface creation. Absent asset keeps the procedural character mesh.
- Authoring contract: 13 joints named per `joint_name()` in `avatar.rs` (`root/spine/chest/neck/head`, `clavicle_L/R`, `upperArm_L/R`, `forearm_L/R`, `hand_L/R`); 4-weight skinning (`JOINTS_0`/`WEIGHTS_0` required); distinct `glasses` / `beard` / `hair` nodes for attachments; ≤65536 verts.

## Key files
### Kotlin — bridge + surface
- com/vayunmathur/library/avatar/YuuAvatarNative.kt
- com/vayunmathur/library/avatar/YuuAvatarAssets.kt
- com/vayunmathur/library/avatar/components/YuuAvatarSurfaceView.kt
- com/vayunmathur/library/avatar/components/YuuAvatar3D.kt
- com/vayunmathur/library/avatar/yuu/YuuPose.kt
### Rust — engine crate (see src/main/rust/AGENTS.md for the skeleton contract)
- src/main/rust/src/avatar.rs — joints, FK, spring-blended skinning (tests in `avatar_tests.rs` / `avatar_tests_extra.rs`)
- src/main/rust/src/anim.rs — continuous 8-pose animation loops (`evaluate_animated_pose`, `pose_animation_delta`) + `spring_overshoot_ease` & `slerp_unclamped`
- src/main/rust/src/traits.rs — full `YuuFaceConfig` JSON trait mapping + color/scale helpers
- src/main/rust/src/pose.rs — 8 preset poses, legacy alias normalization, `smoothstep`, `is_blinking_at` (periodic single + double blinks)
- src/main/rust/src/atlas.rs + src/main/rust/src/atlas_features.rs — 512×512 material swatch + seamless spherical baked head/face atlas
- src/main/rust/src/mesh.rs + `mesh_param.rs` / `mesh_procedural.rs` / `mesh_hair.rs` / `mesh_accessories.rs` / `mesh_outfit.rs` / `mesh_gltf.rs` / `mesh_attachments.rs`
- src/main/rust/src/engine.rs + `engine_config.rs` / `engine_frame.rs` / `engine_lifecycle.rs` — per-surface lifecycle, turntable yaw/pitch, pose transitions, blink ticks
- src/main/rust/src/lib.rs — JNI entry points
- src/main/rust/src/vulkan/ + src/main/rust/src/gles/ + shaders/ — Vulkan & GLES backends (via `library/gpu` / `gpu_support`) with toon-rim shaders

## Verify (this module only)
```
./gradlew :library:avatar:rustFileLength :library:avatar:testDevUnitTest :library:avatar:lint
```
Plus `cargo fmt --check`, `cargo clippy --all-targets -- -D warnings`, and `cargo test -p yuu_avatar`.
