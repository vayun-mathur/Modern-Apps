//! Deterministic mutation fuzz harness and security regression suite for `code_git` parsers.
//!
//! Exposes `libFuzzer`/`cargo-fuzz`-ready entry points ([`fuzz_one`], [`fuzz_one_pack`],
//! [`fuzz_one_loose_object`], [`fuzz_one_index`], [`fuzz_one_config`], [`fuzz_one_ignore`])
//! covering packfiles (v2, `OFS_DELTA`, `REF_DELTA`, `.idx`), loose objects, `DIRC` v2/v3
//! indexes, `.git/config`, `.gitignore`, and Smart HTTP pkt-lines.

#![forbid(unsafe_code)]

use std::collections::BTreeMap;
use std::io::Write;
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};
use std::{env, fs};

use code_git::config::GitConfig;
use code_git::error::{GitError, GitResult};
use code_git::ignore::{glob_match, IgnoreStack};
use code_git::index::{GitIndex, IndexEntry};
use code_git::object::{
    encode_tree, parse_commit, parse_tag_target, parse_tree, GitObject, ObjectKind, TreeEntry,
};
use code_git::oid::{sha1_bytes, Oid};
use code_git::pack_read::{
    apply_delta, read_pack_object_at, unpack_pack_stream, PackIdx, MAX_OBJECT_SIZE,
};
use code_git::pktline::{self, encode_pkt_line, FLUSH_PKT};
use code_git::store::{decode_loose_object, RepoStore};
use flate2::write::ZlibEncoder;
use flate2::Compression;

const DEFAULT_FUZZ_ITERS: usize = 3_000;
const MAX_FUZZ_INPUT: usize = 16 * 1024;
const U8_EDGE: [u8; 10] = [0x00, 0x01, 0x7f, 0x80, 0xfe, 0xff, b' ', b'/', b'"', b'['];
const U32_EDGE: [u32; 5] = [0, 1, 0x7fff_ffff, 0x8000_0000, u32::MAX];
static TMP_COUNTER: AtomicU64 = AtomicU64::new(1);

type FuzzTarget = fn(&[u8]);

fn no_obj(_: Oid) -> GitResult<GitObject> {
    Err(GitError::state("missing"))
}

/// Top-level `libFuzzer`-ready fuzz entry point dispatching across all `code_git` parsers.
pub fn fuzz_one(data: &[u8]) {
    let Some((&selector, rest)) = data.split_first() else { return };
    match selector % 6 {
        0 => fuzz_one_pack(rest),
        1 => fuzz_one_loose_object(rest),
        2 => fuzz_one_index(rest),
        3 => fuzz_one_config(rest),
        4 => fuzz_one_ignore(rest),
        _ => fuzz_one_pktline(rest),
    }
}

/// Fuzzes the v2 packfile reader, delta applier, and pack index (`.idx`) parser.
pub fn fuzz_one_pack(data: &[u8]) {
    let _ = unpack_pack_stream(data, &no_obj);
    if data.len() >= 12 {
        let _ = read_pack_object_at(data, 12, &no_obj);
    }
    if let Ok(idx) = PackIdx::parse(data.to_vec()) {
        let _ = idx.lookup(Oid::ZERO);
        if let Some(oid) = data.get(..20).and_then(|s| Oid::from_slice(s).ok()) {
            let _ = idx.lookup(oid);
        }
    }
    if let Some(&split) = data.first() {
        let mid = usize::from(split).min(data.len());
        if let (Some(base), Some(delta)) = (data.get(1..mid), data.get(mid..)) {
            let _ = apply_delta(base, delta);
        }
    }
}

/// Fuzzes the zlib loose object decoder and inner tree/commit/tag object parsers.
pub fn fuzz_one_loose_object(data: &[u8]) {
    if let Ok(obj) = decode_loose_object(data) {
        let _ = (obj.oid(), parse_tree(&obj.data), parse_commit(&obj.data));
        let _ = parse_tag_target(&obj.data);
    }
    let _ = (parse_tree(data), parse_commit(data), parse_tag_target(data));
}

/// Fuzzes the binary `DIRC` v2/v3 `.git/index` parser and round-trip encoder.
pub fn fuzz_one_index(data: &[u8]) {
    if let Ok(index) = GitIndex::parse(data) {
        let _ = (index.to_tree_map(), index.encode());
    }
}

/// Fuzzes the `.git/config` INI parser, accessors, and serializer.
pub fn fuzz_one_config(data: &[u8]) {
    let cfg = GitConfig::parse(&String::from_utf8_lossy(data));
    let _ = (cfg.is_bare(), cfg.remote_url("origin"), cfg.branch_remote("main"));
    let _ = (cfg.branch_merge("main"), cfg.to_ini());
}

/// Fuzzes the `.gitignore` rule parser and iterative glob matcher.
pub fn fuzz_one_ignore(data: &[u8]) {
    let text = String::from_utf8_lossy(data);
    let mut stack = IgnoreStack::default();
    stack.push_rules("", &text);
    let _ = (stack.is_ignored("src/main.rs", false), stack.is_ignored("build", true));
    let _ = stack.is_ignored("a/b/c/keep.log", false);
    if let Some(first_line) = text.lines().next() {
        let pat: String = first_line.chars().take(128).collect();
        let _ = (glob_match(&pat, "a/b/c/test_01.txt"), glob_match(&pat, "foo/bar/"));
    }
}

fn fuzz_one_pktline(data: &[u8]) {
    let _ = pktline::read_one_pkt(data, 0);
    let _ = pktline::parse_ref_advertisement(data, "git-upload-pack");
    for sb in [true, false] {
        let _ = pktline::extract_pack_from_upload_response(data, sb);
        let _ = pktline::parse_receive_pack_status(data, sb);
    }
}

struct Prng(u64);

impl Prng {
    fn next_u64(&mut self) -> u64 {
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.0 = x;
        x
    }

    fn below(&mut self, bound: usize) -> usize {
        if bound == 0 {
            0
        } else {
            (self.next_u64() as usize) % bound
        }
    }

    fn mutate(&mut self, seed: &[u8], re_seal: bool) -> Vec<u8> {
        let mut buf = seed.to_vec();
        for _ in 0..(1 + self.below(4)) {
            let n = buf.len();
            match self.below(7) {
                0 if n > 0 => {
                    let (i, bit) = (self.below(n), 1u8 << (self.next_u64() % 8));
                    if let Some(b) = buf.get_mut(i) {
                        *b ^= bit;
                    }
                }
                1 if n > 0 => {
                    let i = self.below(n);
                    let v = U8_EDGE.get(self.below(U8_EDGE.len())).copied().unwrap_or(0);
                    if let Some(b) = buf.get_mut(i) {
                        *b = v;
                    }
                }
                2 if n >= 4 => {
                    let i = self.below(n - 3);
                    let v = U32_EDGE.get(self.below(U32_EDGE.len())).copied().unwrap_or(0);
                    if let Some(s) = buf.get_mut(i..i + 4) {
                        s.copy_from_slice(&v.to_be_bytes());
                    }
                }
                3 if n < MAX_FUZZ_INPUT => {
                    let (p, b) = (self.below(n + 1), (self.next_u64() & 0xff) as u8);
                    buf.insert(p, b);
                }
                4 if n > 0 => {
                    let _ = buf.remove(self.below(n));
                }
                5 if n > 2 => buf.truncate(self.below(n)),
                _ if n > 0 && n < MAX_FUZZ_INPUT => {
                    let src = self.below(n);
                    let len = (1 + self.below(16)).min(n - src);
                    let chunk = buf.get(src..src + len).unwrap_or(&[]).to_vec();
                    let dst = self.below(n + 1);
                    let _ = buf.splice(dst..dst, chunk);
                    buf.truncate(MAX_FUZZ_INPUT);
                }
                _ => {}
            }
        }
        if re_seal && buf.len() >= 32 {
            let end = buf.len() - 20;
            let sha = sha1_bytes(buf.get(..end).unwrap_or(&[]));
            if let Some(tail) = buf.get_mut(end..) {
                tail.copy_from_slice(sha.as_bytes());
            }
        }
        buf
    }
}

fn fuzz_iters() -> usize {
    env::var("FUZZ_ITERS")
        .ok()
        .and_then(|s| s.parse().ok())
        .filter(|&n| n > 0)
        .unwrap_or(DEFAULT_FUZZ_ITERS)
}

fn zcomp(data: &[u8]) -> Vec<u8> {
    let mut enc = ZlibEncoder::new(Vec::new(), Compression::fast());
    let _ = enc.write_all(data);
    enc.finish().unwrap_or_default()
}

fn pack_hdr(count: u32) -> Vec<u8> {
    [b"PACK\x00\x00\x00\x02".as_slice(), &count.to_be_bytes()].concat()
}

fn seal_sha1(mut body: Vec<u8>) -> Vec<u8> {
    body.extend_from_slice(sha1_bytes(&body).as_bytes());
    body
}

fn write_entry_hdr(out: &mut Vec<u8>, obj_type: u8, mut size: u64) {
    let mut b = ((obj_type & 0x07) << 4) | ((size & 0x0f) as u8);
    size >>= 4;
    while size > 0 {
        out.push(b | 0x80);
        b = (size & 0x7f) as u8;
        size >>= 7;
    }
    out.push(b);
}

fn push_pack_obj(out: &mut Vec<u8>, obj_type: u8, size: u64, compressed: &[u8]) {
    write_entry_hdr(out, obj_type, size);
    out.extend_from_slice(compressed);
}

fn write_ofs_varint(out: &mut Vec<u8>, mut neg: u64) {
    let mut rev = vec![(neg & 0x7f) as u8];
    neg >>= 7;
    while neg > 0 {
        neg -= 1;
        rev.push(0x80 | ((neg & 0x7f) as u8));
        neg >>= 7;
    }
    out.extend(rev.into_iter().rev());
}

fn write_delta_varint(out: &mut Vec<u8>, mut v: usize) {
    while v > 0x7f {
        out.push((v as u8) | 0x80);
        v >>= 7;
    }
    out.push(v as u8);
}

fn build_pack_idx_seed(oid: Oid, offset: u32) -> Vec<u8> {
    let mut out = vec![0xff, b't', b'O', b'c', 0, 0, 0, 2];
    let first = usize::from(oid.as_bytes().first().copied().unwrap_or(0));
    for i in 0..256usize {
        out.extend_from_slice(&u32::from(i >= first).to_be_bytes());
    }
    let tail = [oid.as_bytes().as_slice(), &[0; 4], &offset.to_be_bytes(), Oid::ZERO.as_bytes()];
    out.extend_from_slice(&tail.concat());
    seal_sha1(out)
}

fn build_pack_seeds() -> (Vec<Vec<u8>>, Oid) {
    let blob = GitObject {
        kind: ObjectKind::Blob,
        data: b"hello world line 1\nhello world line 2\n".to_vec(),
    };
    let blob_oid = blob.oid();
    let tree_data =
        encode_tree(&[TreeEntry { mode: 0o100644, name: "a.txt".into(), oid: blob_oid }]);
    let tree = GitObject { kind: ObjectKind::Tree, data: tree_data };
    let toid = tree.oid();
    let cdata = format!("tree {toid}\nauthor A <a@b> 1 +0000\ncommitter A <a@b> 1 +0000\n\nseed\n");
    let commit = GitObject { kind: ObjectKind::Commit, data: cdata.into_bytes() };

    let mut delta = Vec::new();
    write_delta_varint(&mut delta, blob.data.len());
    write_delta_varint(&mut delta, 28);
    delta.extend_from_slice(&[0x90, 19, 9]);
    delta.extend_from_slice(b"modified\n");
    let z_delta = zcomp(&delta);

    let mut valid = pack_hdr(5);
    let blob_off = valid.len();
    for obj in [&blob, &tree, &commit] {
        let (t, sz) = (obj.kind.pack_type_id(), obj.data.len() as u64);
        push_pack_obj(&mut valid, t, sz, &zcomp(&obj.data));
    }
    let ofs_pos = valid.len();
    write_entry_hdr(&mut valid, 6, delta.len() as u64);
    write_ofs_varint(&mut valid, (ofs_pos - blob_off) as u64);
    valid.extend_from_slice(&z_delta);
    write_entry_hdr(&mut valid, 7, delta.len() as u64);
    valid.extend_from_slice(blob_oid.as_bytes());
    valid.extend_from_slice(&z_delta);

    let mut ofs_cycle = pack_hdr(1);
    write_entry_hdr(&mut ofs_cycle, 6, 2);
    ofs_cycle.push(0);
    ofs_cycle.extend_from_slice(&zcomp(&[0, 0]));

    let mut z_bomb = pack_hdr(1);
    push_pack_obj(&mut z_bomb, 3, 4, &zcomp(&vec![0u8; 256 * 1024]));
    let idx = build_pack_idx_seed(blob_oid, 12);
    (vec![seal_sha1(valid), idx, seal_sha1(ofs_cycle), seal_sha1(z_bomb)], blob_oid)
}

fn build_loose_seeds(oid: Oid) -> Vec<Vec<u8>> {
    let loose = |k: &str, b: &[u8]| zcomp(&[format!("{k} {}\0", b.len()).as_bytes(), b].concat());
    let tree = encode_tree(&[TreeEntry { mode: 0o100644, name: "f".into(), oid }]);
    let c =
        format!("tree {oid}\nparent {oid}\nauthor A <a@b> 1 +0000\ncommitter A <a@b> 1 +0000\n\n");
    let tag = format!("object {oid}\ntype commit\ntag v1\n\nannotated\n");
    vec![
        loose("blob", b"hello world\n"),
        loose("tree", &tree),
        loose("commit", c.as_bytes()),
        loose("tag", tag.as_bytes()),
        zcomp(&[b"blob 2147483648\0".as_slice(), &[0u8; 64]].concat()),
    ]
}

fn build_dirc_seeds(oid: Oid) -> Vec<Vec<u8>> {
    let entries: BTreeMap<_, _> = [("README.md", 0o100644), ("src/a.rs", 0o100755)]
        .into_iter()
        .map(|(p, m)| (p.to_string(), IndexEntry::from_tree(p.into(), m, oid)))
        .collect();
    let v2 = GitIndex { entries }.encode().unwrap_or_default();
    let v3 = [
        b"DIRC\x00\x00\x00\x03\x00\x00\x00\x01".as_slice(),
        &[0u8; 40],
        oid.as_bytes(),
        &(0x4000u16 | 5).to_be_bytes(),
        &[0, 0, b'a', b'.', b't', b'x', b't', 0, 0, 0],
    ]
    .concat();
    vec![v2, seal_sha1(v3)]
}

fn build_pktline_seeds() -> Vec<Vec<u8>> {
    let pkt = |p: &[u8]| encode_pkt_line(p).unwrap_or_default();
    vec![
        [
            pkt(b"# service=git-upload-pack\n"),
            FLUSH_PKT.to_vec(),
            pkt(b"1111111111111111111111111111111111111111 refs/heads/main\0side-band-64k symref=HEAD:refs/heads/main\n"),
            FLUSH_PKT.to_vec(),
        ].concat(),
        [pkt(b"NAK\n"), pkt(b"\x01PACK\x00\x00\x00\x02"), pkt(b"\x02ok\n"), FLUSH_PKT.to_vec()].concat(),
        [pkt(b"unpack ok\n"), pkt(b"ok refs/heads/main\n"), FLUSH_PKT.to_vec()].concat(),
    ]
}

#[test]
fn fuzz_all_git_parsers_seeded_mutations() -> Result<(), Box<dyn std::error::Error>> {
    let (pack_seeds, blob_oid) = build_pack_seeds();
    let valid_pack = pack_seeds.first().ok_or("missing seed pack")?;
    assert_eq!(unpack_pack_stream(valid_pack, &no_obj)?.len(), 4);

    let loose_seeds = build_loose_seeds(blob_oid);
    let index_seeds = build_dirc_seeds(blob_oid);
    let config_seeds = vec![
        b"[core]\n\tbare = false\n[remote \"origin\"]\n\turl = \"https://ex.invalid/a\\nb.git\" # c\n[branch \"feat/\\\"q\\\"\"]\n\tremote = origin\n[user.old]\n\tname = Bob ; semi\n".to_vec(),
    ];
    let ignore_seeds = vec![
        b"# comment\n*.log\n!keep.log\nbuild/\n**/tmp/*.o\n[a-z][!0-9]?.txt\n\\#hash\n\\!bang\nspace\\ \n".to_vec(),
    ];
    let pkt_seeds = build_pktline_seeds();
    let targets: [(&[Vec<u8>], FuzzTarget); 6] = [
        (&pack_seeds, fuzz_one_pack),
        (&loose_seeds, fuzz_one_loose_object),
        (&index_seeds, fuzz_one_index),
        (&config_seeds, fuzz_one_config),
        (&ignore_seeds, fuzz_one_ignore),
        (&pkt_seeds, fuzz_one_pktline),
    ];

    let mut rng = Prng(0x5EED_6170_F022_0005);
    for i in 0..fuzz_iters() {
        let sel = i % targets.len();
        if let Some(&(seeds, target)) = targets.get(sel) {
            let seed = seeds.get(rng.below(seeds.len())).map(Vec::as_slice).unwrap_or(&[]);
            let mutated = rng.mutate(seed, (i % 2 == 0) && (sel == 0 || sel == 2));
            target(&mutated);
            let mut combined = Vec::with_capacity(mutated.len() + 1);
            combined.push(sel as u8);
            combined.extend_from_slice(&mutated);
            fuzz_one(&combined);
        }
    }
    Ok(())
}

#[test]
fn regression_pack_oom_count_and_zlib_bombs_rejected() {
    assert!(unpack_pack_stream(&seal_sha1(pack_hdr(u32::MAX)), &no_obj).is_err());

    let mut huge = pack_hdr(1);
    push_pack_obj(&mut huge, 3, (MAX_OBJECT_SIZE as u64) + 1, &zcomp(b"tiny"));
    assert!(unpack_pack_stream(&seal_sha1(huge), &no_obj).is_err());

    let mut bomb = pack_hdr(1);
    push_pack_obj(&mut bomb, 3, 16, &zcomp(&vec![0u8; 2 * 1024 * 1024]));
    assert!(unpack_pack_stream(&seal_sha1(bomb), &no_obj).is_err());
}

#[test]
fn regression_delta_bomb_and_huge_target_size_rejected() {
    let base = vec![b'A'; 0x10000];
    let mut d_huge = Vec::new();
    write_delta_varint(&mut d_huge, base.len());
    write_delta_varint(&mut d_huge, MAX_OBJECT_SIZE + 1);
    assert!(apply_delta(&base, &d_huge).is_err());

    let mut d_bomb = Vec::new();
    write_delta_varint(&mut d_bomb, base.len());
    write_delta_varint(&mut d_bomb, 1024);
    d_bomb.resize(d_bomb.len() + 1_000, 0x80);
    assert!(apply_delta(&base, &d_bomb).is_err());
}

#[test]
fn regression_delta_cycles_and_deep_chains_rejected() -> Result<(), Box<dyn std::error::Error>> {
    let noop = [1u8, 1, 0x90, 1];
    let z_noop = zcomp(&noop);
    let mut zero_ofs = pack_hdr(1);
    write_entry_hdr(&mut zero_ofs, 6, noop.len() as u64);
    zero_ofs.push(0);
    zero_ofs.extend_from_slice(&z_noop);
    let zero_pack = seal_sha1(zero_ofs);
    assert!(unpack_pack_stream(&zero_pack, &no_obj).is_err());
    assert!(read_pack_object_at(&zero_pack, 12, &no_obj).is_err());

    let mut deep = pack_hdr(141);
    let mut prev = deep.len();
    push_pack_obj(&mut deep, 3, 1, &zcomp(b"x"));
    for _ in 0..140 {
        let cur = deep.len();
        write_entry_hdr(&mut deep, 6, noop.len() as u64);
        write_ofs_varint(&mut deep, (cur - prev) as u64);
        deep.extend_from_slice(&z_noop);
        prev = cur;
    }
    assert!(unpack_pack_stream(&seal_sha1(deep), &no_obj).is_err());

    let n = TMP_COUNTER.fetch_add(1, Ordering::Relaxed);
    let tmp = env::temp_dir().join(format!("code-git-fuzz-cyc-{}-{n}", std::process::id()));
    let pack_dir = tmp.join(".git/objects/pack");
    fs::create_dir_all(&pack_dir)?;
    let _guard = CleanDir(tmp.clone());
    let self_oid = Oid::from_bytes([0x42; 20]);
    let mut cyc = pack_hdr(1);
    write_entry_hdr(&mut cyc, 7, noop.len() as u64);
    cyc.extend_from_slice(self_oid.as_bytes());
    cyc.extend_from_slice(&z_noop);
    fs::write(pack_dir.join("pack-cyc.pack"), seal_sha1(cyc))?;
    fs::write(pack_dir.join("pack-cyc.idx"), build_pack_idx_seed(self_oid, 12))?;
    assert!(RepoStore::open_worktree(&tmp)?.read_object(self_oid).is_err());
    Ok(())
}

#[test]
fn regression_loose_object_zlib_bomb_and_huge_size_rejected() {
    let huge = [format!("blob {}\0", MAX_OBJECT_SIZE + 1).as_bytes(), b"tiny"].concat();
    assert!(decode_loose_object(&zcomp(&huge)).is_err());

    let mut bomb = b"blob 8\0".to_vec();
    bomb.resize(bomb.len() + 2 * 1024 * 1024, 0);
    assert!(decode_loose_object(&zcomp(&bomb)).is_err());
    assert!(decode_loose_object(&zcomp(&vec![b'X'; 2 * 1024 * 1024])).is_err());
}

#[test]
fn regression_dirc_huge_count_idx_overflow_pktline_and_glob() {
    let dirc = [b"DIRC\x00\x00\x00\x02".as_slice(), &u32::MAX.to_be_bytes()].concat();
    assert!(GitIndex::parse(&seal_sha1(dirc)).is_err());

    let oid = Oid::from_bytes([0x11; 20]);
    if let Ok(idx) = PackIdx::parse(build_pack_idx_seed(oid, u32::MAX)) {
        assert_eq!(idx.lookup(oid), None);
    }
    assert!(pktline::read_one_pkt(b"+004", 0).is_err());
    let p = "**/a*/*/*/*/*/*/*/*/*/*/z";
    assert!(!glob_match(p, "a/b/c/d/e/f/g/h/i/j/k/l/m/n/o/p/q/r/s/t/nope"));
}

struct CleanDir(PathBuf);
impl Drop for CleanDir {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}
