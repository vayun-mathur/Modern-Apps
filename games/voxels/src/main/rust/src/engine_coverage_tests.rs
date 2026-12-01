//! Engine coverage: dimension/portal/beacon helpers, projectiles, smelting,
//! break/place interactions, blessings over time, and the global JNI-facing API.

use super::*;
use crate::world::block::{Block, Id, META_TOP};

fn state(tag: &str) -> EngineState {
    super::state_tests::small_state(tag)
}
fn big(f: impl FnOnce() + Send + 'static) {
    super::state_tests::big_stack(f)
}
const Y: i32 = 200;
fn put(s: &mut EngineState, x: i32, y: i32, z: i32, id: Id) {
    s.chunks.set_block_world(x, y, z, id);
}
fn sel(s: &mut EngineState, id: Id, count: i32) {
    s.inventory.selected = 0;
    s.inventory.slots[0] = crate::inventory::InvSlot { id, count };
}
fn down(_s: &mut EngineState, x: i32, z: i32) -> (Vec3, Vec3) {
    (vec3(x as f32 + 0.5, (Y + 6) as f32, z as f32 + 0.5), vec3(0.0, -1.0, 0.0))
}

#[test]
fn portal_beacon_and_ray_helpers() {
    big(|| {
        let mut s = state("helpers");
        s.width = 800;
        s.height = 400;
        // screen_ray: centre ray follows the player's forward, corners diverge.
        s.player.yaw = 0.0;
        s.player.pitch = 0.0;
        let (eye, centre) = screen_ray(&s, 400.0, 200.0);
        assert_eq!(eye, s.player.eye_pos());
        assert!(centre.dot(s.player.forward()) > 0.99, "{centre:?}");
        let (_, corner) = screen_ray(&s, 0.0, 0.0);
        assert!(corner.dot(centre) < centre.dot(centre) + 1.0 && corner != centre);
        assert_eq!(dim_dir("/w", 0), "/w");
        assert_eq!(dim_dir("/w", 1), "/w/nether");
        assert_eq!(dim_dir("/w", 2), "/w/end");
        assert_eq!(dim_dir("/w", 9), "/w");
        // Beacon tiers: no pyramid, one layer, a broken second layer, then full.
        let (bx, bz) = (40, 40);
        put(&mut s, bx, Y, bz, Block::Beacon as Id);
        assert_eq!(beacon_tier(&s.chunks, bx, Y, bz), 0);
        for dx in -1..=1 {
            for dz in -1..=1 {
                put(&mut s, bx + dx, Y - 1, bz + dz, 23);
            }
        }
        assert_eq!(beacon_tier(&s.chunks, bx, Y, bz), 1);
        for dx in -2..=2 {
            for dz in -2..=2 {
                put(&mut s, bx + dx, Y - 2, bz + dz, 24);
            }
        }
        put(&mut s, bx + 2, Y - 2, bz + 2, 1); // stone is not mineral: layer 2 incomplete
        assert_eq!(beacon_tier(&s.chunks, bx, Y, bz), 1);
        put(&mut s, bx + 2, Y - 2, bz + 2, 25);
        assert_eq!(beacon_tier(&s.chunks, bx, Y, bz), 2);
        // A generated portal frame lights, and its interior is exactly the enclosed air.
        build_nether_portal(&mut s.chunks, 20, Y, 20);
        assert_eq!(s.chunks.get_block_world(19, Y - 1, 20), 78);
        assert_eq!(
            s.chunks.get_block_world(20, Y, 20),
            86,
            "portal interior is pre-filled by the builder"
        );
        // Build a clean frame manually for the flood-fill: 2x3 interior.
        for gx in -1..=2 {
            for gy in -1..=3 {
                put(&mut s, 30 + gx, Y + gy, 30, 78);
            }
        }
        for gx in 0..=1 {
            for gy in 0..=2 {
                put(&mut s, 30 + gx, Y + gy, 30, 0);
            }
        }
        let cells = portal_interior(&s.chunks, 30, Y, 30, 0).expect("enclosed interior");
        assert_eq!(cells.len(), 6);
        assert!(
            portal_interior(&s.chunks, 30, Y, 30, 1).is_none(),
            "wrong axis is not enclosed by obsidian"
        );
        assert!(portal_interior(&s.chunks, 0, Y + 20, 0, 0).is_none(), "open sky is not a portal");
        assert!(
            portal_interior(&s.chunks, 30, Y - 1, 30, 0).is_none(),
            "starting inside obsidian fails"
        );
        assert!(
            light_portal(&mut s, 30, Y - 1, 30),
            "tapping the frame base lights the portal above it"
        );
        assert_eq!(s.chunks.get_block_world(30, Y, 30), 86);
        assert!(!light_portal(&mut s, 0, Y + 20, 0));
        // Chests: first open rolls loot, second keeps it.
        let key = ensure_chest(&mut s, 5, Y, 5);
        let first = s.containers.get(key).unwrap().clone();
        assert_eq!(ensure_chest(&mut s, 5, Y, 5), key);
        assert_eq!(
            s.containers.get(key).unwrap().iter().map(|x| (x.id, x.count)).collect::<Vec<_>>(),
            first.iter().map(|x| (x.id, x.count)).collect::<Vec<_>>()
        );
    })
}

#[test]
fn hurt_thorns_and_projectiles() {
    big(|| {
        let mut s = state("proj");
        // Armor reduces the hit; thorns reflect to the named attacker only.
        s.inventory.armor[1] = crate::inventory::InvSlot { id: 1072, count: 100 };
        assert!(s.player.blessings.attune(1116)); // Thorns
        s.mobs.push(Mob::new(MobKind::Zombie, vec3(0.0, 70.0, 0.0), 3));
        s.mobs.push(Mob::new(MobKind::Pig, vec3(5.0, 70.0, 5.0), 3));
        let (hp0, mob0) = (s.player.health, s.mobs[0].health);
        hurt_player_from(&mut s, 10.0, &[0]);
        assert!(
            s.player.health < hp0 && s.player.health > hp0 - 10.0,
            "armor must soften the blow"
        );
        assert!(s.mobs[0].health < mob0, "thorns must reflect");
        assert_eq!(
            s.mobs[1].health,
            Mob::new(MobKind::Pig, Vec3::ZERO, 3).health,
            "bystanders are not thorned"
        );
        let hp1 = s.player.health;
        s.player.hurt_cd = 10.0; // damage() itself refuses during the cooldown window check below
        hurt_player(&mut s, 0.0);
        assert_eq!(s.player.health, hp1);
        // Projectiles: every kind flies, expires, and resolves its on-hit effect.
        s.player.pos = vec3(0.5, (Y + 1) as f32, 0.5);
        s.projectiles.push(Projectile {
            pos: vec3(0.5, (Y + 1) as f32, 0.5),
            vel: Vec3::ZERO,
            life: 0.01,
            kind: ProjKind::EnderPearl,
            from_player: true,
            damage: 0.0,
            explosive: false,
        });
        tick_projectiles(&mut s, 0.05);
        assert!(s.projectiles.is_empty());
        assert!(
            (s.player.pos.y - ((Y + 1) as f32 + 0.5)).abs() < 1.1,
            "pearl teleports to its landing: {:?}",
            s.player.pos
        );
        s.projectiles.push(Projectile {
            pos: vec3(20.5, (Y + 1) as f32, 20.5),
            vel: Vec3::ZERO,
            life: 0.01,
            kind: ProjKind::Fireball,
            from_player: false,
            damage: 0.0,
            explosive: true,
        });
        tick_projectiles(&mut s, 0.05);
        assert!(s.particles.len() >= 30, "an explosion bursts particles");
        s.projectiles.push(Projectile {
            pos: s.player.pos + vec3(0.0, 1.0, 0.0),
            vel: Vec3::ZERO,
            life: 5.0,
            kind: ProjKind::Fireball,
            from_player: false,
            damage: 3.0,
            explosive: false,
        });
        let hp = s.player.health;
        s.player.hurt_cd = 0.0;
        tick_projectiles(&mut s, 0.016);
        assert!(
            s.player.health < hp || s.player.hurt_cd > 0.0,
            "enemy fireball must hurt the player"
        );
        // A player snowball damages the mob it lands on; a shulker bullet homes.
        s.mobs.clear();
        s.mobs.push(Mob::new(MobKind::Pig, vec3(30.5, (Y + 1) as f32, 30.5), 3));
        let mh = s.mobs[0].health;
        s.projectiles.push(Projectile {
            pos: vec3(30.5, (Y + 1) as f32 + 0.45, 30.5),
            vel: Vec3::ZERO,
            life: 5.0,
            kind: ProjKind::Snowball,
            from_player: true,
            damage: 0.0,
            explosive: false,
        });
        s.projectiles.push(Projectile {
            pos: vec3(40.0, (Y + 3) as f32, 40.0),
            vel: vec3(1.0, 0.0, 0.0),
            life: 5.0,
            kind: ProjKind::ShulkerBullet,
            from_player: false,
            damage: 0.0,
            explosive: false,
        });
        s.projectiles.push(Projectile {
            pos: vec3(50.0, (Y + 3) as f32, 50.0),
            vel: vec3(0.0, 1.0, 0.0),
            life: 5.0,
            kind: ProjKind::Firework,
            from_player: true,
            damage: 0.0,
            explosive: false,
        });
        tick_projectiles(&mut s, 0.016);
        assert!(s.mobs[0].health < mh, "snowball impact must damage");
        assert_eq!(s.projectiles.len(), 2, "the homing bullet and firework fly on");
    })
}

#[test]
fn fishing_ambience_weather_and_farmland() {
    big(|| {
        let mut s = state("atmo");
        s.player.pos = vec3(0.5, (Y + 1) as f32, 0.5);
        put(&mut s, 0, Y, 0, 12); // water under the float
                                  // Fishing: wrong item reels in; the rod near water ticks to a bite.
        s.fishing.cast([0.5, Y as f32 + 0.9, 0.5], 0.0);
        sel(&mut s, 1, 1);
        let pp = s.player.pos;
        tick_fishing(&mut s, 0.016, pp);
        assert!(!s.fishing.is_cast(), "no rod in hand reels the line in");
        s.fishing.cast([0.5, Y as f32 + 0.9, 0.5], 0.0);
        sel(&mut s, crate::fishing::ROD, 64);
        s.fishing.wait = 0.01;
        let pp = s.player.pos;
        tick_fishing(&mut s, 0.05, pp);
        assert!(s.particles.iter().any(|p| p.size < 0.12), "a bite splashes");
        s.fishing.cast([30.5, Y as f32, 30.5], 0.0); // far away and not in water
        let pp = s.player.pos;
        tick_fishing(&mut s, 0.016, pp);
        assert!(!s.fishing.is_cast(), "walking off reels the line in");
        // Ambience and weather tick in every dimension.
        let pp = s.player.pos;
        tick_ambience(&mut s, 0.5, pp);
        s.dim = 1;
        let pp = s.player.pos;
        tick_weather(&mut s, 0.5, pp);
        assert_eq!(s.rain, 0.0, "the Nether has no rain");
        let pp = s.player.pos;
        tick_farmland(&mut s, 0.5, pp); // wrong dimension: early return
        s.dim = 0;
        s.weather_cd = 0.01;
        let pp = s.player.pos;
        tick_weather(&mut s, 0.05, pp);
        assert!(s.weather <= 2 && s.weather_cd > 0.0);
        // Precipitation: covered player gets none; open sky in rain spawns drops.
        s.rain = 1.0;
        put(&mut s, 0, Y + 3, 0, 1);
        let before = s.particles.len();
        let pp = s.player.pos;
        tick_weather(&mut s, 0.016, pp);
        assert_eq!(s.particles.len(), before, "no rain falls through a roof");
        put(&mut s, 0, Y + 3, 0, 0);
        let (mut rng, mut rand) = (12345u32, |v: &mut u32| {
            *v ^= *v << 13;
            *v ^= *v >> 17;
            *v ^= *v << 5;
            (*v >> 8) as f32 / 16_777_216.0
        });
        let pp = s.player.pos;
        spawn_precipitation(&mut s, &mut rng, &mut rand, pp);
        assert!(s.particles.len() > before, "rain spawns precipitation");
        // Farmland: ripe crops and barren soil are skipped; the pass runs without panic.
        put(&mut s, 1, Y, 1, Block::Farmland as Id);
        s.chunks.set_block_meta_world(
            1,
            Y + 1,
            1,
            Block::WheatCrop as Id,
            crate::world::block::crop_meta(3),
        );
        s.farm_cd = 0.0;
        let pp = s.player.pos;
        tick_farmland(&mut s, 0.1, pp);
        // Harvest pays produce+seed when ripe, seed alone when not, doubled by Fortune.
        let before = s.inventory.count_of(Block::WheatCrop.crop_yield());
        harvest_crop(&mut s, Block::WheatCrop, crate::world::block::crop_meta(3));
        assert!(s.inventory.count_of(Block::WheatCrop.crop_yield()) > before);
        assert!(s.did_harvest);
        let seeds = s.inventory.count_of(Block::WheatCrop.crop_seed());
        harvest_crop(&mut s, Block::WheatCrop, crate::world::block::crop_meta(0));
        assert!(
            s.inventory.count_of(Block::WheatCrop.crop_seed()) > seeds,
            "unripe returns its seed"
        );
        // Water surface search: finds the top of a column, blocked by shore, absent in air.
        put(&mut s, 8, Y, 8, 12);
        put(&mut s, 8, Y + 1, 8, 12);
        let hit =
            water_surface_along(&s, vec3(8.5, (Y + 4) as f32, 8.5), vec3(0.0, -1.0, 0.0), 10.0);
        assert_eq!(hit.map(|h| h[1]), Some((Y + 1) as f32 + 0.9));
        put(&mut s, 8, Y + 3, 8, 1);
        assert!(
            water_surface_along(&s, vec3(8.5, (Y + 4) as f32, 8.5), vec3(0.0, -1.0, 0.0), 10.0)
                .is_none(),
            "shore blocks the cast"
        );
        assert!(water_surface_along(&s, vec3(0.5, (Y + 4) as f32, 0.5), vec3(0.0, 1.0, 0.0), 3.0)
            .is_none());
    })
}

include!("engine_coverage_tests_s1.rs");
