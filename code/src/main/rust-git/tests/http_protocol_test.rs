//! Smart HTTP Protocol v1 tests using both real `git upload-pack`/`git receive-pack`
//! piped through an in-process [`HttpTransport`] and mock failure/edge-case transports.

#![forbid(unsafe_code)]

use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Mutex;

use base64::engine::general_purpose::STANDARD as BASE64;
use base64::Engine;

use code_git::error::GitResult;
use code_git::http_transport::{basic_auth_header, HttpResponse, HttpTransport};
use code_git::ops;
use code_git::pktline::{encode_pkt_line, FLUSH_PKT};
use code_git::remote_http::{clone_repo, pull_repo, push_repo};

static COUNTER: AtomicU64 = AtomicU64::new(1);

struct TempDir(PathBuf);

impl TempDir {
    fn new(tag: &str) -> Result<Self, Box<dyn std::error::Error>> {
        let n = COUNTER.fetch_add(1, Ordering::Relaxed);
        let pid = std::process::id();
        let path = std::env::temp_dir().join(format!("code-git-http-{tag}-{pid}-{n}"));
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
        .env("GIT_AUTHOR_NAME", "Server")
        .env("GIT_AUTHOR_EMAIL", "srv@example.com")
        .env("GIT_COMMITTER_NAME", "Server")
        .env("GIT_COMMITTER_EMAIL", "srv@example.com")
        .args(args)
        .output()?;
    if !out.status.success() {
        return Err(
            format!("git {:?} failed: {}", args, String::from_utf8_lossy(&out.stderr)).into()
        );
    }
    Ok(String::from_utf8_lossy(&out.stdout).into_owned())
}

type RecordedRequest = (String, Vec<(String, String)>);

/// In-process Smart HTTP v1 server backed directly by real `git upload-pack --stateless-rpc`
/// and `git receive-pack --stateless-rpc` against a real bare repo on disk.
struct RealGitSmartHttpTransport {
    bare_dir: PathBuf,
    strip_ofs_delta: bool,
    seen_headers: Mutex<Vec<RecordedRequest>>,
}

impl RealGitSmartHttpTransport {
    fn new(bare_dir: PathBuf) -> Self {
        Self { bare_dir, strip_ofs_delta: false, seen_headers: Mutex::new(Vec::new()) }
    }

    fn without_ofs_delta(bare_dir: PathBuf) -> Self {
        Self { bare_dir, strip_ofs_delta: true, seen_headers: Mutex::new(Vec::new()) }
    }

    fn record(&self, url: &str, headers: &[(String, String)]) {
        if let Ok(mut guard) = self.seen_headers.lock() {
            guard.push((url.to_string(), headers.to_vec()));
        }
    }
}

impl HttpTransport for RealGitSmartHttpTransport {
    fn get(&self, url: &str, headers: &[(String, String)]) -> GitResult<HttpResponse> {
        self.record(url, headers);
        let service = if url.ends_with("service=git-upload-pack") {
            "git-upload-pack"
        } else if url.ends_with("service=git-receive-pack") {
            "git-receive-pack"
        } else {
            return Ok(HttpResponse { status: 404, headers: Vec::new(), body: Vec::new() });
        };

        let subcmd = service.strip_prefix("git-").unwrap_or(service);
        let out = Command::new("git")
            .args([subcmd, "--stateless-rpc", "--advertise-refs"])
            .arg(&self.bare_dir)
            .output()?;
        let mut body = encode_pkt_line(format!("# service={service}\n").as_bytes())?;
        body.extend_from_slice(FLUSH_PKT);
        if self.strip_ofs_delta {
            // Strip `ofs-delta` from capability line so real git emits OBJ_REF_DELTA entries!
            let s = String::from_utf8_lossy(&out.stdout).replace(" ofs-delta", "");
            // Re-encode pkt-lines with adjusted lengths.
            let mut pos = 0usize;
            while let Some((pkt, next_pos)) = code_git::pktline::read_one_pkt(&out.stdout, pos)? {
                pos = next_pos;
                match pkt {
                    code_git::pktline::PktLine::Flush => body.extend_from_slice(FLUSH_PKT),
                    code_git::pktline::PktLine::Delim => body.extend_from_slice(b"0001"),
                    code_git::pktline::PktLine::Data(d) => {
                        let replaced = String::from_utf8_lossy(&d).replace(" ofs-delta", "");
                        body.extend_from_slice(&encode_pkt_line(replaced.as_bytes())?);
                    }
                }
            }
            let _ = s;
        } else {
            body.extend_from_slice(&out.stdout);
        }
        Ok(HttpResponse { status: 200, headers: Vec::new(), body })
    }

    fn post(
        &self,
        url: &str,
        headers: &[(String, String)],
        req_body: &[u8],
    ) -> GitResult<HttpResponse> {
        self.record(url, headers);
        let subcmd = if url.ends_with("/git-upload-pack") {
            "upload-pack"
        } else if url.ends_with("/git-receive-pack") {
            "receive-pack"
        } else {
            return Ok(HttpResponse { status: 404, headers: Vec::new(), body: Vec::new() });
        };

        let mut child = Command::new("git")
            .args([subcmd, "--stateless-rpc"])
            .arg(&self.bare_dir)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .spawn()?;
        if let Some(mut stdin) = child.stdin.take() {
            stdin.write_all(req_body)?;
        }
        let out = child.wait_with_output()?;
        Ok(HttpResponse { status: 200, headers: Vec::new(), body: out.stdout })
    }
}

#[test]
fn smart_http_clone_pull_push_against_real_git_rpc_and_auth_headers(
) -> Result<(), Box<dyn std::error::Error>> {
    let bare = TempDir::new("srv-bare")?;
    let seed = TempDir::new("srv-seed")?;
    let client1 = TempDir::new("client1")?;
    let client2 = TempDir::new("client2")?;

    let _ = run_git(bare.path(), &["init", "--bare", "-b", "main"])?;
    // Allow receive-pack over stateless-rpc.
    let _ = run_git(bare.path(), &["config", "http.receivepack", "true"])?;

    let _ = run_git(seed.path(), &["init", "-b", "main"])?;
    fs::write(seed.path().join("README.md"), "v1\n")?;
    let _ = run_git(seed.path(), &["add", "README.md"])?;
    let _ = run_git(seed.path(), &["commit", "-m", "initial"])?;
    let _ = run_git(seed.path(), &["remote", "add", "origin", &bare.path().to_string_lossy()])?;
    let _ = run_git(seed.path(), &["push", "origin", "main"])?;

    let transport = RealGitSmartHttpTransport::new(bare.path().to_path_buf());
    let url = "https://git.example.invalid/org/repo.git";

    // 1. Clone via Smart HTTP v1 with PAT credentials.
    clone_repo(&transport, url, client1.path(), "alice", "ghp_secret123")?;
    assert_eq!(fs::read_to_string(client1.path().join("README.md"))?, "v1\n");
    assert_eq!(ops::log(client1.path(), 50)?.len(), 1);

    // Verify Authorization header was sent and NO User-Agent header was sent!
    let expected_auth = format!("Basic {}", BASE64.encode(b"alice:ghp_secret123"));
    {
        let recorded = transport.seen_headers.lock().map_err(|_| "lock poisoned")?;
        assert!(recorded.len() >= 2);
        for (_, hdrs) in recorded.iter() {
            assert!(
                hdrs.iter().any(|(k, v)| k == "Authorization" && v == &expected_auth),
                "missing Basic auth header: {hdrs:?}"
            );
            assert!(
                !hdrs.iter().any(|(k, _)| k.eq_ignore_ascii_case("user-agent")),
                "must not send User-Agent header: {hdrs:?}"
            );
        }
    }

    // 2. Clone a second copy, commit a change, and push via Smart HTTP v1 (`git-receive-pack`).
    clone_repo(&transport, url, client2.path(), "", "pat_only_tok")?;
    fs::write(client2.path().join("README.md"), "v2\n")?;
    fs::write(client2.path().join("new.txt"), "pushed over http\n")?;
    ops::stage(client2.path(), "README.md")?;
    ops::stage(client2.path(), "new.txt")?;
    let _ = ops::commit(client2.path(), "http push commit", "Bob", "bob@example.com")?;
    push_repo(&transport, client2.path(), "", "pat_only_tok")?;

    // Real git fsck on the bare server repo must pass cleanly!
    let _ = run_git(bare.path(), &["fsck", "--full", "--strict"])?;

    // 3. Client 1 pulls via Smart HTTP v1 (`have` negotiation + thin/delta pack) and fast-forwards!
    pull_repo(&transport, client1.path(), "alice", "ghp_secret123")?;
    assert_eq!(fs::read_to_string(client1.path().join("README.md"))?, "v2\n");
    assert_eq!(fs::read_to_string(client1.path().join("new.txt"))?, "pushed over http\n");
    assert_eq!(ops::log(client1.path(), 50)?.len(), 2);

    // 4. Verify blank-username PAT fallback helper directly.
    let pat_hdr = basic_auth_header("", "my_pat").ok_or("expected auth header")?;
    assert_eq!(pat_hdr.0, "Authorization");
    assert_eq!(pat_hdr.1, format!("Basic {}", BASE64.encode(b"my_pat:my_pat")));
    assert!(basic_auth_header("alice", "   ").is_none());
    Ok(())
}

struct MockStaticTransport {
    get_status: u16,
    get_body: Vec<u8>,
    post_status: u16,
    post_body: Vec<u8>,
}

impl HttpTransport for MockStaticTransport {
    fn get(&self, _url: &str, _headers: &[(String, String)]) -> GitResult<HttpResponse> {
        Ok(HttpResponse {
            status: self.get_status,
            headers: Vec::new(),
            body: self.get_body.clone(),
        })
    }

    fn post(
        &self,
        _url: &str,
        _headers: &[(String, String)],
        _body: &[u8],
    ) -> GitResult<HttpResponse> {
        Ok(HttpResponse {
            status: self.post_status,
            headers: Vec::new(),
            body: self.post_body.clone(),
        })
    }
}

#[test]
fn smart_http_handles_auth_failure_sideband_error_and_ng_push_rejection(
) -> Result<(), Box<dyn std::error::Error>> {
    // 1. 401 unauthorized fails cleanly.
    let dir1 = TempDir::new("http-401")?;
    let t401 = MockStaticTransport {
        get_status: 401,
        get_body: Vec::new(),
        post_status: 401,
        post_body: Vec::new(),
    };
    let err = clone_repo(&t401, "https://example.invalid/r.git", dir1.path(), "u", "bad")
        .err()
        .ok_or("expected 401 error")?;
    assert!(err.message().contains("401"));

    // 2. Sideband channel 3 error from upload-pack surfaces remote message.
    let dir2 = TempDir::new("http-sb3")?;
    let mut adv = encode_pkt_line(b"# service=git-upload-pack\n")?;
    adv.extend_from_slice(FLUSH_PKT);
    adv.extend_from_slice(&encode_pkt_line(
        b"1111111111111111111111111111111111111111 refs/heads/main\0side-band-64k symref=HEAD:refs/heads/main\n",
    )?);
    adv.extend_from_slice(FLUSH_PKT);

    let mut sb_resp = encode_pkt_line(b"NAK\n")?;
    let mut ch3 = vec![3u8];
    ch3.extend_from_slice(b"repository locked\n");
    sb_resp.extend_from_slice(&encode_pkt_line(&ch3)?);
    sb_resp.extend_from_slice(FLUSH_PKT);

    let t_sb3 = MockStaticTransport {
        get_status: 200,
        get_body: adv,
        post_status: 200,
        post_body: sb_resp,
    };
    let err2 = clone_repo(&t_sb3, "https://example.invalid/r.git", dir2.path(), "", "")
        .err()
        .ok_or("expected sideband error")?;
    assert!(err2.message().contains("repository locked"));

    // 3. Receive-pack `ng` rejection fails cleanly.
    let dir3 = TempDir::new("http-ng")?;
    ops::init(dir3.path(), false)?;
    fs::write(dir3.path().join("x.txt"), "data\n")?;
    ops::stage(dir3.path(), "x.txt")?;
    let _ = ops::commit(dir3.path(), "c1", "T", "t@e.c")?;
    let mut cfg = code_git::config::GitConfig::load(&dir3.path().join(".git/config"))?;
    cfg.set_remote("origin", "https://example.invalid/r.git");
    cfg.save(&dir3.path().join(".git/config"))?;

    let mut rp_adv = encode_pkt_line(b"# service=git-receive-pack\n")?;
    rp_adv.extend_from_slice(FLUSH_PKT);
    rp_adv.extend_from_slice(&encode_pkt_line(
        b"0000000000000000000000000000000000000000 capabilities^{}\0report-status\n",
    )?);
    rp_adv.extend_from_slice(FLUSH_PKT);

    let mut rp_resp = encode_pkt_line(b"unpack ok\n")?;
    rp_resp.extend_from_slice(&encode_pkt_line(b"ng refs/heads/main protected branch\n")?);
    rp_resp.extend_from_slice(FLUSH_PKT);

    let t_ng = MockStaticTransport {
        get_status: 200,
        get_body: rp_adv,
        post_status: 200,
        post_body: rp_resp,
    };
    let err3 = push_repo(&t_ng, dir3.path(), "", "").err().ok_or("expected ng error")?;
    assert!(err3.message().contains("protected branch"));
    Ok(())
}

#[test]
fn smart_http_unpacks_real_git_ref_delta_and_clones_empty_repo(
) -> Result<(), Box<dyn std::error::Error>> {
    // Empty bare repo clone over Smart HTTP v1.
    let empty_bare = TempDir::new("empty-bare")?;
    let empty_clone = TempDir::new("empty-clone")?;
    let _ = run_git(empty_bare.path(), &["init", "--bare", "-b", "main"])?;
    let empty_transport = RealGitSmartHttpTransport::new(empty_bare.path().to_path_buf());
    clone_repo(
        &empty_transport,
        "https://git.example.invalid/empty.git",
        empty_clone.path(),
        "",
        "",
    )?;
    assert!(ops::is_repo(empty_clone.path()));
    assert!(ops::log(empty_clone.path(), 10)?.is_empty());

    // Multi-revision repo cloned without `ofs-delta` forces real `git upload-pack` to emit OBJ_REF_DELTA.
    let bare = TempDir::new("refdelta-bare")?;
    let seed = TempDir::new("refdelta-seed")?;
    let dst = TempDir::new("refdelta-clone")?;
    let _ = run_git(bare.path(), &["init", "--bare", "-b", "main"])?;
    let _ = run_git(seed.path(), &["init", "-b", "main"])?;

    let mut base = String::new();
    for i in 0..150 {
        base.push_str(&format!("record {i:03}: shared delta base content line\n"));
    }
    fs::write(seed.path().join("data.txt"), &base)?;
    let _ = run_git(seed.path(), &["add", "data.txt"])?;
    let _ = run_git(seed.path(), &["commit", "-m", "base"])?;
    for rev in 1..=4 {
        fs::write(seed.path().join("data.txt"), format!("{base}delta revision {rev}\n"))?;
        let _ = run_git(seed.path(), &["add", "data.txt"])?;
        let _ = run_git(seed.path(), &["commit", "-m", &format!("rev {rev}")])?;
    }
    let _ = run_git(seed.path(), &["remote", "add", "origin", &bare.path().to_string_lossy()])?;
    let _ = run_git(seed.path(), &["push", "origin", "main"])?;

    let transport = RealGitSmartHttpTransport::without_ofs_delta(bare.path().to_path_buf());
    clone_repo(&transport, "https://git.example.invalid/refdelta.git", dst.path(), "", "")?;
    assert_eq!(ops::log(dst.path(), 20)?.len(), 5);
    assert!(fs::read_to_string(dst.path().join("data.txt"))?.contains("delta revision 4"));
    let _ = run_git(dst.path(), &["fsck", "--full", "--strict"])?;
    Ok(())
}
