use super::bind_state::{bind_geometry, push_and_draw_bound, push_and_draw_indexed, BindState};
use super::fog::tile_offscreen;
use super::{
    anchors_for, argb_to_rgba, scale_alpha, Overlay, Renderer, RouteBuffers, UserPuck, ARROW_COLOR,
    ARROW_DP, BUILDINGS_DRAW_MIN_ZOOM, IDENTITY, PUCK_COLOR, PUCK_CONE_DP,
    PUCK_CONE_HALF_STROKE_DP, PUCK_DOT_DP, PUCK_QUAD_DP, PUCK_RIM_DP, QUAD_INDICES, SCRIM_COLOR,
    TRAFFIC_WIDTH_DP, VEHICLE_RING_DP, VEHICLE_RING_QUAD_DP,
};
use crate::camera::Camera;
use crate::marker::{Marker, MARKER_SIZE_DP};
use crate::style::paint::Stroke;
use crate::style::{Layer, LayerKind, Palette};
use crate::tile::select;
use crate::vulkan::pipeline::{Push, MORPH_NONE, NO_MARKINGS};
use ash::vk;
use std::collections::{HashMap, HashSet};
use tilecodec::mamaps::dict::LAYER_JUNCTION;

include!("record_extra2_s1.rs");
