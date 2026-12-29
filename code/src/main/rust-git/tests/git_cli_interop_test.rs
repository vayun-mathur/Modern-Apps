//! Interoperability tests between `code_git` and the real `/usr/local/bin/git` CLI.

#![forbid(unsafe_code)]

use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicU64, Ordering};

use code_git::http_transport::JniHttpTransport;
use code_git::ops;
use code_git::pack_write::{build_pack, collect_reachable_objects};
use code_git::refs::resolve_head_oid;
use code_git::remote_http::{clone_repo, pull_repo, push_repo};
use code_git::store::RepoStore;

static COUNTER: AtomicU64 = AtomicU64::new(1);

struct TempDir(PathBuf);

impl TempDir {
    fn new(tag: &str) -> Result<Self, Box<dyn std::error::Error>> {
        let n = COUNTER.fetch_add(1, Ordering::Relaxed);
        let pid = std::process::id();
        let path = std::env::temp_dir().join(format!("code-git-cli-{tag}-{pid}-{n}"));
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

fn run_git(dir: &Path, args: &[&str]) -> Result<String, Box<dyn std::error::Error>> {
    let out = Command::new("git")
        .current_dir(dir)
        .env("GIT_AUTHOR_NAME", "RealGit")
        .env("GIT_AUTHOR_EMAIL", "git@example.com")
        .env("GIT_COMMITTER_NAME", "RealGit")
        .env("GIT_COMMITTER_EMAIL", "git@example.com")
        .args(args)
        .output()?;
    if !out.status.success() {
        return Err(format!(
            "git {:?} failed ({}): stdout={} stderr={}",
            args,
            out.status,
            String::from_utf8_lossy(&out.stdout),
            String::from_utf8_lossy(&out.stderr)
        )
        .into());
    }
    Ok(String::from_utf8_lossy(&out.stdout).into_owned())
}

#[test]
fn repo_created_by_code_git_passes_real_git_fsck_and_status(
) -> Result<(), Box<dyn std::error::Error>> {
    let dir = TempDir::new("to-cli")?;
    ops::init(dir.path(), false)?;

    fs::create_dir_all(dir.path().join("src/pkg"))?;
    fs::write(dir.path().join("README.md"), "# Hello\n")?;
    fs::write(dir.path().join("src/pkg/main.rs"), "fn main() {}\n")?;
    ops::stage(dir.path(), "README.md")?;
    ops::stage(dir.path(), "src/pkg/main.rs")?;
    let c1 = ops::commit(dir.path(), "first commit", "Vayun", "v@example.com")?;

    ops::create_branch(dir.path(), "dev")?;
    ops::checkout(dir.path(), "dev")?;
    fs::write(dir.path().join("README.md"), "# Hello\nUpdated\n")?;
    ops::stage(dir.path(), "README.md")?;
    let c2 = ops::commit(dir.path(), "second commit", "Vayun", "v@example.com")?;

    // Real `git fsck --full --strict` must pass with zero errors.
    let _ = run_git(dir.path(), &["fsck", "--full", "--strict"])?;

    // Real `git status --porcelain` must see a completely clean tree and valid index!
    let porcelain = run_git(dir.path(), &["status", "--porcelain"])?;
    assert!(porcelain.trim().is_empty(), "expected clean git status, got: {porcelain}");

    // Real `git log` must match our commits and short hashes.
    let log_out = run_git(dir.path(), &["log", "--format=%h %s"])?;
    let lines: Vec<&str> = log_out.lines().collect();
    assert_eq!(lines.len(), 2);
    assert!(lines.first().is_some_and(|l| l.starts_with(&c2) && l.contains("second commit")));
    assert!(lines.get(1).is_some_and(|l| l.starts_with(&c1) && l.contains("first commit")));

    // Real `git branch` must see both branches with `dev` active.
    let branch_out = run_git(dir.path(), &["branch", "--list"])?;
    assert!(branch_out.contains("* dev"));
    assert!(branch_out.contains("main"));
    Ok(())
}

#[test]
fn aggressively_packed_real_git_repo_with_ofs_delta_and_packed_refs(
) -> Result<(), Box<dyn std::error::Error>> {
    let origin = TempDir::new("packed-origin")?;
    let bare = TempDir::new("packed-bare")?;
    let cloned = TempDir::new("packed-clone")?;

    let _ = run_git(origin.path(), &["init", "-b", "main"])?;
    let _ = run_git(bare.path(), &["init", "--bare", "-b", "main"])?;

    // Write a series of similar large files so `git gc --aggressive` generates deep OFS_DELTA chains.
    let mut base_text = String::new();
    for i in 0..200 {
        base_text.push_str(&format!("line {i:03}: the quick brown fox jumps over the lazy dog\n"));
    }
    fs::write(origin.path().join("big.txt"), &base_text)?;
    let _ = run_git(origin.path(), &["add", "big.txt"])?;
    let _ = run_git(origin.path(), &["commit", "-m", "commit 0"])?;

    for rev in 1..=6 {
        let modified = format!("{base_text}extra revision {rev}\n");
        fs::write(origin.path().join("big.txt"), &modified)?;
        let _ = run_git(origin.path(), &["add", "big.txt"])?;
        let _ = run_git(origin.path(), &["commit", "-m", &format!("commit {rev}")])?;
    }

    let _ = run_git(origin.path(), &["branch", "release/v1"])?;
    // Pack objects with delta compression and pack all refs into `.git/packed-refs`.
    let _ = run_git(origin.path(), &["gc", "--aggressive", "--prune=now"])?;
    let _ = run_git(origin.path(), &["pack-refs", "--all", "--prune"])?;

    // Confirm packfile and packed-refs actually exist!
    assert!(origin.path().join(".git/packed-refs").is_file());
    let has_idx = fs::read_dir(origin.path().join(".git/objects/pack"))?
        .flatten()
        .any(|e| e.path().extension().and_then(|s| s.to_str()) == Some("idx"));
    assert!(has_idx, "expected git gc to produce a pack index");

    // Read status, log, branches, and diff directly from the packed repo via `code_git`!
    assert_eq!(ops::current_branch(origin.path())?, "main");
    let branches = ops::branches(origin.path())?;
    assert_eq!(branches, vec!["main", "release/v1"]);

    let st = ops::status(origin.path())?;
    assert!(st.staged.is_empty());
    assert!(st.unstaged.is_empty());
    assert!(st.untracked.is_empty());

    let log = ops::log(origin.path(), 50)?;
    assert_eq!(log.len(), 7);
    assert_eq!(log.first().map(|c| c.message.as_str()), Some("commit 6"));
    assert_eq!(log.last().map(|c| c.message.as_str()), Some("commit 0"));

    // Clone the packed repo with `code_git`, verify content, commit, and push to real bare repo.
    clone_repo(&JniHttpTransport, &origin.path().to_string_lossy(), cloned.path(), "", "")?;
    assert_eq!(ops::log(cloned.path(), 50)?.len(), 7);
    let content = fs::read_to_string(cloned.path().join("big.txt"))?;
    assert!(content.contains("extra revision 6"));

    // Re-point cloned origin to bare repo, push, and verify bare repo with real `git fsck`.
    let mut cfg = code_git::config::GitConfig::load(&cloned.path().join(".git/config"))?;
    cfg.set_remote("origin", &bare.path().to_string_lossy());
    cfg.save(&cloned.path().join(".git/config"))?;

    fs::write(cloned.path().join("added.txt"), "from rust\n")?;
    ops::stage(cloned.path(), "added.txt")?;
    let _ = ops::commit(cloned.path(), "rust commit", "Rust", "r@example.com")?;
    push_repo(&JniHttpTransport, cloned.path(), "", "")?;

    let _ = run_git(bare.path(), &["fsck", "--full", "--strict"])?;
    let bare_log = run_git(bare.path(), &["log", "--oneline", "main"])?;
    assert_eq!(bare_log.lines().count(), 8);

    // Advance origin via real git, then pull into a fresh clone via `code_git`.
    let cloned2 = TempDir::new("packed-pull")?;
    clone_repo(&JniHttpTransport, &bare.path().to_string_lossy(), cloned2.path(), "", "")?;
    fs::write(cloned.path().join("added.txt"), "v2\n")?;
    ops::stage(cloned.path(), "added.txt")?;
    let _ = ops::commit(cloned.path(), "rust commit 2", "Rust", "r@example.com")?;
    push_repo(&JniHttpTransport, cloned.path(), "", "")?;

    pull_repo(&JniHttpTransport, cloned2.path(), "", "")?;
    assert_eq!(fs::read_to_string(cloned2.path().join("added.txt"))?, "v2\n");
    assert_eq!(ops::log(cloned2.path(), 50)?.len(), 9);
    Ok(())
}

#[test]
fn packfile_built_by_code_git_is_accepted_by_real_git_index_pack(
) -> Result<(), Box<dyn std::error::Error>> {
    let src = TempDir::new("pack-src")?;
    let dst = TempDir::new("pack-dst")?;
    ops::init(src.path(), false)?;
    fs::write(src.path().join("hello.txt"), "pack test payload\n")?;
    ops::stage(src.path(), "hello.txt")?;
    let _ = ops::commit(src.path(), "pack commit", "T", "t@e.c")?;

    let store = RepoStore::open_worktree(src.path())?;
    let head = resolve_head_oid(&store)?.ok_or("missing head")?;
    let reachable = collect_reachable_objects(&store, &[head], &[])?;
    let objs: Vec<_> = reachable.into_iter().map(|(_, o)| o).collect();
    let pack = build_pack(&objs)?;

    let _ = run_git(dst.path(), &["init", "--bare"])?;
    let mut child = Command::new("git")
        .current_dir(dst.path())
        .args(["index-pack", "--stdin", "--fix-thin"])
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()?;
    if let Some(mut stdin) = child.stdin.take() {
        stdin.write_all(&pack)?;
    }
    let output = child.wait_with_output()?;
    assert!(
        output.status.success(),
        "git index-pack rejected our packfile: {}",
        String::from_utf8_lossy(&output.stderr)
    );
    Ok(())
}
