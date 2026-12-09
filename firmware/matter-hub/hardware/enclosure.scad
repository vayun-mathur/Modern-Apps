// MA Wi-Fi Matter Hub (u-blox IRIS-W106-10B) — Snap-fit USB-C Enclosure
// Fits 35 x 42 x 1.6 mm 4-layer PCB (10.2 mm GND plane on both sides of IRIS-W106).
// Print in PLA/PETG/ABS (NO carbon/metallic filament — degrades 2.4/5 GHz PCB antenna).

$fn = 48;

pcb_w = 35.0;
pcb_l = 42.0;
pcb_t = 1.6;
clear = 0.35;
wall = 1.8;
floor_t = 1.6;
top_h = 5.4;   // clears IRIS-W106 (2.1 mm) + USB-C (3.2 mm) + FXL0420 (2.0 mm) + headroom
bot_h = 2.0;   // underside clearance

outer_w = pcb_w + 2 * (wall + clear);
outer_l = pcb_l + 2 * (wall + clear);
outer_h = floor_t + bot_h + pcb_t + top_h;
corner_r = 3.0;

// Component positions in enclosure frame (PCB centered at (0,0), +Y = antenna, -Y = USB-C):
//   D1  (FM-B2020RGBA-HG RGB LED) : ( 0.0, -5.5)  [KiCad (100.0, 105.5)]
//   SW1 (TS-1187A-B-A-B top push) : (13.2,  2.0)  [KiCad (113.2,  98.0)]
//   U2/L1 (AP63203 + FXL0420)     : (11.5, -11.0) [KiCad (111.5, 111.0)]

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
        // USB-C opening at -Y end (centered on J1 at X = 0)
        translate([0, -outer_l / 2, floor_t + bot_h + pcb_t + 1.6])
            cube([9.6, wall * 3, 3.8], center = true);
    }
    // Four corner PCB support standoffs (away from +Y antenna keep-out)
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
        // Status RGB LED light-pipe hole directly over D1 (0.0, -5.5)
        translate([0.0, -5.5, -0.5]) cylinder(d = 2.6, h = 4.0);
        // Reset/pair pinhole directly over top-actuated SW1 (+13.2, +2.0)
        translate([13.2, 2.0, -0.5]) cylinder(d = 2.4, h = 4.0);
        // Passive ventilation slots over AP63203 buck regulator (-Y/+X quadrant, away from +Y antenna)
        for (y = [-14.0, -11.0, -8.0]) {
            translate([9.0, y, -0.5])
                cube([11.0, 1.2, 4.0], center = true);
        }
    }
}

// Render side by side for single-plate 3D printing
translate([-outer_w * 0.65, 0, 0]) bottom_shell();
translate([outer_w * 0.65, 0, 0]) top_lid();
