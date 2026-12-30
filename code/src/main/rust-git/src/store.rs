//! Git object database (loose objects + v2 packfiles) and repository path resolution.

use std::collections::BTreeMap;
use std::fs;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};

use flate2::read::ZlibDecoder;
use flate2::write::ZlibEncoder;
use flate2::Compression;

use crate::error::{GitError, GitResult};
use crate::object::{encode_tree, parse_tree, GitObject, ObjectKind, TreeEntry};
use crate::oid::{hash_git_object, Oid};
use crate::pack_read::{read_pack_object_depth_with, PackIdx, MAX_DELTA_DEPTH, MAX_OBJECT_SIZE};

const MAX_TREE_DEPTH: usize = 128;
const MAX_LOOSE_HEADER_BYTES: usize = 64;

/// Handle to a Git repository's `.git` directory and optional working tree root.
#[derive(Debug, Clone)]
pub struct RepoStore {
    /// Path to the Git metadata directory (`.git` for normal repos, or the root for bare repos).
    pub git_dir: PathBuf,
    /// Working tree directory (`None` for bare repositories).
    pub work_dir: Option<PathBuf>,
}

impl RepoStore {
    /// Opens a working-tree repository at `dir` (requiring `.git` directory or gitdir file).
    pub fn open_worktree(dir: &Path) -> GitResult<Self> {
        let dot_git = dir.join(".git");
        let git_dir = if dot_git.is_dir() {
            dot_git
        } else if dot_git.is_file() {
            parse_gitdir_file(&dot_git, dir)?
        } else {
            return Err(GitError::state(format!("not a git repository: {}", dir.display())));
        };
        Ok(Self { git_dir, work_dir: Some(dir.to_path_buf()) })
    }

    /// Opens either a normal working-tree repo or a bare repo at `dir`.
    pub fn open_any(dir: &Path) -> GitResult<Self> {
        let dot_git = dir.join(".git");
        if dot_git.is_dir() {
            return Ok(Self { git_dir: dot_git, work_dir: Some(dir.to_path_buf()) });
        }
        if dot_git.is_file() {
            let git_dir = parse_gitdir_file(&dot_git, dir)?;
            return Ok(Self { git_dir, work_dir: Some(dir.to_path_buf()) });
        }
        if dir.join("HEAD").is_file() && dir.join("objects").is_dir() {
            return Ok(Self { git_dir: dir.to_path_buf(), work_dir: None });
        }
        Err(GitError::state(format!("not a git repository: {}", dir.display())))
    }

    /// Returns the working tree directory or an error if the repo is bare.
    pub fn require_work_dir(&self) -> GitResult<&Path> {
        self.work_dir.as_deref().ok_or_else(|| GitError::state("operation requires a worktree"))
    }

    /// Path to `.git/config`.
    pub fn config_path(&self) -> PathBuf {
        self.git_dir.join("config")
    }

    /// Path to `.git/index`.
    pub fn index_path(&self) -> PathBuf {
        self.git_dir.join("index")
    }

    /// Returns true if `oid` exists as either a loose object or inside a `.pack`.
    pub fn has_object(&self, oid: Oid) -> bool {
        if self.loose_path(oid).is_file() {
            return true;
        }
        self.find_in_packs(oid).is_some()
    }

    /// Reads an object from loose storage or packfiles.
    pub fn read_object(&self, oid: Oid) -> GitResult<GitObject> {
        self.read_object_depth(oid, 0)
    }

    fn read_object_depth(&self, oid: Oid, depth: usize) -> GitResult<GitObject> {
        if depth > MAX_DELTA_DEPTH {
            return Err(GitError::state("pack delta chain exceeded maximum depth"));
        }
        let loose = self.loose_path(oid);
        if loose.is_file() {
            return read_loose_object(&loose);
        }
        if let Some((pack_path, offset)) = self.find_in_packs(oid) {
            let pack_bytes = fs::read(&pack_path)?;
            return read_pack_object_depth_with(
                &pack_bytes,
                offset,
                &|ref_oid, next_depth| self.read_object_depth(ref_oid, next_depth),
                depth,
            );
        }
        Err(GitError::state(format!("object not found: {oid}")))
    }

    /// Writes an object to loose storage (skipping if it already exists) and returns its [`Oid`].
    pub fn write_object(&self, kind: ObjectKind, data: &[u8]) -> GitResult<Oid> {
        let oid = hash_git_object(kind.as_str(), data);
        let path = self.loose_path(oid);
        if path.is_file() {
            return Ok(oid);
        }
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)?;
        }
        let header = format!("{} {}\0", kind.as_str(), data.len());
        let mut enc = ZlibEncoder::new(Vec::new(), Compression::default());
        enc.write_all(header.as_bytes())?;
        enc.write_all(data)?;
        let compressed = enc.finish()?;

        let tmp = path.with_extension("tmp");
        fs::write(&tmp, &compressed)?;
        fs::rename(&tmp, &path)?;
        Ok(oid)
    }

    /// Hashes a file on disk as a `blob` object, writes it to the store, and returns `(oid, len)`.
    pub fn write_blob_file(&self, file_path: &Path) -> GitResult<(Oid, u64)> {
        let data = fs::read(file_path)?;
        let len = data.len() as u64;
        let oid = self.write_object(ObjectKind::Blob, &data)?;
        Ok((oid, len))
    }

    /// Flattens `tree_oid` recursively into a map of `rel/path -> (mode, blob_oid)`.
    pub fn collect_tree_files(&self, tree_oid: Oid) -> GitResult<BTreeMap<String, (u32, Oid)>> {
        let mut out = BTreeMap::new();
        self.collect_tree_into(tree_oid, "", 0, &mut out)?;
        Ok(out)
    }

    fn collect_tree_into(
        &self,
        tree_oid: Oid,
        prefix: &str,
        depth: usize,
        out: &mut BTreeMap<String, (u32, Oid)>,
    ) -> GitResult<()> {
        if depth > MAX_TREE_DEPTH {
            return Err(GitError::state("tree recursion exceeded maximum depth"));
        }
        let obj = self.read_object(tree_oid)?;
        if obj.kind != ObjectKind::Tree {
            return Err(GitError::state(format!("expected tree object, got {:?}", obj.kind)));
        }
        for entry in parse_tree(&obj.data)? {
            let full = if prefix.is_empty() {
                entry.name.clone()
            } else {
                format!("{prefix}/{}", entry.name)
            };
            if entry.is_dir() {
                self.collect_tree_into(entry.oid, &full, depth + 1, out)?;
            } else {
                let _ = out.insert(full, (entry.mode, entry.oid));
            }
        }
        Ok(())
    }

    /// Builds nested Git `tree` objects from flat `rel/path -> (mode, blob_oid)` entries.
    pub fn build_tree_from_files(&self, files: &BTreeMap<String, (u32, Oid)>) -> GitResult<Oid> {
        let mut root = TreeNode::default();
        for (path, &(mode, oid)) in files {
            let parts: Vec<&str> = path.split('/').filter(|s| !s.is_empty()).collect();
            insert_node(&mut root, &parts, mode, oid)?;
        }
        self.write_tree_node(&root)
    }

    fn write_tree_node(&self, node: &TreeNode) -> GitResult<Oid> {
        let mut entries = Vec::with_capacity(node.files.len() + node.dirs.len());
        for (name, &(mode, oid)) in &node.files {
            entries.push(TreeEntry { mode, name: name.clone(), oid });
        }
        for (name, child) in &node.dirs {
            let child_oid = self.write_tree_node(child)?;
            entries.push(TreeEntry { mode: 0o040000, name: name.clone(), oid: child_oid });
        }
        let encoded = encode_tree(&entries);
        self.write_object(ObjectKind::Tree, &encoded)
    }

    fn loose_path(&self, oid: Oid) -> PathBuf {
        let hex = oid.to_hex();
        let dir = hex.get(..2).unwrap_or("00");
        let file = hex.get(2..).unwrap_or("");
        self.git_dir.join("objects").join(dir).join(file)
    }

    fn find_in_packs(&self, oid: Oid) -> Option<(PathBuf, u64)> {
        let pack_dir = self.git_dir.join("objects").join("pack");
        let entries = fs::read_dir(&pack_dir).ok()?;
        for entry in entries.flatten() {
            let path = entry.path();
            if path.extension().and_then(|e| e.to_str()) != Some("idx") {
                continue;
            }
            let Ok(idx_bytes) = fs::read(&path) else { continue };
            let Ok(idx) = PackIdx::parse(idx_bytes) else { continue };
            if let Some(offset) = idx.lookup(oid) {
                let pack_path = path.with_extension("pack");
                if pack_path.is_file() {
                    return Some((pack_path, offset));
                }
            }
        }
        None
    }
}

#[derive(Default)]
struct TreeNode {
    files: BTreeMap<String, (u32, Oid)>,
    dirs: BTreeMap<String, TreeNode>,
}

fn insert_node(node: &mut TreeNode, parts: &[&str], mode: u32, oid: Oid) -> GitResult<()> {
    let Some((&first, rest)) = parts.split_first() else {
        return Err(GitError::state("empty path in tree builder"));
    };
    if rest.is_empty() {
        let _ = node.files.insert(first.to_string(), (mode, oid));
        Ok(())
    } else {
        let child = node.dirs.entry(first.to_string()).or_default();
        insert_node(child, rest, mode, oid)
    }
}

fn parse_gitdir_file(dot_git: &Path, work_dir: &Path) -> GitResult<PathBuf> {
    let content = fs::read_to_string(dot_git)?;
    let raw = content
        .trim()
        .strip_prefix("gitdir:")
        .ok_or_else(|| GitError::state("malformed .git gitdir file"))?
        .trim();
    let candidate = PathBuf::from(raw);
    let resolved = if candidate.is_absolute() { candidate } else { work_dir.join(candidate) };
    if resolved.is_dir() {
        Ok(resolved)
    } else {
        Err(GitError::state(format!("gitdir target does not exist: {}", resolved.display())))
    }
}

fn read_loose_object(path: &Path) -> GitResult<GitObject> {
    let compressed = fs::read(path)?;
    decode_loose_object(&compressed)
}

/// Decodes a zlib-compressed Git loose object byte buffer into a [`GitObject`].
///
/// Streams the header first and aborts decompression early if the header is missing a NUL
/// terminator within 64 bytes, declares a size above [`MAX_OBJECT_SIZE`], or inflates past
/// its declared size (preventing zlib decompression bombs).
pub fn decode_loose_object(compressed: &[u8]) -> GitResult<GitObject> {
    let mut decoder = ZlibDecoder::new(compressed);
    let mut raw = Vec::new();
    let mut chunk = [0u8; 8192];

    // Inflate just enough bytes to locate and validate the `<type> <size>\0` header first.
    let (kind, expected_size, header_end) = loop {
        let n = decoder.read(&mut chunk)?;
        if n == 0 {
            return Err(GitError::state("corrupt loose object: missing NUL header terminator"));
        }
        if let Some(slice) = chunk.get(..n) {
            raw.extend_from_slice(slice);
        }
        let search_limit = raw.len().min(MAX_LOOSE_HEADER_BYTES);
        let search = raw.get(..search_limit).unwrap_or(&[]);
        if let Some(nul) = search.iter().position(|&b| b == 0) {
            let header_str = std::str::from_utf8(
                raw.get(..nul).ok_or_else(|| GitError::state("loose object header slice"))?,
            )
            .map_err(|_| GitError::state("non-UTF-8 loose object header"))?;
            let (kind_str, size_str) = header_str
                .split_once(' ')
                .ok_or_else(|| GitError::state("corrupt loose object header"))?;
            let kind = ObjectKind::parse(kind_str)?;
            let expected_size: usize =
                size_str.parse().map_err(|_| GitError::state("corrupt loose object size"))?;
            if expected_size > MAX_OBJECT_SIZE {
                return Err(GitError::state(format!(
                    "loose object size {expected_size} exceeds maximum {MAX_OBJECT_SIZE}"
                )));
            }
            break (kind, expected_size, nul + 1);
        }
        if raw.len() >= MAX_LOOSE_HEADER_BYTES {
            return Err(GitError::state("corrupt loose object: missing NUL header terminator"));
        }
    };

    let max_total = header_end
        .checked_add(expected_size)
        .ok_or_else(|| GitError::state("loose object size overflow"))?;
    if raw.len() > max_total {
        return Err(GitError::state(format!(
            "loose object inflated beyond declared size {expected_size}"
        )));
    }

    loop {
        let n = decoder.read(&mut chunk)?;
        if n == 0 {
            break;
        }
        if raw.len().saturating_add(n) > max_total {
            return Err(GitError::state(format!(
                "loose object inflated beyond declared size {expected_size}"
            )));
        }
        if let Some(slice) = chunk.get(..n) {
            raw.extend_from_slice(slice);
        }
    }

    let body_len = raw.len().saturating_sub(header_end);
    if body_len != expected_size {
        return Err(GitError::state(format!(
            "loose object size mismatch: header {expected_size}, body {body_len}"
        )));
    }
    let _ = raw.drain(..header_end);
    Ok(GitObject { kind, data: raw })
}
