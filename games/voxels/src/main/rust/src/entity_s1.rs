impl Mob {
    pub fn new(kind: MobKind, pos: Vec3, seed: u32) -> Self {
        let v = roll_variation(kind, seed);
        Mob {
            kind,
            pos,
            vel: Vec3::ZERO,
            yaw: 0.0,
            health: v.health,
            attack_cd: 0.0,
            fuse: 0.0,
            target_yaw: 0.0,
            wander: 0.0,
            anim: 0.0,
            on_ground: false,
            rng: seed | 1,
            profession: crate::villager::Profession::from_seed(seed | 1).index() as u8,
            max_health: v.health,
            speed: v.speed,
            elite: v.elite,
            repelled: 0.0,
            sheared: false,
        }
    }

    pub fn tick(&mut self, dt: f32, player: Vec3, terrain: &Terrain) {
        // Flying bosses (Dragon/Wither): no gravity/collision; orbit + periodic swoop at the player.
        if self.kind.flies() {
            let _ = terrain;
            self.attack_cd = (self.attack_cd - dt).max(0.0);
            self.wander -= dt;
            if self.wander <= 0.0 {
                self.wander = 9.0;
            }
            // Ghasts hover high and never dive (they attack purely at range); bosses swoop.
            let (center, radius, spd, diving) = match self.kind {
                MobKind::Dragon => (Vec3::new(0.0, 86.0, 0.0), 30.0, 13.0, self.wander < 2.0),
                MobKind::Ghast => (player + Vec3::new(0.0, 14.0, 0.0), 20.0, 6.0, false),
                _ => (player + Vec3::new(0.0, 6.0, 0.0), 9.0, 9.0, self.wander < 2.0),
            };
            let target = if diving {
                player + Vec3::new(0.0, 1.0, 0.0)
            } else {
                let a = self.anim * 0.5;
                center + Vec3::new(a.cos() * radius, (a * 1.3).sin() * 3.0, a.sin() * radius)
            };
            let dir = target - self.pos;
            let d = dir.length();
            if d > 0.5 {
                let v = dir / d;
                self.pos += v * spd * dt;
                self.yaw = v.x.atan2(-v.z);
            }
            self.anim += dt * 3.0;
            return;
        }
        self.wander -= dt;
        let to_player = player - self.pos;
        let pdist = to_player.length();
        // Anubis: a warded player is walked away from, not toward.
        let warded = self.repelled > 0.0 && pdist < self.repelled;
        if self.wander <= 0.0 {
            self.wander = 1.5 + xorshift(&mut self.rng) * 3.0;
            if warded {
                self.target_yaw = (-to_player.x).atan2(to_player.z); // turn tail
            } else if self.kind.hostile() && pdist < 22.0 {
                self.target_yaw = to_player.x.atan2(-to_player.z); // face the player
            } else {
                self.target_yaw = (xorshift(&mut self.rng) - 0.5) * std::f32::consts::TAU;
            }
            // Occasionally idle (stand still).
            if !self.kind.hostile() && xorshift(&mut self.rng) < 0.3 {
                self.wander = 1.0;
                self.target_yaw = self.yaw;
            }
        }
        // A warded mob flees at once rather than waiting for its next wander roll.
        if warded {
            self.target_yaw = (-to_player.x).atan2(to_player.z);
        }
        // Ease yaw toward the target.
        let mut dyaw = self.target_yaw - self.yaw;
        while dyaw > std::f32::consts::PI {
            dyaw -= std::f32::consts::TAU;
        }
        while dyaw < -std::f32::consts::PI {
            dyaw += std::f32::consts::TAU;
        }
        self.yaw += dyaw.clamp(-3.0 * dt, 3.0 * dt);

        let chasing = self.kind.hostile() && pdist < 22.0 && !warded;
        let idle = !chasing
            && (self.target_yaw - self.yaw).abs() < 0.05
            && self.wander < 1.05
            && !self.kind.hostile();
        let speed = if idle { 0.0 } else { self.speed * if chasing { 1.25 } else { 1.0 } };
        // Model front is -Z; rotating (0,0,-1) by yaw gives (sin, 0, -cos).
        let fwd = Vec3::new(self.yaw.sin(), 0.0, -self.yaw.cos());

        // Gravity.
        self.vel.y -= 24.0 * dt;
        self.vel.y = self.vel.y.max(-40.0);

        let at = |x: f32, y: f32, z: f32| (terrain.solid)(x, y, z);
        let r = 0.3;
        // Horizontal move per axis, blocked by walls, stepping up onto whatever is actually there.
        let dx = fwd.x * speed * dt;
        if dx != 0.0 {
            let nx = self.pos.x + dx + r * dx.signum();
            if !at(nx, self.pos.y + 0.2, self.pos.z) && !at(nx, self.pos.y + 1.0, self.pos.z) {
                self.pos.x += dx;
            } else if let Some(top) = self.step_target(terrain, nx, self.pos.z) {
                self.pos.x += dx;
                self.pos.y = top;
            }
        }
        let dz = fwd.z * speed * dt;
        if dz != 0.0 {
            let nz = self.pos.z + dz + r * dz.signum();
            if !at(self.pos.x, self.pos.y + 0.2, nz) && !at(self.pos.x, self.pos.y + 1.0, nz) {
                self.pos.z += dz;
            } else if let Some(top) = self.step_target(terrain, self.pos.x, nz) {
                self.pos.z += dz;
                self.pos.y = top;
            }
        }
        // Vertical: fall until something is underfoot, then rest on its actual surface.
        let prev_y = self.pos.y;
        self.pos.y += self.vel.y * dt;
        self.on_ground = false;
        if self.vel.y <= 0.0 {
            if let Some(top) = (terrain.surface)(self.pos.x, self.pos.z, prev_y) {
                if self.pos.y <= top {
                    self.pos.y = top;
                    self.vel.y = 0.0;
                    self.on_ground = true;
                }
            }
        }
        // Hostiles hop toward the player over small ledges.
        if chasing
            && self.on_ground
            && speed > 0.0
            && at(self.pos.x + fwd.x * 0.4, self.pos.y + 0.1, self.pos.z + fwd.z * 0.4)
        {
            self.vel.y = 8.0;
        }
        self.anim += speed * dt * 5.5;
    }

    /// The height to climb to when a mob walks into something at (x, z): the surface just above its
    /// feet, if the rise is at most a block and the mob's body fits standing there. Following the
    /// real surface means a slab lifts a mob half a block, not a whole one.
    fn step_target(&self, terrain: &Terrain, x: f32, z: f32) -> Option<f32> {
        if !self.on_ground {
            return None;
        }
        let top = (terrain.surface)(x, z, self.pos.y + 1.0)?;
        let rise = top - self.pos.y;
        if rise <= 1e-4 || rise > 1.0 {
            return None;
        }
        let head = self.kind.height().max(1.0);
        if (terrain.solid)(x, top + 0.2, z) || (terrain.solid)(x, top + head, z) {
            return None;
        }
        Some(top)
    }

    /// A villager wears its profession's colours, an elite burns red, and everything else uses its skin
    /// unmodified.
    fn tint(&self) -> [f32; 3] {
        if self.kind == MobKind::Villager {
            crate::villager::Profession::from_index(self.profession as usize).tint()
        } else if self.elite {
            [1.35, 0.62, 0.55]
        } else {
            [1.0, 1.0, 1.0]
        }
    }

    fn append_mesh(&self, verts: &mut Vec<Vertex>, indices: &mut Vec<u32>) {
        let col = (self.kind.cell() % 4) as f32 * CELL;
        let row = (self.kind.cell() / 4) as f32 * CELL;
        // Procedural skins are uniform, so sample the cell centre for every face.
        let uniform = self.kind.uniform_skin();
        let tint = self.tint();
        let (yc, ys) = (self.yaw.cos(), self.yaw.sin());
        for part in self.kind.parts() {
            let swing = if part.leg != 0.0 { self.anim.sin() * 0.55 * part.leg } else { 0.0 };
            let xr = part.x_rot + swing;
            let (hx, hy, hz) =
                (part.size[0] * PX * 0.5, part.size[1] * PX * 0.5, part.size[2] * PX * 0.5);
            let center = Vec3::new(part.pos[0], part.pos[1], part.pos[2]);
            // Legs swing about their top; static-rotated parts rotate about their centre.
            let pivot_y = if part.leg != 0.0 { center.y + hy } else { center.y };
            let (xc, xs) = (xr.cos(), xr.sin());
            // Skin-space box unwrap (pixels) for the 6 faces in order +X,-X,+Y,-Y,+Z,-Z.
            let (w, h, d) = (part.size[0], part.size[1], part.size[2]);
            let (u, v) = (part.uv[0], part.uv[1]);
            let rects = [
                [u, v + d, u + d, v + d + h],                               // +X east
                [u + d + w, v + d, u + 2.0 * d + w, v + d + h],             // -X west
                [u + d, v, u + d + w, v + d],                               // +Y up
                [u + d + w, v, u + d + 2.0 * w, v + d],                     // -Y down
                [u + 2.0 * d + w, v + d, u + 2.0 * d + 2.0 * w, v + d + h], // +Z south (back)
                [u + d, v + d, u + d + w, v + d + h],                       // -Z north (front)
            ];
            // Face corners (CCW) as (x,y,z) multipliers of half-extents.
            let faces: [[[f32; 3]; 4]; 6] = [
                [[1., -1., -1.], [1., 1., -1.], [1., 1., 1.], [1., -1., 1.]], // +X
                [[-1., -1., 1.], [-1., 1., 1.], [-1., 1., -1.], [-1., -1., -1.]], // -X
                [[-1., 1., -1.], [-1., 1., 1.], [1., 1., 1.], [1., 1., -1.]], // +Y
                [[-1., -1., 1.], [-1., -1., -1.], [1., -1., -1.], [1., -1., 1.]], // -Y
                [[1., -1., 1.], [1., 1., 1.], [-1., 1., 1.], [-1., -1., 1.]], // +Z
                [[-1., -1., -1.], [-1., 1., -1.], [1., 1., -1.], [1., -1., -1.]], // -Z
            ];
            let normals = [
                [1., 0., 0.],
                [-1., 0., 0.],
                [0., 1., 0.],
                [0., -1., 0.],
                [0., 0., 1.],
                [0., 0., -1.],
            ];
            for f in 0..6 {
                let base = verts.len() as u32;
                let rect = rects[f];
                let uvc = [
                    [rect[0], rect[3]],
                    [rect[0], rect[1]],
                    [rect[2], rect[1]],
                    [rect[2], rect[3]],
                ];
                // Transform normal (x-rot then yaw).
                let mut nrm = normals[f];
                {
                    let (ny, nz) = (nrm[1] * xc - nrm[2] * xs, nrm[1] * xs + nrm[2] * xc);
                    nrm[1] = ny;
                    nrm[2] = nz;
                    let (nx, nz2) = (nrm[0] * yc - nrm[2] * ys, nrm[0] * ys + nrm[2] * yc);
                    nrm[0] = nx;
                    nrm[2] = nz2;
                }
                for c in 0..4 {
                    let m = faces[f][c];
                    let mut wp =
                        Vec3::new(center.x + m[0] * hx, center.y + m[1] * hy, center.z + m[2] * hz);
                    // x-rotation about pivot.
                    let (dy, dz) = (wp.y - pivot_y, wp.z - center.z);
                    wp.y = pivot_y + dy * xc - dz * xs;
                    wp.z = center.z + dy * xs + dz * xc;
                    // yaw about Y through the mob origin.
                    let (rx, rz) = (wp.x * yc - wp.z * ys, wp.x * ys + wp.z * yc);
                    wp = Vec3::new(rx, wp.y, rz) + self.pos;
                    let uv = if uniform {
                        [(col + 32.0) / ATLAS, (row + 32.0) / ATLAS]
                    } else {
                        [(col + uvc[c][0]) / ATLAS, (row + uvc[c][1]) / ATLAS]
                    };
                    verts.push(Vertex {
                        pos: [wp.x, wp.y, wp.z],
                        uv,
                        color: tint,
                        ao: 1.0,
                        tile_idx: 0.0,
                        normal: nrm,
                        light: 0.0,
                    });
                }
                indices.extend_from_slice(&[base, base + 1, base + 2, base, base + 2, base + 3]);
            }
        }
    }
}

// Build one vertex/index buffer for all mobs.
pub fn build_entity_mesh(mobs: &[Mob]) -> (Vec<Vertex>, Vec<u32>) {
    let mut verts = Vec::new();
    let mut indices = Vec::new();
    for m in mobs {
        m.append_mesh(&mut verts, &mut indices);
    }
    (verts, indices)
}

include!("entity_part1.rs");
#[cfg(test)]
#[path = "entity_coverage_tests.rs"]
mod entity_coverage_tests;
