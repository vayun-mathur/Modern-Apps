fn speculate(
    line: &Line,
    by_color: &BTreeMap<(&'static str, u32), bundle::Covered>,
    by_mode: &BTreeMap<&'static str, bundle::Covered>,
) -> Speculated {
    let walked = bundle::walk(&line.points);
    let cells: Vec<bundle::Cell> = walked.iter().map(bundle::sample_cell).collect();
    // Exactly the cover the sequential gate reads: the mode's for a line on its mode's
    // fallback colour, the colour's otherwise. A cover not created yet is an empty one.
    let gate =
        if line.fallback { by_mode.get(line.mode) } else { by_color.get(&(line.mode, line.color)) };
    let mode = by_mode.get(line.mode);
    let uncovered: Vec<u32> = match gate {
        None => (0..walked.len() as u32).collect(),
        Some(g) => {
            let scan = |lo: usize, hi: usize| -> Vec<u32> {
                (lo..hi)
                    .filter(|&k| !g.covers_sample_in(cells[k], &walked[k]))
                    .map(|k| k as u32)
                    .collect()
            };
            if walked.len() < PAR_SAMPLES {
                scan(0, walked.len())
            } else {
                let starts: Vec<usize> = (0..walked.len()).step_by(PAR_SAMPLES).collect();
                let parts: Vec<Vec<u32>> = starts
                    .par_iter()
                    .map(|&lo| scan(lo, (lo + PAR_SAMPLES).min(walked.len())))
                    .collect();
                parts.concat()
            }
        }
    };
    let drawn = walked.len() - uncovered.len();
    // `covered_fraction_walked`'s arithmetic, including 0 for a line too short to walk.
    let redundant = !walked.is_empty() && drawn as f64 / walked.len() as f64 >= MOSTLY_DRAWN;
    let crowd = (!redundant && !line.intercity).then(|| {
        mode.is_some_and(|m| {
            let at = |k: usize| {
                m.crowd_reaches_in(cells[k], &walked[k], MAX_SERVICES_PER_TRACK, &mut Vec::new())
            };
            if walked.len() < PAR_SAMPLES {
                (0..walked.len()).any(at)
            } else {
                (0..walked.len()).into_par_iter().with_min_len(PAR_SAMPLES / 4).any(at)
            }
        })
    });
    Speculated {
        walked,
        cells,
        drawn,
        uncovered,
        redundant,
        crowd,
        gate_mark: gate.map_or(0, bundle::Covered::mark),
        mode_mark: mode.map_or(0, bundle::Covered::mark),
    }
}

/// The redundancy gate re-decided against the live cover `g`: the speculated `drawn`, plus
/// every speculated-uncovered sample that is now covered — which only a sample beside a cell
/// `g` has gained since `mark` can be. Whether the count reaches the threshold is all that
/// matters, so a small line stops as soon as that is settled either way.
fn recount_reaches(
    g: &bundle::Covered,
    mark: u32,
    walked: &[bundle::Walked],
    cells: &[bundle::Cell],
    drawn: usize,
    uncovered: &[u32],
) -> bool {
    let need = drawn_needed(walked.len());
    let now_covered = |k: u32| {
        let k = k as usize;
        g.changed_near(cells[k], mark) && g.covers_sample_in(cells[k], &walked[k])
    };
    if uncovered.len() >= PAR_SAMPLES {
        return drawn
            + uncovered
                .par_iter()
                .with_min_len(PAR_SAMPLES / 4)
                .filter(|&&k| now_covered(k))
                .count()
            >= need;
    }
    let (mut drawn, mut left) = (drawn, uncovered.len());
    for &k in uncovered {
        if drawn >= need || drawn + left < need {
            break;
        }
        left -= 1;
        if now_covered(k) {
            drawn += 1;
        }
    }
    drawn >= need
}

/// The crowd gate re-decided against the live mode cover `m`, where the speculated answer
/// was `false`: only a sample beside a cell `m` has gained since `mark` can have changed.
fn recrowd_reaches(
    m: &bundle::Covered,
    mark: u32,
    walked: &[bundle::Walked],
    cells: &[bundle::Cell],
) -> bool {
    let at = |k: usize| {
        m.changed_near(cells[k], mark)
            && m.crowd_reaches_in(cells[k], &walked[k], MAX_SERVICES_PER_TRACK, &mut Vec::new())
    };
    if walked.len() < PAR_SAMPLES {
        (0..walked.len()).any(at)
    } else {
        (0..walked.len()).into_par_iter().with_min_len(PAR_SAMPLES / 4).any(at)
    }
}
