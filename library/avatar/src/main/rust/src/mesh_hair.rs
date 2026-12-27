// 3D stylized procedural hairstyles (12 distinct silhouettes: Short, Spiky,
// Side Part, Bob, Long, Curly/Afro, Top Bun, Bald, plus 4 bonus styles).
//
// Included by `mesh.rs` (same module scope).

fn push_hair_mesh(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let style = traits.hair_style.rem_euclid(12);
    if style == 7 {
        // Bald: clean bare head silhouette.
        return;
    }
    let hair = MaterialSlot::Hair;
    let accent = MaterialSlot::HatAccent;

    // Fitted crown cap shared by all haired styles except mohawk/afro.
    if style != 5 && style != 11 {
        head_box(out, [0.0, 1.385, -0.015], [0.325, 0.145, 0.305], [0.0, 0.0, 0.0], hair, 2);
        head_box(out, [0.0, 1.29, -0.132], [0.295, 0.21, 0.085], [0.0, 0.0, 0.0], hair, 2);
    }

    match style {
        0 => {
            // Short: neat front fringe & tapered sideburns.
            head_box(out, [0.0, 1.405, 0.112], [0.26, 0.068, 0.085], [8.0, 0.0, 0.0], hair, 1);
            for s in [-1.0f32, 1.0] {
                head_box(out, [s * 0.15, 1.325, 0.01], [0.048, 0.14, 0.17], [0.0, 0.0, 0.0], hair, 1);
            }
        }
        1 => {
            // Spiky: dynamic swept 3D hair spikes across the crown.
            let spikes: [([f32; 3], [f32; 3], [f32; 3]); 7] = [
                ([0.0, 1.49, 0.05], [0.075, 0.14, 0.08], [26.0, 0.0, 0.0]),
                ([-0.08, 1.475, 0.06], [0.07, 0.13, 0.075], [22.0, 0.0, 24.0]),
                ([0.08, 1.475, 0.06], [0.07, 0.13, 0.075], [22.0, 0.0, -24.0]),
                ([-0.115, 1.435, -0.02], [0.068, 0.125, 0.075], [-6.0, 0.0, 38.0]),
                ([0.115, 1.435, -0.02], [0.068, 0.125, 0.075], [-6.0, 0.0, -38.0]),
                ([-0.055, 1.48, -0.06], [0.075, 0.13, 0.08], [-24.0, 0.0, 14.0]),
                ([0.055, 1.48, -0.06], [0.075, 0.13, 0.08], [-24.0, 0.0, -14.0]),
            ];
            for (pos, size, rot) in spikes {
                head_box(out, pos, size, rot, hair, 1);
            }
        }
        2 => {
            // Side Part: sculpted asymmetric sweep across forehead.
            head_box(out, [-0.045, 1.418, 0.11], [0.22, 0.082, 0.095], [10.0, -8.0, -14.0], hair, 2);
            head_box(out, [0.105, 1.405, 0.095], [0.11, 0.068, 0.09], [8.0, 10.0, 18.0], hair, 1);
            for s in [-1.0f32, 1.0] {
                head_box(out, [s * 0.154, 1.32, -0.005], [0.05, 0.15, 0.19], [0.0, 0.0, 0.0], hair, 1);
            }
        }
        3 => {
            // Bob: smooth rounded chin-length curtains framing the cheeks.
            head_box(out, [0.0, 1.405, 0.115], [0.28, 0.065, 0.078], [6.0, 0.0, 0.0], hair, 1);
            head_box(out, [0.0, 1.205, -0.142], [0.33, 0.24, 0.10], [6.0, 0.0, 0.0], hair, 2);
            for s in [-1.0f32, 1.0] {
                head_box(out, [s * 0.162, 1.235, 0.008], [0.072, 0.26, 0.21], [0.0, 0.0, s * 6.0], hair, 2);
            }
        }
        4 => {
            // Long: flowing back mane + layered side locks reaching past shoulders.
            let head = j("head");
            let chest = j("chest");
            head_box(out, [0.0, 1.405, 0.11], [0.28, 0.065, 0.08], [8.0, 0.0, 0.0], hair, 1);
            box_skinned(out, &Part {
                center: [0.0, 1.07, -0.15],
                size: [0.36, 0.44, 0.11],
                joint: head,
                blend_joint: chest,
                blend: 0.35,
                slot: hair,
                subdiv: 2,
            });
            for s in [-1.0f32, 1.0] {
                box_skinned(out, &Part {
                    center: [s * 0.172, 1.15, -0.005],
                    size: [0.075, 0.38, 0.19],
                    joint: head,
                    blend_joint: chest,
                    blend: 0.25,
                    slot: hair,
                    subdiv: 2,
                });
            }
        }
        5 => {
            // Curly / Afro: lush overlapping rounded curls around the crown.
            let puffs: [([f32; 3], [f32; 3]); 9] = [
                ([0.0, 1.45, -0.01], [0.38, 0.22, 0.36]),
                ([-0.145, 1.38, -0.01], [0.16, 0.19, 0.26]),
                ([0.145, 1.38, -0.01], [0.16, 0.19, 0.26]),
                ([0.0, 1.34, -0.14], [0.34, 0.24, 0.16]),
                ([-0.11, 1.48, 0.08], [0.15, 0.14, 0.14]),
                ([0.11, 1.48, 0.08], [0.15, 0.14, 0.14]),
                ([0.0, 1.51, 0.04], [0.18, 0.14, 0.16]),
                ([-0.14, 1.28, -0.08], [0.14, 0.16, 0.16]),
                ([0.14, 1.28, -0.08], [0.14, 0.16, 0.16]),
            ];
            for (pos, size) in puffs {
                head_box(out, pos, size, [0.0, 0.0, 0.0], hair, 1);
            }
        }
        6 => {
            // Top Bun: sleek pulled-back crown + sculpted high bun + hair tie.
            head_box(out, [0.0, 1.525, -0.02], [0.145, 0.125, 0.145], [0.0, 0.0, 0.0], hair, 2);
            head_box(out, [0.0, 1.462, -0.02], [0.12, 0.028, 0.12], [0.0, 0.0, 0.0], accent, 1);
        }
        8 => {
            // Ponytail: high back sweep + hairband.
            head_box(out, [0.0, 1.36, -0.20], [0.11, 0.11, 0.11], [0.0, 0.0, 0.0], accent, 1);
            head_box(out, [0.0, 1.23, -0.245], [0.135, 0.30, 0.12], [18.0, 0.0, 0.0], hair, 2);
        }
        9 => {
            // Twin Puffs / Pigtails: playful twin side puffs.
            for s in [-1.0f32, 1.0] {
                head_box(out, [s * 0.215, 1.40, -0.03], [0.13, 0.13, 0.13], [0.0, 0.0, 0.0], hair, 2);
                head_box(out, [s * 0.168, 1.395, -0.03], [0.032, 0.07, 0.07], [0.0, 0.0, 0.0], accent, 1);
            }
        }
        10 => {
            // Pompadour: high dramatic swept-back front wave.
            head_box(out, [0.0, 1.465, 0.085], [0.22, 0.135, 0.21], [-18.0, 0.0, 0.0], hair, 2);
            for s in [-1.0f32, 1.0] {
                head_box(out, [s * 0.148, 1.33, -0.01], [0.045, 0.13, 0.18], [0.0, 0.0, 0.0], hair, 1);
            }
        }
        _ => {
            // Mohawk (11): bold central crest running front to back.
            head_box(out, [0.0, 1.47, 0.01], [0.095, 0.145, 0.32], [0.0, 0.0, 0.0], hair, 2);
            head_box(out, [0.0, 1.33, -0.155], [0.085, 0.21, 0.09], [0.0, 0.0, 0.0], hair, 1);
        }
    }
}
