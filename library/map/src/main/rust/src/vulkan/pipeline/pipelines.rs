use crate::tess::{fill, stroke};
use ash::vk;

use super::assemble::build;
use super::attributes::{fill_attributes, line_attributes, ribbon_attributes};
use super::push::PUSH_CONSTANT_BYTES;
use super::shaders::{
    shader_module, BUILDING_FRAG, BUILDING_VERT, FILL_FRAG, FILL_GLOBE_FRAG, FILL_GLOBE_VERT,
    FILL_VERT, LINE_FRAG, LINE_GLOBE_FRAG, LINE_GLOBE_VERT, LINE_VERT, MOON_FRAG, MOON_VERT,
    PUCK_FRAG, PUCK_VERT, RIBBON_FRAG, RIBBON_GLOBE_FRAG, RIBBON_GLOBE_VERT, RIBBON_VERT,
    SPRITE_FRAG, SYMBOL_BILLBOARD_VERT, SYMBOL_FRAG, SYMBOL_GLOBE_VERT, SYMBOL_VERT, TERRAIN_FRAG,
    TERRAIN_VERT,
};
use super::state::{Depth, Stencil};

pub use super::pipelines_extra::Pipelines;
impl Pipelines {
    /// Build all graphics pipelines for `render_pass` and `samples`.
    ///
    /// `render_pass` must outlive these pipelines. `atlas_layout` is the
    /// descriptor set layout [`images::AtlasSet`] built — `None` on a host
    /// build that never creates pipelines (tests link this module for the
    /// [`Push`] size asserts only).
    ///
    /// `cache` is [`crate::vulkan::cache::ShaderCache`]'s handle, or
    /// [`vk::PipelineCache::null`] for no cache. Every one of the twelve pipelines below is built
    /// through it, and they share shader modules heavily — `fill` is also `depth`, `mask` and
    /// `scrim`, and `symbol`'s billboard vertex shader is also `icon`'s — so even a cold cache
    /// pays for itself within this one call: the driver populates it as it goes, and the repeats
    /// hit rather than recompile.
    pub fn new(
        device: &ash::Device,
        render_pass: vk::RenderPass,
        samples: vk::SampleCountFlags,
        atlas_layout: Option<vk::DescriptorSetLayout>,
        cache: vk::PipelineCache,
    ) -> Result<Pipelines, String> {
        let push_range = vk::PushConstantRange::default()
            .stage_flags(vk::ShaderStageFlags::VERTEX | vk::ShaderStageFlags::FRAGMENT)
            .offset(0)
            .size(PUSH_CONSTANT_BYTES);
        let layout_info = vk::PipelineLayoutCreateInfo::default()
            .push_constant_ranges(std::slice::from_ref(&push_range));
        let layout = create_pipeline_layout(device, &layout_info, "create_pipeline_layout")?;

        let fill_vert = shader_module(device, FILL_VERT)?;
        let fill_frag = shader_module(device, FILL_FRAG)?;
        let line_vert = shader_module(device, LINE_VERT)?;
        let line_frag = shader_module(device, LINE_FRAG)?;
        let ribbon_vert = shader_module(device, RIBBON_VERT)?;
        let ribbon_frag = shader_module(device, RIBBON_FRAG)?;
        let symbol_vert = shader_module(device, SYMBOL_VERT)?;
        let symbol_billboard_vert = shader_module(device, SYMBOL_BILLBOARD_VERT)?;
        let symbol_frag = shader_module(device, SYMBOL_FRAG)?;
        let sprite_frag = shader_module(device, SPRITE_FRAG)?;
        let puck_vert = shader_module(device, PUCK_VERT)?;
        let puck_frag = shader_module(device, PUCK_FRAG)?;
        let building_vert = shader_module(device, BUILDING_VERT)?;
        let building_frag = shader_module(device, BUILDING_FRAG)?;
        let terrain_vert = shader_module(device, TERRAIN_VERT)?;
        let terrain_frag = shader_module(device, TERRAIN_FRAG)?;
        let fill_globe_vert = shader_module(device, FILL_GLOBE_VERT)?;
        let fill_globe_frag = shader_module(device, FILL_GLOBE_FRAG)?;
        let line_globe_vert = shader_module(device, LINE_GLOBE_VERT)?;
        let line_globe_frag = shader_module(device, LINE_GLOBE_FRAG)?;
        let ribbon_globe_vert = shader_module(device, RIBBON_GLOBE_VERT)?;
        let ribbon_globe_frag = shader_module(device, RIBBON_GLOBE_FRAG)?;
        let symbol_globe_vert = shader_module(device, SYMBOL_GLOBE_VERT)?;
        let moon_vert = shader_module(device, MOON_VERT)?;
        let moon_frag = shader_module(device, MOON_FRAG)?;
        let all_shaders = [
            fill_vert,
            fill_frag,
            line_vert,
            line_frag,
            ribbon_vert,
            ribbon_frag,
            symbol_vert,
            symbol_billboard_vert,
            symbol_globe_vert,
            symbol_frag,
            sprite_frag,
            puck_vert,
            puck_frag,
            building_vert,
            building_frag,
            terrain_vert,
            terrain_frag,
            fill_globe_vert,
            fill_globe_frag,
            line_globe_vert,
            line_globe_frag,
            ribbon_globe_vert,
            ribbon_globe_frag,
            moon_vert,
            moon_frag,
        ];

        let fill_attributes = fill_attributes();
        let line_attributes = line_attributes();
        let ribbon_attributes = ribbon_attributes();
        // Sprite (app markers): position (already clip-space) + uv (atlas), 4 floats. Markers
        // resolve their corners on the CPU and draw through an identity matrix, so there is no
        // tile-local anchor to project and this format must not grow. POI icons no longer use it —
        // they moved to the billboard format below so they face the camera under tilt.
        // (Attribute tables live in `pipelines_attrs`; same values, file-length split.)
        let symbol_attributes = super::pipelines_attrs::symbol_attributes();
        // Symbol text and POI icons (billboarded): position (tile-local) + uv (atlas) + ground
        // anchor (tile-local) + the anchor's tile-normalised ground height, 7 floats. The anchor lets `symbol_billboard.vert` keep point labels
        // and their icons upright and pinned to the ground under tilt; at pitch 0 it is ignored and
        // output is unchanged. One format for both is what keeps an icon on top of its label.
        let symbol_billboard_attributes = super::pipelines_attrs::symbol_billboard_attributes();
        // Building (WS-A): position+height (3 floats), face normal (3 floats), then the per-vertex
        // ARGB colour as one `R8G8B8A8_UNORM` word the shader reads as a 0..1 vec4. 28-byte stride.
        let building_attributes = super::pipelines_attrs::building_attributes();

        // Terrain (WS-G): position+height (3 floats) then the surface normal (3 floats). 24-byte
        // stride, no colour — the ground colour is the pushed `earth` colour, not per-vertex.
        let terrain_attributes = super::pipelines_attrs::terrain_attributes();

        let fill = build(
            device,
            layout,
            render_pass,
            samples,
            fill_vert,
            fill_frag,
            (fill::FLOATS_PER_VERTEX * 4) as u32,
            &fill_attributes,
            Stencil::Ignore,
            Depth::Off,
            cache,
        );
        let line = build(
            device,
            layout,
            render_pass,
            samples,
            line_vert,
            line_frag,
            (stroke::FLOATS_PER_VERTEX * 4) as u32,
            &line_attributes,
            Stencil::Ignore,
            Depth::Off,
            cache,
        );
        // Road carriageways. Same fixed-function state as `line` — a carriageway is flat basemap,
        // so depth stays off and layer order does the compositing exactly as it does for a stroke.
        // Only the vertex format and the shaders differ, which is the whole point of splitting it
        // off rather than widening the format every stroked layer shares.
        let ribbon = build(
            device,
            layout,
            render_pass,
            samples,
            ribbon_vert,
            ribbon_frag,
            (crate::tess::ribbon::FLOATS_PER_VERTEX * 4) as u32,
            &ribbon_attributes,
            Stencil::Ignore,
            Depth::Off,
            cache,
        );
        // The depth-tested variant of `fill`: same shaders and vertex format, depth test + write
        // on. WS-A/WS-G draw their extruded/relief geometry through pipelines built like this so
        // the 3D layers occlude correctly; the flat 2D layers never bind it.
        let depth = build(
            device,
            layout,
            render_pass,
            samples,
            fill_vert,
            fill_frag,
            (fill::FLOATS_PER_VERTEX * 4) as u32,
            &fill_attributes,
            Stencil::Ignore,
            Depth::TestWrite,
            cache,
        );
        // The 3D building pipeline: its own shaders and 7-float vertex, depth test + write on so
        // buildings occlude correctly. Push-only layout — colour is per-vertex, not a uniform.
        let building = build(
            device,
            layout,
            render_pass,
            samples,
            building_vert,
            building_frag,
            (crate::tess::roof::FLOATS_PER_VERTEX * 4) as u32,
            &building_attributes,
            Stencil::Ignore,
            Depth::TestWrite,
            cache,
        );
        // The 3D terrain pipeline: its own shaders and 6-float vertex, depth test + write on so the
        // relief occludes correctly. Push-only layout — the ground colour is the pushed `earth`
        // colour. At pitch 0 its vertex shader collapses to the flat footprint, so the map is
        // unchanged.
        let terrain = build(
            device,
            layout,
            render_pass,
            samples,
            terrain_vert,
            terrain_frag,
            (crate::tess::terrain::FLOATS_PER_VERTEX * 4) as u32,
            &terrain_attributes,
            Stencil::Ignore,
            Depth::TestWrite,
            cache,
        );

        // The symbol pipeline needs the atlas descriptor set, so it gets its own
        // layout: same push-constant range plus set 0. The sprite pipeline reuses this
        // layout with a second set from the same pool.
        //
        // The Moon layout (two sampled images) lives in `pipelines_moon`
        // (`moon_layouts`), built before this match so both branches below can
        // use it; the descriptor pool + sets stay Moon-owned at upload time.
        let (moon_ds_layout, moon_layout) =
            match super::pipelines_moon::moon_layouts(device, &push_range) {
                Ok(pair) => pair,
                Err(e) => {
                    destroy_shaders(device, &all_shaders);
                    cleanup_partial_layouts(
                        device,
                        [fill, line, ribbon, depth, building, terrain],
                        &[layout],
                        None,
                    );
                    return Err(e);
                }
            };
        let symbol_layout = match atlas_layout
            .ok_or_else(|| "symbol pipeline needs an atlas descriptor set layout".to_string())
            .and_then(|set_layout| {
                let symbol_layout_info = vk::PipelineLayoutCreateInfo::default()
                    .push_constant_ranges(std::slice::from_ref(&push_range))
                    .set_layouts(std::slice::from_ref(&set_layout));
                create_pipeline_layout(
                    device,
                    &symbol_layout_info,
                    "create_pipeline_layout(symbol)",
                )
            }) {
            Ok(l) => l,
            Err(e) => {
                destroy_shaders(device, &all_shaders);
                cleanup_partial_layouts(
                    device,
                    [fill, line, ribbon, depth, building, terrain],
                    &[moon_layout, layout],
                    Some(moon_ds_layout),
                );
                return Err(e);
            }
        };
        let (symbol, icon, sprite) = super::pipelines_symbols::symbol_pipelines(
            device,
            symbol_layout,
            render_pass,
            samples,
            symbol_vert,
            symbol_billboard_vert,
            symbol_frag,
            sprite_frag,
            &symbol_attributes,
            &symbol_billboard_attributes,
            cache,
        );
        // Globe labels + icons: the globe vertex shader on the billboard format,
        // paired with the glyph and sprite fragment shaders respectively, through
        // the atlas layout. Depth off, like the flat symbols.
        let (symbol_globe, icon_globe) = super::pipelines_symbols::globe_symbol_pipelines(
            device,
            symbol_layout,
            render_pass,
            samples,
            symbol_globe_vert,
            symbol_frag,
            sprite_frag,
            &symbol_billboard_attributes,
            cache,
        );

        // Globe variants: same vertex formats and depth-off state as their flat
        // twins. The shaders bend tile-local geometry onto the ball and discard
        // the far side, so layer order composites exactly as on the flat map
        // (see `pipelines_globe`).
        let (fill_globe, line_globe, ribbon_globe) = super::pipelines_globe::globe_pipelines(
            device,
            layout,
            render_pass,
            samples,
            fill_globe_vert,
            fill_globe_frag,
            line_globe_vert,
            line_globe_frag,
            ribbon_globe_vert,
            ribbon_globe_frag,
            &fill_attributes,
            &line_attributes,
            &ribbon_attributes,
            cache,
        );
        // The Moon disc (see `pipelines_moon::moon_pipeline`): `moon.vert` /
        // `moon.frag` over the position-only fill format (the shared unit quad:
        // -1..1 local, the vertex shader bends it onto the disc). Depth-tested
        // so it participates in the same depth regime as the globe tiles it
        // replaces. Through `moon_layout` (two sampled images); the sets are
        // Moon-owned, allocated at upload time.
        let moon = super::pipelines_moon::moon_pipeline(
            device,
            moon_layout,
            render_pass,
            samples,
            moon_vert,
            moon_frag,
            &fill_attributes,
            cache,
        );
        // The overlay quad is position + draped height in -1..1, so it shares the fill vertex
        // format and its 12-byte stride.
        let puck = build(
            device,
            layout,
            render_pass,
            samples,
            puck_vert,
            puck_frag,
            (fill::FLOATS_PER_VERTEX * 4) as u32,
            &fill_attributes,
            Stencil::Ignore,
            Depth::Off,
            cache,
        );

        // The region mask and its scrim. Both are position-only quads/triangles in the same
        // vertex format as `fill`: the mask draws the region's tessellated shape, the scrim a
        // full-viewport quad that the stencil keeps off the region itself.
        let mask = build(
            device,
            layout,
            render_pass,
            samples,
            fill_vert,
            fill_frag,
            (fill::FLOATS_PER_VERTEX * 4) as u32,
            &fill_attributes,
            Stencil::Write,
            Depth::Off,
            cache,
        );
        let scrim = build(
            device,
            layout,
            render_pass,
            samples,
            fill_vert,
            fill_frag,
            (fill::FLOATS_PER_VERTEX * 4) as u32,
            &fill_attributes,
            Stencil::TestOutside,
            Depth::Off,
            cache,
        );

        // The modules are only needed while the pipelines are being created.
        destroy_shaders(device, &all_shaders);

        super::pipelines_finish::finish(
            device,
            layout,
            symbol_layout,
            moon_layout,
            moon_ds_layout,
            fill,
            line,
            ribbon,
            depth,
            building,
            terrain,
            symbol,
            icon,
            sprite,
            puck,
            mask,
            scrim,
            fill_globe,
            line_globe,
            ribbon_globe,
            symbol_globe,
            icon_globe,
            moon,
        )
    }

    /// Destroy all pipelines and layouts (call once the device is idle). Idempotent: handles are
    /// nulled as they are destroyed so a failed `rebuild` followed by `Drop` cannot double-destroy.
    pub fn destroy(&mut self, device: &ash::Device) {
        let pipelines = [
            &mut self.fill,
            &mut self.line,
            &mut self.ribbon,
            &mut self.depth,
            &mut self.building,
            &mut self.terrain,
            &mut self.symbol,
            &mut self.icon,
            &mut self.sprite,
            &mut self.puck,
            &mut self.mask,
            &mut self.scrim,
            &mut self.fill_globe,
            &mut self.line_globe,
            &mut self.ribbon_globe,
            &mut self.symbol_globe,
            &mut self.icon_globe,
            &mut self.moon,
        ];
        // SAFETY: all handles belong to `device` and the device is idle.
        unsafe {
            for p in pipelines {
                if *p != vk::Pipeline::null() {
                    device.destroy_pipeline(*p, None);
                    *p = vk::Pipeline::null();
                }
            }
            for l in [&mut self.symbol_layout, &mut self.moon_layout, &mut self.layout] {
                if *l != vk::PipelineLayout::null() {
                    device.destroy_pipeline_layout(*l, None);
                    *l = vk::PipelineLayout::null();
                }
            }
            if self.moon_ds_layout != vk::DescriptorSetLayout::null() {
                device.destroy_descriptor_set_layout(self.moon_ds_layout, None);
                self.moon_ds_layout = vk::DescriptorSetLayout::null();
            }
        }
    }
}

fn create_pipeline_layout(
    device: &ash::Device,
    info: &vk::PipelineLayoutCreateInfo<'_>,
    label: &str,
) -> Result<vk::PipelineLayout, String> {
    // SAFETY: `device` is a live Vulkan device and `info` borrows live ranges/layouts for the call.
    unsafe { device.create_pipeline_layout(info, None).map_err(|e| format!("{label} {e:?}")) }
}

fn cleanup_partial_layouts(
    device: &ash::Device,
    built: [Result<vk::Pipeline, String>; 6],
    layouts: &[vk::PipelineLayout],
    ds_layout: Option<vk::DescriptorSetLayout>,
) {
    // SAFETY: pipelines and layouts were created on `device` in this failed `Pipelines::new` call.
    unsafe {
        for p in built.into_iter().flatten() {
            device.destroy_pipeline(p, None);
        }
        for &l in layouts {
            device.destroy_pipeline_layout(l, None);
        }
        if let Some(ds) = ds_layout {
            device.destroy_descriptor_set_layout(ds, None);
        }
    }
}

fn destroy_shaders(device: &ash::Device, modules: &[vk::ShaderModule]) {
    // SAFETY: all shader modules belong to `device` and are no longer referenced after pipeline creation.
    unsafe {
        for &m in modules {
            device.destroy_shader_module(m, None);
        }
    }
}
