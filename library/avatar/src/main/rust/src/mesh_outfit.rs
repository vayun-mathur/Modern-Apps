// 3D outfit torso, sleeves, collar/hood/jacket/jersey styling, and sculpted
// arms + hands with thumbs.
//
// Included by `mesh.rs` (same module scope).

fn push_outfit_body(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let style = traits.outfit_style.rem_euclid(4);
    let spine = j("spine");
    let chest = j("chest");
    let neck = j("neck");
    let root = j("root");
    let shirt = MaterialSlot::Shirt;
    let accent = MaterialSlot::OutfitAccent;

    // Base torso (chest + waist).
    box_skinned(out, &Part {
        center: [0.0, 0.82, 0.0],
        size: [0.44, 0.31, 0.26],
        joint: chest,
        blend_joint: spine,
        blend: 0.25,
        slot: shirt,
        subdiv: 3,
    });
    box_skinned(out, &Part {
        center: [0.0, 0.58, 0.0],
        size: [0.38, 0.22, 0.24],
        joint: spine,
        blend_joint: root,
        blend: 0.30,
        slot: shirt,
        subdiv: 2,
    });

    // Outfit-specific 3D silhouette details.
    match style {
        0 => {
            // Tee: crisp crew-neck collar ring.
            box_skinned(out, &Part {
                center: [0.0, 0.975, 0.008],
                size: [0.18, 0.045, 0.16],
                joint: chest,
                blend_joint: neck,
                blend: 0.3,
                slot: accent,
                subdiv: 1,
            });
        }
        1 => {
            // Hoodie: draped rear hood, collar roll, twin drawstrings, kangaroo pocket.
            box_skinned(out, &Part {
                center: [0.0, 0.97, -0.105],
                size: [0.29, 0.11, 0.15],
                joint: chest,
                blend_joint: neck,
                blend: 0.25,
                slot: shirt,
                subdiv: 2,
            });
            box_skinned(out, &Part {
                center: [0.0, 0.965, 0.045],
                size: [0.21, 0.06, 0.15],
                joint: chest,
                blend_joint: neck,
                blend: 0.2,
                slot: accent,
                subdiv: 1,
            });
            for s in [-1.0f32, 1.0] {
                box_skinned(out, &Part {
                    center: [s * 0.055, 0.85, 0.138],
                    size: [0.018, 0.14, 0.018],
                    joint: chest,
                    blend_joint: spine,
                    blend: 0.15,
                    slot: accent,
                    subdiv: 1,
                });
            }
            box_skinned(out, &Part {
                center: [0.0, 0.62, 0.128],
                size: [0.24, 0.11, 0.045],
                joint: spine,
                blend_joint: chest,
                blend: 0.2,
                slot: accent,
                subdiv: 1,
            });
        }
        2 => {
            // Jacket: inner accent shirt panel + popped collar + open lapels.
            box_skinned(out, &Part {
                center: [0.0, 0.78, 0.118],
                size: [0.16, 0.36, 0.048],
                joint: chest,
                blend_joint: spine,
                blend: 0.25,
                slot: accent,
                subdiv: 1,
            });
            for s in [-1.0f32, 1.0] {
                box_skinned_rotated(
                    out,
                    &Part {
                        center: [s * 0.11, 0.90, 0.132],
                        size: [0.075, 0.15, 0.042],
                        joint: chest,
                        blend_joint: neck,
                        blend: 0.15,
                        slot: shirt,
                        subdiv: 1,
                    },
                    [0.0, 0.0, s * -12.0],
                );
            }
        }
        _ => {
            // Jersey (style 3): V-neck collar trim + bold horizontal chest stripe.
            box_skinned(out, &Part {
                center: [0.0, 0.96, 0.06],
                size: [0.18, 0.055, 0.15],
                joint: chest,
                blend_joint: neck,
                blend: 0.25,
                slot: accent,
                subdiv: 1,
            });
            box_skinned(out, &Part {
                center: [0.0, 0.80, 0.0],
                size: [0.455, 0.075, 0.275],
                joint: chest,
                blend_joint: spine,
                blend: 0.25,
                slot: accent,
                subdiv: 1,
            });
        }
    }

    // Arms + sculpted hands with thumbs (long sleeves for Hoodie/Jacket, short for Tee/Jersey).
    let long_sleeves = style == 1 || style == 2;
    for side in [-1.0f32, 1.0] {
        let (clav, upper, fore, hand) = if side < 0.0 {
            ("clavicle_L", "upperArm_L", "forearm_L", "hand_L")
        } else {
            ("clavicle_R", "upperArm_R", "forearm_R", "hand_R")
        };
        box_skinned(out, &Part {
            center: [side * 0.26, 0.90, 0.0],
            size: [0.13, 0.13, 0.145],
            joint: j(upper),
            blend_joint: j(clav),
            blend: 0.4,
            slot: shirt,
            subdiv: 2,
        });
        box_skinned(out, &Part {
            center: [side * 0.30, 0.74, 0.0],
            size: [0.115, 0.26, 0.125],
            joint: j(upper),
            blend_joint: j(clav),
            blend: 0.2,
            slot: shirt,
            subdiv: 2,
        });
        if style == 3 {
            // Jersey sleeve accent band.
            box_skinned(out, &Part {
                center: [side * 0.305, 0.64, 0.0],
                size: [0.122, 0.04, 0.132],
                joint: j(upper),
                blend_joint: j(fore),
                blend: 0.2,
                slot: accent,
                subdiv: 1,
            });
        }
        box_skinned(out, &Part {
            center: [side * 0.31, 0.50, 0.0],
            size: [0.102, 0.24, 0.112],
            joint: j(fore),
            blend_joint: j(upper),
            blend: 0.25,
            slot: if long_sleeves { shirt } else { MaterialSlot::Skin },
            subdiv: 2,
        });
        if long_sleeves {
            // Wrist cuff accent band.
            box_skinned(out, &Part {
                center: [side * 0.31, 0.405, 0.0],
                size: [0.108, 0.042, 0.118],
                joint: j(fore),
                blend_joint: j(hand),
                blend: 0.2,
                slot: accent,
                subdiv: 1,
            });
        }
        // Rounded hand + sculpted thumb (kept centered at [±0.31, 0.34, 0.0] for wave FK).
        box_skinned(out, &Part {
            center: [side * 0.31, 0.34, 0.0],
            size: [0.10, 0.10, 0.10],
            joint: j(hand),
            blend_joint: j(fore),
            blend: 0.3,
            slot: MaterialSlot::Skin,
            subdiv: 2,
        });
        box_skinned_rotated(
            out,
            &Part {
                center: [side * 0.265, 0.355, 0.038],
                size: [0.036, 0.056, 0.036],
                joint: j(hand),
                blend_joint: j(fore),
                blend: 0.2,
                slot: MaterialSlot::Skin,
                subdiv: 1,
            },
            [18.0, 0.0, side * 28.0],
        );
    }
}
