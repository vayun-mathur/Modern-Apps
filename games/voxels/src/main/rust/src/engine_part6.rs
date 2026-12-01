// Engine-state tests that need a whole (small) world. They build their own `EngineState` with
// `new_state` rather than going through the global engine, so they can run in parallel.
#[cfg(test)]
mod state_tests {
    use super::*;

    /// A throwaway world directory under the system temp dir.
    pub(super) fn temp_world(tag: &str) -> String {
        let n = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_nanos()).unwrap_or(0);
        let dir = std::env::temp_dir().join(format!("voxels_{tag}_{}_{n}", std::process::id()));
        let _ = std::fs::create_dir_all(&dir);
        dir.to_string_lossy().into_owned()
    }

    /// Runs `f` on a thread with a large stack: chunks are ~130 KB and debug builds keep several
    /// copies of one on the stack while generating, which overflows the 2 MB test-thread default.
    pub(super) fn big_stack(f: impl FnOnce() + Send + 'static) {
        let h = std::thread::Builder::new().stack_size(64 << 20).spawn(f);
        if let Ok(h) = h { if let Err(e) = h.join() { std::panic::resume_unwind(e); } }
    }

    /// A tiny world (radius 2) so world generation stays fast in debug builds.
    pub(super) fn small_state(tag: &str) -> EngineState { new_state(temp_world(tag), 1234, 2) }

    // Autosave writes player, chests and edited chunks together, and a reload sees all of them.
    #[test]
    fn autosave_persists_player_and_chunks_together() { big_stack(|| {
        let mut s = small_state("autosave");
        let dir = s.save_dir.clone();
        s.inventory.slots[0] = crate::inventory::InvSlot { id: 8, count: 5 };
        s.player.pos = vec3(3.5, 90.0, 4.5);
        let _ = s.chunks.set_block_world(1, 100, 1, 9);
        // Not yet: the timer is still running.
        tick_autosave(&mut s, AUTOSAVE_SECS * 0.5);
        assert!(crate::world::save::load_player(&dir).is_none(), "saved before the interval elapsed");
        tick_autosave(&mut s, AUTOSAVE_SECS * 0.6);
        let saved = crate::world::save::load_player(&dir).expect("autosave wrote player.json");
        assert_eq!(saved.inventory.slots[0].id, 8);
        assert_eq!(saved.inventory.slots[0].count, 5);
        assert!((saved.x - 3.5).abs() < 1e-4);
        assert!((s.autosave_cd - AUTOSAVE_SECS).abs() < 1e-4, "the timer restarts after a save");
        let reloaded = new_state(dir, 1234, 2);
        assert_eq!(reloaded.chunks.get_block_world(1, 100, 1), 9, "the edited chunk was saved with the player");
    }) }

    // An edited chunk that leaves range is held until the next consistent save rather than written
    // on its own, and coming back to it before then returns the edit from memory.
    #[test]
    fn unloaded_edits_wait_for_the_next_save() { big_stack(|| {
        let dir = temp_world("pending");
        let mut map = ChunkMap::new(7, dir.clone());
        map.render_distance = 1;
        map.ensure_radius(0, 0);
        assert!(map.set_block_world(2, 100, 2, 9));
        // Walk far enough away that chunk (0,0) unloads.
        map.ensure_radius(16 * 10, 0);
        assert_eq!(map.pending_len(), 1, "the edited chunk is pending, not dropped");
        assert!(!std::path::Path::new(&dir).join("regions").join("c_0_0.dat").exists(), "written outside a save");
        // Coming back before a save returns the in-memory edit.
        map.ensure_radius(0, 0);
        assert_eq!(map.get_block_world(2, 100, 2), 9);
        assert_eq!(map.pending_len(), 0);
        // Leave again, then save: the file appears and nothing stays pending.
        map.ensure_radius(16 * 10, 0);
        map.save_dirty();
        assert_eq!(map.pending_len(), 0);
        assert!(std::path::Path::new(&dir).join("regions").join("c_0_0.dat").exists());
        let mut fresh = ChunkMap::new(7, dir);
        fresh.render_distance = 0;
        fresh.ensure_radius(0, 0);
        assert_eq!(fresh.get_block_world(2, 100, 2), 9);
    }) }

    // The walked distance is written to player.json on every save, so a reload must give it
    // back: resetting it would zero the lifetime stat (and the achievements that read it)
    // on every restart, no matter how far the player had walked before quitting.
    #[test]
    fn walked_distance_survives_a_reload() { big_stack(|| {
        let mut s = small_state("walked");
        s.player.walk_dist = 1234.7;
        let dir = s.save_dir.clone();
        save_world(&mut s);
        let saved = crate::world::save::load_player(&dir).expect("save wrote player.json");
        assert_eq!(saved.stats.walked, 1234, "the walk total must reach disk");
        let reloaded = new_state(dir, 1234, 2);
        assert_eq!(reloaded.player.walk_dist as i32, 1234, "the walk total was dropped on load");
        // The ambience tracker diffs against the previous frame's total, so it must start
        // from the restored value or the whole backlog counts as one giant first step.
        assert_eq!(reloaded.prev_walk, reloaded.player.walk_dist);
    }) }

    // The pause menu freezes a single-player world: nothing moves and the autosave clock stops,
    // while unpausing resumes exactly where it left off.
    #[test]
    fn a_paused_world_does_not_simulate() { big_stack(|| {
        let _serial = GLOBAL_ENGINE_TEST.lock();
        let mut s = small_state("paused");
        s.player.flying = false;
        s.player.pos = vec3(0.5, 120.0, 0.5);
        s.player.vel = Vec3::ZERO;
        let (pos, cd) = (s.player.pos, s.autosave_cd);
        for _ in 0..10 { step(&mut s, 0.05, true); }
        assert_eq!(s.player.pos, pos, "the player moved while paused");
        assert!((s.autosave_cd - cd).abs() < 1e-6, "the autosave clock ran while paused");
        for _ in 0..10 { step(&mut s, 0.05, false); }
        assert!(s.player.pos.y < pos.y, "gravity resumes after unpausing");
        assert!(s.autosave_cd < cd);
    }) }

    // Day/night follows simulated time only: a paused (or backgrounded) world keeps its time of day,
    // and the clock persists through a save.
    #[test]
    fn the_world_clock_only_advances_with_simulation() { big_stack(|| {
        let _serial = GLOBAL_ENGINE_TEST.lock();
        let mut s = small_state("clock");
        let t0 = s.world_secs;
        for _ in 0..20 { step(&mut s, 0.05, true); }
        assert_eq!(s.world_secs, t0, "time of day moved while paused");
        for _ in 0..20 { step(&mut s, 0.05, false); }
        assert!((s.world_secs - t0 - 1.0).abs() < 1e-3, "20 frames of 50 ms should be one second");
        s.world_secs = 777.0;
        let dir = s.save_dir.clone();
        save_world(&mut s);
        let back = new_state(dir, 1234, 2);
        assert!((back.world_secs - 777.0).abs() < 1e-3);
    }) }

    // Survival has no flight (even a flying creative save is grounded) and creative toggles freely.
    #[test]
    fn flight_is_creative_only() { big_stack(|| {
        let mut s = small_state("fly");
        s.player.flying = false;
        apply_fly_toggle(&mut s, true, false);
        assert!(!s.player.flying, "survival toggled flight on");
        s.player.flying = true;
        apply_fly_toggle(&mut s, false, false);
        assert!(!s.player.flying, "survival left a player flying");
        apply_fly_toggle(&mut s, true, true);
        assert!(s.player.flying, "creative toggle didn't fly");
        apply_fly_toggle(&mut s, true, true);
        assert!(!s.player.flying);
        assert!(Inventory::empty().slots.iter().all(|sl| sl.id == 0 && sl.count == 0));
    }) }

    // A thrown snowball flies along the ray it was thrown with (the touch), not the view centre.
    #[test]
    fn throwables_follow_the_touch_ray() { big_stack(|| {
        let mut s = small_state("throw");
        s.inventory.selected = 0;
        s.inventory.slots[0] = crate::inventory::InvSlot { id: crate::item::SNOWBALL, count: 4 };
        s.player.eat_cd = 0.0;
        let dir = vec3(0.6, 0.2, -0.77).normalize();
        let eye = s.player.eye_pos();
        assert!(do_break(&mut s, eye, dir), "the snowball was not thrown");
        let p = s.projectiles.last().expect("a projectile");
        assert!(p.vel.normalize().dot(dir) > 0.999, "thrown along {:?}, not the touch ray {:?}", p.vel, dir);
        assert_eq!(s.inventory.slots[0].count, 3);
    }) }

    // Walking into new terrain generates a few chunks per frame, nearest first, never the ground
    // under the player late.
    #[test]
    fn chunk_generation_is_budgeted_per_frame() { big_stack(|| {
        let mut s = small_state("budget");
        s.chunks.render_distance = 4;
        let far_x = 16 * 40;
        let made = s.chunks.ensure_radius_budget(far_x, 0, 2, 1);
        // The 3x3 around the player always loads (9), nothing beyond the budget.
        assert!((9..=11).contains(&made), "generated {made} chunks in one frame");
        assert!(s.chunks.get(crate::world::chunk::ChunkPos::from_world(far_x, 0)).is_some(), "the player's chunk is missing");
        let mut frames = 1;
        while s.chunks.missing_in_radius(far_x, 0) > 0 { s.chunks.ensure_radius_budget(far_x, 0, 2, 1); frames += 1; assert!(frames < 100); }
        assert!(frames > 5, "everything arrived at once ({frames} frames)");
    }) }

    // Taps are queued and answered on the next frame instead of blocking the UI thread on the lock.
    #[test]
    fn queued_taps_are_answered_next_frame() { big_stack(|| {
        let _serial = GLOBAL_ENGINE_TEST.lock();
        let mut s = small_state("taps");
        s.width = 800; s.height = 400;
        let _ = drain_action_results();
        queue_action(ACTION_PLACE, 400.0, 200.0);
        queue_action(ACTION_ACT, 400.0, 200.0);
        assert_eq!(drain_action_results(), "[]", "answered before the frame ran");
        step(&mut s, 0.016, true);
        let r: Vec<(i32, i32)> = serde_json::from_str(&drain_action_results()).unwrap_or_default();
        assert_eq!(r.iter().map(|(k, _)| *k).collect::<Vec<_>>(), vec![ACTION_PLACE, ACTION_ACT]);
        assert_eq!(drain_action_results(), "[]", "results are delivered once");
    }) }
}
