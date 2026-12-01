/// Snapshot of everything `player.json` holds.
fn player_save(state: &EngineState) -> crate::world::save::PlayerSave {
    use crate::world::save::{InvSlotSave, InventorySave, PlayerSave, ProgressSave, StatsSave};
    PlayerSave {
        x: state.player.pos.x,
        y: state.player.pos.y,
        z: state.player.pos.z,
        yaw: state.player.yaw,
        pitch: state.player.pitch,
        inventory: InventorySave {
            selected: state.inventory.selected,
            slots: state
                .inventory
                .slots
                .iter()
                .map(|s| InvSlotSave { id: s.id, count: s.count })
                .collect(),
        },
        stats: StatsSave {
            placed: state.inventory.placed,
            broken: state.inventory.broken,
            walked: state.player.walk_dist as i32,
            night_seen: state.night_survived,
        },
        progress: ProgressSave {
            armor: state
                .inventory
                .armor
                .iter()
                .map(|s| InvSlotSave { id: s.id, count: s.count })
                .collect(),
            max_health: state.player.max_health,
            dim: state.dim,
            dim_pos: state.dim_pos.iter().map(|p| [p.x, p.y, p.z]).collect(),
            dim_visited: state.dim_visited.to_vec(),
            respawn: state.respawn.map(|p| [p.x, p.y, p.z]),
            end_dragon_dead: state.end_dragon_dead,
            nether_wither_dead: state.nether_wither_dead,
            world_secs: state.world_secs,
            best_beacon: state.best_beacon,
            deepest_y: state.deepest_y,
            blessings: state.player.blessings,
            trades_done: state.trades_done.to_vec(),
            weather: state.weather,
            weather_cd: state.weather_cd,
            crafted_recipes: {
                let mut bits = vec![0u8; state.crafted_recipes.len().div_ceil(8)];
                for (i, c) in state.crafted_recipes.iter().enumerate() {
                    if *c {
                        bits[i / 8] |= 1 << (i % 8);
                    }
                }
                bits
            },
        },
    }
}

/// Persists the whole world in one consistent pass: every edited chunk (all dimensions, including
/// ones that already scrolled out of range), then the chests, then the player. Called on autosave,
/// from `onStop`, and on teardown, so a background kill or crash loses at most one autosave
/// interval and never leaves chunk edits on disk without the inventory changes that went with them.
pub fn save_world(state: &mut EngineState) {
    state.autosave_cd = AUTOSAVE_SECS;
    // Only the host persists an online world; clients are transient mirrors of host state.
    if crate::net::role() == crate::net::ROLE_CLIENT {
        state.chunks.discard_pending();
        for m in state.stored.iter_mut().flatten() {
            m.discard_pending();
        }
        return;
    }
    state.dim_pos[state.dim as usize] = state.player.pos;
    state.chunks.save_dirty();
    // The stashed dimensions too (each writes to its own save subdir).
    for m in state.stored.iter_mut().flatten() {
        m.save_dirty();
    }
    let _ = state.containers.save(&state.save_dir);
    let _ = crate::world::save::save_player(&state.save_dir, &player_save(state));
}

/// Counts down the autosave timer by one simulated frame and saves when it runs out.
fn tick_autosave(state: &mut EngineState, dt: f32) {
    state.autosave_cd -= dt;
    if state.autosave_cd <= 0.0 {
        save_world(state);
    }
}

/// JNI `nativeSave`: saves now (the activity calls it from `onStop`). No-op before the engine exists.
pub fn save_now() {
    with_engine(save_world);
}

pub fn rebuild_chunk_meshes(state: &mut EngineState, chunk_pos: crate::world::chunk::ChunkPos) {
    if state.chunks.get(chunk_pos).is_none() {
        return;
    }
    let meshes = {
        let chunk = state.chunks.get(chunk_pos).unwrap();
        let map_ptr = &state.chunks as *const ChunkMap;
        let closure = move |wx: i32, wy: i32, wz: i32| -> (Id, u8) {
            unsafe {
                ((*map_ptr).get_block_world(wx, wy, wz), (*map_ptr).get_meta_world(wx, wy, wz))
            }
        };
        let tint = move |wx: i32, wz: i32| -> [f32; 3] { unsafe { (*map_ptr).grass_tint(wx, wz) } };
        mesher::mesh_chunk(chunk, &closure, &tint)
    };
    if let Some(renderer) = state.renderer.as_mut() {
        for (sec_idx, mesh_opt) in meshes.into_iter().enumerate() {
            if let Some(mesh) = mesh_opt {
                if mesh.is_empty() {
                    continue;
                }
                unsafe {
                    renderer.enqueue_mesh(chunk_pos.0, sec_idx as i32, chunk_pos.1, Some(mesh));
                }
            } else {
                unsafe {
                    renderer.enqueue_mesh(chunk_pos.0, sec_idx as i32, chunk_pos.1, None);
                }
            }
        }
    }
}

include!("engine_lifecycle.rs");
include!("engine_part1.rs");
include!("engine_actions.rs");
include!("engine_part2.rs");
include!("engine_part3.rs");
include!("engine_part4.rs");
include!("engine_part5.rs");
include!("engine_part6.rs");

#[cfg(test)]
#[path = "engine_coverage_tests.rs"]
mod engine_coverage_tests;

#[cfg(test)]
#[path = "engine_break_tests.rs"]
mod engine_break_tests;
#[cfg(test)]
#[path = "engine_sim_tests.rs"]
mod engine_sim_tests;

#[cfg(test)]
#[path = "engine_combat_tests.rs"]
mod engine_combat_tests;

#[cfg(test)]
#[path = "engine_extra_tests.rs"]
mod engine_extra_tests;

#[cfg(test)]
#[path = "engine_more_tests.rs"]
mod engine_more_tests;

#[cfg(test)]
#[path = "engine_final_tests.rs"]
mod engine_final_tests;
