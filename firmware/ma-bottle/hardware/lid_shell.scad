// MA Smart Water Bottle — Parametric IP67 Smart Lid Enclosure
// Fits standard 53 mm wide-mouth insulated stainless bottles (Hydro Flask / Nalgene / Takeya).
// Print in food-safe PETG or ABS/PC (RF-transparent — NO carbon-filled or metallic filament).
//
// Assembly stack (bottom to top):
//   1. Food-grade silicone O-ring (ID 50 mm x CS 3.0 mm) in radial/axial bottle-mouth groove
//   2. Laser-cut 12.0 mm Ø x 1.0 mm clear optical polycarbonate window bonded into center recess
//   3. Black matte EPDM optical baffle ring between window and VL53L4CD on B.Cu
//   4. 42.0 mm Ø x 1.0 mm 4-layer smart-lid PCB (4x M2 brass heat-set inserts / standoffs)
//   5. 250 mAh LiPo pouch (20 x 25 x 5 mm) resting on South half of PCB (away from North BLE ant)
//   6. Snap/ultrasonic-welded top cap with flush 2-pin magnetic pogo charge contacts & LED light-pipe

$fn = 96;

// --- Parametric Bottle & PCB Dimensions (mm) ---
bottle_mouth_id  = 53.0;  // Standard wide-mouth stainless bottle inner bore
lid_outer_d      = 66.0;  // Outer knurled grip diameter
thread_skirt_id  = 57.6;  // Inner diameter of bottle outer thread skirt (fit per bottle brand)
thread_skirt_h   = 15.0;  // Depth of threaded collar over bottle neck
plug_d           = 51.8;  // Silicone-sealed inner plug entering the 53 mm mouth
plug_h           = 10.0;  // Plug depth into bottle neck

oring_groove_d   = 47.0;  // Groove root diameter for ID 50 x CS 3.0 mm silicone O-ring
oring_groove_w   = 3.4;   // Groove axial height
oring_z          = 4.0;   // Height from plug bottom

pcb_d            = 42.0;  // Circular 4-layer PCB diameter
pcb_clearance    = 0.4;   // Radial clearance in PCB bay
pcb_t            = 1.0;   // PCB thickness
pcb_bay_h        = 11.0;  // Clears PCB (1 mm) + ANNA-B402 (1.2 mm) + 502025 LiPo (5.5 mm) + gap

window_d         = 12.2;  // Recess for 12.0 mm Ø x 1.0 mm clear optical polycarbonate disc
window_t         = 1.2;   // Window seat depth (+ silicone adhesive bed)
aperture_d       = 7.0;   // Clear 18-deg FoV optical aperture below VL53L4CD

pogo_pitch       = 2.54;  // 2-pin magnetic pogo charge contact spacing
pogo_pin_d       = 1.8;   // Waterproof flanged pogo barrel hole diameter
magnet_d         = 4.1;   // N52 alignment magnet pocket diameter (2x flanking pogo pins)
magnet_h         = 2.1;   // Magnet pocket depth

ntc_port_d       = 3.2;   // Potted waterproof NTC thermal slug port
tds_pin_d        = 1.6;   // Optional 316L stainless TDS probe pin ports (DNP: leave plugged)
include_tds      = true;

// --- Lower Lid Body (Bottle Plug + Thread Skirt + Sealed Optical Window + PCB Bay) ---
module lid_lower_body() {
    base_z = plug_h;          // Floor separating wet bottle interior from dry PCB chamber
    floor_t = 3.0;            // Solid divider wall thickness
    total_lower_h = base_z + floor_t + pcb_bay_h;

    difference() {
        union() {
            // Inner sealing plug entering the 53 mm bottle bore
            cylinder(d = plug_d, h = plug_h);

            // Outer threaded skirt + upper electronics housing
            translate([0, 0, base_z - thread_skirt_h + 6.0])
                cylinder(d = lid_outer_d, h = total_lower_h - (base_z - thread_skirt_h + 6.0));

            // Tactile vertical grip ribs around upper lid exterior
            for (a = [0 : 15 : 345]) {
                rotate([0, 0, a])
                    translate([lid_outer_d / 2 - 0.3, 0, base_z])
                        cylinder(d = 1.6, h = floor_t + pcb_bay_h - 1.0, $fn = 16);
            }
        }

        // Hollow annular channel for bottle neck + threads (between plug_d and thread_skirt_id)
        translate([0, 0, -0.1])
            difference() {
                cylinder(d = thread_skirt_id, h = base_z + 0.1);
                cylinder(d = plug_d + 0.1, h = base_z + 0.2);
            }

        // Radial silicone O-ring groove around inner plug (IP67 bottle seal)
        translate([0, 0, oring_z])
            difference() {
                cylinder(d = plug_d + 1.0, h = oring_groove_w);
                cylinder(d = oring_groove_d, h = oring_groove_w);
            }

        // Dry electronics PCB bay (above floor_t)
        translate([0, 0, base_z + floor_t])
            cylinder(d = pcb_d + pcb_clearance, h = pcb_bay_h + 0.5);

        // Top cap lip step for adhesive/ultrasonic IP67 lid weld
        translate([0, 0, total_lower_h - 2.0])
            cylinder(d = lid_outer_d - 6.0, h = 2.5);

        // Centered optical polycarbonate window recess (wet underside)
        translate([0, 0, -0.1])
            cylinder(d = window_d, h = window_t + 0.1);

        // Conical 20-deg clear optical tunnel from polycarbonate window up to VL53L4CD on B.Cu
        translate([0, 0, window_t - 0.1])
            cylinder(d1 = aperture_d + 1.6, d2 = aperture_d, h = base_z + floor_t - window_t + 0.3);

        // Potted NTC thermal probe port (offset at South, y = -15 mm)
        translate([0, -15.0, -0.1])
            cylinder(d = ntc_port_d, h = base_z + floor_t + 0.3);

        // Optional 2-pin 316L stainless TDS electrode ports (y = -15 mm, x = +/-4 mm)
        if (include_tds) {
            for (sx = [-4.0, 4.0]) {
                translate([sx, -15.0, -0.1])
                    cylinder(d = tds_pin_d, h = base_z + floor_t + 0.3);
            }
        }
    }

    // Four PCB mounting standoffs (R = 17.5 mm at 45/135/225/315 deg, match ma_bottle.kicad_pcb)
    for (a = [45, 135, 225, 315]) {
        rotate([0, 0, a])
            translate([17.5, 0, base_z + floor_t])
                difference() {
                    cylinder(d = 4.6, h = 2.2);
                    translate([0, 0, -0.1]) cylinder(d = 1.8, h = 2.5); // M2 self-tapping pilot
                }
    }
}

// --- Upper Cap (RF-Transparent Dome + Magnetic Pogo Charge Contacts + LED Light-Pipe) ---
module lid_top_cap() {
    cap_wall = 2.4;
    cap_step_h = 2.0;

    difference() {
        union() {
            // Outer flush cap disc
            cylinder(d = lid_outer_d, h = cap_wall);
            // Inner sealing spigot mating into lid_lower_body weld step
            translate([0, 0, cap_wall])
                cylinder(d = lid_outer_d - 6.3, h = cap_step_h);
        }

        // Hollow interior cavity for LiPo clearance & BLE antenna headroom
        translate([0, 0, cap_wall - 0.6])
            cylinder(d = pcb_d + 2.0, h = cap_step_h + 1.0);

        // 2-pin magnetic pogo charge contacts (East side, matching J1 at x = +12 mm)
        for (sy = [-pogo_pitch / 2, pogo_pitch / 2]) {
            translate([12.0, sy, -0.1])
                cylinder(d = pogo_pin_d, h = cap_wall + cap_step_h + 0.3);
        }

        // Dual N52 magnetic alignment pockets flanking the pogo pins (blind from outside, 0.5 mm skin)
        for (sy = [-6.5, 6.5]) {
            translate([12.0, sy, 0.5])
                cylinder(d = magnet_d, h = magnet_h);
        }

        // Translucent 2.0 mm light-pipe hole directly above centered RGB LED1
        translate([0, 0, -0.1])
            cylinder(d = 2.0, h = cap_wall + 0.3);
    }
}

// Render both halves side by side for single-plate 3D printing
translate([-38, 0, 0]) lid_lower_body();
translate([38, 0, 0])  lid_top_cap();
