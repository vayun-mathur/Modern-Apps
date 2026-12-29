# AGENTS.md — library/avatar/src/main/rust/ (`yuu_avatar`)

> Scoped supplement. Shared 3D Yuu avatar engine: Theme #3 chibi parametric upper-body character mesh (plus glTF pack loader), skeletal skinning, 8 continuously animated preset poses with spring-damped overshoot interpolation, periodic double-blinking, and Vulkan-first + GLES fallback toon-rim rendering.

## Overview
**Purpose:** Real-time 3D Yuu avatars for hero surfaces (Yuu Studio creator, Yuu Plaza, profile/dashboard headers, and future 3D games). Traits arrive as `YuuFaceConfig` JSON and poses as preset ids; the engine maps both onto animated bone matrices, Theme #3 chibi procedural 3D meshes (squircle-oval head, button nose, compact bell tunic, stubby mitten arms, chunky snap-on hair caps), and a 512×512 RGBA atlas with glossy oval bead eyes and rosy cheeks.
**Key features:** 13-joint upper-body rig, 8 continuously animated preset poses (`idle`, `wave`, `cheer`, `peace`, `think`, `shrug`, `laugh`, `hero`) with ~6% spring-damped overshoot slerp transitions, periodic single/double eye blinking, 12 chunky 3D hairstyles, 6 glasses styles, 5 facial hair styles, 5 headwear styles, 4 outfit styles, smooth toon-rim shaders, and interactive turntable rotation (`set_yaw` / `drag_yaw`).
**Architecture:** `avatar.rs` + `anim.rs` + `traits.rs` + `pose.rs` → `atlas.rs` + `atlas_features.rs` + `mesh.rs` (`mesh_param.rs`, `mesh_procedural.rs`, `mesh_hair.rs`, `mesh_accessories.rs`, `mesh_outfit.rs`, `mesh_gltf.rs`, `mesh_attachments.rs`) → `engine.rs` (`engine_config.rs`, `engine_frame.rs`, `engine_lifecycle.rs`) → `renderer.rs` → `vulkan/` + `gles/` backends; `lib.rs` (JNI).
**Entry points:** `lib.rs` JNI fns → `engine::set_config` / `set_yaw` / `drag_yaw` / `tick_surface`.

## Skeleton (UBO order — do not reorder)
`root → spine → chest → neck → head`, plus per side `clavicle → upperArm → forearm → hand` (`avatar.rs: Joint`, `ALL_JOINTS`).
`MAX_BONES = 32` in the shader UBO; joints beyond index 12 remain identity.

## Trait mapping
All `YuuFaceConfig` camelCase fields parse with serde defaults: `skinTone`/`hairColor`/`eyeColor`/`browColor`/`mouthColor`/`glassesColor`/`hatColor`/`shirtColor`/`accentColor` paint the 512×512 material & seamless spherical head/face atlas; `bodyHeight`/`bodyWeight` scale torso/arms; `faceShape` shapes the head; `earSize` scales 3D ears; `noseStyle`/`noseHeight` sculpt the continuous 3D nose on the head surface; `hairStyle`/`glassesStyle`/`beardStyle`/`hatStyle`/`outfitStyle` select 3D procedural geometry; eye/brow/mouth sliders and `moleStyle`/`wrinkleStyle`/`blushStyle` paint directly onto the continuous baked head-skin UV block.

## Gotchas
- `gltf` parses primitives with JOINTS_0/WEIGHTS_0; node names must match `joint_name()` or they remap to root.
- Workspace lints deny `unwrap_used`/`panic`/`expect_used` in non-test code — fall back cleanly, never crash.
- Shaders: `yuu_avatar.vert`/`yuu_avatar.frag` (Vulkan, Y-flip, compiled via NDK `glslc` to `library/avatar/build/spirv/*.spv`) + `yuu_avatar_gles.*` twins (GLES 3.0, no Y-flip).
- Every `.rs` file must stay ≤ 500 lines (`rustFileLength` gate).
