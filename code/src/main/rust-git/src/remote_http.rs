//! Git Smart HTTP Protocol v1 (`clone`, `pull`, `push`) and top-level remote dispatchers.

use std::path::Path;

use crate::config::GitConfig;
use crate::error::{GitError, GitResult};
use crate::http_transport::{basic_auth_header, HttpTransport};
use crate::merge::{checkout_tree_to_worktree, fast_forward_or_merge, is_ancestor};
use crate::object::{parse_commit, GitObject};
use crate::oid::Oid;
use crate::ops::{init, DEFAULT_BRANCH};
use crate::pack_read::unpack_pack_stream;
use crate::pack_write::{build_pack, collect_reachable_objects};
use crate::pktline::{
    encode_pkt_line, extract_pack_from_upload_response, parse_receive_pack_status,
    parse_ref_advertisement, RemoteRefs, FLUSH_PKT,
};
use crate::refs::{current_branch_name, resolve_head_oid, write_head_symbolic, write_ref};
use crate::remote_local::{clone_local, is_http_url, local_remote_path, pull_local, push_local};
use crate::store::RepoStore;

/// Clones `url` (HTTP(S) Smart Protocol v1 or local path/`file://`) into `dest`.
pub fn clone_repo(
    transport: &dyn HttpTransport,
    url: &str,
    dest: &Path,
    username: &str,
    token: &str,
) -> GitResult<()> {
    let trimmed = url.trim();
    if is_http_url(trimmed) {
        clone_http(transport, trimmed, dest, username, token)
    } else {
        let src_path = local_remote_path(trimmed)?;
        clone_local(trimmed, &src_path, dest)
    }
}

/// Pulls from the tracking remote of `dir` (HTTP(S) or local).
pub fn pull_repo(
    transport: &dyn HttpTransport,
    dir: &Path,
    username: &str,
    token: &str,
) -> GitResult<()> {
    let store = RepoStore::open_worktree(dir)?;
    let (remote_name, url) = resolve_remote(&store)?;
    if is_http_url(&url) {
        pull_http(transport, &store, &remote_name, &url, username, token)
    } else {
        let src_path = local_remote_path(&url)?;
        pull_local(&store, &remote_name, &src_path)
    }
}

/// Pushes the active branch of `dir` to its tracking remote (HTTP(S) or local).
pub fn push_repo(
    transport: &dyn HttpTransport,
    dir: &Path,
    username: &str,
    token: &str,
) -> GitResult<()> {
    let store = RepoStore::open_worktree(dir)?;
    let (remote_name, url) = resolve_remote(&store)?;
    if is_http_url(&url) {
        push_http(transport, &store, &remote_name, &url, username, token)
    } else {
        let dst_path = local_remote_path(&url)?;
        push_local(&store, &remote_name, &dst_path)
    }
}

/// Clones a Smart HTTP v1 repository using `transport`.
pub fn clone_http(
    transport: &dyn HttpTransport,
    url: &str,
    dest: &Path,
    username: &str,
    token: &str,
) -> GitResult<()> {
    let base = normalize_http_base(url);
    let adv = fetch_advertisement(transport, &base, "git-upload-pack", username, token)?;

    init(dest, false)?;
    let store = RepoStore::open_worktree(dest)?;
    let mut cfg = GitConfig::load(&store.config_path())?;
    cfg.set_remote("origin", url);

    let (default_branch, head_oid) = pick_remote_default_branch(&adv);
    let target_ref = format!("refs/heads/{default_branch}");
    write_head_symbolic(&store, &target_ref)?;
    cfg.set_branch_tracking(&default_branch, "origin", &target_ref);
    cfg.save(&store.config_path())?;

    let want_oids: Vec<Oid> = adv
        .refs
        .iter()
        .filter(|(k, _)| k.starts_with("refs/heads/") || k.as_str() == "HEAD")
        .map(|(_, &v)| v)
        .filter(|o| !o.is_zero())
        .collect();

    if !want_oids.is_empty() {
        let pack = fetch_pack(transport, &base, &adv, &want_oids, &[], username, token)?;
        let unpacked = unpack_pack_stream(&pack, &|oid| store.read_object(oid))?;
        for (_, obj) in unpacked {
            let _ = store.write_object(obj.kind, &obj.data)?;
        }
        for (name, &oid) in &adv.refs {
            if let Some(short) = name.strip_prefix("refs/heads/") {
                write_ref(&store, &format!("refs/remotes/origin/{short}"), oid)?;
            }
        }
    }

    if let Some(oid) = head_oid {
        write_ref(&store, &target_ref, oid)?;
        let commit = parse_commit(&store.read_object(oid)?.data)?;
        checkout_tree_to_worktree(&store, None, commit.tree)?;
    }
    Ok(())
}

/// Pulls from a Smart HTTP v1 remote into `store`.
pub fn pull_http(
    transport: &dyn HttpTransport,
    store: &RepoStore,
    remote_name: &str,
    url: &str,
    username: &str,
    token: &str,
) -> GitResult<()> {
    let base = normalize_http_base(url);
    let cfg = GitConfig::load(&store.config_path())?;
    let branch = current_branch_name(store)?;
    let merge_ref = cfg.branch_merge(&branch).unwrap_or_else(|| format!("refs/heads/{branch}"));
    let remote_short = merge_ref.strip_prefix("refs/heads/").unwrap_or(&branch);

    let adv = fetch_advertisement(transport, &base, "git-upload-pack", username, token)?;
    let remote_oid = *adv.refs.get(&merge_ref).ok_or_else(|| {
        GitError::state(format!("remote branch '{remote_short}' not found at {url}"))
    })?;

    if !store.has_object(remote_oid) {
        let haves: Vec<Oid> = resolve_head_oid(store)?.into_iter().collect();
        let pack = fetch_pack(transport, &base, &adv, &[remote_oid], &haves, username, token)?;
        let unpacked = unpack_pack_stream(&pack, &|oid| store.read_object(oid))?;
        for (_, obj) in unpacked {
            let _ = store.write_object(obj.kind, &obj.data)?;
        }
    }

    write_ref(store, &format!("refs/remotes/{remote_name}/{remote_short}"), remote_oid)?;
    fast_forward_or_merge(store, &branch, remote_oid)
}

/// Pushes the active branch of `store` to a Smart HTTP v1 remote.
pub fn push_http(
    transport: &dyn HttpTransport,
    store: &RepoStore,
    remote_name: &str,
    url: &str,
    username: &str,
    token: &str,
) -> GitResult<()> {
    let base = normalize_http_base(url);
    let branch = current_branch_name(store)?;
    let local_oid = resolve_head_oid(store)?
        .ok_or_else(|| GitError::state("cannot push unborn branch (no commits yet)"))?;
    let ref_name = format!("refs/heads/{branch}");

    let adv = fetch_advertisement(transport, &base, "git-receive-pack", username, token)?;
    let old_oid = adv.refs.get(&ref_name).copied().unwrap_or(Oid::ZERO);
    if old_oid == local_oid {
        write_ref(store, &format!("refs/remotes/{remote_name}/{branch}"), local_oid)?;
        return Ok(());
    }

    if !old_oid.is_zero()
        && (!store.has_object(old_oid) || !is_ancestor(store, old_oid, local_oid)?)
    {
        return Err(GitError::state(format!("non-fast-forward push rejected for '{branch}'")));
    }

    let remote_oids: Vec<Oid> = adv.refs.values().copied().collect();
    let reachable = collect_reachable_objects(store, &[local_oid], &remote_oids)?;
    let objects: Vec<GitObject> = reachable.into_iter().map(|(_, obj)| obj).collect();
    let pack = build_pack(&objects)?;

    let use_sideband = adv.has_capability("side-band-64k");
    let mut caps = vec!["report-status"];
    if use_sideband {
        caps.push("side-band-64k");
    }
    let cmd_line = format!("{old_oid} {local_oid} {ref_name}\0{}\n", caps.join(" "));
    let mut req_body = encode_pkt_line(cmd_line.as_bytes())?;
    req_body.extend_from_slice(FLUSH_PKT);
    req_body.extend_from_slice(&pack);

    let mut headers = vec![
        ("Content-Type".to_string(), "application/x-git-receive-pack-request".to_string()),
        ("Accept".to_string(), "application/x-git-receive-pack-result".to_string()),
    ];
    if let Some(auth) = basic_auth_header(username, token) {
        headers.push(auth);
    }

    let post_url = format!("{base}/git-receive-pack");
    let resp = transport.post(&post_url, &headers, &req_body)?;
    check_http_status(resp.status, &post_url)?;
    parse_receive_pack_status(&resp.body, use_sideband)?;
    write_ref(store, &format!("refs/remotes/{remote_name}/{branch}"), local_oid)?;
    Ok(())
}

fn fetch_advertisement(
    transport: &dyn HttpTransport,
    base: &str,
    service: &str,
    username: &str,
    token: &str,
) -> GitResult<RemoteRefs> {
    let url = format!("{base}/info/refs?service={service}");
    let mut headers =
        vec![("Accept".to_string(), format!("application/x-{service}-advertisement"))];
    if let Some(auth) = basic_auth_header(username, token) {
        headers.push(auth);
    }
    let resp = transport.get(&url, &headers)?;
    check_http_status(resp.status, &url)?;
    parse_ref_advertisement(&resp.body, service)
}

fn fetch_pack(
    transport: &dyn HttpTransport,
    base: &str,
    adv: &RemoteRefs,
    wants: &[Oid],
    haves: &[Oid],
    username: &str,
    token: &str,
) -> GitResult<Vec<u8>> {
    let use_sideband = adv.has_capability("side-band-64k");
    let mut caps = Vec::new();
    if use_sideband {
        caps.push("side-band-64k");
    }
    if adv.has_capability("ofs-delta") {
        caps.push("ofs-delta");
    }

    let mut unique_wants = Vec::new();
    for &oid in wants {
        if !unique_wants.contains(&oid) {
            unique_wants.push(oid);
        }
    }

    let mut req_body = Vec::new();
    for (idx, oid) in unique_wants.iter().enumerate() {
        let line = if idx == 0 && !caps.is_empty() {
            format!("want {oid} {}\n", caps.join(" "))
        } else {
            format!("want {oid}\n")
        };
        req_body.extend_from_slice(&encode_pkt_line(line.as_bytes())?);
    }
    req_body.extend_from_slice(FLUSH_PKT);

    for oid in haves {
        req_body.extend_from_slice(&encode_pkt_line(format!("have {oid}\n").as_bytes())?);
    }
    req_body.extend_from_slice(&encode_pkt_line(b"done\n")?);

    let mut headers = vec![
        ("Content-Type".to_string(), "application/x-git-upload-pack-request".to_string()),
        ("Accept".to_string(), "application/x-git-upload-pack-result".to_string()),
    ];
    if let Some(auth) = basic_auth_header(username, token) {
        headers.push(auth);
    }

    let post_url = format!("{base}/git-upload-pack");
    let resp = transport.post(&post_url, &headers, &req_body)?;
    check_http_status(resp.status, &post_url)?;
    extract_pack_from_upload_response(&resp.body, use_sideband)
}

fn check_http_status(status: u16, url: &str) -> GitResult<()> {
    if (200..300).contains(&status) {
        return Ok(());
    }
    if status == 401 || status == 403 {
        return Err(GitError::state(format!("authentication failed (HTTP {status}) for {url}")));
    }
    Err(GitError::io(format!("HTTP {status} from {url}")))
}

fn normalize_http_base(url: &str) -> String {
    url.trim().trim_end_matches('/').to_string()
}

fn resolve_remote(store: &RepoStore) -> GitResult<(String, String)> {
    let cfg = GitConfig::load(&store.config_path())?;
    let branch = current_branch_name(store)?;
    let remote_name = cfg.branch_remote(&branch).unwrap_or_else(|| "origin".to_string());
    let url = cfg
        .remote_url(&remote_name)
        .ok_or_else(|| GitError::state(format!("no remote '{remote_name}' configured")))?;
    Ok((remote_name, url))
}

fn pick_remote_default_branch(adv: &RemoteRefs) -> (String, Option<Oid>) {
    if let Some(sym) = &adv.head_symref {
        let short = sym.strip_prefix("refs/heads/").unwrap_or(DEFAULT_BRANCH).to_string();
        let oid = adv.refs.get(sym).copied().or_else(|| adv.refs.get("HEAD").copied());
        return (short, oid);
    }
    if let Some(&head_oid) = adv.refs.get("HEAD") {
        for (name, &oid) in &adv.refs {
            if oid == head_oid {
                if let Some(short) = name.strip_prefix("refs/heads/") {
                    return (short.to_string(), Some(head_oid));
                }
            }
        }
        return (DEFAULT_BRANCH.to_string(), Some(head_oid));
    }
    for candidate in ["main", "master"] {
        if let Some(&oid) = adv.refs.get(&format!("refs/heads/{candidate}")) {
            return (candidate.to_string(), Some(oid));
        }
    }
    if let Some((name, &oid)) = adv.refs.iter().find(|(k, _)| k.starts_with("refs/heads/")) {
        let short = name.strip_prefix("refs/heads/").unwrap_or(DEFAULT_BRANCH);
        return (short.to_string(), Some(oid));
    }
    (DEFAULT_BRANCH.to_string(), None)
}
