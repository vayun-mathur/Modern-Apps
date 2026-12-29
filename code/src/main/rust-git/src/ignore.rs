//! `.gitignore` and `.git/info/exclude` matcher for worktree status walks.

use std::fs;
use std::path::Path;

/// One parsed rule from a `.gitignore` or `.git/info/exclude` file.
#[derive(Debug, Clone)]
struct IgnoreRule {
    /// Directory prefix (empty for repo root) where the `.gitignore` file lives.
    base_dir: String,
    pattern: String,
    negate: bool,
    dir_only: bool,
    anchored: bool,
}

/// Collection of ignore rules in precedence order (last match wins).
#[derive(Debug, Clone, Default)]
pub struct IgnoreStack {
    rules: Vec<IgnoreRule>,
}

impl IgnoreStack {
    /// Creates an [`IgnoreStack`] preloaded with `.git/info/exclude` if present.
    pub fn load_exclude(git_dir: &Path) -> Self {
        let mut stack = Self::default();
        let exclude = git_dir.join("info").join("exclude");
        if let Ok(text) = fs::read_to_string(&exclude) {
            stack.push_rules("", &text);
        }
        stack
    }

    /// Loads `<dir>/.gitignore` (where `rel_dir` is `""` at repo root or `"sub/dir"`) if present.
    pub fn push_dir_gitignore(&mut self, abs_dir: &Path, rel_dir: &str) {
        let file = abs_dir.join(".gitignore");
        if let Ok(text) = fs::read_to_string(&file) {
            self.push_rules(rel_dir, &text);
        }
    }

    /// Appends rules parsed from `text`, scoped to `base_dir`.
    pub fn push_rules(&mut self, base_dir: &str, text: &str) {
        for raw in text.lines() {
            if let Some(rule) = parse_rule(base_dir, raw) {
                self.rules.push(rule);
            }
        }
    }

    /// Truncates the rule stack back to `len` when leaving a subdirectory during walk.
    pub fn truncate(&mut self, len: usize) {
        self.rules.truncate(len);
    }

    /// Current rule count (saved before descending into a subdirectory).
    pub fn len(&self) -> usize {
        self.rules.len()
    }

    /// Returns true if no ignore rules are loaded.
    pub fn is_empty(&self) -> bool {
        self.rules.is_empty()
    }

    /// Evaluates whether `rel_path` (`/`-separated from repo root) is ignored.
    pub fn is_ignored(&self, rel_path: &str, is_dir: bool) -> bool {
        if self.rules.is_empty() {
            return false;
        }
        let norm = rel_path.trim_matches('/');
        if norm.is_empty() {
            return false;
        }
        let mut ignored = false;
        for rule in &self.rules {
            if rule.matches(norm, is_dir) {
                ignored = !rule.negate;
            }
        }
        ignored
    }
}

impl IgnoreRule {
    fn matches(&self, rel_path: &str, is_dir: bool) -> bool {
        if self.dir_only && !is_dir {
            return false;
        }
        let scoped = if self.base_dir.is_empty() {
            rel_path
        } else {
            let Some(rest) =
                rel_path.strip_prefix(&self.base_dir).and_then(|s| s.strip_prefix('/'))
            else {
                return false;
            };
            rest
        };
        if self.anchored {
            glob_match(&self.pattern, scoped)
        } else {
            let basename = scoped.rsplit('/').next().unwrap_or(scoped);
            glob_match(&self.pattern, basename) || glob_match(&self.pattern, scoped)
        }
    }
}

fn parse_rule(base_dir: &str, raw: &str) -> Option<IgnoreRule> {
    let mut line = trim_unescaped_trailing_spaces(raw.trim_end_matches('\r'));
    if line.is_empty() || line.starts_with('#') {
        return None;
    }
    let mut negate = false;
    if let Some(rest) = line.strip_prefix('!') {
        negate = true;
        line = rest.to_string();
    } else if let Some(rest) = line.strip_prefix("\\#").or_else(|| line.strip_prefix("\\!")) {
        line = if raw.starts_with("\\#") { format!("#{rest}") } else { format!("!{rest}") };
    }
    let mut dir_only = false;
    if let Some(rest) = line.strip_suffix('/') {
        dir_only = true;
        line = rest.to_string();
    }
    if line.is_empty() {
        return None;
    }
    let anchored = line.contains('/');
    let pattern = line.strip_prefix('/').unwrap_or(&line).to_string();
    if pattern.is_empty() {
        return None;
    }
    Some(IgnoreRule { base_dir: base_dir.to_string(), pattern, negate, dir_only, anchored })
}

fn trim_unescaped_trailing_spaces(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut end = bytes.len();
    while end > 0 && bytes.get(end - 1) == Some(&b' ') {
        if end >= 2 && bytes.get(end - 2) == Some(&b'\\') {
            break;
        }
        end -= 1;
    }
    s.get(..end).unwrap_or("").to_string()
}

/// Iterative glob matcher supporting `*` (non-`/`), `**` (cross-`/`), `?`, and `[abc]`/`[!a-z]`.
pub fn glob_match(pattern: &str, text: &str) -> bool {
    let p: Vec<char> = pattern.chars().collect();
    let t: Vec<char> = text.chars().collect();
    let m = p.len();
    let n = t.len();
    // DP table: dp[j] = whether p[..i] matches t[..j].
    let mut dp = vec![false; n + 1];
    if let Some(first) = dp.first_mut() {
        *first = true;
    }

    let mut i = 0usize;
    while i < m {
        let mut next = vec![false; n + 1];
        let ch = p.get(i).copied().unwrap_or('\0');

        if ch == '*' && p.get(i + 1) == Some(&'*') {
            // `**/` matches zero or more path segments; bare `**` matches any chars including `/`.
            let consume_slash = p.get(i + 2) == Some(&'/');
            if consume_slash {
                for j in 0..=n {
                    if dp.get(j).copied().unwrap_or(false) {
                        if let Some(slot) = next.get_mut(j) {
                            *slot = true;
                        }
                        for k in j..n {
                            if t.get(k) == Some(&'/') {
                                if let Some(slot) = next.get_mut(k + 1) {
                                    *slot = true;
                                }
                            }
                        }
                    }
                }
                i += 3;
            } else {
                let mut seen = false;
                for j in 0..=n {
                    if dp.get(j).copied().unwrap_or(false) {
                        seen = true;
                    }
                    if let Some(slot) = next.get_mut(j) {
                        *slot = seen;
                    }
                }
                i += 2;
            }
        } else if ch == '*' {
            for j in 0..=n {
                if dp.get(j).copied().unwrap_or(false) {
                    if let Some(slot) = next.get_mut(j) {
                        *slot = true;
                    }
                    let mut k = j;
                    while k < n && t.get(k) != Some(&'/') {
                        k += 1;
                        if let Some(slot) = next.get_mut(k) {
                            *slot = true;
                        }
                    }
                }
            }
            i += 1;
        } else if ch == '?' {
            for j in 0..n {
                if dp.get(j).copied().unwrap_or(false) && t.get(j) != Some(&'/') {
                    if let Some(slot) = next.get_mut(j + 1) {
                        *slot = true;
                    }
                }
            }
            i += 1;
        } else if ch == '[' {
            if let Some(cc) = parse_char_class(&p, i) {
                for j in 0..n {
                    if dp.get(j).copied().unwrap_or(false) {
                        let tc = t.get(j).copied().unwrap_or('\0');
                        if tc != '/' && matches_char_class(&cc.ranges, tc) != cc.negate {
                            if let Some(slot) = next.get_mut(j + 1) {
                                *slot = true;
                            }
                        }
                    }
                }
                i = cc.end_idx + 1;
            } else {
                match_literal(&dp, &mut next, &t, '[');
                i += 1;
            }
        } else if ch == '\\' && i + 1 < m {
            let lit = p.get(i + 1).copied().unwrap_or('\\');
            match_literal(&dp, &mut next, &t, lit);
            i += 2;
        } else {
            match_literal(&dp, &mut next, &t, ch);
            i += 1;
        }

        dp = next;
    }

    dp.get(n).copied().unwrap_or(false)
}

fn match_literal(dp: &[bool], next: &mut [bool], t: &[char], lit: char) {
    for j in 0..t.len() {
        if dp.get(j).copied().unwrap_or(false) && t.get(j) == Some(&lit) {
            if let Some(slot) = next.get_mut(j + 1) {
                *slot = true;
            }
        }
    }
}

struct CharClass {
    end_idx: usize,
    negate: bool,
    ranges: Vec<(char, char)>,
}

fn parse_char_class(p: &[char], start: usize) -> Option<CharClass> {
    let mut idx = start + 1;
    let negate = matches!(p.get(idx), Some('!' | '^'));
    if negate {
        idx += 1;
    }
    let mut ranges = Vec::new();
    while idx < p.len() {
        let c = *p.get(idx)?;
        if c == ']' && !ranges.is_empty() {
            return Some(CharClass { end_idx: idx, negate, ranges });
        }
        if p.get(idx + 1) == Some(&'-') {
            if let Some(&hi) = p.get(idx + 2) {
                if hi != ']' {
                    ranges.push((c, hi));
                    idx += 3;
                    continue;
                }
            }
        }
        ranges.push((c, c));
        idx += 1;
    }
    None
}

fn matches_char_class(ranges: &[(char, char)], ch: char) -> bool {
    ranges.iter().any(|&(lo, hi)| ch >= lo && ch <= hi)
}
