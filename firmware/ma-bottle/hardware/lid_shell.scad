// MA Smart Water Bottle — Parametric IP67 Smart Lid Enclosure
// Fits standard 53 mm wide-mouth insulated stainless bottles (Hydro Flask / Nalgene / Takeya).
// Print in food-safe PETG or ABS/PC (RF-transparent — NO carbon-filled or metallic filament).
// HAND-WASH ONLY (< 60 C max; do NOT place LiPo smart lid in dishwasher!).
//
// Assembly stack (bottom to top):
//   1. Matte dark food-grade silicone bottom coaster pad inside stainless bottle (suppresses
//      specular stainless-bottom reflections for shallow < 30 mm clear-water accuracy per AN6271)
//   2. Food-grade silicone O-ring (ID 50 mm x CS 3.0 mm) in radial/axial bottle-mouth groove
//   3. Laser-cut 12.0 mm Ø x 1.0 mm clear optical polycarbonate window bonded into center recess
//   4. Integral opaque dual-aperture optical septum (black matte PETG/EPDM) separating VL53L8CX
//      Tx VCSEL and Rx SPAD apertures with <= 0.5 mm air gap to cover window (eliminates Xtalk)
//   5. 42.0 mm Ø x 1.0 mm 4-layer smart-lid PCB (4x M2 brass heat-set inserts / standoffs);
//      maintain >= 40-50 mm headspace dead-zone below the polycarbonate window at max fill!
//   6. 250 mAh LiPo pouch (20 x 25 x 5 mm) resting on South half of PCB (away from North BLE ant)
//   7. Snap/ultrasonic-welded top cap with flush 2-pin magnetic pogo charge contacts & LED light-pipe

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
pcb_standoff_h   = 2.2;   // Clears VL53L8CX (1.75 mm height) + <= 0.45 mm air gap to optical window
pcb_bay_h        = 11.5;  // Clears standoffs + PCB (1 mm) + ANNA-B402 (1.2 mm) + 502025 LiPo (5.5 mm)

// --- VL53L8CX Optical Window & Dual-Aperture Opaque Septum (DS14161 / AN5897 / AN6271) ---
// Enforce >= 40-50 mm top headspace dead-zone between polycarbonate window and max water fill line!
tof_deadzone_min = 50.0;  // Reference design rule: max fill line >= 50 mm below window face (min 40 mm)
window_d         = 12.2;  // Recess for 12.0 mm Ø x 1.0 mm clear optical polycarbonate disc
window_t         = 1.2;   // Window seat depth (+ silicone adhesive bed)
// VL53L8CX package is 6.4 x 3.0 mm along X; Tx VCSEL and Rx SPAD apertures sit at approx x = +/-1.65 mm
tof_aperture_off = 1.65;  // Center offset of Tx and Rx apertures from sensor center (mm)
tof_septum_w     = 0.8;   // Opaque central septum wall thickness separating Tx and Rx optical cones
// Wide 45-deg x 45-deg (65-deg diag) FoV cone requires flared dual apertures through the thin floor
tof_rx_d_top     = 2.2;   // Upper Rx aperture diameter near VL53L8CX lens
tof_tx_d_top     = 1.8;   // Upper Tx aperture diameter near VL53L8CX VCSEL
tof_cone_flare   = 1.8;   // Outward flare toward polycarbonate window (clears 45 deg half-angle)

pogo_pitch       = 2.54;  // 2-pin magnetic pogo charge contact spacing
pogo_pin_d       = 1.8;   // Waterproof flanged pogo barrel hole diameter
magnet_d         = 4.1;   // N52 alignment magnet pocket diameter (2x flanking pogo pins)
magnet_h         = 2.1;   // Magnet pocket depth

ntc_port_d       = 3.2;   // Potted waterproof NTC thermal slug port
tds_pin_d        = 1.6;   // Optional 316L stainless TDS probe pin ports (DNP: leave plugged)
include_tds      = true;

// --- Lower Lid Body (Bottle Plug + Thread Skirt + Dual-Aperture Optical Septum + PCB Bay) ---
module lid_lower_body() {
    base_z = plug_h;          // Top of inner plug
    // Keep optical septum wall thin (1.8 mm total including 1.2 mm window recess -> 0.6 mm bridge +
    // recessed PCB pocket) so VL53L8CX (1.75 mm tall on B.Cu) sits <= 0.45 mm from the window!
    floor_t = 3.0;            // Structural floor thickness around perimeter
    window_bridge_t = 1.8;    // Thin center floor (1.2 mm window + 0.6 mm septum bridge)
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

        // Centered optical well on underside of plug so window sits close to VL53L8CX on B.Cu
        // (recesses upward from plug bottom up to z = base_z + floor_t - window_bridge_t)
        window_z = base_z + floor_t - window_bridge_t;
        translate([0, 0, -0.1])
            cylinder(d1 = 18.0, d2 = window_d + 1.0, h = window_z + 0.1);

        // Centered optical polycarbonate window seat (12.0 mm Ø x 1.0 mm disc)
        translate([0, 0, window_z - 0.05])
            cylinder(d = window_d, h = window_t + 0.05);

        // Dual-aperture flared optical channels through opaque septum bridge (Tx at -X, Rx at +X)
        // Leaves a solid opaque central wall (tof_septum_w) between emitter & receiver cones
        // to prevent internal cover-glass crosstalk per ST AN5897 & DS14161.
        septum_z = window_z + window_t - 0.05;
        septum_h = floor_t - (window_z - base_z) - window_t + 0.2;
        difference() {
            union() {
                // Tx VCSEL aperture (-X side)
                translate([-tof_aperture_off, 0, septum_z])
                    cylinder(d1 = tof_tx_d_top + tof_cone_flare, d2 = tof_tx_d_top, h = septum_h);
                // Rx SPAD array aperture (+X side)
                translate([tof_aperture_off, 0, septum_z])
                    cylinder(d1 = tof_rx_d_top + tof_cone_flare, d2 = tof_rx_d_top, h = septum_h);
            }
            // Enforce continuous opaque central septum wall between Tx and Rx cones
            translate([-tof_septum_w / 2, -4.0, septum_z - 0.1])
                cube([tof_septum_w, 8.0, septum_h + 0.2]);
        }

        // Top cap lip step for adhesive/ultrasonic IP67 lid weld
        translate([0, 0, total_lower_h - 2.0])
            cylinder(d = lid_outer_d - 6.0, h = 2.5);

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

    // Raised opaque EPDM/printed optical gasket collar + central septum wall on PCB bay floor
    // Interfaces with VL53L8CX (6.4 x 3.0 x 1.75 mm) on B.Cu to seal Tx from Rx (<= 0.45 mm gap).
    translate([0, 0, base_z + floor_t]) {
        difference() {
            linear_extrude(height = 0.45)
                square([7.8, 4.4], center = true);
            translate([-tof_aperture_off, 0, -0.1])
                cylinder(d = tof_tx_d_top, h = 0.7);
            translate([tof_aperture_off, 0, -0.1])
                cylinder(d = tof_rx_d_top, h = 0.7);
        }
    }

    // Four PCB mounting standoffs (R = 17.5 mm at 45/135/225/315 deg, match ma_bottle.kicad_pcb)
    for (a = [45, 135, 225, 315]) {
        rotate([0, 0, a])
            translate([17.5, 0, base_z + floor_t])
                difference() {
                    cylinder(d = 4.6, h = pcb_standoff_h);
                    translate([0, 0, -0.1]) cylinder(d = 1.8, h = pcb_standoff_h + 0.3); // M2 pilot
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

        // 2-pin magnetic pogo charge contacts (East side, matching J1 at x = +13.5 mm)
        for (sy = [-pogo_pitch / 2, pogo_pitch / 2]) {
            translate([13.5, sy, -0.1])
                cylinder(d = pogo_pin_d, h = cap_wall + cap_step_h + 0.3);
        }

        // Dual N52 magnetic alignment pockets flanking the pogo pins (blind from outside, 0.5 mm skin)
        for (sy = [-6.5, 6.5]) {
            translate([13.5, sy, 0.5])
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
