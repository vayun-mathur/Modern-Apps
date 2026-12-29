//! Unified diff generator using a pure-Rust line-level Myers/LCS diff.

const CONTEXT_LINES: usize = 3;
const BINARY_CHECK_LEN: usize = 8000;
const MAX_LCS_CELLS: usize = 4_000_000;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum EditOp {
    Equal(usize, usize),
    Delete(usize),
    Insert(usize),
}

/// Produces a standard Git unified diff for `path` between `old` and `new`.
///
/// Returns an empty string when `old == new`. Output matches `git diff` and the format
/// parsed by `com.vayunmathur.code.domain.parseUnifiedDiff`.
pub fn unified_diff(path: &str, old: Option<&[u8]>, new: Option<&[u8]>) -> String {
    if old == new {
        return String::new();
    }
    let old_bytes = old.unwrap_or(&[]);
    let new_bytes = new.unwrap_or(&[]);
    if old_bytes == new_bytes && old.is_some() == new.is_some() {
        return String::new();
    }

    let old_header = if old.is_some() { format!("a/{path}") } else { "/dev/null".to_string() };
    let new_header = if new.is_some() { format!("b/{path}") } else { "/dev/null".to_string() };

    if is_binary(old_bytes) || is_binary(new_bytes) {
        return format!(
            "diff --git a/{path} b/{path}\nBinary files {old_header} and {new_header} differ\n"
        );
    }

    let old_text = String::from_utf8_lossy(old_bytes);
    let new_text = String::from_utf8_lossy(new_bytes);
    let (old_lines, old_has_nl) = split_lines(&old_text);
    let (new_lines, new_has_nl) = split_lines(&new_text);

    let ops = diff_lines(&old_lines, &new_lines);
    if !ops.iter().any(|op| !matches!(op, EditOp::Equal(_, _))) {
        return String::new();
    }

    let hunks = build_hunks(&ops);
    if hunks.is_empty() {
        return String::new();
    }

    let mut out = String::new();
    out.push_str(&format!("diff --git a/{path} b/{path}\n"));
    if old.is_none() {
        out.push_str("new file mode 100644\n");
    } else if new.is_none() {
        out.push_str("deleted file mode 100644\n");
    }
    out.push_str(&format!("--- {old_header}\n"));
    out.push_str(&format!("+++ {new_header}\n"));

    for (start, end) in hunks {
        let slice = ops.get(start..end).unwrap_or(&[]);
        let (old_start, old_count, new_start, new_count) = hunk_ranges(slice);
        out.push_str(&format!("@@ -{},{} +{},{} @@\n", old_start, old_count, new_start, new_count));
        for &op in slice {
            match op {
                EditOp::Equal(oi, ni) => {
                    let line = old_lines.get(oi).copied().unwrap_or("");
                    out.push(' ');
                    out.push_str(line);
                    out.push('\n');
                    if oi + 1 == old_lines.len()
                        && !old_has_nl
                        && ni + 1 == new_lines.len()
                        && !new_has_nl
                    {
                        out.push_str("\\ No newline at end of file\n");
                    }
                }
                EditOp::Delete(oi) => {
                    let line = old_lines.get(oi).copied().unwrap_or("");
                    out.push('-');
                    out.push_str(line);
                    out.push('\n');
                    if oi + 1 == old_lines.len() && !old_has_nl {
                        out.push_str("\\ No newline at end of file\n");
                    }
                }
                EditOp::Insert(ni) => {
                    let line = new_lines.get(ni).copied().unwrap_or("");
                    out.push('+');
                    out.push_str(line);
                    out.push('\n');
                    if ni + 1 == new_lines.len() && !new_has_nl {
                        out.push_str("\\ No newline at end of file\n");
                    }
                }
            }
        }
    }
    out
}

fn is_binary(bytes: &[u8]) -> bool {
    let check_len = bytes.len().min(BINARY_CHECK_LEN);
    bytes.get(..check_len).is_some_and(|s| s.contains(&0))
}

fn split_lines(text: &str) -> (Vec<&str>, bool) {
    if text.is_empty() {
        return (Vec::new(), true);
    }
    let has_trailing_nl = text.ends_with('\n');
    let trimmed = if has_trailing_nl { text.get(..text.len() - 1).unwrap_or("") } else { text };
    let lines: Vec<&str> = trimmed.split('\n').collect();
    (lines, has_trailing_nl)
}

fn diff_lines(old: &[&str], new: &[&str]) -> Vec<EditOp> {
    // Strip common prefix and suffix before running DP to keep memory and runtime minimal.
    let mut prefix = 0usize;
    let min_len = old.len().min(new.len());
    while prefix < min_len && old.get(prefix) == new.get(prefix) {
        prefix += 1;
    }

    let mut suffix = 0usize;
    while suffix < (min_len - prefix)
        && old.get(old.len() - 1 - suffix) == new.get(new.len() - 1 - suffix)
    {
        suffix += 1;
    }

    let mut ops = Vec::with_capacity(old.len() + new.len());
    for i in 0..prefix {
        ops.push(EditOp::Equal(i, i));
    }

    let old_mid = old.get(prefix..old.len() - suffix).unwrap_or(&[]);
    let new_mid = new.get(prefix..new.len() - suffix).unwrap_or(&[]);

    if old_mid.len().saturating_mul(new_mid.len()) <= MAX_LCS_CELLS {
        lcs_diff(old_mid, new_mid, prefix, prefix, &mut ops);
    } else {
        for i in 0..old_mid.len() {
            ops.push(EditOp::Delete(prefix + i));
        }
        for j in 0..new_mid.len() {
            ops.push(EditOp::Insert(prefix + j));
        }
    }

    for k in 0..suffix {
        ops.push(EditOp::Equal(old.len() - suffix + k, new.len() - suffix + k));
    }
    ops
}

fn lcs_diff(old: &[&str], new: &[&str], old_base: usize, new_base: usize, out: &mut Vec<EditOp>) {
    let m = old.len();
    let n = new.len();
    let cols = n + 1;
    let mut dp = vec![0u32; (m + 1) * cols];

    for i in (0..m).rev() {
        for j in (0..n).rev() {
            let val = if old.get(i) == new.get(j) {
                dp.get((i + 1) * cols + (j + 1)).copied().unwrap_or(0) + 1
            } else {
                let down = dp.get((i + 1) * cols + j).copied().unwrap_or(0);
                let right = dp.get(i * cols + (j + 1)).copied().unwrap_or(0);
                down.max(right)
            };
            if let Some(slot) = dp.get_mut(i * cols + j) {
                *slot = val;
            }
        }
    }

    let mut i = 0usize;
    let mut j = 0usize;
    while i < m && j < n {
        if old.get(i) == new.get(j) {
            out.push(EditOp::Equal(old_base + i, new_base + j));
            i += 1;
            j += 1;
        } else {
            let down = dp.get((i + 1) * cols + j).copied().unwrap_or(0);
            let right = dp.get(i * cols + (j + 1)).copied().unwrap_or(0);
            if down >= right {
                out.push(EditOp::Delete(old_base + i));
                i += 1;
            } else {
                out.push(EditOp::Insert(new_base + j));
                j += 1;
            }
        }
    }
    while i < m {
        out.push(EditOp::Delete(old_base + i));
        i += 1;
    }
    while j < n {
        out.push(EditOp::Insert(new_base + j));
        j += 1;
    }
}

fn build_hunks(ops: &[EditOp]) -> Vec<(usize, usize)> {
    let mut raw: Vec<(usize, usize)> = Vec::new();
    let mut i = 0usize;
    while i < ops.len() {
        if matches!(ops.get(i), Some(EditOp::Equal(_, _))) {
            i += 1;
            continue;
        }
        let change_start = i;
        while i < ops.len() && !matches!(ops.get(i), Some(EditOp::Equal(_, _))) {
            i += 1;
        }
        let hunk_start = change_start.saturating_sub(CONTEXT_LINES);
        let hunk_end = (i + CONTEXT_LINES).min(ops.len());
        if let Some(last) = raw.last_mut() {
            if hunk_start <= last.1 {
                last.1 = hunk_end;
                continue;
            }
        }
        raw.push((hunk_start, hunk_end));
    }
    raw
}

fn hunk_ranges(slice: &[EditOp]) -> (usize, usize, usize, usize) {
    let mut old_first: Option<usize> = None;
    let mut new_first: Option<usize> = None;
    let mut old_count = 0usize;
    let mut new_count = 0usize;

    for &op in slice {
        match op {
            EditOp::Equal(oi, ni) => {
                if old_first.is_none() {
                    old_first = Some(oi + 1);
                }
                if new_first.is_none() {
                    new_first = Some(ni + 1);
                }
                old_count += 1;
                new_count += 1;
            }
            EditOp::Delete(oi) => {
                if old_first.is_none() {
                    old_first = Some(oi + 1);
                }
                old_count += 1;
            }
            EditOp::Insert(ni) => {
                if new_first.is_none() {
                    new_first = Some(ni + 1);
                }
                new_count += 1;
            }
        }
    }

    let old_start = if old_count == 0 { 0 } else { old_first.unwrap_or(1) };
    let new_start = if new_count == 0 { 0 } else { new_first.unwrap_or(1) };
    (old_start, old_count, new_start, new_count)
}
