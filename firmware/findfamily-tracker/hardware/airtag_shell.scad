// FindFamily AirTag-Sized UWB + BLE Tag Enclosure (Murata Type 2AB + CR2032)
// Outer envelope: 31.9 mm diameter x 8.1 mm total assembled height
// (0.6 mm bottom door + 3.35 mm CR2032/preload + 0.8 mm PCB + 2.4 mm top cavity + 0.95 mm dome roof).
// Print in ABS/PC/PETG (RF-transparent — NO carbon-filled or metallic filament).
//
// Coordinate frame (PCB mounted component-side UP at Z = cr2032_h .. cr2032_h + pcb_t):
//   +Y = North (Qorvo WB003 UWB antenna keep-out; >= 7.5 mm battery-free radial clearance)
//   +X = East  (Murata JS-1055 BLE antenna keep-out, 90 deg orthogonal to UWB)
//   -Y = South (Murata PKMCS0909E4000-R1 piezo BZ1 @ [0, -8.4], acoustic vents on south rim)
//   CR2032 center offset = [-1.0, -3.0] mm; Keystone 110TR positive leaf contact @ [+9.77, -5.89] mm
//   Omron B3U-1000P top-push tactile switch SW1 @ [+7.2, -2.4] mm (actuated by compliant top-dome plunger)

$fn = 96;

outer_d      = 31.9;
total_h      = 8.1;     // Fits PKMCS0909E4000-R1 (1.9mm max) + 0.8mm PCB + 3.2mm CR2032 + 0.6mm door
pcb_d        = 29.0;
pcb_t        = 0.8;
cr2032_d     = 20.4;    // 20.0 mm cell + 0.4 mm diametral clearance
cr2032_h     = 3.35;    // 3.2 mm cell + 0.15 mm spring preload (Keystone 110TR side leaf = 3.2 mm tall)
cr2032_off   = [-1.0, -3.0]; // South-west offset -> >= 7.5 mm battery-free radial clearance at North UWB edge
bot_wall     = 0.6;     // External flush twist-off battery door cap thickness
top_cavity_h = 2.4;     // Clears PKMCS0909E4000-R1 (1.90mm max) by 0.50mm, 1206 caps (1.80mm), B3U-1000P (1.60mm)
dome_h       = total_h - bot_wall; // 7.50 mm top_dome height (roof = 0.95 mm at crown, >= 0.83 mm at cavity edge)

// Bayonet twist-lock geometry (3x L-shaped channels: vertical entry at a-18 deg, twist +18 deg CW to lock at a)
bayonet_twist_deg = 18;
bayonet_z         = 1.35; // Center Z of lock groove inside top_dome (well below PCB bottom at Z = 3.35)
bayonet_slot_h    = 1.20; // Clears 0.90 mm door locking tabs (+0.15 mm axial clearance per side)
bayonet_tab_h     = 0.90;
bayonet_tab_w     = 3.60;
bayonet_lead_w    = 4.20; // Vertical lead-in channel width (+0.30 mm clearance per side)
bayonet_r_out     = pcb_d / 2 + 0.85; // 15.35 mm (leaves 0.60 mm sealed outer wall inside 15.95 mm OD)

// SW1 (Omron B3U-1000P, 3.0 x 2.5 x 1.60 mm) position & compliant top-dome plunger parameters
sw1_pos      = [7.2, -2.4];
sw1_h        = 1.60;
plunger_gap  = 0.10;    // Pre-clearance above B3U-1000P actuator (pretravel = 0.15 mm)
cav_top_z    = cr2032_h + pcb_t + top_cavity_h; // 6.55 mm
plunger_h    = cav_top_z - (cr2032_h + pcb_t + sw1_h) - plunger_gap; // 0.70 mm downward boss

// BT1_POS (Keystone 110TR, 3.5 x 3.5 mm) position on B.Cu for centering-ring relief cutout
bt1_pos_xy   = [9.77, -5.89];

module top_dome() {
    union() {
        difference() {
            // Outer AirTag dome profile (5.5 mm skirt + oblate dome -> >= 0.83 mm roof at r = 13.9 mm)
            union() {
                cylinder(d = outer_d, h = 5.5);
                translate([0, 0, 5.5])
                    scale([1, 1, 0.24])
                        sphere(d = outer_d);
            }

            // Trim below Z = 0
            translate([0, 0, -20])
                cube([50, 50, 40], center = true);

            // Trim flat crown at Z = total_h - bot_wall (centered 20 mm cube at Z + 10 -> bottom face at dome_h!)
            translate([0, 0, total_h - bot_wall + 10])
                cube([50, 50, 20], center = true);

            // Lower PCB & CR2032 recess bore (29.3 mm ID, PCB sits at Z = cr2032_h .. cr2032_h + pcb_t)
            translate([0, 0, -0.1])
                cylinder(d = pcb_d + 0.3, h = cr2032_h + pcb_t + 0.1);

            // Upper component cavity above PCB (27.8 mm ID, Z = 4.15 .. 6.55 mm)
            // Step shoulder at r = 13.90..14.65 mm registers the 29.0 mm PCB top face cleanly
            translate([0, 0, cr2032_h + pcb_t - 0.01])
                cylinder(d = pcb_d - 1.2, h = top_cavity_h + 0.01);

            // Three L-shaped bayonet channels (vertical lead-in at a - twist_deg, circumferential lock groove to a)
            for (a = [0, 120, 240]) {
                // 1) Vertical lead-in channel from bottom rim (Z = -0.1) up to top of lock groove
                rotate([0, 0, a - bayonet_twist_deg])
                    translate([pcb_d / 2 + 0.35, 0, (bayonet_z + bayonet_slot_h / 2 - 0.1) / 2])
                        cube([1.6, bayonet_lead_w, bayonet_z + bayonet_slot_h / 2 + 0.1], center = true);

                // 2) Circumferential twist-lock groove sweeping from a - twist_deg to a
                for (s = [0 : 2 : bayonet_twist_deg]) {
                    rotate([0, 0, a - bayonet_twist_deg + s])
                        translate([pcb_d / 2 + 0.35, 0, bayonet_z])
                            cube([1.6, bayonet_lead_w, bayonet_slot_h], center = true);
                }
            }

            // Three acoustic vent holes (0.9 mm) on South rim directly beside piezo BZ1 ([0, -8.4])
            for (ang = [-105, -90, -75]) {
                rotate([0, 0, ang])
                    translate([outer_d / 2 - 1.0, 0, cr2032_h + pcb_t + 1.2])
                        rotate([0, 90, 0])
                            cylinder(d = 0.9, h = 3.2, center = true);
            }

            // U-shaped 0.5 mm living-hinge flexure slot around SW1 ([7.2, -2.4]) hinged on inward (-X) edge
            // Centered at Z = cav_top_z + 0.8 (7.35 mm) with h = 2.0 -> cuts cleanly through Z = 6.35..8.35 mm (> dome_h 7.50)
            translate([sw1_pos[0], sw1_pos[1], cav_top_z + 0.8]) {
                // Top (+Y) flexure arm
                translate([0.25, 2.2, 0])  cube([4.4, 0.5, 2.0], center = true);
                // Bottom (-Y) flexure arm
                translate([0.25, -2.2, 0]) cube([4.4, 0.5, 2.0], center = true);
                // Outer (+X) release slit
                translate([2.2, 0, 0])     cube([0.5, 4.9, 2.0], center = true);
            }
        }

        // Compliant button downward actuator boss (plunger) on underside of SW1 flexure tab
        // Bottom face at Z = 5.85 mm -> 0.10 mm pre-clearance above B3U-1000P button top (Z = 5.75 mm)
        translate([sw1_pos[0], sw1_pos[1], cav_top_z - plunger_h])
            cylinder(d = 2.2, h = plunger_h + 0.15);
    }
}

module battery_door() {
    difference() {
        union() {
            // External flush bottom cap (h = bot_wall = 0.6 mm; adds below top_dome Z = 0 -> total_h = 8.1 mm)
            cylinder(d = outer_d - 0.4, h = bot_wall);

            // Inner alignment collar fitting inside top_dome 29.3 mm bore (leaves 0.2 mm radial clearance)
            translate([0, 0, bot_wall])
                difference() {
                    cylinder(d = pcb_d - 0.1, h = bayonet_z + bayonet_tab_h / 2);
                    translate([0, 0, -0.1])
                        cylinder(d = pcb_d - 2.1, h = bayonet_z + bayonet_tab_h / 2 + 0.2);
                }

            // Three bayonet locking tabs (insert at -18 deg through lead-in channels, twist +18 deg to lock)
            for (a = [0, 120, 240]) {
                rotate([0, 0, a])
                    translate([pcb_d / 2 + 0.25, 0, bot_wall + bayonet_z])
                        cube([1.9, bayonet_tab_w, bayonet_tab_h], center = true);
            }

            // Offset CR2032 C-shaped centering ring at [-1.0, -3.0] mm (keeps >= 7.5 mm north UWB clearance)
            // Open on ESE arc around Keystone 110TR (BT1_POS) so cell glides cleanly onto leaf contact on twist
            translate([0, 0, bot_wall])
                difference() {
                    translate([cr2032_off[0], cr2032_off[1], 0])
                        difference() {
                            cylinder(d = cr2032_d + 1.4, h = 1.6);
                            translate([0, 0, -0.1])
                                cylinder(d = cr2032_d, h = 1.8);
                        }
                    // Relief arc cutout clearing Keystone 110TR (BT1_POS) across the entire 18 deg twist trajectory
                    for (deg = [-22 : 6 : 6]) {
                        rotate([0, 0, deg])
                            translate([bt1_pos_xy[0], bt1_pos_xy[1], -0.1])
                                cylinder(d = 6.2, h = 2.0);
                    }
                    // Trim outer ring flush inside inner alignment collar if needed
                    difference() {
                        translate([0, 0, -0.1]) cylinder(d = outer_d + 2, h = 2.0);
                        translate([0, 0, -0.2]) cylinder(d = pcb_d - 0.3, h = 2.2);
                    }
                }
        }

        // Subtle grip indents on exterior face for coin/thumb twist (0.30 mm deep in 0.60 mm cap)
        for (sx = [-1, 1]) {
            translate([sx * 7.5, 0, -0.05])
                cylinder(d = 3.0, h = 0.35);
        }
    }
}

// Render both halves side by side for single-plate printing (bottom-up print orientation)
translate([-20, 0, 0]) top_dome();
translate([20, 0, 0])  battery_door();
