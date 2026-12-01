fn build_nether_fortress(chunk: &mut Chunk, cx: usize, cz: usize, base: usize, r: u64) {
    if cx + 8 >= 16 || cz + 8 >= 16 || base + 8 >= CHUNK_HEIGHT || base < 2 {
        return;
    }
    // Hollow out a hall.
    for gx in 0..9 {
        for gz in 0..9 {
            for gy in 1..7 {
                chunk.set_block(cx + gx, base + gy, cz + gz, 0);
            }
        }
    }
    // Nether-brick floor + surrounding railing.
    for gx in 0..9 {
        for gz in 0..9 {
            chunk.set_block(cx + gx, base, cz + gz, 55);
            let edge = gx == 0 || gx == 8 || gz == 0 || gz == 8;
            if edge && (gx + gz) % 2 == 0 {
                chunk.set_block(cx + gx, base + 1, cz + gz, 55);
            } // low railing
        }
    }
    // Four arched corner pillars up to the ceiling beam.
    for &(px, pz) in &[(0usize, 0usize), (8, 0), (0, 8), (8, 8)] {
        for gy in 1..=6 {
            chunk.set_block(cx + px, base + gy, cz + pz, 55);
        }
    }
    // Ceiling beams across the top.
    for gx in 0..9 {
        chunk.set_block(cx + gx, base + 6, cz, 55);
        chunk.set_block(cx + gx, base + 6, cz + 8, 55);
    }
    for gz in 0..9 {
        chunk.set_block(cx, base + 6, cz + gz, 55);
        chunk.set_block(cx + 8, base + 6, cz + gz, 55);
    }
    // Glowstone lamps hung under the beams + loot chests along the walkway.
    chunk.set_block(cx + 4, base + 6, cz + 4, 77);
    chunk.set_block(cx + 2, base + 5, cz + 2, 77);
    chunk.set_block(cx + 6, base + 5, cz + 6, 77);
    chunk.set_block(cx + 1, base + 1, cz + 4, 83);
    chunk.set_block(cx + 7, base + 1, cz + 4, 83);
    let _ = r;
}

// An End City: a tall purpur tower on an end-stone island, capped with a loot chest. Simple and
// deterministic (single chunk), rising from the island surface.
fn build_end_city(chunk: &mut Chunk, cx: usize, cz: usize, base: usize, r: u64) {
    if cx + 4 >= 16 || cz + 4 >= 16 || base + 18 >= CHUNK_HEIGHT {
        return;
    }
    let height = 12 + (r % 6) as usize;
    // Hollow purpur tower shell (5x5) with a room every few floors.
    for gy in 0..height {
        for gx in 0..5 {
            for gz in 0..5 {
                let edge = gx == 0 || gx == 4 || gz == 0 || gz == 4;
                let floor = gy % 5 == 0;
                chunk.set_block(cx + gx, base + gy, cz + gz, if edge || floor { 89 } else { 0 });
            }
        }
    }
    // Battlement crown of end-stone bricks.
    for gx in 0..5 {
        for gz in 0..5 {
            if (gx == 0 || gx == 4 || gz == 0 || gz == 4) && (gx + gz) % 2 == 0 {
                chunk.set_block(cx + gx, base + height, cz + gz, 56);
            }
        }
    }
    // Glowstone lantern + loot chest in the top room.
    let top = base + height - 4;
    chunk.set_block(cx + 2, base + height - 1, cz + 2, 77);
    chunk.set_block(cx + 1, top, cz + 1, 83);
    chunk.set_block(cx + 3, top, cz + 3, 83);
}

pub struct TerrainGen {
    perlin_height: Perlin,
    perlin_detail: Perlin,
    perlin_cave: Perlin,
    perlin_biome: Perlin,
    perlin_ore: Perlin,
    seed: u32,
    pub dim: u8, // 0 overworld, 1 nether, 2 end
}

// Ore/stone-variant veins, richest first so a rare vein wins where two overlap.
// (block id, noise offset, noise scale, threshold, min y, max y)
type Vein = (Id, f64, f64, f64, i32, i32);
const OVERWORLD_VEINS: [Vein; 11] = [
    (22, 947.0, 0.115, 0.80, 62, 118), // emerald — mountains only, the rarest surface find
    (20, 823.0, 0.105, 0.78, 5, 20),   // diamond — deepest
    (90, 179.0, 0.095, 0.76, 5, 58),   // silver — rarer than iron, never near the surface
    (21, 601.0, 0.100, 0.72, 5, 30),   // redstone
    (19, 137.0, 0.090, 0.68, 5, 74),   // iron
    (97, 233.0, 0.085, 0.66, 5, 88),   // copper — shallow and plentiful
    (98, 389.0, 0.100, 0.76, 5, 40),   // gold — deep and scarce
    (18, 7.0, 0.080, 0.62, 5, 112),    // coal — large shallow seams
    (14, 311.0, 0.060, 0.70, 5, 100),  // gravel pockets
    (16, 419.0, 0.055, 0.66, 5, 96),   // diorite blobs
    (75, 733.0, 0.050, 0.66, 5, 34),   // tuff blobs, deep
];
// Nether ores: cinnabar and sulfur, the feedstock for the alloy line.
const NETHER_VEINS: [Vein; 2] = [
    (92, 271.0, 0.100, 0.74, 4, 118), // cinnabar
    (91, 563.0, 0.090, 0.68, 4, 118), // sulfur
];
// Below this depth plain stone becomes deepslate (with a noisy transition band above it).
const DEEPSLATE_Y: i32 = 16;

include!("generator_part1.rs");
include!("generator_part2.rs");
#[cfg(test)]
#[path = "generator_tests.rs"]
mod generator_tests;

#[cfg(test)]
#[path = "generator_coverage_tests.rs"]
mod generator_coverage_tests;
