//! Local filesystem and `file://` remote operations (`clone`, `pull`, `push`).

use std::path::{Path, PathBuf};

use crate::config::GitConfig;
use crate::error::{GitError, GitResult};
use crate::merge::{checkout_tree_to_worktree, fast_forward_or_merge, is_ancestor};
use crate::object::parse_commit;
use crate::oid::Oid;
use crate::ops::{init, DEFAULT_BRANCH};
use crate::pack_write::collect_reachable_objects;
use crate::refs::{
    current_branch_name, list_refs_with_prefix, read_head, read_ref, resolve_head_oid,
    write_head_symbolic, write_ref, HeadState,
};
use crate::store::RepoStore;

/// Returns true if `url` addresses an HTTP or HTTPS remote.
pub fn is_http_url(url: &str) -> bool {
    let trimmed = url.trim();
    trimmed.starts_with("https://") || trimmed.starts_with("http://")
}

/// Converts a local filesystem path or `file://` URL into a [`PathBuf`].
pub fn local_remote_path(url: &str) -> GitResult<PathBuf> {
    let trimmed = url.trim();
    if let Some(rest) = trimmed.strip_prefix("file://") {
        let path_str = rest.strip_prefix("localhost").unwrap_or(rest);
        if path_str.is_empty() {
            return Err(GitError::state(format!("invalid file URL: '{url}'")));
        }
        Ok(PathBuf::from(path_str))
    } else if trimmed.contains("://") {
        Err(GitError::state(format!("unsupported remote protocol: '{url}'")))
    } else {
        Ok(PathBuf::from(trimmed))
    }
}

/// Clones a local repository (bare or non-bare, including empty bare repos) into `dest`.
pub fn clone_local(raw_url: &str, src_path: &Path, dest: &Path) -> GitResult<()> {
    let src = RepoStore::open_any(src_path)?;
    init(dest, false)?;
    let dst = RepoStore::open_worktree(dest)?;

    let mut cfg = GitConfig::load(&dst.config_path())?;
    cfg.set_remote("origin", raw_url);

    let src_heads = list_refs_with_prefix(&src, "refs/heads/")?;
    let (default_branch, head_oid) = resolve_source_default(&src, &src_heads)?;

    // Copy all reachable objects across all advertised heads.
    let wants: Vec<Oid> = src_heads.values().copied().collect();
    if !wants.is_empty() {
        let objects = collect_reachable_objects(&src, &wants, &[])?;
        for (_, obj) in objects {
            let _ = dst.write_object(obj.kind, &obj.data)?;
        }
    }

    for (ref_name, oid) in &src_heads {
        if let Some(short) = ref_name.strip_prefix("refs/heads/") {
            write_ref(&dst, &format!("refs/remotes/origin/{short}"), *oid)?;
        }
    }

    let target_ref = format!("refs/heads/{default_branch}");
    write_head_symbolic(&dst, &target_ref)?;
    cfg.set_branch_tracking(&default_branch, "origin", &target_ref);
    cfg.save(&dst.config_path())?;

    if let Some(oid) = head_oid {
        write_ref(&dst, &target_ref, oid)?;
        let commit = parse_commit(&dst.read_object(oid)?.data)?;
        checkout_tree_to_worktree(&dst, None, commit.tree)?;
    }
    Ok(())
}

/// Pulls from a local filesystem remote into `dir`.
pub fn pull_local(store: &RepoStore, remote_name: &str, src_path: &Path) -> GitResult<()> {
    let src = RepoStore::open_any(src_path)?;
    let cfg = GitConfig::load(&store.config_path())?;
    let branch = current_branch_name(store)?;
    let merge_ref = cfg.branch_merge(&branch).unwrap_or_else(|| format!("refs/heads/{branch}"));
    let remote_short = merge_ref.strip_prefix("refs/heads/").unwrap_or(&branch);

    let Some(remote_oid) = read_ref(&src, &merge_ref)? else {
        return Err(GitError::state(format!(
            "remote branch '{remote_short}' not found in {}",
            src_path.display()
        )));
    };

    let local_excludes: Vec<Oid> = resolve_head_oid(store)?.into_iter().collect();
    let objects = collect_reachable_objects(&src, &[remote_oid], &local_excludes)?;
    for (_, obj) in objects {
        let _ = store.write_object(obj.kind, &obj.data)?;
    }

    write_ref(store, &format!("refs/remotes/{remote_name}/{remote_short}"), remote_oid)?;
    fast_forward_or_merge(store, &branch, remote_oid)
}

/// Pushes the active branch of `store` to a local filesystem remote repository.
pub fn push_local(store: &RepoStore, remote_name: &str, dst_path: &Path) -> GitResult<()> {
    let dst = RepoStore::open_any(dst_path)?;
    let branch = current_branch_name(store)?;
    let local_oid = resolve_head_oid(store)?
        .ok_or_else(|| GitError::state("cannot push unborn branch (no commits yet)"))?;
    let ref_name = format!("refs/heads/{branch}");

    // Refuse pushing into a checked-out branch of a non-bare repository.
    if dst.work_dir.is_some() {
        if let Ok(HeadState::Symbolic(dst_head)) = read_head(&dst) {
            if dst_head == ref_name {
                return Err(GitError::state(format!(
                    "refusing to push into checked-out branch '{branch}' of non-bare repository"
                )));
            }
        }
    }

    let remote_old = read_ref(&dst, &ref_name)?;
    if remote_old == Some(local_oid) {
        write_ref(store, &format!("refs/remotes/{remote_name}/{branch}"), local_oid)?;
        return Ok(());
    }

    if let Some(old_oid) = remote_old {
        if !store.has_object(old_oid) || !is_ancestor(store, old_oid, local_oid)? {
            return Err(GitError::state(format!("non-fast-forward push rejected for '{branch}'")));
        }
    }

    let existing_remote_heads: Vec<Oid> =
        list_refs_with_prefix(&dst, "refs/heads/")?.into_values().collect();
    let objects = collect_reachable_objects(store, &[local_oid], &existing_remote_heads)?;
    for (_, obj) in objects {
        let _ = dst.write_object(obj.kind, &obj.data)?;
    }

    write_ref(&dst, &ref_name, local_oid)?;

    // If the remote bare repo had an unborn symbolic HEAD (e.g. freshly initialized), point
    // its HEAD to the pushed branch so subsequent clones check out the pushed branch.
    if dst.work_dir.is_none() && resolve_head_oid(&dst)?.is_none() {
        write_head_symbolic(&dst, &ref_name)?;
    }

    write_ref(store, &format!("refs/remotes/{remote_name}/{branch}"), local_oid)?;
    Ok(())
}

fn resolve_source_default(
    src: &RepoStore,
    src_heads: &std::collections::BTreeMap<String, Oid>,
) -> GitResult<(String, Option<Oid>)> {
    match read_head(src)? {
        HeadState::Symbolic(ref_name) => {
            let short = ref_name.strip_prefix("refs/heads/").unwrap_or(DEFAULT_BRANCH).to_string();
            let oid = src_heads.get(&ref_name).copied().or(read_ref(src, &ref_name)?);
            Ok((short, oid))
        }
        HeadState::Detached(oid) => {
            for (name, &head_oid) in src_heads {
                if head_oid == oid {
                    if let Some(short) = name.strip_prefix("refs/heads/") {
                        return Ok((short.to_string(), Some(oid)));
                    }
                }
            }
            Ok((DEFAULT_BRANCH.to_string(), Some(oid)))
        }
    }
}
