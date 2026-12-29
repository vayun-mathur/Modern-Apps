//! Git reference storage: `HEAD`, loose refs (`refs/heads/*`, `refs/remotes/*`, `refs/tags/*`),
//! and `packed-refs`.

use std::collections::BTreeMap;
use std::fs;
use std::path::Path;

use crate::error::{GitError, GitResult};
use crate::oid::Oid;
use crate::store::RepoStore;

/// State of `.git/HEAD`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum HeadState {
    /// Symbolic ref, e.g. `"refs/heads/main"`.
    Symbolic(String),
    /// Detached commit OID.
    Detached(Oid),
}

/// Reads `.git/HEAD`.
pub fn read_head(store: &RepoStore) -> GitResult<HeadState> {
    let head_path = store.git_dir.join("HEAD");
    let raw = fs::read_to_string(&head_path)?;
    let trimmed = raw.trim();
    if let Some(target) = trimmed.strip_prefix("ref:") {
        Ok(HeadState::Symbolic(target.trim().to_string()))
    } else {
        Ok(HeadState::Detached(Oid::from_hex(trimmed)?))
    }
}

/// Writes a symbolic `HEAD` pointing to `ref_name` (e.g. `"refs/heads/main"`).
pub fn write_head_symbolic(store: &RepoStore, ref_name: &str) -> GitResult<()> {
    write_file_atomic(&store.git_dir.join("HEAD"), format!("ref: {ref_name}\n").as_bytes())
}

/// Writes a detached `HEAD` pointing directly to `oid`.
pub fn write_head_detached(store: &RepoStore, oid: Oid) -> GitResult<()> {
    write_file_atomic(&store.git_dir.join("HEAD"), format!("{oid}\n").as_bytes())
}

/// Resolves `HEAD` to its target [`Oid`], or `Ok(None)` when `HEAD` is unborn.
pub fn resolve_head_oid(store: &RepoStore) -> GitResult<Option<Oid>> {
    match read_head(store)? {
        HeadState::Detached(oid) => Ok(Some(oid)),
        HeadState::Symbolic(ref_name) => read_ref(store, &ref_name),
    }
}

/// Returns the current branch short name (e.g. `"main"`), or detached commit hex.
pub fn current_branch_name(store: &RepoStore) -> GitResult<String> {
    match read_head(store)? {
        HeadState::Symbolic(ref_name) => {
            Ok(ref_name.strip_prefix("refs/heads/").unwrap_or(&ref_name).to_string())
        }
        HeadState::Detached(oid) => Ok(oid.to_hex()),
    }
}

/// Reads a ref by full name (e.g. `"refs/heads/main"`), checking loose refs then `packed-refs`.
pub fn read_ref(store: &RepoStore, ref_name: &str) -> GitResult<Option<Oid>> {
    read_ref_depth(store, ref_name, 0)
}

fn read_ref_depth(store: &RepoStore, ref_name: &str, depth: usize) -> GitResult<Option<Oid>> {
    if depth > 16 {
        return Err(GitError::state("symbolic ref loop detected"));
    }
    let loose_path = store.git_dir.join(ref_name);
    if loose_path.is_file() {
        let raw = fs::read_to_string(&loose_path)?;
        let trimmed = raw.trim();
        if let Some(target) = trimmed.strip_prefix("ref:") {
            return read_ref_depth(store, target.trim(), depth + 1);
        }
        return Ok(Some(Oid::from_hex(trimmed)?));
    }
    let packed = read_packed_refs(store)?;
    Ok(packed.get(ref_name).copied())
}

/// Writes a loose ref atomically.
pub fn write_ref(store: &RepoStore, ref_name: &str, oid: Oid) -> GitResult<()> {
    validate_ref_path(ref_name)?;
    let path = store.git_dir.join(ref_name);
    write_file_atomic(&path, format!("{oid}\n").as_bytes())
}

/// Lists all local branch short names (`refs/heads/*`), sorted and deduplicated.
pub fn list_branches(store: &RepoStore) -> GitResult<Vec<String>> {
    let all = list_refs_with_prefix(store, "refs/heads/")?;
    Ok(all.into_keys().filter_map(|k| k.strip_prefix("refs/heads/").map(str::to_string)).collect())
}

/// Lists all refs (`refs/heads/*`, `refs/remotes/*`, `refs/tags/*`, etc.) merging loose over packed.
pub fn list_all_refs(store: &RepoStore) -> GitResult<BTreeMap<String, Oid>> {
    list_refs_with_prefix(store, "refs/")
}

/// Lists all refs starting with `prefix` (e.g. `"refs/heads/"`), loose overriding `packed-refs`.
pub fn list_refs_with_prefix(store: &RepoStore, prefix: &str) -> GitResult<BTreeMap<String, Oid>> {
    let mut map = BTreeMap::new();
    for (name, oid) in read_packed_refs(store)? {
        if name.starts_with(prefix) {
            let _ = map.insert(name, oid);
        }
    }
    let refs_root = store.git_dir.join("refs");
    if refs_root.is_dir() {
        walk_loose_refs(store, &refs_root, "refs", prefix, &mut map)?;
    }
    Ok(map)
}

fn walk_loose_refs(
    store: &RepoStore,
    dir: &Path,
    cur_prefix: &str,
    want_prefix: &str,
    out: &mut BTreeMap<String, Oid>,
) -> GitResult<()> {
    let mut entries: Vec<_> = fs::read_dir(dir)?.flatten().collect();
    entries.sort_by_key(|e| e.file_name());
    for entry in entries {
        let name = entry.file_name().to_string_lossy().into_owned();
        if name.ends_with(".tmp") || name.ends_with(".lock") {
            continue;
        }
        let full_ref = format!("{cur_prefix}/{name}");
        let path = entry.path();
        if path.is_dir() {
            walk_loose_refs(store, &path, &full_ref, want_prefix, out)?;
        } else if path.is_file() && full_ref.starts_with(want_prefix) {
            if let Some(oid) = read_ref(store, &full_ref)? {
                let _ = out.insert(full_ref, oid);
            }
        }
    }
    Ok(())
}

/// Reads `.git/packed-refs` into a map of `ref_name -> Oid`.
pub fn read_packed_refs(store: &RepoStore) -> GitResult<BTreeMap<String, Oid>> {
    let path = store.git_dir.join("packed-refs");
    let mut map = BTreeMap::new();
    if !path.is_file() {
        return Ok(map);
    }
    let text = fs::read_to_string(&path)?;
    for line in text.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() || trimmed.starts_with('#') || trimmed.starts_with('^') {
            continue;
        }
        if let Some((hex, name)) = trimmed.split_once(' ') {
            if let Ok(oid) = Oid::from_hex(hex) {
                let _ = map.insert(name.trim().to_string(), oid);
            }
        }
    }
    Ok(map)
}

/// Validates a short branch name against Git's ref-format safety rules.
pub fn validate_branch_name(name: &str) -> GitResult<()> {
    if name.is_empty()
        || name == "HEAD"
        || name.starts_with('/')
        || name.ends_with('/')
        || name.ends_with('.')
        || name.ends_with(".lock")
        || name.contains("..")
        || name.contains("//")
        || name.contains("@{")
        || name.contains('\\')
        || name
            .chars()
            .any(|c| c.is_control() || matches!(c, ' ' | '~' | '^' | ':' | '?' | '*' | '['))
    {
        return Err(GitError::state(format!("invalid branch name: '{name}'")));
    }
    for part in name.split('/') {
        if part.is_empty() || part == "." || part == ".." || part.starts_with('.') {
            return Err(GitError::state(format!("invalid branch name: '{name}'")));
        }
    }
    Ok(())
}

fn validate_ref_path(ref_name: &str) -> GitResult<()> {
    if !ref_name.starts_with("refs/") || ref_name.contains("..") || ref_name.contains('\\') {
        return Err(GitError::state(format!("invalid ref path: '{ref_name}'")));
    }
    Ok(())
}

fn write_file_atomic(path: &Path, bytes: &[u8]) -> GitResult<()> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    let tmp_name = path
        .file_name()
        .map(|n| format!("{}.tmp", n.to_string_lossy()))
        .unwrap_or_else(|| "ref.tmp".to_string());
    let tmp = path.with_file_name(tmp_name);
    fs::write(&tmp, bytes)?;
    fs::rename(&tmp, path)?;
    Ok(())
}
