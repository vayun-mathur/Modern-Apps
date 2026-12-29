//! Commit ancestry, tree checkout, fast-forward, and disjoint 3-way merge helpers.

use std::collections::{BTreeMap, BTreeSet, HashSet, VecDeque};
use std::fs;
use std::path::Path;
use std::time::{SystemTime, UNIX_EPOCH};

use crate::error::{GitError, GitResult};
use crate::index::{GitIndex, IndexEntry};
use crate::object::{encode_commit, parse_commit, CommitData, ObjectKind};
use crate::oid::Oid;
use crate::refs::{resolve_head_oid, write_ref};
use crate::store::RepoStore;

/// Returns true if `ancestor` is equal to `descendant` or reachable via `descendant`'s parents.
pub fn is_ancestor(store: &RepoStore, ancestor: Oid, descendant: Oid) -> GitResult<bool> {
    if ancestor == descendant {
        return Ok(true);
    }
    let mut visited = HashSet::new();
    let mut queue = VecDeque::new();
    let _ = visited.insert(descendant);
    queue.push_back(descendant);

    while let Some(cur) = queue.pop_front() {
        let obj = store.read_object(cur)?;
        if obj.kind != ObjectKind::Commit {
            continue;
        }
        let commit = parse_commit(&obj.data)?;
        for parent in commit.parents {
            if parent == ancestor {
                return Ok(true);
            }
            if visited.insert(parent) {
                queue.push_back(parent);
            }
        }
    }
    Ok(false)
}

/// Finds a lowest common ancestor commit of `a` and `b`, if any exists.
pub fn find_merge_base(store: &RepoStore, a: Oid, b: Oid) -> GitResult<Option<Oid>> {
    let mut anc_a = HashSet::new();
    let mut q = VecDeque::new();
    let _ = anc_a.insert(a);
    q.push_back(a);
    while let Some(cur) = q.pop_front() {
        let obj = store.read_object(cur)?;
        if obj.kind != ObjectKind::Commit {
            continue;
        }
        for p in parse_commit(&obj.data)?.parents {
            if anc_a.insert(p) {
                q.push_back(p);
            }
        }
    }

    let mut visited_b = HashSet::new();
    let mut qb = VecDeque::new();
    let _ = visited_b.insert(b);
    qb.push_back(b);
    while let Some(cur) = qb.pop_front() {
        if anc_a.contains(&cur) {
            return Ok(Some(cur));
        }
        let obj = store.read_object(cur)?;
        if obj.kind != ObjectKind::Commit {
            continue;
        }
        for p in parse_commit(&obj.data)?.parents {
            if visited_b.insert(p) {
                qb.push_back(p);
            }
        }
    }
    Ok(None)
}

/// Updates the working tree and `.git/index` from `old_tree` to `new_tree`.
///
/// Files present in `old_tree` but absent from `new_tree` are removed (and empty parent
/// directories pruned); files in `new_tree` are written with their mode; untracked files
/// outside both trees are left untouched.
pub fn checkout_tree_to_worktree(
    store: &RepoStore,
    old_tree: Option<Oid>,
    new_tree: Oid,
) -> GitResult<()> {
    let work_dir = store.require_work_dir()?;
    let old_files = match old_tree {
        Some(oid) => store.collect_tree_files(oid)?,
        None => BTreeMap::new(),
    };
    let new_files = store.collect_tree_files(new_tree)?;

    // Remove tracked files that no longer exist in the target tree.
    for old_path in old_files.keys() {
        if !new_files.contains_key(old_path) {
            let abs = work_dir.join(old_path);
            if abs.is_file() || abs.is_symlink() {
                fs::remove_file(&abs)?;
                prune_empty_parents(work_dir, abs.parent());
            }
        }
    }

    // Write target tree files and populate the index.
    let mut index = GitIndex::default();
    for (rel_path, &(mode, blob_oid)) in &new_files {
        let abs = work_dir.join(rel_path);
        if let Some(parent) = abs.parent() {
            fs::create_dir_all(parent)?;
        }
        let blob = store.read_object(blob_oid)?;
        fs::write(&abs, &blob.data)?;
        apply_file_mode(&abs, mode)?;
        let entry = IndexEntry::from_file(rel_path.clone(), &abs, blob_oid)?;
        let _ = index.entries.insert(rel_path.clone(), entry);
    }

    index.save(&store.index_path())?;
    Ok(())
}

/// Fast-forwards `branch` to `remote_oid`, or performs a disjoint 3-way merge when diverged.
pub fn fast_forward_or_merge(store: &RepoStore, branch: &str, remote_oid: Oid) -> GitResult<()> {
    let ref_name = format!("refs/heads/{branch}");
    let local_opt = resolve_head_oid(store)?;

    let Some(local_oid) = local_opt else {
        let remote_commit = parse_commit(&store.read_object(remote_oid)?.data)?;
        checkout_tree_to_worktree(store, None, remote_commit.tree)?;
        write_ref(store, &ref_name, remote_oid)?;
        return Ok(());
    };

    if local_oid == remote_oid || is_ancestor(store, remote_oid, local_oid)? {
        return Ok(());
    }

    if is_ancestor(store, local_oid, remote_oid)? {
        let old_commit = parse_commit(&store.read_object(local_oid)?.data)?;
        let new_commit = parse_commit(&store.read_object(remote_oid)?.data)?;
        checkout_tree_to_worktree(store, Some(old_commit.tree), new_commit.tree)?;
        write_ref(store, &ref_name, remote_oid)?;
        return Ok(());
    }

    // Diverged: attempt a clean 3-way tree merge for disjoint changes.
    let base_oid = find_merge_base(store, local_oid, remote_oid)?
        .ok_or_else(|| GitError::state("Cannot merge unrelated histories"))?;
    let base_tree = parse_commit(&store.read_object(base_oid)?.data)?.tree;
    let ours_tree = parse_commit(&store.read_object(local_oid)?.data)?.tree;
    let theirs_tree = parse_commit(&store.read_object(remote_oid)?.data)?.tree;

    let base_files = store.collect_tree_files(base_tree)?;
    let ours_files = store.collect_tree_files(ours_tree)?;
    let theirs_files = store.collect_tree_files(theirs_tree)?;

    let mut all_paths: BTreeSet<&String> = BTreeSet::new();
    all_paths.extend(base_files.keys());
    all_paths.extend(ours_files.keys());
    all_paths.extend(theirs_files.keys());

    let mut merged = BTreeMap::new();
    for path in all_paths {
        let b = base_files.get(path).copied();
        let o = ours_files.get(path).copied();
        let t = theirs_files.get(path).copied();
        let chosen = if o == t {
            o
        } else if o == b {
            t
        } else if t == b {
            o
        } else {
            return Err(GitError::state(format!("Merge conflict in {path}")));
        };
        if let Some(entry) = chosen {
            let _ = merged.insert(path.clone(), entry);
        }
    }

    let merged_tree = store.build_tree_from_files(&merged)?;
    let now = current_unix_seconds();
    let merge_commit = CommitData {
        tree: merged_tree,
        parents: vec![local_oid, remote_oid],
        author_name: "Code".to_string(),
        author_email: "code@localhost".to_string(),
        author_time: now,
        author_tz: "+0000".to_string(),
        committer_name: "Code".to_string(),
        committer_email: "code@localhost".to_string(),
        committer_time: now,
        committer_tz: "+0000".to_string(),
        message: format!("Merge remote-tracking branch 'origin/{branch}'\n"),
    };
    let merge_oid = store.write_object(ObjectKind::Commit, &encode_commit(&merge_commit))?;
    checkout_tree_to_worktree(store, Some(ours_tree), merged_tree)?;
    write_ref(store, &ref_name, merge_oid)?;
    Ok(())
}

/// Returns the current UTC Unix timestamp in seconds.
pub fn current_unix_seconds() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0)
}

fn prune_empty_parents(root: &Path, mut dir: Option<&Path>) {
    while let Some(d) = dir {
        if d == root || !d.starts_with(root) {
            break;
        }
        let is_empty = fs::read_dir(d).map(|mut it| it.next().is_none()).unwrap_or(false);
        if is_empty {
            let _ = fs::remove_dir(d);
            dir = d.parent();
        } else {
            break;
        }
    }
}

#[cfg(unix)]
fn apply_file_mode(path: &Path, mode: u32) -> GitResult<()> {
    use std::os::unix::fs::PermissionsExt;
    if mode == 0o100755 {
        let mut perms = fs::metadata(path)?.permissions();
        perms.set_mode(0o755);
        fs::set_permissions(path, perms)?;
    }
    Ok(())
}

#[cfg(not(unix))]
fn apply_file_mode(_path: &Path, _mode: u32) -> GitResult<()> {
    Ok(())
}
