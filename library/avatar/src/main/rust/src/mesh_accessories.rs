// 3D stylized glasses, facial hair, and headwear attachments (all head-bound).
//
// Included by `mesh.rs` (same module scope).

fn push_glasses_mesh(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let style = traits.glasses_style.clamp(0, 6);
    if style == 0 {
        return;
    }
    let frame = MaterialSlot::GlassesFrame;
    let lens = MaterialSlot::GlassesLens;
    let y = 1.315 + (traits.eye_height.clamp(0.0, 1.0) - 0.5) * 0.055;
    let z = 0.162;

    // Bridge + left/right temples reaching back to ears.
    head_box(out, [0.0, y + 0.008, z], [0.042, 0.012, 0.012], [0.0, 0.0, 0.0], frame, 1);
    for s in [-1.0f32, 1.0] {
        head_box(out, [s * 0.148, y + 0.004, 0.068], [0.014, 0.014, 0.19], [0.0, 0.0, 0.0], frame, 1);
    }

    match style {
        1 => {
            // Round frames: sculpted rounded rims + clear lenses.
            for s in [-1.0f32, 1.0] {
                let cx = s * 0.062;
                head_box(out, [cx, y + 0.036, z], [0.072, 0.013, 0.014], [0.0, 0.0, 0.0], frame, 1);
                head_box(out, [cx, y - 0.036, z], [0.072, 0.013, 0.014], [0.0, 0.0, 0.0], frame, 1);
                head_box(out, [cx - 0.038, y, z], [0.013, 0.068, 0.014], [0.0, 0.0, 0.0], frame, 1);
                head_box(out, [cx + 0.038, y, z], [0.013, 0.068, 0.014], [0.0, 0.0, 0.0], frame, 1);
                head_box(out, [cx, y, z - 0.004], [0.062, 0.058, 0.005], [0.0, 0.0, 0.0], lens, 1);
            }
        }
        2 => {
            // Square frames: crisp bold rectangles.
            for s in [-1.0f32, 1.0] {
                let cx = s * 0.066;
                head_box(out, [cx, y + 0.03, z], [0.088, 0.015, 0.016], [0.0, 0.0, 0.0], frame, 1);
                head_box(out, [cx, y - 0.03, z], [0.088, 0.015, 0.016], [0.0, 0.0, 0.0], frame, 1);
                head_box(out, [cx - 0.043, y, z], [0.015, 0.062, 0.016], [0.0, 0.0, 0.0], frame, 1);
                head_box(out, [cx + 0.043, y, z], [0.015, 0.062, 0.016], [0.0, 0.0, 0.0], frame, 1);
                head_box(out, [cx, y, z - 0.004], [0.072, 0.046, 0.005], [0.0, 0.0, 0.0], lens, 1);
            }
        }
        3 => {
            // Aviator / Shades: double brow bar + dark tinted teardrop lenses.
            head_box(out, [0.0, y + 0.036, z + 0.002], [0.165, 0.012, 0.014], [0.0, 0.0, 0.0], frame, 1);
            for s in [-1.0f32, 1.0] {
                let cx = s * 0.066;
                head_box(out, [cx, y - 0.004, z], [0.094, 0.072, 0.016], [0.0, 0.0, s * -6.0], frame, 1);
                head_box(out, [cx, y - 0.004, z + 0.004], [0.082, 0.058, 0.012], [0.0, 0.0, s * -6.0], lens, 1);
            }
        }
        4 => {
            // Half-Rim: bold upper browline bar + sleek lower lens edge.
            for s in [-1.0f32, 1.0] {
                let cx = s * 0.065;
                head_box(out, [cx, y + 0.028, z + 0.002], [0.092, 0.019, 0.018], [0.0, 0.0, s * -4.0], frame, 1);
                head_box(out, [cx, y - 0.004, z - 0.003], [0.08, 0.048, 0.006], [0.0, 0.0, 0.0], lens, 1);
            }
        }
        _ => {
            // Sport / Cat-Eye (styles 5..6): angled wraparound frames.
            for s in [-1.0f32, 1.0] {
                let cx = s * 0.068;
                head_box(out, [cx, y + 0.026, z], [0.096, 0.018, 0.018], [0.0, s * -10.0, s * 10.0], frame, 1);
                head_box(out, [cx, y - 0.024, z], [0.082, 0.014, 0.015], [0.0, s * -10.0, s * 6.0], frame, 1);
                head_box(out, [cx, y, z - 0.003], [0.08, 0.042, 0.006], [0.0, s * -10.0, s * 8.0], lens, 1);
            }
        }
    }
}

fn push_beard_mesh(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let style = traits.beard_style.clamp(0, 5);
    if style == 0 {
        return;
    }
    let beard = MaterialSlot::Beard;
    let mouth_y = 1.192 + (traits.mouth_height.clamp(0.0, 1.0) - 0.5) * 0.045;

    match style {
        1 => {
            // Mustache: curved two-wing sculpted mustache.
            for s in [-1.0f32, 1.0] {
                head_box(out, [s * 0.036, mouth_y + 0.03, 0.153], [0.068, 0.026, 0.024], [0.0, 0.0, s * -14.0], beard, 1);
            }
        }
        2 => {
            // Goatee: mustache + sculpted chin beard.
            for s in [-1.0f32, 1.0] {
                head_box(out, [s * 0.032, mouth_y + 0.028, 0.152], [0.056, 0.022, 0.022], [0.0, 0.0, s * -10.0], beard, 1);
            }
            head_box(out, [0.0, 1.105, 0.125], [0.105, 0.088, 0.065], [10.0, 0.0, 0.0], beard, 2);
        }
        3 => {
            // Full Beard: contoured jaw, cheeks, chin, and mustache.
            head_box(out, [0.0, 1.105, 0.082], [0.255, 0.115, 0.175], [0.0, 0.0, 0.0], beard, 2);
            for s in [-1.0f32, 1.0] {
                head_box(out, [s * 0.122, 1.185, 0.068], [0.055, 0.125, 0.135], [0.0, 0.0, s * 6.0], beard, 1);
                head_box(out, [s * 0.036, mouth_y + 0.028, 0.153], [0.068, 0.024, 0.024], [0.0, 0.0, s * -10.0], beard, 1);
            }
        }
        4 => {
            // Stubble: close-fitting tight chin/jawline contour.
            head_box(out, [0.0, 1.11, 0.065], [0.235, 0.075, 0.165], [0.0, 0.0, 0.0], beard, 1);
        }
        _ => {
            // Anchor / Soul Patch (style 5).
            head_box(out, [0.0, 1.115, 0.135], [0.075, 0.072, 0.045], [8.0, 0.0, 0.0], beard, 1);
        }
    }
}

fn push_hat_mesh(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let style = traits.hat_style.clamp(0, 5);
    if style == 0 {
        return;
    }
    let hat = MaterialSlot::Hat;
    let accent = MaterialSlot::HatAccent;

    match style {
        1 => {
            // Baseball Cap: fitted dome + forward visor brim + top button + stripe.
            head_box(out, [0.0, 1.445, -0.005], [0.345, 0.14, 0.335], [0.0, 0.0, 0.0], hat, 2);
            head_box(out, [0.0, 1.398, 0.215], [0.29, 0.026, 0.19], [10.0, 0.0, 0.0], hat, 2);
            head_box(out, [0.0, 1.415, 0.158], [0.11, 0.048, 0.028], [0.0, 0.0, 0.0], accent, 1);
            head_box(out, [0.0, 1.522, 0.0], [0.042, 0.026, 0.042], [0.0, 0.0, 0.0], accent, 1);
        }
        2 => {
            // Beanie: cozy ribbed cuff + tilted knit dome + fluffy top pom-pom.
            head_box(out, [0.0, 1.415, -0.01], [0.352, 0.068, 0.342], [-6.0, 0.0, 0.0], accent, 2);
            head_box(out, [0.0, 1.48, -0.032], [0.315, 0.135, 0.31], [-14.0, 0.0, 0.0], hat, 2);
            head_box(out, [0.0, 1.572, -0.07], [0.088, 0.088, 0.088], [0.0, 0.0, 0.0], accent, 1);
        }
        3 => {
            // Crown: royal gold circlet + 5 sculpted spires + jewel accent band.
            head_box(out, [0.0, 1.468, 0.0], [0.245, 0.06, 0.245], [0.0, 0.0, 0.0], accent, 2);
            head_box(out, [0.0, 1.465, 0.125], [0.042, 0.036, 0.022], [0.0, 0.0, 0.0], hat, 1);
            let spires: [[f32; 3]; 5] = [
                [0.0, 1.525, 0.105],
                [-0.095, 1.518, 0.05],
                [0.095, 1.518, 0.05],
                [-0.085, 1.518, -0.085],
                [0.085, 1.518, -0.085],
            ];
            for pos in spires {
                head_box(out, pos, [0.045, 0.082, 0.045], [0.0, 45.0, 0.0], accent, 1);
            }
        }
        4 => {
            // Headphones: padded over-head band + cushioned earcups with accent rings.
            head_box(out, [0.0, 1.49, -0.005], [0.34, 0.042, 0.072], [0.0, 0.0, 0.0], hat, 2);
            for s in [-1.0f32, 1.0] {
                head_box(out, [s * 0.175, 1.385, -0.005], [0.032, 0.185, 0.052], [0.0, 0.0, s * -6.0], hat, 1);
                head_box(out, [s * 0.188, 1.26, -0.005], [0.068, 0.125, 0.118], [0.0, 0.0, 0.0], hat, 2);
                head_box(out, [s * 0.214, 1.26, -0.005], [0.028, 0.082, 0.078], [0.0, 0.0, 0.0], accent, 1);
            }
        }
        _ => {
            // Headband (style 5): sporty forehead band + accent emblem.
            head_box(out, [0.0, 1.408, 0.0], [0.342, 0.052, 0.325], [0.0, 0.0, 0.0], hat, 2);
            head_box(out, [0.0, 1.408, 0.165], [0.082, 0.032, 0.022], [0.0, 0.0, 0.0], accent, 1);
        }
    }
}
