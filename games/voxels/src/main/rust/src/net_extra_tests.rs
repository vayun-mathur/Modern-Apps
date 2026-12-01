//! Host-side inbound chunk/container/edit application.

use super::*;

fn big(f: impl FnOnce() + Send + 'static) {
    let h = std::thread::Builder::new().stack_size(64 << 20).spawn(f);
    if let Ok(h) = h {
        if let Err(e) = h.join() {
            std::panic::resume_unwind(e);
        }
    }
}
fn temp(tag: &str) -> String {
    let n = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let dir = std::env::temp_dir().join(format!("voxels_netx_{tag}_{}_{n}", std::process::id()));
    let _ = std::fs::create_dir_all(&dir);
    dir.to_string_lossy().into_owned()
}
fn push(msg: NetMsg) {
    if let Ok(mut q) = inbox().lock() {
        q.push(msg);
    }
}

#[test]
fn host_applies_chunk_container_and_place_intents() {
    big(|| {
        let _serial = crate::engine::GLOBAL_ENGINE_TEST.lock();
        let _ = drain_outbound_json();
        if let Ok(mut q) = inbox().lock() {
            q.clear();
        }
        set_role(ROLE_HOST);
        let mut s = crate::engine::new_state(temp("hostx"), 55, 2);
        // Place (not break) an edit intent.
        push(NetMsg::EditIntent {
            device: "p".into(),
            dim: s.dim,
            x: 20,
            y: 200,
            z: 20,
            id: 9,
            meta: 0,
            break_it: false,
        });
        // A real chunk payload from the host's own chunk, and a corrupt one.
        let data = s
            .chunks
            .get(ChunkPos(0, 0))
            .map(|c| crate::world::save::encode_chunk(c))
            .unwrap_or_default();
        push(NetMsg::ChunkData { dim: s.dim, cx: 0, cz: 0, data });
        push(NetMsg::ChunkData { dim: s.dim, cx: 1, cz: 1, data: vec![0xFF, 0x00, 0x13] });
        // A mutating container intent (put path through the inbox).
        s.containers.insert_empty((0, 7, 64, 7));
        s.inventory.slots[2] = InvSlot { id: 1, count: 4 };
        push(NetMsg::ContainerIntent {
            device: "p".into(),
            key: [0, 7, 64, 7],
            take: false,
            idx: 2,
        });
        apply_inbound(&mut s);
        assert_eq!(s.chunks.get_block_world(20, 200, 20), 9, "place intent must write the block");
        assert!(
            edited().lock().map(|e| e.contains(&(0, 0))).unwrap_or(false),
            "applied chunks are re-marked for broadcast"
        );
        if let Ok(mut e) = edited().lock() {
            e.clear();
        }
        // A direct player-transform frame upserts the remote player table.
        push(NetMsg::PlayerTransform {
            device: "peer-z".into(),
            player: PlayerDto {
                pos: Vec3::new(4.0, 65.0, 4.0),
                vel: Vec3::ZERO,
                yaw: 2.0,
                pitch: 0.0,
                on_ground: true,
                sneaking: false,
                gliding: false,
                health: 20.0,
            },
        });
        apply_inbound(&mut s);
        assert!(remote_player_poses()
            .iter()
            .any(|(p, y)| *p == Vec3::new(4.0, 65.0, 4.0) && *y == 2.0));
        // A container put that only partly fits leaves the remainder in the source slot.
        s.containers.insert_empty((0, 8, 64, 8));
        for i in 0..crate::container::CONTAINER_SLOTS {
            if let Some(slot) = s.containers.slot_mut((0, 8, 64, 8), i) {
                *slot = InvSlot { id: 1, count: crate::inventory::STACK };
            }
        }
        if let Some(slot) = s.containers.slot_mut((0, 8, 64, 8), 0) {
            slot.count = crate::inventory::STACK - 2;
        }
        s.inventory.slots[3] = InvSlot { id: 1, count: 9 };
        apply_container_op(&mut s, (0, 8, 64, 8), false, 3);
        assert_eq!(s.inventory.slots[3].count, 7, "only what fits may leave the hand");
        // The same chunk data as a client: applied locally, not re-marked.
        set_role(ROLE_CLIENT);
        let mut c = crate::engine::new_state(temp("clientx"), 56, 2);
        let data = c
            .chunks
            .get(ChunkPos(0, 0))
            .map(|ch| crate::world::save::encode_chunk(ch))
            .unwrap_or_default();
        push(NetMsg::ChunkData { dim: c.dim, cx: 0, cz: 0, data });
        push(NetMsg::ChunkData { dim: 9, cx: 0, cz: 0, data: vec![] }); // wrong dim: ignored
        apply_inbound(&mut c);
        set_role(ROLE_OFFLINE);
    })
}

// A chunk a client edited and shipped upstream is the host's authoritative
// copy the moment it is applied: the host rebroadcasts it and everyone plays
// on it. It must therefore be marked like any local edit (dirty + edited),
// or `save_world` skips it (`save_dirty` only writes dirty chunks) and
// `unload_beyond` drops it instead of parking it in `pending` — the client's
// work silently reverts to the generated terrain on the next host reload.
#[test]
fn host_applied_chunk_data_survives_save_and_reload() {
    big(|| {
        let _serial = crate::engine::GLOBAL_ENGINE_TEST.lock();
        let _ = drain_outbound_json();
        if let Ok(mut q) = inbox().lock() {
            q.clear();
        }
        if let Ok(mut e) = edited().lock() {
            e.clear();
        }
        set_role(ROLE_HOST);
        let dir = temp("persist");
        let mut s = crate::engine::new_state(dir.clone(), 55, 2);
        // Generation itself may legitimately dirty a chunk (the water pass writes
        // through `set_block`), so snapshot the corrupt target's flags up front.
        s.chunks.load_or_gen(ChunkPos(1, 1));
        let corrupt_before = s
            .chunks
            .get(ChunkPos(1, 1))
            .map(|c| (c.dirty, c.edited))
            .expect("corrupt target must be resident");

        // The client's edited version of chunk (0,0): one distinctive block high
        // above the terrain so generation/water can never reproduce it.
        let mut replacement = crate::world::chunk::Chunk::new(ChunkPos(0, 0));
        replacement.set_block(3, 200, 4, 42);
        push(NetMsg::ChunkData {
            dim: s.dim,
            cx: 0,
            cz: 0,
            data: crate::world::save::encode_chunk(&replacement),
        });
        // A corrupt payload for a neighbouring chunk must mark nothing.
        push(NetMsg::ChunkData { dim: s.dim, cx: 1, cz: 1, data: vec![0xFF, 0x00, 0x13] });
        apply_inbound(&mut s);

        assert_eq!(s.chunks.get_block_world(3, 200, 4), 42, "applied block must be live in memory");
        let applied = s.chunks.get(ChunkPos(0, 0)).expect("applied chunk must be resident");
        assert!(
            applied.dirty,
            "a network-applied chunk must be marked dirty so save_world writes it"
        );
        assert!(
            applied.edited,
            "a network-applied chunk must be marked edited so unload parks it in pending"
        );
        let corrupt = s.chunks.get(ChunkPos(1, 1)).expect("corrupt target chunk must be resident");
        assert_eq!(
            (corrupt.dirty, corrupt.edited),
            corrupt_before,
            "a failed decode must not mark the chunk for saving",
        );

        // Scroll far away: the edited chunk must be parked, not dropped, and the
        // next consistent save must write it.
        s.chunks.ensure_radius(20 * 16, 20 * 16);
        assert_eq!(s.chunks.pending_len(), 1, "the applied chunk must survive unload via pending");
        crate::engine::save_world(&mut s);
        assert_eq!(s.chunks.pending_len(), 0, "save_world must flush the parked applied chunk");

        // Reload from the same directory: the client's block is still there.
        let reloaded = crate::engine::new_state(dir, 55, 2);
        assert_eq!(
            reloaded.chunks.get_block_world(3, 200, 4),
            42,
            "a client edit applied by the host must survive a host save + reload",
        );
        set_role(ROLE_OFFLINE);
    })
}
