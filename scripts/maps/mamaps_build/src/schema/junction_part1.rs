/// Bucket a signed turn angle (degrees, positive clockwise/right) into a [`Turn`].
///
/// The thresholds are OSM's own reading of the `turn` vocabulary: `slight` up to 45°, the plain
/// direction out to 135°, `sharp` beyond that, and a reversal past 170°.
fn classify_turn(delta_degrees: f64) -> Turn {
    let magnitude = delta_degrees.abs();
    let right = delta_degrees > 0.0;
    if magnitude <= 20.0 {
        Turn::Through
    } else if magnitude > 170.0 {
        Turn::Reverse
    } else if magnitude <= 45.0 {
        if right {
            Turn::SlightRight
        } else {
            Turn::SlightLeft
        }
    } else if magnitude <= 135.0 {
        if right {
            Turn::Right
        } else {
            Turn::Left
        }
    } else if right {
        Turn::SharpRight
    } else {
        Turn::SharpLeft
    }
}

/// Wrap an angle difference into `(-180, 180]`, so a turn's sign is its direction.
fn normalise_degrees(mut d: f64) -> f64 {
    while d > 180.0 {
        d -= 360.0;
    }
    while d <= -180.0 {
        d += 360.0;
    }
    d
}

// --- local geometry -------------------------------------------------------------------------

/// Bearing from `a` to `b` in degrees clockwise from north, on the local tangent plane.
///
/// The `e7` units cancel in the ratio; only the `cos(lat)` correction on the east component
/// matters, and without it every heading north of the tropics comes out rotated.
fn bearing_degrees(a: (i32, i32), b: (i32, i32)) -> f64 {
    let mid_lat = (f64::from(a.0) + f64::from(b.0)) * 0.5 * 1e-7;
    let north = f64::from(b.0) - f64::from(a.0);
    let east = (f64::from(b.1) - f64::from(a.1)) * mid_lat.to_radians().cos();
    east.atan2(north).to_degrees()
}

/// Ground distance between two `e7` points, in metres.
fn distance_m(a: (i32, i32), b: (i32, i32)) -> f64 {
    let mid_lat = (f64::from(a.0) + f64::from(b.0)) * 0.5 * 1e-7;
    let north = (f64::from(b.0) - f64::from(a.0)) * 1e-7 * METRES_PER_DEGREE;
    let east =
        (f64::from(b.1) - f64::from(a.1)) * 1e-7 * METRES_PER_DEGREE * mid_lat.to_radians().cos();
    (north * north + east * east).sqrt()
}

/// The length of a polyline, in metres.
fn polyline_length_m(verts: &[(i32, i32)]) -> f64 {
    verts.windows(2).map(|w| distance_m(w[0], w[1])).sum()
}

/// A point offset from `origin` by `(east, north)` metres, as `(lon, lat)` degrees.
fn offset_degrees(origin: (i32, i32), east_m: f64, north_m: f64) -> (f64, f64) {
    let lat = f64::from(origin.0) * 1e-7;
    let lon = f64::from(origin.1) * 1e-7;
    let d_lat = north_m / METRES_PER_DEGREE;
    // At the poles this divisor collapses; the Mercator clamp means no tile is drawn there anyway,
    // and a floor keeps a degenerate coordinate from becoming an infinity in the output.
    let d_lon = east_m / (METRES_PER_DEGREE * lat.to_radians().cos().abs().max(1e-6));
    (lon + d_lon, lat + d_lat)
}

/// The unit vector pointing along `heading` (degrees clockwise from north), as `(east, north)`.
fn forward(heading_degrees: f64) -> (f64, f64) {
    let r = heading_degrees.to_radians();
    (r.sin(), r.cos())
}

/// The unit vector 90° clockwise of `heading` — "right of the direction of travel".
fn rightward(heading_degrees: f64) -> (f64, f64) {
    let r = heading_degrees.to_radians();
    (r.cos(), -r.sin())
}

// --- the graph, one junction at a time --------------------------------------------------------

/// Is this road class one a car drives on? The same `1..=9` (motorway..living_street) the traffic
/// layer uses, masked so the reverse-geometry flag cannot trip the range test.
fn is_drivable(type_: u8) -> bool {
    (1..=9).contains(&(type_ & ROAD_TYPE_MASK))
}

/// Incoming drivable edges per node, as a CSR built in one pass over the graph.
///
/// `nodes.bin` is out-edges only and there is no reverse index on disk, so this is the whole reason
/// approaches can be found at all. [`Graph::has_drivable_twin`] is the existing primitive and would
/// do for a two-way street, but it can only find an approach from a node the junction also has an
/// out-edge *to* — which misses every one-way approach, and a one-way approach is exactly the
/// motorway slip road this layer is meant to get right.
///
/// Costs `4 * (node_count + 1)` bytes plus 4 per drivable edge, and stores only the edge index: an
/// in-edge's source node is recovered by [`source_of`], which is a binary search over the same
/// `edge_ptr` array rather than another 4 bytes an edge.
struct InEdges {
    start: Vec<u32>,
    edges: Vec<u32>,
}

impl InEdges {
    fn build(graph: &Graph) -> Result<InEdges> {
        let node_count = graph.node_count;
        // Parallel counting sort, not a naive `par_iter`: the serial
        // `start[target + 1] += 1` is a cross-iteration hazard, so the count
        // goes through one shared atomic slot per target instead — spread
        // over `node_count + 1` slots, so the updates are essentially
        // uncontended — and the fill through the same slots as cursors.
        //
        // Memory is the serial shape, not per-shard histograms (shards x
        // nodes would be tens of GB at planet scale): one atomic slot per
        // node plus the edge table itself, the same peak as the serial
        // `start` + `fill` pair this replaces.
        //
        // Order is the serial order: sources are visited `n` ascending,
        // `edge_ptr` ascending, and each node's slice is restored to
        // ascending `edge_idx` after the fill, so `incoming.of(n)` holds
        // exactly what the serial loop built and downstream pairing is
        // unchanged at every thread count.
        use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
        use std::sync::Mutex;
        let slots = node_count as usize + 2;
        let counts: Vec<AtomicU32> = (0..slots).map(|_| AtomicU32::new(0)).collect();
        // The first corrupt edge met, serialised: a bounds failure and an
        // escape-row failure are both fatal, and the message keeps the
        // serial wording. Checked between phases, so a corrupt graph never
        // fills (or sorts) a partial index.
        let first_err: Mutex<Option<osm_ingest::proto::Error>> = Mutex::new(None);
        let failed = AtomicBool::new(false);
        // Shards partition the *source* nodes: every edge is visited exactly
        // once however the ranges fall, so each target's total is exact.
        let threads = par::threads().max(1);
        let want_tasks = threads.saturating_mul(4).max(1);
        let shard_len = ((node_count as usize) / want_tasks).max(1);
        let mut shards: Vec<std::ops::Range<u64>> = Vec::new();
        let mut lo = 0u64;
        while lo < node_count {
            let hi = (lo + shard_len as u64).min(node_count);
            shards.push(lo..hi);
            lo = hi;
        }
        // Phase 1: count one slot high, so the prefix sum below leaves
        // `start[t]` pointing at node `t`'s first slot.
        par::install(|| {
            shards.par_iter().for_each(|range| {
                for n in range.clone() {
                    // Another shard already found corruption: stop feeding
                    // counts nobody will read. Checked per node, not per
                    // edge, so the fast path pays one relaxed load.
                    if failed.load(Ordering::Relaxed) {
                        break;
                    }
                    for idx in graph.edge_ptr(n)..graph.edge_ptr(n + 1) {
                        if !is_drivable(graph.edge_type(idx)) {
                            continue;
                        }
                        let target = match graph.edge_target(idx, n as u32) {
                            Ok(t) => t,
                            Err(e) => {
                                failed.store(true, Ordering::Relaxed);
                                let mut guard = first_err
                                    .lock()
                                    .unwrap_or_else(|p| p.into_inner());
                                if guard.is_none() {
                                    *guard = Some(e);
                                }
                                break;
                            }
                        };
                        if u64::from(target) >= node_count {
                            failed.store(true, Ordering::Relaxed);
                            let mut guard =
                                first_err.lock().unwrap_or_else(|p| p.into_inner());
                            if guard.is_none() {
                                *guard = Some(osm_ingest::proto::Error(format!(
                                    "edge {idx} targets node {target}, past the {node_count} in the graph"
                                )));
                            }
                            break;
                        }
                        counts[target as usize + 1].fetch_add(1, Ordering::Relaxed);
                    }
                }
            });
        });
        if let Some(e) = first_err.lock().unwrap_or_else(|p| p.into_inner()).take() {
            return Err(e);
        }
        // Serial prefix sum, in place: the same array then serves as the
        // phase-2 fill cursors with no second allocation. The add comes
        // *before* the snapshot — slot i counts edges targeting node i-1,
        // so the running total *with* this slot folded in is node i's
        // block start (slot 0 targets no node and is always empty, pinning
        // start[0] at 0). Snapshotting before the add shifts every block
        // one slot down and empties node 0, which is exactly the failure
        // mode to watch for here.
        let mut total = 0u32;
        let mut start = vec![0u32; slots];
        for (i, slot) in counts.iter().enumerate() {
            let c = slot.load(Ordering::Relaxed);
            total = total.checked_add(c).expect(
                "drivable edges fit u32: Graph::load refuses an edge_count past u32::MAX",
            );
            slot.store(total, Ordering::Relaxed);
            start[i] = total;
        }
        // Phase 2: disjoint-slice fill. Every slot written is claimed by
        // exactly one `fetch_add`, so no two threads share one; phase 1
        // validated every edge, so the defensive skips below are unreachable
        // and only guard against filling a corrupt index silently.
        //
        // `Vec<AtomicU32>` rather than `&mut Vec<u32>`: the table is shared
        // across workers, and atomics are `Sync` where a unique borrow is
        // not. Same 4 bytes a slot, converted back after the join.
        let edges: Vec<AtomicU32> =
            std::iter::repeat_with(|| AtomicU32::new(0)).take(total as usize).collect();
        failed.store(false, Ordering::Relaxed);
        par::install(|| {
            shards.par_iter().for_each(|range| {
                for n in range.clone() {
                    if failed.load(Ordering::Relaxed) {
                        break;
                    }
                    for idx in graph.edge_ptr(n)..graph.edge_ptr(n + 1) {
                        if !is_drivable(graph.edge_type(idx)) {
                            continue;
                        }
                        let Ok(target) = graph.edge_target(idx, n as u32) else {
                            failed.store(true, Ordering::Relaxed);
                            continue;
                        };
                        if u64::from(target) >= node_count {
                            failed.store(true, Ordering::Relaxed);
                            continue;
                        }
                        let at =
                            counts[target as usize].fetch_add(1, Ordering::Relaxed) as usize;
                        // `at` is in-bounds by construction (cursor < start
                        // + count); the check keeps a logic bug a panic
                        // rather than memory unsafety.
                        if let Some(slot) = edges.get(at) {
                            slot.store(idx, Ordering::Relaxed);
                        }
                    }
                }
            });
        });
        if failed.load(Ordering::Relaxed) {
            return err(
                "the graph changed between the junction count and fill passes".to_string(),
            );
        }
        let mut edges: Vec<u32> =
            edges.into_iter().map(AtomicU32::into_inner).collect();
        // Restore ascending `edge_idx` within each node: the serial visit
        // order, and what `incoming.of(n)` has always held. Slices average a
        // couple of edges, so this pass is a linear walk, not a sort cost.
        for n in 0..node_count as usize {
            let (lo, hi) = (start[n] as usize, start[n + 1] as usize);
            edges[lo..hi].sort_unstable();
        }
        start.truncate(node_count as usize + 1);
        Ok(InEdges { start, edges })
    }

    fn of(&self, n: u64) -> &[u32] {
        let lo = self.start[n as usize] as usize;
        let hi = self.start[n as usize + 1] as usize;
        &self.edges[lo..hi]
    }
}

/// The node edge `idx` leaves from: the last node whose `edge_ptr` is at or below it.
///
/// `edge_ptr` ascends across `nodes.bin` and the sentinel record holds `edge_count`, so the answer
/// is always in `0..node_count` for a valid edge index.
fn source_of(graph: &Graph, idx: u32) -> u64 {
    let (mut lo, mut hi) = (1u64, graph.node_count + 1);
    while lo < hi {
        let mid = lo + (hi - lo) / 2;
        if graph.edge_ptr(mid) > idx {
            hi = mid;
        } else {
            lo = mid + 1;
        }
    }
    lo - 1
}

/// An edge's polyline in the order it is travelled, `from -> to`.
///
/// A reverse-geometry edge stores no shape of its own — its twin running the other way owns it — so
/// the twin's polyline is found and reversed. Without this every curved two-way approach would get
/// its heading from the straight chord instead of the road, which at a bend is a wrong turn angle
/// and therefore a wrong lane pairing.
fn travel_polyline(graph: &Graph, idx: u32, from: u32, to: u32) -> Vec<(i32, i32)> {
    if graph.geom_contains(idx) {
        return graph.polyline(idx, from, to);
    }
    for twin in graph.edge_ptr(u64::from(to))..graph.edge_ptr(u64::from(to) + 1) {
        if !graph.geom_contains(twin) || !is_drivable(graph.edge_type(twin)) {
            continue;
        }
        if graph.edge_target(twin, to).is_ok_and(|t| t == from) {
            let mut verts = graph.polyline(twin, to, from);
            verts.reverse();
            return verts;
        }
    }
    // A genuine straight chord: source and target, and nothing between them.
    graph.polyline(idx, from, to)
}

/// One movement into or out of a junction, resolved into everything a connector needs.
struct Arm {
    /// The node at the far end.
    neighbour: u32,
    /// Degrees clockwise from north, always in the direction of travel — so for an approach this is
    /// the heading traffic *arrives* on, and for an exit the heading it *departs* on.
    heading: f64,
    /// The edge's own length in metres, which caps how far the connector may reach along it.
    length_m: f64,
    /// Whether the road carries traffic the other way too, which decides whether this direction's
    /// lanes sit on the centreline or a half-carriageway to one side of it.
    two_way: bool,
    /// Per-lane `turn:lanes` masks, left→right, when `lanes.bin` has them. `None` is the common
    /// case. This is also the arm's only lane-count source — see [`effective_lanes`], which is
    /// deliberately the one way to ask, so a count can never be fabricated from something that
    /// merely happened to be in scope.
    masks: Option<Vec<u16>>,
    /// The edge's road class (`graph.edge_type & ROAD_TYPE_MASK`: motorway=1 …
    /// tertiary=5, unclassified=6, …). Read off the edge, never inferred, so the
    /// arterial gate in `junctions_for_node` is data rather than a second guess.
    road_class: u8,
}

/// Resolve one incident edge, or `None` when it is not usable as an arm of this junction.
fn arm(
    graph: &Graph,
    lanes: Option<&LaneTable>,
    idx: u32,
    from: u32,
    to: u32,
    outgoing: bool,
) -> Option<Arm> {
    let verts = travel_polyline(graph, idx, from, to);
    // The heading is the first geometry step leaving the junction, or the last arriving at it. A
    // repeated vertex has no direction, so the scan walks past duplicates rather than dividing by
    // zero — the graph does contain them at edges that were split at a coincident point.
    let node = if outgoing { verts.first().copied()? } else { verts.last().copied()? };
    let (heading, ok) = if outgoing {
        match verts.iter().skip(1).find(|v| **v != node) {
            Some(next) => (bearing_degrees(node, *next), true),
            None => (0.0, false),
        }
    } else {
        match verts.iter().rev().skip(1).find(|v| **v != node) {
            Some(prev) => (bearing_degrees(*prev, node), true),
            None => (0.0, false),
        }
    };
    if !ok {
        return None;
    }
    let length_m = polyline_length_m(&verts);
    if length_m < MIN_SETBACK_M {
        return None;
    }
    let masks = lanes.and_then(|table| table.masks(idx)).filter(|m| !m.is_empty());
    let two_way = graph.has_drivable_twin(to, from).unwrap_or(false);
    let road_class = graph.edge_type(idx) & ROAD_TYPE_MASK;
    Some(Arm { neighbour: if outgoing { to } else { from }, heading, length_m, two_way, masks, road_class })
}

/// A lane's centre, in metres right of the road's centreline as seen by traffic travelling this
/// arm's direction.
///
/// Two offsets stacked. A two-way road's centreline runs between the two directions, so the
/// carriageway a driver is on sits a half-carriageway to their own side of it — right in a
/// right-hand-traffic country, left in a left-hand one. Within that carriageway lane `k` of `count`
/// sits at the usual centred spacing, counted left→right in the direction of travel, which is the
/// order `lanes.bin` stores masks in.
///
/// `width` is the lane width in ground metres at this junction's latitude — see
/// [`lane_width_ground_m`], and the module docs for why it is not simply [`LANE_WIDTH_MERCATOR_M`].
///
/// The opposite direction is assumed to have the same lane count, because the graph gives no way to
/// ask. An asymmetric road — three lanes one way and one the other — puts its connectors half a
/// carriageway off.
fn lane_offset_m(k: usize, count: usize, two_way: bool, left_hand: bool, width: f64) -> f64 {
    let count = count.max(1);
    let side = if left_hand { -1.0 } else { 1.0 };
    let carriageway = if two_way { side * count as f64 * 0.5 * width } else { 0.0 };
    let within = (k as f64 - (count as f64 - 1.0) * 0.5) * width;
    carriageway + within
}

include!("junction_part1_s1.rs");
