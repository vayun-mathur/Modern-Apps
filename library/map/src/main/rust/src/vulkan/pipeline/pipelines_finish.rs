//! Final assembly of the eighteen built pipelines for [`Pipelines::new`]:
//!
//! Split from `pipelines.rs` (file-length limit). The match, the success
//! construction and the failure cleanup move verbatim, in the same order.
use ash::vk;

use super::Pipelines;

/// Combine the built pipelines into [`Pipelines`]; on any failure, destroy
/// every pipeline that was created, then the layouts, in that order.
#[allow(clippy::too_many_arguments)]
pub(super) fn finish(
    device: &ash::Device,
    layout: vk::PipelineLayout,
    symbol_layout: vk::PipelineLayout,
    moon_layout: vk::PipelineLayout,
    moon_ds_layout: vk::DescriptorSetLayout,
    fill: Result<vk::Pipeline, String>,
    line: Result<vk::Pipeline, String>,
    ribbon: Result<vk::Pipeline, String>,
    depth: Result<vk::Pipeline, String>,
    building: Result<vk::Pipeline, String>,
    terrain: Result<vk::Pipeline, String>,
    symbol: Result<vk::Pipeline, String>,
    icon: Result<vk::Pipeline, String>,
    sprite: Result<vk::Pipeline, String>,
    puck: Result<vk::Pipeline, String>,
    mask: Result<vk::Pipeline, String>,
    scrim: Result<vk::Pipeline, String>,
    fill_globe: Result<vk::Pipeline, String>,
    line_globe: Result<vk::Pipeline, String>,
    ribbon_globe: Result<vk::Pipeline, String>,
    symbol_globe: Result<vk::Pipeline, String>,
    icon_globe: Result<vk::Pipeline, String>,
    moon: Result<vk::Pipeline, String>,
) -> Result<Pipelines, String> {
    match (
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
    ) {
        (
            Ok(fill),
            Ok(line),
            Ok(ribbon),
            Ok(depth),
            Ok(building),
            Ok(terrain),
            Ok(symbol),
            Ok(icon),
            Ok(sprite),
            Ok(puck),
            Ok(mask),
            Ok(scrim),
            Ok(fill_globe),
            Ok(line_globe),
            Ok(ribbon_globe),
            Ok(symbol_globe),
            Ok(icon_globe),
            Ok(moon),
        ) => Ok(Pipelines {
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
        }),
        (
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
        ) => {
            // SAFETY: every pipeline and layout here was created on `device` during this
            // failed `Pipelines::new` call and has never been submitted to a command buffer.
            unsafe {
                for created in [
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
                ]
                .into_iter()
                .flatten()
                {
                    device.destroy_pipeline(created, None);
                }
                device.destroy_pipeline_layout(symbol_layout, None);
                device.destroy_pipeline_layout(moon_layout, None);
                device.destroy_descriptor_set_layout(moon_ds_layout, None);
                device.destroy_pipeline_layout(layout, None);
            }
            Err("pipeline creation failed".into())
        }
    }
}
