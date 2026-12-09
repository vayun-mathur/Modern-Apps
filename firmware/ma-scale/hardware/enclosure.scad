// MA BIA Smart Scale — Parametric 3D-Printable Mechanical Parts
// Designed for a standard 300 x 300 x 6 mm tempered-glass scale platform
// with 4x 50 kg (34 x 34 x 8 mm) half-bridge load cells and a 60 x 45 mm PCB.
// Print in PETG or ABS (40% gyroid infill, 4 perimeters for load-bearing feet;
// RF-transparent filament — NO carbon-filled or metallic filament for main housing).

$fn = 64;

// --- Parametric Dimensions (mm) ---
glass_w = 300.0;
glass_t = 6.0;

// Standard 50 kg 3-wire half-bridge load cell (34 x 34 x 8 mm)
cell_w = 34.4;          // 34.0 mm nominal + 0.4 mm print clearance
cell_h = 8.2;           // body thickness
cell_boss_w = 13.0;     // central flexing E-beam width
cell_clearance = 2.0;   // deflection pocket beneath E-beam so strain gauge bends freely

// Foot mount outer shell
foot_outer_w = 46.0;
foot_outer_h = 16.0;
foot_wall = 3.0;
pad_d = 26.0;           // recessed silicone anti-slip foot pad diameter
pad_depth = 1.5;

// Mainboard housing (60 x 45 mm PCB, 4x M2.5 mounting holes inset 3.5 mm)
pcb_w = 60.0;
pcb_d = 45.0;
pcb_clear = 0.6;
box_wall = 2.4;
box_h = 18.0;
standoff_h = 6.0;       // clears DS1 7-seg LED facing up toward glass window
hole_inset = 3.5;
insert_d = 3.2;         // M2.5 brass heat-set insert bore

// Hidden-until-lit display aperture (matches 50.3 x 19.0 mm 4-digit 0.56" 7-seg)
disp_w = 51.0;
disp_h = 19.5;

// Single corner load-cell foot mount (print qty 4; 1 includes piezo wake recess)
module load_cell_foot(with_piezo = false) {
    difference() {
        // Outer tapered foot body
        hull() {
            translate([0, 0, 0])
                cylinder(d = foot_outer_w, h = 2.0);
            translate([-foot_outer_w / 2, -foot_outer_w / 2, foot_outer_h - 2.0])
                cube([foot_outer_w, foot_outer_w, 2.0]);
        }

        // Load cell perimeter pocket (open toward tempered glass at Z = foot_outer_h)
        translate([-cell_w / 2, -cell_w / 2, foot_outer_h - cell_h])
            cube([cell_w, cell_w, cell_h + 1.0]);

        // Deflection relief pocket beneath central strain-gauge E-beam
        translate([-cell_boss_w / 2, -cell_w / 2 + 2.5, foot_outer_h - cell_h - cell_clearance])
            cube([cell_boss_w, cell_w - 5.0, cell_clearance + 0.5]);

        // Wire exit channel toward center of glass platform (+X)
        translate([cell_w / 2 - 1.0, -3.5, foot_outer_h - 6.0])
            cube([foot_outer_w / 2, 7.0, 7.0]);

        // Bottom silicone anti-slip foot pad recess
        translate([0, 0, -0.1])
            cylinder(d = pad_d, h = pad_depth + 0.1);

        // Optional 12.4 mm pocket for step-on wake piezo disc (PZ1)
        if (with_piezo) {
            translate([0, 0, pad_depth])
                cylinder(d = 12.6, h = 1.4);
            // Piezo lead slot to main wire exit
            translate([0, -1.5, pad_depth])
                cube([foot_outer_w / 2, 3.0, 3.0]);
        }
    }

    // Central raised load-transfer anvil that contacts only the load cell's central boss
    translate([0, 0, foot_outer_h - cell_h - cell_clearance])
        cylinder(d = 9.0, h = cell_clearance + 0.2);
}

// Central mainboard housing (bonds to underside of glass with 3M VHB tape)
module mainboard_housing() {
    outer_w = pcb_w + 2 * (box_wall + pcb_clear);
    outer_d = pcb_d + 2 * (box_wall + pcb_clear);

    difference() {
        union() {
            // Main enclosure tub
            translate([-outer_w / 2, -outer_d / 2, 0])
                cube([outer_w, outer_d, box_h]);
            // VHB adhesive mounting flanges on +/-Y edges
            for (sy = [-1, 1]) {
                translate([-outer_w / 2, sy * (outer_d / 2 + 4.0) - 4.0, box_h - 2.5])
                    cube([outer_w, 8.0, 2.5]);
            }
        }

        // Interior PCB cavity (open toward glass at Z = box_h)
        translate([-(pcb_w / 2 + pcb_clear), -(pcb_d / 2 + pcb_clear), box_wall])
            cube([pcb_w + 2 * pcb_clear, pcb_d + 2 * pcb_clear, box_h]);

        // Bottom access hole for SW1 (tare / calibration / BLE pairing button)
        translate([14.2, -15.3, -0.1])
            cylinder(d = 5.5, h = box_wall + 0.2);

        // Optional USB-C port cutout on -Y wall (south-west power island)
        translate([-12.0, -outer_d / 2 - 0.5, box_wall + 4.0])
            cube([10.0, box_wall + 1.5, 4.5], center = true);

        // Wire pass-through notches for load cells (-X), electrodes (+Y), handlebar (+Y), battery (-Y)
        translate([-outer_w / 2 - 0.5, -5.0, box_h - 6.0])
            cube([box_wall + 1.5, 10.0, 6.5]);
        translate([-10.0, outer_d / 2 - 0.5, box_h - 6.0])
            cube([20.0, box_wall + 9.0, 6.5]);
    }

    // 4x M2.5 PCB mounting standoffs (aligned to 3.5 mm corner inset)
    for (sx = [-1, 1], sy = [-1, 1]) {
        translate([sx * (pcb_w / 2 - hole_inset), sy * (pcb_d / 2 - hole_inset), box_wall])
            difference() {
                cylinder(d = 6.4, h = standoff_h);
                translate([0, 0, -0.1])
                    cylinder(d = insert_d, h = standoff_h + 0.2);
            }
    }
}

// Display light-baffle bezel (prevents 7-seg bleed under glass)
module display_baffle() {
    difference() {
        translate([-(disp_w + 4.0) / 2, -(disp_h + 4.0) / 2, 0])
            cube([disp_w + 4.0, disp_h + 4.0, 4.0]);
        translate([-disp_w / 2, -disp_h / 2, -0.1])
            cube([disp_w, disp_h, 4.2]);
    }
}

// Print-bed layout: 1x mainboard housing + 1x display baffle + 4x corner load-cell feet
translate([0, 0, 0]) mainboard_housing();
translate([0, 46, 0]) display_baffle();
translate([-62, -26, 0]) load_cell_foot(with_piezo = true);
translate([62, -26, 0]) load_cell_foot(with_piezo = false);
translate([-62, 26, 0]) load_cell_foot(with_piezo = false);
translate([62, 26, 0]) load_cell_foot(with_piezo = false);
