//! Split-screen viewport layout for 1–4 simultaneous human players.
//!
//! Coordinates use a top-left origin (`y = 0` at top of framebuffer) matching
//! Vulkan viewports and Jetpack Compose overlays; [`ViewportRect::to_gl_y`]
//! converts to OpenGL ES's bottom-left origin so both backends place P1..P4 in
//! the exact same screen quadrants.

/// Maximum simultaneous split-screen players (2×2 grid).
pub const MAX_SPLIT_PLAYERS: usize = 4;

/// Dark divider border thickness between split-screen panes, in pixels.
pub const SPLIT_BORDER_PX: u32 = 4;

/// Dark neutral divider/backdrop clear color used between split-screen panes.
pub const SPLIT_BG_COLOR: [f32; 3] = [0.06, 0.07, 0.10];

/// One player's screen viewport rectangle in top-left pixel coordinates.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ViewportRect {
    /// Left edge in pixels (`0..surface_width`).
    pub x: u32,
    /// Top edge in pixels (`0..surface_height`).
    pub y: u32,
    /// Pane width in pixels (`>= 1`).
    pub width: u32,
    /// Pane height in pixels (`>= 1`).
    pub height: u32,
    /// Human seat index (`0..4`) rendered into this pane.
    pub seat: usize,
}

impl ViewportRect {
    /// Convert top-left `y` to OpenGL ES bottom-left `y` for `glViewport`/`glScissor`.
    pub fn to_gl_y(self, surface_height: u32) -> u32 {
        surface_height.saturating_sub(self.y.saturating_add(self.height))
    }

    /// Aspect ratio (`width / height`), clamped safely above zero.
    pub fn aspect(self) -> f32 {
        self.width.max(1) as f32 / self.height.max(1) as f32
    }
}

/// Complete camera + viewport parameters for one render pass in a frame.
#[derive(Debug, Clone, Copy)]
pub struct ViewportPass {
    /// Destination screen rectangle + seat index.
    pub rect: ViewportRect,
    /// Perspective view-projection matrix for this pane's aspect ratio.
    pub view_proj: [[f32; 4]; 4],
    /// Camera world position (fog origin).
    pub cam_pos: [f32; 3],
    /// Elapsed race time in seconds (drives scrolling boost chevrons & caustics).
    pub time: f32,
    /// Underwater caustic/fog factor for this camera (`0.0` dry .. `1.0` submerged).
    pub underwater: f32,
}

/// Compute screen viewport rectangles for `human_count` (`1..=4`) players:
/// - `1`: full screen
/// - `2`: 2-pane horizontal split (P1 top, P2 bottom) with crisp divider
/// - `3`: 2×2 grid (P1 top-left, P2 top-right, P3 bottom-left; bottom-right reserved for HUD card)
/// - `4`: 2×2 grid (P1 top-left, P2 top-right, P3 bottom-left, P4 bottom-right)
pub fn compute_viewports(human_count: usize, surf_w: u32, surf_h: u32) -> Vec<ViewportRect> {
    let w = surf_w.max(1);
    let h = surf_h.max(1);
    let count = human_count.clamp(1, MAX_SPLIT_PLAYERS);
    if count == 1 {
        return vec![ViewportRect { x: 0, y: 0, width: w, height: h, seat: 0 }];
    }
    let border_y = if h > SPLIT_BORDER_PX + 2 { SPLIT_BORDER_PX } else { 0 };
    let top_h = ((h.saturating_sub(border_y)) / 2).max(1);
    let bot_y = (top_h + border_y).min(h.saturating_sub(1));
    let bot_h = h.saturating_sub(bot_y).max(1);

    if count == 2 {
        return vec![
            ViewportRect { x: 0, y: 0, width: w, height: top_h, seat: 0 },
            ViewportRect { x: 0, y: bot_y, width: w, height: bot_h, seat: 1 },
        ];
    }

    let border_x = if w > SPLIT_BORDER_PX + 2 { SPLIT_BORDER_PX } else { 0 };
    let left_w = ((w.saturating_sub(border_x)) / 2).max(1);
    let right_x = (left_w + border_x).min(w.saturating_sub(1));
    let right_w = w.saturating_sub(right_x).max(1);

    let mut rects = vec![
        ViewportRect { x: 0, y: 0, width: left_w, height: top_h, seat: 0 },
        ViewportRect { x: right_x, y: 0, width: right_w, height: top_h, seat: 1 },
        ViewportRect { x: 0, y: bot_y, width: left_w, height: bot_h, seat: 2 },
    ];
    if count == 4 {
        rects.push(ViewportRect { x: right_x, y: bot_y, width: right_w, height: bot_h, seat: 3 });
    }
    rects
}

#[cfg(test)]
mod tests {
    use super::*;

    fn overlaps(a: ViewportRect, b: ViewportRect) -> bool {
        let ax2 = a.x + a.width;
        let ay2 = a.y + a.height;
        let bx2 = b.x + b.width;
        let by2 = b.y + b.height;
        a.x < bx2 && ax2 > b.x && a.y < by2 && ay2 > b.y
    }

    #[test]
    fn single_player_fills_surface() {
        let v = compute_viewports(1, 1920, 1080);
        assert_eq!(v, vec![ViewportRect { x: 0, y: 0, width: 1920, height: 1080, seat: 0 }]);
        assert_eq!(compute_viewports(0, 1920, 1080), v);
    }

    #[test]
    fn two_player_splits_top_and_bottom_with_divider() {
        let v = compute_viewports(2, 1920, 1080);
        assert_eq!(v.len(), 2);
        assert_eq!(v[0].seat, 0);
        assert_eq!(v[1].seat, 1);
        assert_eq!(v[0].x, 0);
        assert_eq!(v[0].width, 1920);
        assert_eq!(v[1].width, 1920);
        assert!(!overlaps(v[0], v[1]));
        assert_eq!(v[1].y - (v[0].y + v[0].height), SPLIT_BORDER_PX);
        assert_eq!(v[1].y + v[1].height, 1080);
        // GLES Y-flip puts P1 on top half and P2 at bottom y=0.
        assert_eq!(v[1].to_gl_y(1080), 0);
        assert_eq!(v[0].to_gl_y(1080), 1080 - v[0].height);
    }

    #[test]
    fn three_and_four_player_use_two_by_two_grid() {
        let v3 = compute_viewports(3, 1920, 1080);
        assert_eq!(v3.len(), 3);
        assert_eq!(v3.iter().map(|r| r.seat).collect::<Vec<_>>(), vec![0, 1, 2]);

        let v4 = compute_viewports(4, 1920, 1080);
        assert_eq!(v4.len(), 4);
        assert_eq!(v4.iter().map(|r| r.seat).collect::<Vec<_>>(), vec![0, 1, 2, 3]);
        for i in 0..4 {
            assert!(v4[i].x + v4[i].width <= 1920);
            assert!(v4[i].y + v4[i].height <= 1080);
            assert!((v4[i].aspect() - (16.0 / 9.0)).abs() < 0.05);
            for j in (i + 1)..4 {
                assert!(!overlaps(v4[i], v4[j]), "panes {i} and {j} must not overlap");
            }
        }
        // Top-left P1, top-right P2, bottom-left P3, bottom-right P4.
        assert_eq!((v4[0].x, v4[0].y), (0, 0));
        assert!(v4[1].x > v4[0].width && v4[1].y == 0);
        assert!(v4[2].x == 0 && v4[2].y > v4[0].height);
        assert!(v4[3].x > v4[0].width && v4[3].y > v4[0].height);
        // More than 4 players clamps to 4 viewports.
        assert_eq!(compute_viewports(8, 1920, 1080), v4);
    }

    #[test]
    fn degenerate_surfaces_stay_in_bounds() {
        for (w, h) in [(0, 0), (1, 1), (3, 3), (7, 5)] {
            for n in 1..=4 {
                let rects = compute_viewports(n, w, h);
                assert_eq!(rects.len(), n);
                for r in rects {
                    assert!(r.width >= 1 && r.height >= 1);
                    assert!(r.x + r.width <= w.max(1));
                    assert!(r.y + r.height <= h.max(1));
                }
            }
        }
    }
}
