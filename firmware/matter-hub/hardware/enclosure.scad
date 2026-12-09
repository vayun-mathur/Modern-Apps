// MA Wi-Fi Matter Hub (u-blox IRIS-W106-10B) — Snap-fit USB-C Enclosure
// Fits 24 x 38 x 1.6 mm PCB. Print in PLA/PETG/ABS (NO carbon/metallic filament).
// $fn = 48;

$fn = 48;

pcb_w = 24.0;
pcb_l = 38.0;
pcb_t = 1.6;
clear = 0.35;
wall = 1.8;
floor_t = 1.6;
top_h = 5.4;   // clears IRIS-W106 (2.1mm) + USB-C (3.2mm) + headroom
bot_h = 2.0;   // underside clearance

outer_w = pcb_w + 2 * (wall + clear);
outer_l = pcb_l + 2 * (wall + clear);
outer_h = floor_t + bot_h + pcb_t + top_h;
corner_r = 3.0;

module rounded_box(w, l, h, r) {
    linear_extrude(height = h)
        offset(r = r) offset(r = -r)
            square([w, l], center = true);
}

module bottom_shell() {
    difference() {
        rounded_box(outer_w, outer_l, outer_h - 1.4, corner_r);
        // Inner cavity
        translate([0, 0, floor_t])
            rounded_box(pcb_w + 2 * clear, pcb_l + 2 * clear, outer_h, 1.5);
        // USB-C opening at -Y end
        translate([0, -outer_l / 2, floor_t + bot_h + pcb_t + 1.6])
            cube([9.6, wall * 3, 3.8], center = true);
        // Reset pinhole on +X side near button SW1
        translate([outer_w / 2, -6.0, floor_t + bot_h + pcb_t + 1.5])
            rotate([0, 90, 0]) cylinder(d = 2.2, h = wall * 3, center = true);
    }
    // Four corner PCB support standoffs (stay away from +Y antenna keep-out)
    for (sx = [-1, 1], sy = [-1, 1]) {
        translate([sx * (pcb_w / 2 - 1.5), sy * (pcb_l / 2 - 1.5), floor_t])
            cylinder(d = 3.0, h = bot_h);
    }
}

module top_lid() {
    difference() {
        union() {
            rounded_box(outer_w, outer_l, 1.6, corner_r);
            // Snap lip inside cavity
            translate([0, 0, 1.6])
                difference() {
                    rounded_box(pcb_w + clear, pcb_l + clear, 1.6, 1.4);
                    rounded_box(pcb_w - 2.0, pcb_l - 2.0, 2.0, 1.0);
                }
        }
        // Status RGB LED light-pipe hole
        translate([0, -4.0, -0.5]) cylinder(d = 2.4, h = 4.0);
        // Passive ventilation slots over buck regulator (-Y half, away from +Y antenna)
        for (y = [-12, -9]) {
            translate([0, y, -0.5])
                cube([12.0, 1.2, 4.0], center = true);
        }
    }
}

// Render side by side for single-plate 3D printing
translate([-outer_w * 0.65, 0, 0]) bottom_shell();
translate([outer_w * 0.65, 0, 0]) top_lid();
