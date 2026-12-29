//! Minimal `.git/config` INI parser and writer.

use std::fs;
use std::path::Path;

use crate::error::GitResult;

/// One section inside `.git/config`, e.g. `[remote "origin"]`.
#[derive(Debug, Clone, PartialEq, Eq)]
struct Section {
    name: String,
    subsection: Option<String>,
    entries: Vec<(String, String)>,
}

/// Parsed representation of `.git/config`.
#[derive(Debug, Clone, Default)]
pub struct GitConfig {
    sections: Vec<Section>,
}

impl GitConfig {
    /// Reads `.git/config` from `path`, returning an empty config if the file is absent.
    pub fn load(path: &Path) -> GitResult<Self> {
        if !path.is_file() {
            return Ok(Self::default());
        }
        let text = fs::read_to_string(path)?;
        Ok(Self::parse(&text))
    }

    /// Parses Git INI config text.
    pub fn parse(text: &str) -> Self {
        let mut sections: Vec<Section> = Vec::new();
        for raw in text.lines() {
            let line = strip_comment(raw).trim();
            if line.is_empty() {
                continue;
            }
            if let Some(inner) = line.strip_prefix('[').and_then(|s| s.strip_suffix(']')) {
                let (name, subsection) = parse_section_header(inner.trim());
                sections.push(Section { name, subsection, entries: Vec::new() });
            } else if let Some((k, v)) = line.split_once('=') {
                let key = k.trim().to_ascii_lowercase();
                let val = unquote_value(v.trim());
                if let Some(sec) = sections.last_mut() {
                    sec.entries.push((key, val));
                }
            }
        }
        Self { sections }
    }

    /// Serializes the config back to canonical Git INI format.
    pub fn to_ini(&self) -> String {
        let mut out = String::new();
        for sec in &self.sections {
            match &sec.subsection {
                Some(sub) => {
                    let escaped = sub.replace('\\', "\\\\").replace('"', "\\\"");
                    out.push_str(&format!("[{} \"{escaped}\"]\n", sec.name));
                }
                None => out.push_str(&format!("[{}]\n", sec.name)),
            }
            for (k, v) in &sec.entries {
                out.push_str(&format!("\t{k} = {v}\n"));
            }
        }
        out
    }

    /// Saves the config atomically to `path`.
    pub fn save(&self, path: &Path) -> GitResult<()> {
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)?;
        }
        let tmp = path.with_extension("config.tmp");
        fs::write(&tmp, self.to_ini())?;
        fs::rename(&tmp, path)?;
        Ok(())
    }

    /// Gets the last value of `(section, subsection, key)` if present.
    pub fn get(&self, section: &str, subsection: Option<&str>, key: &str) -> Option<&str> {
        let sec_lower = section.to_ascii_lowercase();
        let key_lower = key.to_ascii_lowercase();
        let mut found = None;
        for sec in &self.sections {
            if sec.name == sec_lower && sec.subsection.as_deref() == subsection {
                for (k, v) in &sec.entries {
                    if k == &key_lower {
                        found = Some(v.as_str());
                    }
                }
            }
        }
        found
    }

    /// Sets `(section, subsection, key)` to `value`, creating the section if absent.
    pub fn set(&mut self, section: &str, subsection: Option<&str>, key: &str, value: &str) {
        let sec_lower = section.to_ascii_lowercase();
        let key_lower = key.to_ascii_lowercase();
        for sec in &mut self.sections {
            if sec.name == sec_lower && sec.subsection.as_deref() == subsection {
                for (k, v) in &mut sec.entries {
                    if k == &key_lower {
                        *v = value.to_string();
                        return;
                    }
                }
                sec.entries.push((key_lower, value.to_string()));
                return;
            }
        }
        self.sections.push(Section {
            name: sec_lower,
            subsection: subsection.map(str::to_string),
            entries: vec![(key_lower, value.to_string())],
        });
    }

    /// Returns true if `[core] bare = true`.
    pub fn is_bare(&self) -> bool {
        self.get("core", None, "bare").is_some_and(|v| v.eq_ignore_ascii_case("true"))
    }

    /// Returns the URL configured for `remote`.
    pub fn remote_url(&self, remote: &str) -> Option<String> {
        self.get("remote", Some(remote), "url").map(str::to_string)
    }

    /// Configures a remote with its URL and default fetch refspec.
    pub fn set_remote(&mut self, remote: &str, url: &str) {
        self.set("remote", Some(remote), "url", url);
        self.set(
            "remote",
            Some(remote),
            "fetch",
            &format!("+refs/heads/*:refs/remotes/{remote}/*"),
        );
    }

    /// Returns the tracking remote name for `branch`, if configured.
    pub fn branch_remote(&self, branch: &str) -> Option<String> {
        self.get("branch", Some(branch), "remote").map(str::to_string)
    }

    /// Returns the tracking merge ref for `branch`, if configured.
    pub fn branch_merge(&self, branch: &str) -> Option<String> {
        self.get("branch", Some(branch), "merge").map(str::to_string)
    }

    /// Sets upstream tracking config for `branch`.
    pub fn set_branch_tracking(&mut self, branch: &str, remote: &str, merge_ref: &str) {
        self.set("branch", Some(branch), "remote", remote);
        self.set("branch", Some(branch), "merge", merge_ref);
    }
}

fn strip_comment(line: &str) -> &str {
    let mut in_quotes = false;
    let mut escaped = false;
    for (idx, ch) in line.char_indices() {
        if escaped {
            escaped = false;
            continue;
        }
        match ch {
            '\\' if in_quotes => escaped = true,
            '"' => in_quotes = !in_quotes,
            '#' | ';' if !in_quotes => return line.get(..idx).unwrap_or(""),
            _ => {}
        }
    }
    line
}

fn parse_section_header(header: &str) -> (String, Option<String>) {
    if let Some(q1) = header.find('"') {
        let name = header.get(..q1).unwrap_or("").trim().to_ascii_lowercase();
        let after = header.get(q1 + 1..).unwrap_or("");
        let mut sub = String::new();
        let mut escaped = false;
        for ch in after.chars() {
            if escaped {
                sub.push(ch);
                escaped = false;
            } else if ch == '\\' {
                escaped = true;
            } else if ch == '"' {
                break;
            } else {
                sub.push(ch);
            }
        }
        (name, Some(sub))
    } else if let Some((name, sub)) = header.split_once('.') {
        (name.trim().to_ascii_lowercase(), Some(sub.trim().to_string()))
    } else {
        (header.trim().to_ascii_lowercase(), None)
    }
}

fn unquote_value(v: &str) -> String {
    if let Some(inner) = v.strip_prefix('"').and_then(|s| s.strip_suffix('"')) {
        let mut out = String::with_capacity(inner.len());
        let mut escaped = false;
        for ch in inner.chars() {
            if escaped {
                match ch {
                    'n' => out.push('\n'),
                    't' => out.push('\t'),
                    other => out.push(other),
                }
                escaped = false;
            } else if ch == '\\' {
                escaped = true;
            } else {
                out.push(ch);
            }
        }
        out
    } else {
        v.to_string()
    }
}
