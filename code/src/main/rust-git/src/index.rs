//! Binary `.git/index` (`DIRC` v2/v3) reader and writer, compatible with real `git` CLI.

use std::collections::BTreeMap;
use std::fs;
use std::path::Path;

use crate::error::{GitError, GitResult};
use crate::oid::{sha1_bytes, Oid};

const DIRC_MAGIC: &[u8; 4] = b"DIRC";

/// One tracked file entry in `.git/index`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct IndexEntry {
    /// Metadata change time seconds.
    pub ctime_s: u32,
    /// Metadata change time nanoseconds.
    pub ctime_ns: u32,
    /// Content modification time seconds.
    pub mtime_s: u32,
    /// Content modification time nanoseconds.
    pub mtime_ns: u32,
    /// Device id.
    pub dev: u32,
    /// Inode number.
    pub ino: u32,
    /// Git file mode (`0o100644`, `0o100755`, or `0o120000`).
    pub mode: u32,
    /// Owner user id.
    pub uid: u32,
    /// Owner group id.
    pub gid: u32,
    /// On-disk file size truncated to 32 bits.
    pub file_size: u32,
    /// Blob [`Oid`] recorded in the index.
    pub oid: Oid,
    /// Stage (0 = normal, 1..=3 = merge conflict stages).
    pub stage: u8,
    /// Repository-relative `/`-separated path.
    pub path: String,
}

impl IndexEntry {
    /// Builds an [`IndexEntry`] from live filesystem metadata at `abs_path`.
    pub fn from_file(rel_path: String, abs_path: &Path, oid: Oid) -> GitResult<Self> {
        let meta = fs::symlink_metadata(abs_path)?;
        let (ctime_s, ctime_ns, mtime_s, mtime_ns, dev, ino, uid, gid, mode, file_size) =
            extract_stat(&meta);
        Ok(Self {
            ctime_s,
            ctime_ns,
            mtime_s,
            mtime_ns,
            dev,
            ino,
            mode,
            uid,
            gid,
            file_size,
            oid,
            stage: 0,
            path: rel_path,
        })
    }

    /// Builds a minimal [`IndexEntry`] from a tree entry (when resetting/unstaging to `HEAD`).
    pub fn from_tree(rel_path: String, mode: u32, oid: Oid) -> Self {
        Self {
            ctime_s: 0,
            ctime_ns: 0,
            mtime_s: 0,
            mtime_ns: 0,
            dev: 0,
            ino: 0,
            mode,
            uid: 0,
            gid: 0,
            file_size: 0,
            oid,
            stage: 0,
            path: rel_path,
        }
    }
}

/// In-memory representation of `.git/index` keyed by relative path (stage 0).
#[derive(Debug, Clone, Default)]
pub struct GitIndex {
    /// Tracked entries sorted by repository-relative path bytes.
    pub entries: BTreeMap<String, IndexEntry>,
}

impl GitIndex {
    /// Reads `.git/index` from `path`, returning an empty index if absent.
    pub fn load(path: &Path) -> GitResult<Self> {
        if !path.is_file() {
            return Ok(Self::default());
        }
        let raw = fs::read(path)?;
        if raw.is_empty() {
            return Ok(Self::default());
        }
        Self::parse(&raw)
    }

    /// Parses a binary `DIRC` v2/v3 index buffer, verifying the trailing SHA-1 checksum.
    pub fn parse(raw: &[u8]) -> GitResult<Self> {
        if raw.len() < 12 + 20 {
            return Err(GitError::state("git index file too short"));
        }
        if raw.get(..4) != Some(DIRC_MAGIC.as_slice()) {
            return Err(GitError::state("invalid git index magic"));
        }
        let version = read_be_u32(raw, 4)?;
        if version != 2 && version != 3 {
            return Err(GitError::state(format!("unsupported git index version: {version}")));
        }
        let count = read_be_u32(raw, 8)? as usize;

        // Verify SHA-1 trailer over all bytes preceding the final 20 bytes.
        let body_end = raw.len() - 20;
        let body = raw.get(..body_end).ok_or_else(|| GitError::state("index body slice"))?;
        let trailer = raw.get(body_end..).ok_or_else(|| GitError::state("index trailer slice"))?;
        let expected = Oid::from_slice(trailer)?;
        let actual = sha1_bytes(body);
        if actual != expected {
            return Err(GitError::state("git index checksum mismatch"));
        }

        // Each DIRC v2/v3 entry is padded to an 8-byte boundary (at least 64 bytes).
        let max_entries = body_end.saturating_sub(12) / 64;
        if count > max_entries {
            return Err(GitError::state(format!(
                "git index entry count {count} exceeds bounds for {body_end}-byte body"
            )));
        }

        let mut entries = BTreeMap::new();
        let mut pos = 12usize;
        for _ in 0..count {
            let entry_start = pos;
            let header_end =
                pos.checked_add(62).ok_or_else(|| GitError::state("git index offset overflow"))?;
            if header_end > body_end {
                return Err(GitError::state("truncated git index entry"));
            }
            let ctime_s = read_be_u32(body, pos)?;
            let ctime_ns = read_be_u32(body, pos + 4)?;
            let mtime_s = read_be_u32(body, pos + 8)?;
            let mtime_ns = read_be_u32(body, pos + 12)?;
            let dev = read_be_u32(body, pos + 16)?;
            let ino = read_be_u32(body, pos + 20)?;
            let mode = read_be_u32(body, pos + 24)?;
            let uid = read_be_u32(body, pos + 28)?;
            let gid = read_be_u32(body, pos + 32)?;
            let file_size = read_be_u32(body, pos + 36)?;
            let oid = Oid::from_slice(
                body.get(pos + 40..pos + 60)
                    .ok_or_else(|| GitError::state("index entry OID slice"))?,
            )?;
            let flags = read_be_u16(body, pos + 60)?;
            let stage = ((flags >> 12) & 0x03) as u8;
            let extended = version >= 3 && (flags & 0x4000 != 0);
            pos = header_end;
            if extended {
                let ext_end = pos
                    .checked_add(2)
                    .ok_or_else(|| GitError::state("git index extended flags overflow"))?;
                if ext_end > body_end {
                    return Err(GitError::state("truncated v3 extended flags"));
                }
                pos = ext_end;
            }
            let rest = body.get(pos..).ok_or_else(|| GitError::state("index entry path slice"))?;
            let nul = rest
                .iter()
                .position(|&b| b == 0)
                .ok_or_else(|| GitError::state("index entry missing NUL terminator"))?;
            let path = String::from_utf8_lossy(
                rest.get(..nul).ok_or_else(|| GitError::state("index path bytes"))?,
            )
            .into_owned();
            pos = pos
                .checked_add(nul + 1)
                .ok_or_else(|| GitError::state("git index path end overflow"))?;
            // Pad entry length (from entry_start) up to an 8-byte boundary.
            let entry_len = pos - entry_start;
            let rem = entry_len % 8;
            if rem != 0 {
                pos = pos
                    .checked_add(8 - rem)
                    .ok_or_else(|| GitError::state("git index padding overflow"))?;
                if pos > body_end {
                    return Err(GitError::state("truncated git index entry padding"));
                }
            }
            if stage == 0 || !entries.contains_key(&path) {
                let _ = entries.insert(
                    path.clone(),
                    IndexEntry {
                        ctime_s,
                        ctime_ns,
                        mtime_s,
                        mtime_ns,
                        dev,
                        ino,
                        mode,
                        uid,
                        gid,
                        file_size,
                        oid,
                        stage,
                        path,
                    },
                );
            }
        }
        Ok(Self { entries })
    }

    /// Encodes the index in canonical `DIRC` v2 binary format with trailing SHA-1 checksum.
    pub fn encode(&self) -> GitResult<Vec<u8>> {
        let count = u32::try_from(self.entries.len())
            .map_err(|_| GitError::state("too many index entries"))?;
        let mut out = Vec::with_capacity(12 + self.entries.len() * 80 + 20);
        out.extend_from_slice(DIRC_MAGIC);
        out.extend_from_slice(&2u32.to_be_bytes());
        out.extend_from_slice(&count.to_be_bytes());

        // BTreeMap<String, _> is sorted by UTF-8 byte order, matching Git's index sort order.
        for entry in self.entries.values() {
            let entry_start = out.len();
            out.extend_from_slice(&entry.ctime_s.to_be_bytes());
            out.extend_from_slice(&entry.ctime_ns.to_be_bytes());
            out.extend_from_slice(&entry.mtime_s.to_be_bytes());
            out.extend_from_slice(&entry.mtime_ns.to_be_bytes());
            out.extend_from_slice(&entry.dev.to_be_bytes());
            out.extend_from_slice(&entry.ino.to_be_bytes());
            out.extend_from_slice(&entry.mode.to_be_bytes());
            out.extend_from_slice(&entry.uid.to_be_bytes());
            out.extend_from_slice(&entry.gid.to_be_bytes());
            out.extend_from_slice(&entry.file_size.to_be_bytes());
            out.extend_from_slice(entry.oid.as_bytes());
            let name_bytes = entry.path.as_bytes();
            let name_len = (name_bytes.len().min(0x0fff)) as u16;
            let flags = (u16::from(entry.stage & 0x03) << 12) | name_len;
            out.extend_from_slice(&flags.to_be_bytes());
            out.extend_from_slice(name_bytes);
            out.push(0);
            let entry_len = out.len() - entry_start;
            let rem = entry_len % 8;
            if rem != 0 {
                out.resize(out.len() + (8 - rem), 0);
            }
        }

        let checksum = sha1_bytes(&out);
        out.extend_from_slice(checksum.as_bytes());
        Ok(out)
    }

    /// Saves the index atomically to `path`.
    pub fn save(&self, path: &Path) -> GitResult<()> {
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)?;
        }
        let encoded = self.encode()?;
        let tmp = path.with_file_name("index.lock.tmp");
        fs::write(&tmp, &encoded)?;
        fs::rename(&tmp, path)?;
        Ok(())
    }

    /// Returns a `path -> (mode, oid)` view suitable for tree building and diffing.
    pub fn to_tree_map(&self) -> BTreeMap<String, (u32, Oid)> {
        self.entries.iter().map(|(k, v)| (k.clone(), (v.mode, v.oid))).collect()
    }
}

fn read_be_u16(buf: &[u8], offset: usize) -> GitResult<u16> {
    let end = offset.checked_add(2).ok_or_else(|| GitError::state("u16 offset overflow"))?;
    let slice =
        buf.get(offset..end).ok_or_else(|| GitError::state("unexpected EOF reading u16"))?;
    let arr: [u8; 2] = slice.try_into().map_err(|_| GitError::state("u16 slice"))?;
    Ok(u16::from_be_bytes(arr))
}

fn read_be_u32(buf: &[u8], offset: usize) -> GitResult<u32> {
    let end = offset.checked_add(4).ok_or_else(|| GitError::state("u32 offset overflow"))?;
    let slice =
        buf.get(offset..end).ok_or_else(|| GitError::state("unexpected EOF reading u32"))?;
    let arr: [u8; 4] = slice.try_into().map_err(|_| GitError::state("u32 slice"))?;
    Ok(u32::from_be_bytes(arr))
}

#[cfg(unix)]
fn extract_stat(meta: &fs::Metadata) -> (u32, u32, u32, u32, u32, u32, u32, u32, u32, u32) {
    use std::os::unix::fs::MetadataExt;
    let mode = if meta.file_type().is_symlink() {
        0o120000
    } else if meta.mode() & 0o111 != 0 {
        0o100755
    } else {
        0o100644
    };
    (
        meta.ctime() as u32,
        meta.ctime_nsec() as u32,
        meta.mtime() as u32,
        meta.mtime_nsec() as u32,
        meta.dev() as u32,
        meta.ino() as u32,
        meta.uid(),
        meta.gid(),
        mode,
        meta.size() as u32,
    )
}

#[cfg(not(unix))]
fn extract_stat(meta: &fs::Metadata) -> (u32, u32, u32, u32, u32, u32, u32, u32, u32, u32) {
    let mode = if meta.file_type().is_symlink() { 0o120000 } else { 0o100644 };
    (0, 0, 0, 0, 0, 0, 0, 0, mode, meta.len() as u32)
}
