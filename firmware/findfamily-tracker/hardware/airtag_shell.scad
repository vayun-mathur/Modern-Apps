// FindFamily AirTag-Sized UWB + BLE Tag Enclosure (Murata Type 2AB + CR2032)
// Exact Apple AirTag outer dimensions: 31.9 mm diameter x 7.8 mm total height.
// Print in ABS/PC/PETG (RF-transparent — NO carbon-filled or metallic filament).

$fn = 96;

outer_d = 31.9;
total_h = 7.8;
pcb_d = 29.0;
pcb_t = 0.8;
cr2032_d = 20.4;   // 20.0 mm cell + 0.4 mm clearance
cr2032_h = 3.3;    // 3.2 mm cell + 0.1 mm spring preload
top_wall = 0.8;
bot_wall = 0.8;
top_cavity_h = 2.1; // clears Murata Type 2AB (1.44mm) + piezo (1.75mm) + 0.35mm air

module top_dome() {
    difference() {
        // Outer AirTag dome profile
        union() {
            cylinder(d = outer_d, h = 4.6);
            translate([0, 0, 4.6])
                scale([1, 1, 0.25])
                    sphere(d = outer_d);
        }
        // Trim below Z=0
        translate([0, 0, -20]) cube([50, 50, 40], center = true);
        // Trim flat top at total_h - bot_wall
        translate([0, 0, total_h - bot_wall]) cube([50, 50, 20], center = true);

        // PCB recess shelf (29.3 mm ID, sits at Z = cr2032_h)
        translate([0, 0, -0.1])
            cylinder(d = pcb_d + 0.3, h = cr2032_h + pcb_t + 0.1);
        // Component cavity above PCB
        translate([0, 0, cr2032_h + pcb_t])
            cylinder(d = pcb_d - 1.2, h = top_cavity_h);

        // Three bayonet lock slots at bottom rim for twist-off battery cap
        for (a = [0, 120, 240]) {
            rotate([0, 0, a])
                translate([pcb_d / 2 - 0.3, 0, 1.0])
                    cube([2.2, 4.2, 1.3], center = true);
        }

        // Tiny acoustic vent holes (3x 0.9mm) on edge near piezo BZ1
        for (ang = [-15, 0, 15]) {
            rotate([0, 0, ang])
                translate([outer_d / 2 - 1.0, 0, cr2032_h + pcb_t + 1.0])
                    rotate([0, 90, 0]) cylinder(d = 0.9, h = 3.0, center = true);
        }
    }
}

module battery_door() {
    difference() {
        union() {
            // Outer flush cap
            cylinder(d = pcb_d + 0.1, h = bot_wall);
            // CR2032 centering ring
            translate([0, 0, bot_wall])
                difference() {
                    cylinder(d = cr2032_d + 1.6, h = 1.6);
                    cylinder(d = cr2032_d, h = 2.0);
                }
            // Three bayonet locking tabs
            for (a = [0, 120, 240]) {
                rotate([0, 0, a])
                    translate([pcb_d / 2 - 0.6, 0, bot_wall + 0.4])
                        cube([1.6, 3.6, 0.9], center = true);
            }
        }
        // Subtle grip indents on exterior face for coin/thumb twist
        for (sx = [-1, 1]) {
            translate([sx * 7.5, 0, -0.1])
                cylinder(d = 3.0, h = 0.35);
        }
    }
}

// Render both halves side by side for single-plate printing
translate([-20, 0, 0]) top_dome();
translate([20, 0, 0]) battery_door();
