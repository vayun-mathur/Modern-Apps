//! Git packfile v2 writer and reachable object graph collector.

use std::collections::{HashSet, VecDeque};
use std::io::Write;

use flate2::write::ZlibEncoder;
use flate2::Compression;

use crate::error::{GitError, GitResult};
use crate::object::{parse_commit, parse_tag_target, parse_tree, GitObject, ObjectKind};
use crate::oid::{sha1_bytes, Oid};
use crate::store::RepoStore;

/// Encodes `objects` into a valid Git packfile v2 stream with trailing SHA-1 checksum.
pub fn build_pack(objects: &[GitObject]) -> GitResult<Vec<u8>> {
    let count =
        u32::try_from(objects.len()).map_err(|_| GitError::state("too many objects for pack"))?;
    let mut out = Vec::new();
    out.extend_from_slice(b"PACK");
    out.extend_from_slice(&2u32.to_be_bytes());
    out.extend_from_slice(&count.to_be_bytes());

    for obj in objects {
        write_entry_header(&mut out, obj.kind.pack_type_id(), obj.data.len() as u64);
        let mut enc = ZlibEncoder::new(Vec::new(), Compression::default());
        enc.write_all(&obj.data)?;
        let compressed = enc.finish()?;
        out.extend_from_slice(&compressed);
    }

    let checksum = sha1_bytes(&out);
    out.extend_from_slice(checksum.as_bytes());
    Ok(out)
}

fn write_entry_header(out: &mut Vec<u8>, kind_id: u8, mut size: u64) {
    let mut byte = ((kind_id & 0x07) << 4) | ((size & 0x0f) as u8);
    size >>= 4;
    while size > 0 {
        out.push(byte | 0x80);
        byte = (size & 0x7f) as u8;
        size >>= 7;
    }
    out.push(byte);
}

/// Collects all objects reachable from `wants` that are not reachable from `excludes`.
///
/// Any OID in `excludes` that does not exist in `store` is silently ignored (common during
/// `push` when the remote advertises unrelated branches not present locally).
pub fn collect_reachable_objects(
    store: &RepoStore,
    wants: &[Oid],
    excludes: &[Oid],
) -> GitResult<Vec<(Oid, GitObject)>> {
    let mut excluded_oids = HashSet::new();
    let mut ex_queue: VecDeque<Oid> = VecDeque::new();
    for &oid in excludes {
        if !oid.is_zero() && store.has_object(oid) && excluded_oids.insert(oid) {
            ex_queue.push_back(oid);
        }
    }
    while let Some(oid) = ex_queue.pop_front() {
        let Ok(obj) = store.read_object(oid) else { continue };
        enqueue_children(&obj, &mut excluded_oids, &mut ex_queue)?;
    }

    let mut visited = excluded_oids;
    let mut queue: VecDeque<Oid> = VecDeque::new();
    let mut result = Vec::new();
    for &oid in wants {
        if !oid.is_zero() && visited.insert(oid) {
            queue.push_back(oid);
        }
    }

    while let Some(oid) = queue.pop_front() {
        let obj = store.read_object(oid)?;
        enqueue_children(&obj, &mut visited, &mut queue)?;
        result.push((oid, obj));
    }

    Ok(result)
}

fn enqueue_children(
    obj: &GitObject,
    visited: &mut HashSet<Oid>,
    queue: &mut VecDeque<Oid>,
) -> GitResult<()> {
    match obj.kind {
        ObjectKind::Commit => {
            let commit = parse_commit(&obj.data)?;
            if visited.insert(commit.tree) {
                queue.push_back(commit.tree);
            }
            for parent in commit.parents {
                if visited.insert(parent) {
                    queue.push_back(parent);
                }
            }
        }
        ObjectKind::Tree => {
            let entries = parse_tree(&obj.data)?;
            for entry in entries {
                if visited.insert(entry.oid) {
                    queue.push_back(entry.oid);
                }
            }
        }
        ObjectKind::Tag => {
            if let Some(target) = parse_tag_target(&obj.data) {
                if visited.insert(target) {
                    queue.push_back(target);
                }
            }
        }
        ObjectKind::Blob => {}
    }
    Ok(())
}
