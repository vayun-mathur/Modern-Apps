/// Host: called from the engine's own container_take/put so other players see the change.
pub fn host_container_changed(state: &EngineState, key: (u8, i32, i32, i32)) {
    if is_host() {
        host_broadcast_container(state, key);
    }
}

// Mark a chunk (and its edge neighbors) for remesh without going through the engine's edit-notify
// hook — used when applying remote data so we don't echo it straight back out.
fn dirty_chunk_and_neighbors(state: &mut EngineState, cx: i32, cz: i32) {
    let touch = |s: &mut EngineState, p: ChunkPos| {
        if let Some(c) = s.chunks.get_mut(p) {
            c.mesh_dirty = true;
        }
    };
    touch(state, ChunkPos(cx, cz));
    touch(state, ChunkPos(cx - 1, cz));
    touch(state, ChunkPos(cx + 1, cz));
    touch(state, ChunkPos(cx, cz - 1));
    touch(state, ChunkPos(cx, cz + 1));
}

fn apply_block(state: &mut EngineState, x: i32, y: i32, z: i32, id: Id, meta: u8) {
    SUPPRESS_NOTE.store(true, Ordering::SeqCst);
    state.chunks.set_block_meta_world(x, y, z, id, meta);
    SUPPRESS_NOTE.store(false, Ordering::SeqCst);
    let cp = ChunkPos::from_world(x, z);
    dirty_chunk_and_neighbors(state, cp.0, cp.1);
}

fn apply_chunk_data(state: &mut EngineState, cx: i32, cz: i32, data: &[u8]) {
    let cp = ChunkPos(cx, cz);
    state.chunks.load_or_gen(cp);
    let mut ok = false;
    if let Some(chunk) = state.chunks.get_mut(cp) {
        ok = crate::world::save::decode_chunk(data, chunk).is_ok();
        if ok {
            chunk.mesh_dirty = true;
            // `decode_chunk` clears `dirty` (a payload it just read is by
            // definition in sync with its source), but a chunk applied from
            // the network is a player edit as far as this peer's disk is
            // concerned. Without these marks `save_dirty` skips it and
            // `unload_beyond` drops it instead of parking it in `pending`,
            // so a host would silently revert a client's shipped edits on
            // the next save/reload. Local edits get both marks from
            // `ChunkMap::set_block_meta_world`; applied chunks must too.
            chunk.dirty = true;
            chunk.edited = true;
        }
    }
    if ok {
        dirty_chunk_and_neighbors(state, cx, cz);
    }
}

// ---- Inbound: drain the queue and apply, at the top of each tick ----

pub fn apply_inbound(state: &mut EngineState) {
    if !is_networked() {
        return;
    }
    let msgs: Vec<NetMsg> = inbox().lock().map(|mut q| std::mem::take(&mut *q)).unwrap_or_default();
    if msgs.is_empty() {
        return;
    }
    let r = role();
    for msg in msgs {
        match msg {
            NetMsg::PlayerTransform { device, player } => {
                upsert_remote(device, player.pos, player.yaw)
            }

            // ---- Host applies validated client intents ----
            NetMsg::Join { .. } if r == ROLE_HOST => on_join(state),
            NetMsg::EditIntent { dim, x, y, z, id, meta, break_it, .. } if r == ROLE_HOST => {
                if dim == state.dim {
                    let write = if break_it { 0 } else { id };
                    apply_block(state, x, y, z, write, meta);
                    if let Ok(mut e) = edited().lock() {
                        e.insert((ChunkPos::from_world(x, z).0, ChunkPos::from_world(x, z).1));
                    }
                }
            }
            NetMsg::InvIntent { from, to, .. } if r == ROLE_HOST => {
                state.inventory.move_item(from as usize, to as usize);
            }
            NetMsg::ContainerIntent { key, take, idx, .. } if r == ROLE_HOST => {
                let k = (key[0] as u8, key[1], key[2], key[3]);
                // idx == u32::MAX is a pure "send me this chest" request (no mutation).
                if idx != u32::MAX {
                    apply_container_op(state, k, take, idx as usize);
                }
                host_broadcast_container(state, k);
            }
            // A client's edited chunk, sent upstream: trust it (editor role was checked in Kotlin),
            // apply, and re-mark it so the host rebroadcasts the authoritative version.
            NetMsg::ChunkData { dim, cx, cz, data } if r == ROLE_HOST => {
                if dim == state.dim {
                    apply_chunk_data(state, cx, cz, &data);
                    if let Ok(mut e) = edited().lock() {
                        e.insert((cx, cz));
                    }
                }
            }

            // ---- Client applies host snapshots ----
            NetMsg::ChunkData { dim, cx, cz, data } if r == ROLE_CLIENT => {
                if dim == state.dim {
                    apply_chunk_data(state, cx, cz, &data);
                }
            }
            NetMsg::BlockEdit { dim, x, y, z, id, meta } if r == ROLE_CLIENT => {
                if dim == state.dim {
                    apply_block(state, x, y, z, id, meta);
                }
            }
            NetMsg::MobSnapshot { mobs } if r == ROLE_CLIENT => {
                set_mob_targets(state, mobs);
            }
            NetMsg::ProjSnapshot { projs } if r == ROLE_CLIENT => {
                state.projectiles = projs.iter().map(|d| d.to_proj()).collect();
            }
            NetMsg::InventorySync { inv } if r == ROLE_CLIENT => {
                if let Ok(mut parsed) = serde_json::from_str::<crate::inventory::Inventory>(&inv) {
                    parsed.selected = parsed.selected.min(crate::inventory::HOTBAR - 1);
                    state.inventory = parsed;
                }
            }
            NetMsg::ContainerSync { key, mut slots } if r == ROLE_CLIENT => {
                let k = (key[0] as u8, key[1], key[2], key[3]);
                slots.resize(crate::container::CONTAINER_SLOTS, InvSlot::default());
                state.containers.insert(k, slots);
            }
            NetMsg::WorldClock { world_secs, weather, weather_cd, rain } if r == ROLE_CLIENT => {
                if world_secs.is_finite() {
                    state.world_secs = crate::engine::wrap_world_secs(world_secs);
                }
                state.weather = weather;
                if weather_cd.is_finite() {
                    state.weather_cd = weather_cd.max(0.0);
                }
                if rain.is_finite() {
                    state.rain = rain.clamp(0.0, 1.0);
                }
            }
            NetMsg::WorldInit { player, .. } if r == ROLE_CLIENT => {
                // The host's own transform arrives here first; show them immediately.
                upsert_remote("host".to_string(), player.pos, player.yaw);
            }
            _ => {}
        }
    }
}

include!("net_part1.rs");
include!("net_bin.rs");
#[cfg(test)]
#[path = "net_tests.rs"]
mod net_tests;

#[cfg(test)]
#[path = "net_coverage_tests.rs"]
mod net_coverage_tests;

#[cfg(test)]
#[path = "net_extra_tests.rs"]
mod net_extra_tests;
