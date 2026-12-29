//! Git object types and binary encoders/decoders for trees, commits, and tags.

use std::cmp::Ordering;

use crate::error::{GitError, GitResult};
use crate::oid::{hash_git_object, Oid};

/// The four canonical Git object kinds.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ObjectKind {
    /// File contents.
    Blob,
    /// Directory listing.
    Tree,
    /// Snapshot commit metadata.
    Commit,
    /// Annotated tag object.
    Tag,
}

impl ObjectKind {
    /// Canonical lowercase Git object header type name.
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Blob => "blob",
            Self::Tree => "tree",
            Self::Commit => "commit",
            Self::Tag => "tag",
        }
    }

    /// Parses a canonical Git object header type name.
    pub fn parse(s: &str) -> GitResult<Self> {
        match s {
            "blob" => Ok(Self::Blob),
            "tree" => Ok(Self::Tree),
            "commit" => Ok(Self::Commit),
            "tag" => Ok(Self::Tag),
            _ => Err(GitError::state(format!("unknown git object type: {s}"))),
        }
    }

    /// Numeric type id in Git packfile headers (1=commit, 2=tree, 3=blob, 4=tag).
    pub const fn pack_type_id(self) -> u8 {
        match self {
            Self::Commit => 1,
            Self::Tree => 2,
            Self::Blob => 3,
            Self::Tag => 4,
        }
    }

    /// Converts a Git packfile base type id (1..=4) into an [`ObjectKind`].
    pub fn from_pack_type_id(id: u8) -> GitResult<Self> {
        match id {
            1 => Ok(Self::Commit),
            2 => Ok(Self::Tree),
            3 => Ok(Self::Blob),
            4 => Ok(Self::Tag),
            _ => Err(GitError::state(format!("invalid pack base object type id: {id}"))),
        }
    }
}

/// A decoded Git object (type + raw payload bytes without the `<type> <len>\0` header).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct GitObject {
    /// Object kind.
    pub kind: ObjectKind,
    /// Raw object payload.
    pub data: Vec<u8>,
}

impl GitObject {
    /// Computes the Git SHA-1 [`Oid`] of this object.
    pub fn oid(&self) -> Oid {
        hash_git_object(self.kind.as_str(), &self.data)
    }
}

/// One entry inside a Git `tree` object.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TreeEntry {
    /// Unix/Git mode (`0o040000` dir, `0o100644` file, `0o100755` exec, `0o120000` symlink).
    pub mode: u32,
    /// Entry filename (single path component, no `/`).
    pub name: String,
    /// Target object id (tree for directories, blob for files).
    pub oid: Oid,
}

impl TreeEntry {
    /// True if this entry is a subtree (directory).
    pub const fn is_dir(&self) -> bool {
        self.mode == 0o040000
    }
}

/// Git's canonical tree-entry sort order: directories compare as if followed by `/`.
pub fn cmp_tree_entries(a: &TreeEntry, b: &TreeEntry) -> Ordering {
    let a_bytes = a.name.as_bytes();
    let b_bytes = b.name.as_bytes();
    let min_len = a_bytes.len().min(b_bytes.len());
    for i in 0..min_len {
        let ab = a_bytes.get(i).copied().unwrap_or(0);
        let bb = b_bytes.get(i).copied().unwrap_or(0);
        if ab != bb {
            return ab.cmp(&bb);
        }
    }
    let a_next = if a_bytes.len() > min_len {
        a_bytes.get(min_len).copied()
    } else if a.is_dir() {
        Some(b'/')
    } else {
        None
    };
    let b_next = if b_bytes.len() > min_len {
        b_bytes.get(min_len).copied()
    } else if b.is_dir() {
        Some(b'/')
    } else {
        None
    };
    a_next.cmp(&b_next)
}

/// Decodes a binary Git `tree` payload into its entries.
pub fn parse_tree(data: &[u8]) -> GitResult<Vec<TreeEntry>> {
    let mut entries = Vec::new();
    let mut pos = 0usize;
    while pos < data.len() {
        let rest = data.get(pos..).ok_or_else(|| GitError::state("truncated tree"))?;
        let sp = rest
            .iter()
            .position(|&b| b == b' ')
            .ok_or_else(|| GitError::state("malformed tree entry: missing mode space"))?;
        let mode_str =
            std::str::from_utf8(rest.get(..sp).ok_or_else(|| GitError::state("tree mode slice"))?)
                .map_err(|_| GitError::state("non-UTF-8 tree mode"))?;
        let mode = u32::from_str_radix(mode_str, 8)
            .map_err(|_| GitError::state(format!("invalid octal tree mode: {mode_str}")))?;
        let after_mode =
            rest.get(sp + 1..).ok_or_else(|| GitError::state("truncated tree after mode"))?;
        let nul = after_mode
            .iter()
            .position(|&b| b == 0)
            .ok_or_else(|| GitError::state("malformed tree entry: missing NUL"))?;
        let name = String::from_utf8_lossy(
            after_mode.get(..nul).ok_or_else(|| GitError::state("tree name slice"))?,
        )
        .into_owned();
        let oid_start = pos + sp + 1 + nul + 1;
        let oid_end = oid_start + 20;
        let oid_slice = data
            .get(oid_start..oid_end)
            .ok_or_else(|| GitError::state("truncated tree entry OID"))?;
        let oid = Oid::from_slice(oid_slice)?;
        entries.push(TreeEntry { mode, name, oid });
        pos = oid_end;
    }
    Ok(entries)
}

/// Encodes tree entries in canonical Git sorted order into a `tree` payload.
pub fn encode_tree(entries: &[TreeEntry]) -> Vec<u8> {
    let mut sorted = entries.to_vec();
    sorted.sort_by(cmp_tree_entries);
    let mut out = Vec::new();
    for entry in &sorted {
        // Git writes directory mode without leading zero ("40000"), files as "100644"/"100755".
        let mode_str = format!("{:o}", entry.mode);
        out.extend_from_slice(mode_str.as_bytes());
        out.push(b' ');
        out.extend_from_slice(entry.name.as_bytes());
        out.push(0);
        out.extend_from_slice(entry.oid.as_bytes());
    }
    out
}

/// Decoded Git `commit` object fields.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CommitData {
    /// Root tree object id.
    pub tree: Oid,
    /// Zero or more parent commit ids.
    pub parents: Vec<Oid>,
    /// Author display name.
    pub author_name: String,
    /// Author email address.
    pub author_email: String,
    /// Author Unix timestamp in seconds.
    pub author_time: i64,
    /// Author timezone string (e.g. `+0000`).
    pub author_tz: String,
    /// Committer display name.
    pub committer_name: String,
    /// Committer email address.
    pub committer_email: String,
    /// Committer Unix timestamp in seconds.
    pub committer_time: i64,
    /// Committer timezone string (e.g. `+0000`).
    pub committer_tz: String,
    /// Full commit message text.
    pub message: String,
}

impl CommitData {
    /// First line of the commit message, matching Git's short-message convention.
    pub fn short_message(&self) -> String {
        self.message.lines().next().unwrap_or("").trim_end_matches('\r').to_string()
    }
}

/// Decodes a Git `commit` payload.
pub fn parse_commit(data: &[u8]) -> GitResult<CommitData> {
    let text = String::from_utf8_lossy(data);
    let (headers_part, message) = match text.split_once("\n\n") {
        Some((h, m)) => (h, m.to_string()),
        None => (text.as_ref(), String::new()),
    };

    let mut tree: Option<Oid> = None;
    let mut parents = Vec::new();
    let mut author = (String::new(), String::new(), 0i64, "+0000".to_string());
    let mut committer = (String::new(), String::new(), 0i64, "+0000".to_string());

    for line in headers_part.lines() {
        if let Some(hex) = line.strip_prefix("tree ") {
            tree = Some(Oid::from_hex(hex)?);
        } else if let Some(hex) = line.strip_prefix("parent ") {
            parents.push(Oid::from_hex(hex)?);
        } else if let Some(ident) = line.strip_prefix("author ") {
            author = parse_ident(ident);
        } else if let Some(ident) = line.strip_prefix("committer ") {
            committer = parse_ident(ident);
        }
    }

    let tree = tree.ok_or_else(|| GitError::state("commit missing tree header"))?;
    Ok(CommitData {
        tree,
        parents,
        author_name: author.0,
        author_email: author.1,
        author_time: author.2,
        author_tz: author.3,
        committer_name: committer.0,
        committer_email: committer.1,
        committer_time: committer.2,
        committer_tz: committer.3,
        message,
    })
}

/// Encodes a [`CommitData`] into canonical Git `commit` payload bytes.
pub fn encode_commit(c: &CommitData) -> Vec<u8> {
    let mut out = String::new();
    out.push_str("tree ");
    out.push_str(&c.tree.to_hex());
    out.push('\n');
    for parent in &c.parents {
        out.push_str("parent ");
        out.push_str(&parent.to_hex());
        out.push('\n');
    }
    let clean = |s: &str| s.replace(['\n', '\r', '<', '>'], " ");
    out.push_str(&format!(
        "author {} <{}> {} {}\n",
        clean(&c.author_name),
        clean(&c.author_email),
        c.author_time,
        c.author_tz
    ));
    out.push_str(&format!(
        "committer {} <{}> {} {}\n",
        clean(&c.committer_name),
        clean(&c.committer_email),
        c.committer_time,
        c.committer_tz
    ));
    out.push('\n');
    out.push_str(&c.message);
    out.into_bytes()
}

/// Extracts the `object <oid>` target of an annotated `tag` object, if present.
pub fn parse_tag_target(data: &[u8]) -> Option<Oid> {
    let text = String::from_utf8_lossy(data);
    for line in text.lines() {
        if line.is_empty() {
            break;
        }
        if let Some(hex) = line.strip_prefix("object ") {
            return Oid::from_hex(hex).ok();
        }
    }
    None
}

fn parse_ident(ident: &str) -> (String, String, i64, String) {
    let Some(lt) = ident.find('<') else {
        return (ident.trim().to_string(), String::new(), 0, "+0000".to_string());
    };
    let Some(gt_rel) = ident.get(lt + 1..).and_then(|s| s.find('>')) else {
        return (ident.trim().to_string(), String::new(), 0, "+0000".to_string());
    };
    let gt = lt + 1 + gt_rel;
    let name = ident.get(..lt).unwrap_or("").trim().to_string();
    let email = ident.get(lt + 1..gt).unwrap_or("").trim().to_string();
    let rest = ident.get(gt + 1..).unwrap_or("").trim();
    let mut parts = rest.split_whitespace();
    let ts = parts.next().and_then(|s| s.parse::<i64>().ok()).unwrap_or(0);
    let tz = parts.next().unwrap_or("+0000").to_string();
    (name, email, ts, tz)
}
