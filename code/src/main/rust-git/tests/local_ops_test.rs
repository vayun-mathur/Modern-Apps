//! Comprehensive tests for local Git operations, `.gitignore`, index, diff, and local remotes.

#![forbid(unsafe_code)]

use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};

use code_git::http_transport::JniHttpTransport;
use code_git::index::GitIndex;
use code_git::object::{cmp_tree_entries, ObjectKind, TreeEntry};
use code_git::oid::{hash_git_object, sha1_bytes, Oid};
use code_git::ops;
use code_git::remote_http::{clone_repo, pull_repo, push_repo};

static COUNTER: AtomicU64 = AtomicU64::new(1);

struct TempDir(PathBuf);

impl TempDir {
    fn new(tag: &str) -> Result<Self, Box<dyn std::error::Error>> {
        let n = COUNTER.fetch_add(1, Ordering::Relaxed);
        let pid = std::process::id();
        let path = std::env::temp_dir().join(format!("code-git-{tag}-{pid}-{n}"));
        fs::create_dir_all(&path)?;
        Ok(Self(path))
    }

    fn path(&self) -> &Path {
        &self.0
    }
}

impl Drop for TempDir {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

#[test]
fn sha1_matches_rfc3174_and_git_blob_vectors() {
    assert_eq!(sha1_bytes(b"").to_hex(), "da39a3ee5e6b4b0d3255bfef95601890afd80709");
    assert_eq!(sha1_bytes(b"abc").to_hex(), "a9993e364706816aba3e25717850c26c9cd0d89d");
    assert_eq!(
        sha1_bytes(b"abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq").to_hex(),
        "84983e441c3bd26ebaae4aa1f95129e5e54670f1"
    );
    // `printf 'hello' | git hash-object --stdin`
    assert_eq!(
        hash_git_object(ObjectKind::Blob.as_str(), b"hello").to_hex(),
        "b6fc4c620b67d95f953a5c1c1230aaab5db5a1b0"
    );
}

#[test]
fn tree_entry_sorting_treats_dirs_as_trailing_slash() {
    let dir = TreeEntry { mode: 0o040000, name: "foo".into(), oid: Oid::ZERO };
    let dash = TreeEntry { mode: 0o100644, name: "foo-bar".into(), oid: Oid::ZERO };
    // '-' (0x2d) < '/' (0x2f), so "foo-bar" sorts before directory "foo/".
    assert_eq!(cmp_tree_entries(&dash, &dir), std::cmp::Ordering::Less);
}

#[test]
fn init_stage_unstage_commit_log_and_delete() -> Result<(), Box<dyn std::error::Error>> {
    let dir = TempDir::new("basic")?;
    assert!(!ops::is_repo(dir.path()));

    ops::init(dir.path(), false)?;
    assert!(ops::is_repo(dir.path()));
    assert!(ops::log(dir.path(), 50)?.is_empty());
    assert_eq!(ops::current_branch(dir.path())?, "main");

    // Empty commit on unborn HEAD must fail cleanly.
    assert!(ops::commit(dir.path(), "empty", "T", "t@e.c").is_err());

    fs::create_dir_all(dir.path().join("src/nested"))?;
    fs::write(dir.path().join("a.txt"), "hello\n")?;
    fs::write(dir.path().join("src/nested/b.txt"), "world\n")?;

    let st0 = ops::status(dir.path())?;
    assert_eq!(st0.untracked, vec!["a.txt", "src/nested/b.txt"]);
    assert!(st0.staged.is_empty());

    ops::stage(dir.path(), "a.txt")?;
    ops::stage(dir.path(), "src/nested/b.txt")?;
    let st1 = ops::status(dir.path())?;
    assert_eq!(st1.staged, vec!["a.txt", "src/nested/b.txt"]);
    assert!(st1.untracked.is_empty());

    // Unstage one file before initial commit removes it from index.
    ops::unstage(dir.path(), "src/nested/b.txt")?;
    let st2 = ops::status(dir.path())?;
    assert_eq!(st2.staged, vec!["a.txt"]);
    assert_eq!(st2.untracked, vec!["src/nested/b.txt"]);

    ops::stage(dir.path(), "src/nested/b.txt")?;
    let short = ops::commit(dir.path(), "initial commit\n\nbody line", "Alice", "a@example.com")?;
    assert_eq!(short.len(), 7);
    assert!(ops::status(dir.path())?.staged.is_empty());
    assert!(ops::status(dir.path())?.unstaged.is_empty());
    assert!(ops::status(dir.path())?.untracked.is_empty());

    // Committing with no staged changes fails cleanly.
    assert!(ops::commit(dir.path(), "noop", "Alice", "a@example.com").is_err());

    let log = ops::log(dir.path(), 50)?;
    assert_eq!(log.len(), 1);
    let first = log.first().ok_or("missing commit")?;
    assert_eq!(first.short_id, short);
    assert_eq!(first.message, "initial commit");
    assert_eq!(first.author, "Alice");
    assert!(first.time_seconds > 0);

    // Modify, verify diff, stage, unstage, then delete and stage deletion.
    fs::write(dir.path().join("a.txt"), "hello\nline2\n")?;
    let unstaged_diff = ops::diff(dir.path(), "a.txt", false)?;
    assert!(unstaged_diff.contains("+line2"));
    assert!(ops::diff(dir.path(), "a.txt", true)?.is_empty());

    ops::stage(dir.path(), "a.txt")?;
    let staged_diff = ops::diff(dir.path(), "a.txt", true)?;
    assert!(staged_diff.contains("+line2"));
    assert!(ops::diff(dir.path(), "a.txt", false)?.is_empty());

    ops::unstage(dir.path(), "a.txt")?;
    assert_eq!(ops::status(dir.path())?.unstaged, vec!["a.txt"]);

    fs::remove_file(dir.path().join("a.txt"))?;
    ops::stage(dir.path(), "a.txt")?;
    assert_eq!(ops::status(dir.path())?.staged, vec!["a.txt"]);
    let _ = ops::commit(dir.path(), "remove a", "Alice", "a@example.com")?;
    assert_eq!(ops::log(dir.path(), 50)?.len(), 2);

    // Index round-trip check.
    let idx = GitIndex::load(&dir.path().join(".git/index"))?;
    let encoded = idx.encode()?;
    let decoded = GitIndex::parse(&encoded)?;
    assert_eq!(idx.entries.len(), decoded.entries.len());
    Ok(())
}

#[test]
fn gitignore_and_info_exclude_filter_untracked() -> Result<(), Box<dyn std::error::Error>> {
    let dir = TempDir::new("ignore")?;
    ops::init(dir.path(), false)?;

    fs::write(dir.path().join(".git/info/exclude"), "*.secret\n")?;
    fs::write(dir.path().join(".gitignore"), "*.log\n!keep.log\nbuild/\n")?;
    fs::create_dir_all(dir.path().join("build"))?;
    fs::create_dir_all(dir.path().join("sub"))?;
    fs::write(dir.path().join("sub/.gitignore"), "*.tmp\n")?;

    fs::write(dir.path().join("a.log"), "ignored")?;
    fs::write(dir.path().join("keep.log"), "kept")?;
    fs::write(dir.path().join("key.secret"), "ignored")?;
    fs::write(dir.path().join("build/out.o"), "ignored")?;
    fs::write(dir.path().join("sub/x.tmp"), "ignored")?;
    fs::write(dir.path().join("sub/y.txt"), "kept")?;

    let st = ops::status(dir.path())?;
    assert!(st.untracked.contains(&"keep.log".to_string()));
    assert!(st.untracked.contains(&"sub/y.txt".to_string()));
    assert!(!st.untracked.contains(&"a.log".to_string()));
    assert!(!st.untracked.contains(&"key.secret".to_string()));
    assert!(!st.untracked.iter().any(|p| p.starts_with("build/")));
    assert!(!st.untracked.contains(&"sub/x.tmp".to_string()));
    Ok(())
}

#[test]
fn branch_checkout_updates_worktree_and_preserves_untracked(
) -> Result<(), Box<dyn std::error::Error>> {
    let dir = TempDir::new("branch")?;
    ops::init(dir.path(), false)?;

    fs::write(dir.path().join("common.txt"), "base\n")?;
    ops::stage(dir.path(), "common.txt")?;
    let _ = ops::commit(dir.path(), "base", "T", "t@e.c")?;

    ops::create_branch(dir.path(), "feature")?;
    assert_eq!(ops::branches(dir.path())?, vec!["feature", "main"]);

    ops::checkout(dir.path(), "feature")?;
    assert_eq!(ops::current_branch(dir.path())?, "feature");

    fs::create_dir_all(dir.path().join("feat"))?;
    fs::write(dir.path().join("feat/only.txt"), "feature file\n")?;
    fs::write(dir.path().join("common.txt"), "feature edit\n")?;
    ops::stage(dir.path(), "feat/only.txt")?;
    ops::stage(dir.path(), "common.txt")?;
    let _ = ops::commit(dir.path(), "feature work", "T", "t@e.c")?;

    // Leave an untracked scratch file behind.
    fs::write(dir.path().join("scratch.txt"), "keep me")?;

    ops::checkout(dir.path(), "main")?;
    assert_eq!(ops::current_branch(dir.path())?, "main");
    assert_eq!(fs::read_to_string(dir.path().join("common.txt"))?, "base\n");
    assert!(!dir.path().join("feat/only.txt").exists());
    assert!(!dir.path().join("feat").exists());
    assert_eq!(fs::read_to_string(dir.path().join("scratch.txt"))?, "keep me");
    Ok(())
}

#[test]
fn local_bare_clone_push_pull_and_three_way_merge() -> Result<(), Box<dyn std::error::Error>> {
    let bare = TempDir::new("bare")?;
    let c1 = TempDir::new("c1")?;
    let c2 = TempDir::new("c2")?;

    ops::init(bare.path(), true)?;

    // Clone empty bare repo, make seed commit, push.
    let file_url = format!("file://{}", bare.path().display());
    clone_repo(&JniHttpTransport, &file_url, c1.path(), "", "")?;
    fs::write(c1.path().join("seed.txt"), "v1\n")?;
    ops::stage(c1.path(), "seed.txt")?;
    let _ = ops::commit(c1.path(), "seed", "T", "t@e.c")?;
    push_repo(&JniHttpTransport, c1.path(), "", "")?;

    // Second clone sees seed.txt, adds a disjoint file and pushes.
    clone_repo(&JniHttpTransport, &bare.path().to_string_lossy(), c2.path(), "", "")?;
    assert_eq!(fs::read_to_string(c2.path().join("seed.txt"))?, "v1\n");
    fs::write(c2.path().join("from_c2.txt"), "two\n")?;
    ops::stage(c2.path(), "from_c2.txt")?;
    let _ = ops::commit(c2.path(), "c2 commit", "T", "t@e.c")?;
    push_repo(&JniHttpTransport, c2.path(), "", "")?;

    // c1 commits a disjoint file locally -> push fails (non-fast-forward), pull merges cleanly!
    fs::write(c1.path().join("from_c1.txt"), "one\n")?;
    ops::stage(c1.path(), "from_c1.txt")?;
    let _ = ops::commit(c1.path(), "c1 commit", "T", "t@e.c")?;
    assert!(push_repo(&JniHttpTransport, c1.path(), "", "").is_err());

    pull_repo(&JniHttpTransport, c1.path(), "", "")?;
    assert_eq!(fs::read_to_string(c1.path().join("from_c1.txt"))?, "one\n");
    assert_eq!(fs::read_to_string(c1.path().join("from_c2.txt"))?, "two\n");
    push_repo(&JniHttpTransport, c1.path(), "", "")?;

    // c2 fast-forwards cleanly to the merge commit.
    pull_repo(&JniHttpTransport, c2.path(), "", "")?;
    assert_eq!(fs::read_to_string(c2.path().join("from_c1.txt"))?, "one\n");
    Ok(())
}
