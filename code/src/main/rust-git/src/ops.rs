//! Local Git repository operations powering `com.vayunmathur.code.data.GitRepo`.

use std::collections::{BTreeMap, BTreeSet, BinaryHeap, HashSet};
use std::fs;
use std::path::{Component, Path};

use serde::Serialize;

use crate::config::GitConfig;
use crate::diff::unified_diff;
use crate::error::{GitError, GitResult};
use crate::ignore::IgnoreStack;
use crate::index::{GitIndex, IndexEntry};
use crate::merge::{checkout_tree_to_worktree, current_unix_seconds};
use crate::object::{encode_commit, parse_commit, CommitData, ObjectKind};
use crate::oid::{hash_git_object, Oid};
use crate::refs::{
    current_branch_name, list_branches, read_head, read_ref, resolve_head_oid,
    validate_branch_name, write_head_detached, write_head_symbolic, write_ref, HeadState,
};
use crate::store::RepoStore;

/// Default initial branch name created by [`init`].
pub const DEFAULT_BRANCH: &str = "main";

/// Repository status returned by [`status`].
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct StatusOutput {
    /// Active branch short name (or detached commit hex).
    pub branch: String,
    /// Sorted distinct paths staged in the index vs `HEAD`.
    pub staged: Vec<String>,
    /// Sorted distinct tracked paths modified or deleted in the worktree vs the index.
    pub unstaged: Vec<String>,
    /// Sorted distinct untracked, non-ignored worktree paths.
    pub untracked: Vec<String>,
}

/// One commit summary returned by [`log`].
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct CommitInfoOutput {
    /// 7-character abbreviated commit hex id.
    #[serde(rename = "shortId")]
    pub short_id: String,
    /// First line of the commit message.
    pub message: String,
    /// Author display name.
    pub author: String,
    /// Commit Unix timestamp in seconds.
    #[serde(rename = "timeSeconds")]
    pub time_seconds: i64,
}

/// Returns true if `dir/.git` exists (directory or gitdir file).
pub fn is_repo(dir: &Path) -> bool {
    dir.join(".git").exists()
}

/// Initializes a new standard or bare Git repository at `dir`.
pub fn init(dir: &Path, bare: bool) -> GitResult<()> {
    fs::create_dir_all(dir)?;
    let git_dir = if bare { dir.to_path_buf() } else { dir.join(".git") };
    fs::create_dir_all(git_dir.join("objects").join("info"))?;
    fs::create_dir_all(git_dir.join("objects").join("pack"))?;
    fs::create_dir_all(git_dir.join("refs").join("heads"))?;
    fs::create_dir_all(git_dir.join("refs").join("tags"))?;
    fs::create_dir_all(git_dir.join("info"))?;

    let head_path = git_dir.join("HEAD");
    if !head_path.exists() {
        fs::write(&head_path, format!("ref: refs/heads/{DEFAULT_BRANCH}\n"))?;
    }
    let desc_path = git_dir.join("description");
    if !desc_path.exists() {
        fs::write(
            &desc_path,
            "Unnamed repository; edit this file 'description' to name the repository.\n",
        )?;
    }
    let exclude_path = git_dir.join("info").join("exclude");
    if !exclude_path.exists() {
        fs::write(&exclude_path, "# git ls-files --others --exclude-from=.git/info/exclude\n")?;
    }

    let cfg_path = git_dir.join("config");
    if !cfg_path.exists() {
        let mut cfg = GitConfig::default();
        cfg.set("core", None, "repositoryformatversion", "0");
        cfg.set("core", None, "filemode", "true");
        cfg.set("core", None, "bare", if bare { "true" } else { "false" });
        if !bare {
            cfg.set("core", None, "logallrefupdates", "true");
        }
        cfg.save(&cfg_path)?;
    }
    Ok(())
}

/// Returns the active branch name (or detached commit hex).
pub fn current_branch(dir: &Path) -> GitResult<String> {
    let store = RepoStore::open_worktree(dir)?;
    current_branch_name(&store)
}

/// Lists all local branches, sorted ascending.
pub fn branches(dir: &Path) -> GitResult<Vec<String>> {
    let store = RepoStore::open_worktree(dir)?;
    list_branches(&store)
}

/// Creates a new local branch at the current `HEAD` commit.
pub fn create_branch(dir: &Path, name: &str) -> GitResult<()> {
    validate_branch_name(name)?;
    let store = RepoStore::open_worktree(dir)?;
    let head_oid = resolve_head_oid(&store)?
        .ok_or_else(|| GitError::state("cannot create branch before initial commit"))?;
    let ref_name = format!("refs/heads/{name}");
    if read_ref(&store, &ref_name)?.is_some() {
        return Err(GitError::state(format!("branch '{name}' already exists")));
    }
    write_ref(&store, &ref_name, head_oid)
}

/// Checks out an existing local branch, updating `HEAD`, index, and working tree.
pub fn checkout(dir: &Path, name: &str) -> GitResult<()> {
    validate_branch_name(name)?;
    let store = RepoStore::open_worktree(dir)?;
    let ref_name = format!("refs/heads/{name}");
    let target_oid = read_ref(&store, &ref_name)?
        .ok_or_else(|| GitError::state(format!("branch '{name}' not found")))?;

    let old_tree = match resolve_head_oid(&store)? {
        Some(oid) => Some(parse_commit(&store.read_object(oid)?.data)?.tree),
        None => None,
    };
    let target_tree = parse_commit(&store.read_object(target_oid)?.data)?.tree;

    checkout_tree_to_worktree(&store, old_tree, target_tree)?;
    write_head_symbolic(&store, &ref_name)?;
    Ok(())
}

/// Stages a single repository-relative path (adding/updating blob or staging deletion).
pub fn stage(dir: &Path, raw_path: &str) -> GitResult<()> {
    let rel = normalize_rel_path(raw_path)?;
    let store = RepoStore::open_worktree(dir)?;
    let work_dir = store.require_work_dir()?;
    let abs = work_dir.join(&rel);
    let mut index = GitIndex::load(&store.index_path())?;

    if abs.is_file() || abs.is_symlink() {
        let (oid, _) = store.write_blob_file(&abs)?;
        let entry = IndexEntry::from_file(rel.clone(), &abs, oid)?;
        let _ = index.entries.insert(rel, entry);
    } else {
        let _ = index.entries.remove(&rel);
    }
    index.save(&store.index_path())
}

/// Unstages `raw_path`, restoring its index entry to `HEAD` (or removing it if absent from `HEAD`).
pub fn unstage(dir: &Path, raw_path: &str) -> GitResult<()> {
    let rel = normalize_rel_path(raw_path)?;
    let store = RepoStore::open_worktree(dir)?;
    let mut index = GitIndex::load(&store.index_path())?;

    let head_files = head_tree_files(&store)?;
    if let Some(&(mode, oid)) = head_files.get(&rel) {
        let _ = index.entries.insert(rel.clone(), IndexEntry::from_tree(rel, mode, oid));
    } else {
        let _ = index.entries.remove(&rel);
    }
    index.save(&store.index_path())
}

/// Computes `HEAD <-> index` (staged), `index <-> worktree` (unstaged), and untracked paths.
pub fn status(dir: &Path) -> GitResult<StatusOutput> {
    let store = RepoStore::open_worktree(dir)?;
    let work_dir = store.require_work_dir()?;
    let branch = current_branch_name(&store)?;
    let head_files = head_tree_files(&store)?;
    let index = GitIndex::load(&store.index_path())?;

    let mut staged_set = BTreeSet::new();
    for (path, entry) in &index.entries {
        match head_files.get(path) {
            None => {
                let _ = staged_set.insert(path.clone());
            }
            Some(&(_, head_oid)) if head_oid != entry.oid => {
                let _ = staged_set.insert(path.clone());
            }
            _ => {}
        }
    }
    for path in head_files.keys() {
        if !index.entries.contains_key(path) {
            let _ = staged_set.insert(path.clone());
        }
    }

    let mut unstaged_set = BTreeSet::new();
    for (path, entry) in &index.entries {
        let abs = work_dir.join(path);
        if !abs.is_file() && !abs.is_symlink() {
            let _ = unstaged_set.insert(path.clone());
            continue;
        }
        let data = fs::read(&abs)?;
        let work_oid = hash_git_object(ObjectKind::Blob.as_str(), &data);
        if work_oid != entry.oid {
            let _ = unstaged_set.insert(path.clone());
        }
    }

    let mut untracked = Vec::new();
    let mut ignore = IgnoreStack::load_exclude(&store.git_dir);
    walk_untracked(work_dir, "", &index, &mut ignore, &mut untracked)?;
    untracked.sort();
    untracked.dedup();

    Ok(StatusOutput {
        branch,
        staged: staged_set.into_iter().collect(),
        unstaged: unstaged_set.into_iter().collect(),
        untracked,
    })
}

/// Creates a commit from the current index and advances `HEAD`, returning the 7-char short id.
pub fn commit(dir: &Path, message: &str, name: &str, email: &str) -> GitResult<String> {
    let store = RepoStore::open_worktree(dir)?;
    let index = GitIndex::load(&store.index_path())?;
    let head_oid = resolve_head_oid(&store)?;

    let tree_map = index.to_tree_map();
    let tree_oid = store.build_tree_from_files(&tree_map)?;

    match head_oid {
        None if tree_map.is_empty() => {
            return Err(GitError::state("nothing to commit (empty index)"));
        }
        Some(parent_oid) => {
            let parent_tree = parse_commit(&store.read_object(parent_oid)?.data)?.tree;
            if parent_tree == tree_oid {
                return Err(GitError::state("nothing to commit (no staged changes)"));
            }
        }
        None => {}
    }

    let now = current_unix_seconds();
    let author_name = if name.trim().is_empty() { "Code" } else { name };
    let author_email = if email.trim().is_empty() { "code@localhost" } else { email };
    let parents = head_oid.into_iter().collect();

    let commit_data = CommitData {
        tree: tree_oid,
        parents,
        author_name: author_name.to_string(),
        author_email: author_email.to_string(),
        author_time: now,
        author_tz: "+0000".to_string(),
        committer_name: author_name.to_string(),
        committer_email: author_email.to_string(),
        committer_time: now,
        committer_tz: "+0000".to_string(),
        message: message.to_string(),
    };
    let commit_oid = store.write_object(ObjectKind::Commit, &encode_commit(&commit_data))?;

    match read_head(&store)? {
        HeadState::Symbolic(ref_name) => write_ref(&store, &ref_name, commit_oid)?,
        HeadState::Detached(_) => write_head_detached(&store, commit_oid)?,
    }
    Ok(commit_oid.short())
}

/// Walks commit history starting at `HEAD` up to `max` commits (empty on unborn `HEAD`).
pub fn log(dir: &Path, max: usize) -> GitResult<Vec<CommitInfoOutput>> {
    if max == 0 {
        return Ok(Vec::new());
    }
    let store = RepoStore::open_worktree(dir)?;
    let Some(head_oid) = resolve_head_oid(&store)? else {
        return Ok(Vec::new());
    };

    // Reverse-chronological walk using a max-heap keyed by `(committer_time, seq, oid)`.
    let mut visited = HashSet::new();
    let mut heap: BinaryHeap<(i64, usize, Oid)> = BinaryHeap::new();
    let mut seq = usize::MAX;
    let first_commit = parse_commit(&store.read_object(head_oid)?.data)?;
    let _ = visited.insert(head_oid);
    heap.push((first_commit.committer_time, seq, head_oid));

    let mut out = Vec::with_capacity(max.min(64));
    while let Some((_, _, oid)) = heap.pop() {
        let commit_data = parse_commit(&store.read_object(oid)?.data)?;
        out.push(CommitInfoOutput {
            short_id: oid.short(),
            message: commit_data.short_message(),
            author: commit_data.author_name.clone(),
            time_seconds: commit_data.committer_time,
        });
        if out.len() >= max {
            break;
        }
        for parent in commit_data.parents {
            if visited.insert(parent) {
                seq = seq.saturating_sub(1);
                let ts = store
                    .read_object(parent)
                    .ok()
                    .and_then(|o| parse_commit(&o.data).ok())
                    .map(|c| c.committer_time)
                    .unwrap_or(0);
                heap.push((ts, seq, parent));
            }
        }
    }
    Ok(out)
}

/// Returns a unified diff for `raw_path` comparing `HEAD` vs index (`staged=true`)
/// or index vs worktree (`staged=false`).
pub fn diff(dir: &Path, raw_path: &str, staged: bool) -> GitResult<String> {
    let rel = normalize_rel_path(raw_path)?;
    let store = RepoStore::open_worktree(dir)?;
    let work_dir = store.require_work_dir()?;
    let index = GitIndex::load(&store.index_path())?;

    if staged {
        let head_files = head_tree_files(&store)?;
        let old_bytes = match head_files.get(&rel) {
            Some(&(_, oid)) => Some(store.read_object(oid)?.data),
            None => None,
        };
        let new_bytes = match index.entries.get(&rel) {
            Some(entry) => Some(store.read_object(entry.oid)?.data),
            None => None,
        };
        Ok(unified_diff(&rel, old_bytes.as_deref(), new_bytes.as_deref()))
    } else {
        let old_bytes = match index.entries.get(&rel) {
            Some(entry) => Some(store.read_object(entry.oid)?.data),
            None => None,
        };
        let abs = work_dir.join(&rel);
        let new_bytes =
            if abs.is_file() || abs.is_symlink() { Some(fs::read(&abs)?) } else { None };
        Ok(unified_diff(&rel, old_bytes.as_deref(), new_bytes.as_deref()))
    }
}

fn head_tree_files(store: &RepoStore) -> GitResult<BTreeMap<String, (u32, Oid)>> {
    match resolve_head_oid(store)? {
        Some(oid) => {
            let commit = parse_commit(&store.read_object(oid)?.data)?;
            store.collect_tree_files(commit.tree)
        }
        None => Ok(BTreeMap::new()),
    }
}

fn walk_untracked(
    cur_dir: &Path,
    rel_dir: &str,
    index: &GitIndex,
    ignore: &mut IgnoreStack,
    out: &mut Vec<String>,
) -> GitResult<()> {
    let saved_len = ignore.len();
    ignore.push_dir_gitignore(cur_dir, rel_dir);

    let mut entries: Vec<_> = fs::read_dir(cur_dir)?.flatten().collect();
    entries.sort_by_key(|e| e.file_name());
    for entry in entries {
        let name = entry.file_name().to_string_lossy().into_owned();
        if name == ".git" {
            continue;
        }
        let rel = if rel_dir.is_empty() { name.clone() } else { format!("{rel_dir}/{name}") };
        let path = entry.path();
        let meta = match fs::symlink_metadata(&path) {
            Ok(m) => m,
            Err(_) => continue,
        };
        let is_dir = meta.is_dir();
        if is_dir {
            if ignore.is_ignored(&rel, true) {
                continue;
            }
            walk_untracked(&path, &rel, index, ignore, out)?;
        } else if !index.entries.contains_key(&rel) && !ignore.is_ignored(&rel, false) {
            out.push(rel);
        }
    }

    ignore.truncate(saved_len);
    Ok(())
}

/// Normalizes a repo-relative path, rejecting empty or parent-traversal (`..`) paths.
pub fn normalize_rel_path(raw: &str) -> GitResult<String> {
    let cleaned = raw.replace('\\', "/");
    let mut parts = Vec::new();
    for comp in Path::new(&cleaned).components() {
        match comp {
            Component::Normal(seg) => {
                let s = seg.to_string_lossy();
                if s == ".git" {
                    return Err(GitError::state("refusing to touch .git metadata path"));
                }
                parts.push(s.into_owned());
            }
            Component::CurDir => {}
            Component::ParentDir | Component::RootDir | Component::Prefix(_) => {
                return Err(GitError::state(format!("invalid repository path: '{raw}'")));
            }
        }
    }
    if parts.is_empty() {
        return Err(GitError::state("empty repository path"));
    }
    Ok(parts.join("/"))
}
