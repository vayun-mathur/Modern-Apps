// Route-direction dedup for the drawable rail lines, split out of
// `transit_part11.rs` for the file-length limit. Included into `transit.rs`
// after that file, so `Serving` is in scope unqualified.

/// One geometry per route and direction.
///
/// A GTFS route is many RAPTOR routes in the pack: one per stop pattern, and
/// each pattern carries its own fitted shape — per-trip shape variants,
/// short-turns and republished copies of the same run therefore arrive as
/// several near-identical polylines under one route name. Drawing them all
/// is the "fifteen vaguely parallel lines" bundle: each survey sits a few
/// metres off the next, and the corridor fan separates them further.
///
/// Two patterns are the same route-direction when feed, name, colour and
/// the ordered termini (first and last shape points) agree; only the
/// longest geometry of each such group survives. The reverse run has the
/// termini swapped, so it is a different direction and survives on its own
/// merits (the whole-line cover rule in [`fan_corridors`] may still merge
/// it into the outbound line when both share one track, which is wanted).
/// Short-turns share a terminus but not both, so they remain candidates
/// here and are dropped by the cover rule once the full run is drawn.
type RouteDirKey = (String, String, u32, (i32, i32), (i32, i32));

fn dedupe_route_directions(serving: Vec<Serving>) -> Vec<Serving> {
    let mut best: std::collections::HashMap<RouteDirKey, usize> = std::collections::HashMap::new();
    let mut out: Vec<Serving> = Vec::with_capacity(serving.len());
    for s in serving {
        let key = (
            s.feed.clone(),
            s.name.clone(),
            s.color,
            s.points.first().copied().unwrap_or_default(),
            s.points.last().copied().unwrap_or_default(),
        );
        match best.get(&key) {
            Some(&at) => {
                // Longest geometry wins; ties keep the first (lowest route
                // index, by `sort_serving`), so the choice is deterministic.
                if s.points.len() > out[at].points.len() {
                    out[at] = s;
                }
            }
            None => {
                best.insert(key, out.len());
                out.push(s);
            }
        }
    }
    out
}


/// Indices into `serving`, longest geometry first (stable by index): the
/// order the cover rule in `fan_corridors` should consider lines, so a
/// full run is drawn before the short-turns and subsets it shadows.
fn longest_first_order(serving: &[Serving]) -> Vec<usize> {
    let mut order: Vec<usize> = (0..serving.len()).collect();
    order.sort_by(|&a, &b| {
        serving[b]
            .points
            .len()
            .cmp(&serving[a].points.len())
            .then(a.cmp(&b))
    });
    order
}
