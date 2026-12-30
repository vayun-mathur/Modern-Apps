//! Live TLS 1.3 interoperability tests against system OpenSSL (`openssl s_server -tls1_3`).
//!
//! Exercises:
//! - X25519 + `TLS_AES_128_GCM_SHA256`
//! - P-256 direct + `TLS_AES_256_GCM_SHA384`
//! - `HelloRetryRequest` (X25519 -> P-256) + `TLS_AES_256_GCM_SHA384`
//! - X25519 + `TLS_CHACHA20_POLY1305_SHA256`
//! - Client certificate auth (RSA-2048 RSA-PSS-SHA256 & ECDSA P-256 SHA-256) with `-Verify 1`
//! - Post-handshake `KeyUpdate(request_update = true)` with continued bidirectional traffic
//! - Byte-for-byte `export_keying_material` match against `-keymatexport` and `-keylogfile`

use p256::ecdsa::signature::Signer;
use p256::ecdsa::SigningKey;
use std::fs;
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::mpsc;
use std::thread;
use std::time::{Duration, Instant};
use watch_tls::cipher::{self, CipherSuite};
use watch_tls::client::{HandshakeStatus, TlsClient, TlsConfig};
use watch_tls::kex::NamedGroup;
use watch_tls::wire::{SIG_ECDSA_SECP256R1_SHA256, SIG_RSA_PSS_RSAE_SHA256};

type TestResult = Result<(), Box<dyn std::error::Error>>;

static COUNTER: AtomicU64 = AtomicU64::new(1);

struct TempDir {
    path: PathBuf,
}

impl TempDir {
    fn new(tag: &str) -> Result<Self, std::io::Error> {
        let seq = COUNTER.fetch_add(1, Ordering::Relaxed);
        let path = std::env::temp_dir().join(format!(
            "watch_tls_interop_{}_{}_{}",
            std::process::id(),
            tag,
            seq
        ));
        fs::create_dir_all(&path)?;
        Ok(Self { path })
    }

    fn path(&self) -> &Path {
        &self.path
    }
}

impl Drop for TempDir {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.path);
    }
}

struct ChildGuard(Child);

impl Drop for ChildGuard {
    fn drop(&mut self) {
        let _ = self.0.kill();
        let _ = self.0.wait();
    }
}

fn run_openssl(args: &[&str]) -> TestResult {
    let out = Command::new("openssl").args(args).output()?;
    if !out.status.success() {
        return Err(
            format!("openssl {:?} failed: {}", args, String::from_utf8_lossy(&out.stderr)).into()
        );
    }
    Ok(())
}

fn generate_rsa_cert(
    dir: &Path,
    name: &str,
) -> Result<(PathBuf, PathBuf, Vec<u8>), Box<dyn std::error::Error>> {
    let key = dir.join(format!("{name}.key"));
    let cert = dir.join(format!("{name}.pem"));
    let der = dir.join(format!("{name}.der"));
    let key_s = key.to_string_lossy().to_string();
    let cert_s = cert.to_string_lossy().to_string();
    let der_s = der.to_string_lossy().to_string();
    let subj = format!("/CN={name}");
    run_openssl(&[
        "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", &key_s, "-out", &cert_s,
        "-days", "1", "-subj", &subj,
    ])?;
    run_openssl(&["x509", "-in", &cert_s, "-outform", "DER", "-out", &der_s])?;
    let der_bytes = fs::read(&der)?;
    Ok((key, cert, der_bytes))
}

struct GeneratedP256Cert {
    cert_pem: PathBuf,
    cert_der: Vec<u8>,
    signing_key: SigningKey,
}

fn generate_p256_cert(
    dir: &Path,
    name: &str,
) -> Result<GeneratedP256Cert, Box<dyn std::error::Error>> {
    let key = dir.join(format!("{name}.key"));
    let cert = dir.join(format!("{name}.pem"));
    let der = dir.join(format!("{name}.der"));
    let raw_key_txt = dir.join(format!("{name}_raw.txt"));
    let key_s = key.to_string_lossy().to_string();
    let cert_s = cert.to_string_lossy().to_string();
    let der_s = der.to_string_lossy().to_string();
    let subj = format!("/CN={name}");
    run_openssl(&["ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", &key_s])?;
    run_openssl(&[
        "req", "-x509", "-new", "-key", &key_s, "-out", &cert_s, "-days", "1", "-subj", &subj,
    ])?;
    run_openssl(&["x509", "-in", &cert_s, "-outform", "DER", "-out", &der_s])?;
    // Extract raw 32-byte private scalar via `openssl ec -text -noout`.
    let txt = Command::new("openssl").args(["ec", "-in", &key_s, "-text", "-noout"]).output()?;
    if !txt.status.success() {
        return Err("openssl ec -text failed".into());
    }
    let text = String::from_utf8_lossy(&txt.stdout).to_string();
    fs::write(&raw_key_txt, &text)?;
    let mut hex_scalar = String::new();
    let mut in_priv = false;
    for line in text.lines() {
        let trimmed = line.trim();
        if trimmed == "priv:" {
            in_priv = true;
            continue;
        }
        if in_priv {
            if trimmed.starts_with("pub:") {
                break;
            }
            for part in trimmed.split(':') {
                let p = part.trim();
                if p.len() == 2 && p.bytes().all(|b| b.is_ascii_hexdigit()) {
                    hex_scalar.push_str(p);
                }
            }
        }
    }
    let mut scalar_bytes = hex_decode(&hex_scalar)?;
    while scalar_bytes.len() > 32 && scalar_bytes.first() == Some(&0) {
        let _ = scalar_bytes.remove(0);
    }
    while scalar_bytes.len() < 32 {
        scalar_bytes.insert(0, 0);
    }
    let signing_key = SigningKey::from_slice(&scalar_bytes)?;
    let der_bytes = fs::read(&der)?;
    Ok(GeneratedP256Cert { cert_pem: cert, cert_der: der_bytes, signing_key })
}

fn hex_decode(s: &str) -> Result<Vec<u8>, Box<dyn std::error::Error>> {
    let clean: String = s.chars().filter(|c| c.is_ascii_hexdigit()).collect();
    if clean.len() % 2 != 0 {
        return Err("odd hex string".into());
    }
    let mut out = Vec::with_capacity(clean.len() / 2);
    let b = clean.as_bytes();
    let mut i = 0;
    while i < b.len() {
        let pair = std::str::from_utf8(b.get(i..i + 2).ok_or("slice")?)?;
        out.push(u8::from_str_radix(pair, 16)?);
        i += 2;
    }
    Ok(out)
}

fn pick_free_port() -> Result<u16, std::io::Error> {
    let listener = TcpListener::bind("127.0.0.1:0")?;
    Ok(listener.local_addr()?.port())
}

fn spawn_s_server(
    port: u16,
    cert: &Path,
    key: &Path,
    extra_args: &[&str],
) -> Result<(ChildGuard, mpsc::Receiver<String>), Box<dyn std::error::Error>> {
    let accept_arg = format!("127.0.0.1:{port}");
    let cert_s = cert.to_string_lossy().to_string();
    let key_s = key.to_string_lossy().to_string();
    let mut cmd = Command::new("openssl");
    let _ = cmd
        .args([
            "s_server",
            "-accept",
            &accept_arg,
            "-cert",
            &cert_s,
            "-key",
            &key_s,
            "-tls1_3",
            "-naccept",
            "1",
        ])
        .args(extra_args)
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());

    let mut child = cmd.spawn()?;
    let stdout = child.stdout.take().ok_or("missing s_server stdout")?;
    let (tx, rx) = mpsc::channel::<String>();
    let _ = thread::spawn(move || {
        let reader = BufReader::new(stdout);
        for line in reader.lines().map_while(Result::ok) {
            let _ = tx.send(line);
        }
    });

    let deadline = Instant::now() + Duration::from_secs(5);
    loop {
        let rem = deadline.saturating_duration_since(Instant::now());
        if rem.is_zero() {
            return Err("timed out waiting for openssl s_server ACCEPT".into());
        }
        let line = rx.recv_timeout(rem)?;
        if line.contains("ACCEPT") {
            break;
        }
    }
    Ok((ChildGuard(child), rx))
}

fn drive_handshake(
    stream: &mut TcpStream,
    client: &mut TlsClient,
    mut sign_fn: impl FnMut(u16, &[u8]) -> Result<Vec<u8>, Box<dyn std::error::Error>>,
) -> TestResult {
    stream.set_read_timeout(Some(Duration::from_secs(5)))?;
    stream.set_write_timeout(Some(Duration::from_secs(5)))?;

    let initial = client.drain_outbound();
    stream.write_all(&initial)?;
    stream.flush()?;

    let mut buf = [0u8; 4096];
    loop {
        let n = stream.read(&mut buf)?;
        if n == 0 {
            return Err("unexpected EOF during TLS handshake".into());
        }
        let slice = buf.get(..n).ok_or("read slice error")?;
        let status = client.feed_inbound(slice)?;
        match status {
            HandshakeStatus::InProgress => {
                let out = client.drain_outbound();
                if !out.is_empty() {
                    stream.write_all(&out)?;
                    stream.flush()?;
                }
            }
            HandshakeStatus::NeedsClientSignature { scheme, input } => {
                let sig = sign_fn(scheme, &input)?;
                let final_status = client.provide_client_signature(&sig)?;
                assert_eq!(final_status, HandshakeStatus::Complete);
                let out = client.drain_outbound();
                if !out.is_empty() {
                    stream.write_all(&out)?;
                    stream.flush()?;
                }
                return Ok(());
            }
            HandshakeStatus::Complete => {
                let out = client.drain_outbound();
                if !out.is_empty() {
                    stream.write_all(&out)?;
                    stream.flush()?;
                }
                return Ok(());
            }
        }
    }
}

fn read_until_bytes(
    stream: &mut TcpStream,
    client: &mut TlsClient,
    expected_len: usize,
) -> Result<Vec<u8>, Box<dyn std::error::Error>> {
    let mut collected = client.drain_app_data();
    let mut buf = [0u8; 4096];
    while collected.len() < expected_len {
        let n = stream.read(&mut buf)?;
        if n == 0 {
            return Err(format!(
                "EOF before receiving {expected_len} bytes (got {})",
                collected.len()
            )
            .into());
        }
        let slice = buf.get(..n).ok_or("read slice error")?;
        let _ = client.feed_inbound(slice)?;
        let out = client.drain_outbound();
        if !out.is_empty() {
            stream.write_all(&out)?;
            stream.flush()?;
        }
        collected.extend_from_slice(&client.drain_app_data());
    }
    Ok(collected)
}

fn round_trip_rev_echo(
    config: TlsConfig,
    extra_server_args: &[&str],
    expected_suite: CipherSuite,
    sign_fn: impl FnMut(u16, &[u8]) -> Result<Vec<u8>, Box<dyn std::error::Error>>,
) -> Result<(TlsClient, Vec<String>), Box<dyn std::error::Error>> {
    let dir = TempDir::new("rev")?;
    let (srv_key, srv_cert, _) = generate_rsa_cert(dir.path(), "server")?;
    let port = pick_free_port()?;

    let mut args = vec!["-rev"];
    args.extend_from_slice(extra_server_args);
    let (_guard, rx) = spawn_s_server(port, &srv_cert, &srv_key, &args)?;

    let mut stream = TcpStream::connect(("127.0.0.1", port))?;
    let mut client = TlsClient::new(config)?;
    drive_handshake(&mut stream, &mut client, sign_fn)?;
    assert_eq!(client.negotiated_cipher_suite(), Some(expected_suite));

    client.write_app_data(b"hello-watch-tls\n")?;
    stream.write_all(&client.drain_outbound())?;
    stream.flush()?;

    // OpenSSL `-rev` reverses each line and writes it back with `\n`.
    let echoed = read_until_bytes(&mut stream, &mut client, 16)?;
    assert_eq!(echoed, b"slt-hctaw-olleh\n");

    client.close_notify()?;
    stream.write_all(&client.drain_outbound())?;
    stream.flush()?;
    drop(stream);

    let mut lines = Vec::new();
    while let Ok(line) = rx.recv_timeout(Duration::from_millis(400)) {
        lines.push(line);
    }
    Ok((client, lines))
}

#[test]
fn openssl_x25519_aes128_gcm_sha256() -> TestResult {
    let config = TlsConfig { server_name: Some("127.0.0.1".to_string()), ..TlsConfig::default() };
    let _ = round_trip_rev_echo(
        config,
        &["-groups", "X25519", "-ciphersuites", "TLS_AES_128_GCM_SHA256"],
        CipherSuite::TlsAes128GcmSha256,
        |_, _| Err("unexpected client cert request".into()),
    )?;
    Ok(())
}

#[test]
fn openssl_p256_direct_aes256_gcm_sha384() -> TestResult {
    let config = TlsConfig {
        offered_group: NamedGroup::Secp256r1,
        supported_groups: vec![NamedGroup::Secp256r1],
        ..TlsConfig::default()
    };
    let _ = round_trip_rev_echo(
        config,
        &["-groups", "P-256", "-ciphersuites", "TLS_AES_256_GCM_SHA384"],
        CipherSuite::TlsAes256GcmSha384,
        |_, _| Err("unexpected client cert request".into()),
    )?;
    Ok(())
}

#[test]
fn openssl_hrr_x25519_to_p256_aes256_gcm_sha384() -> TestResult {
    // Client initially offers X25519 key share, but server only allows P-256 -> forces HRR!
    let config = TlsConfig {
        offered_group: NamedGroup::X25519,
        supported_groups: vec![NamedGroup::X25519, NamedGroup::Secp256r1],
        ..TlsConfig::default()
    };
    let _ = round_trip_rev_echo(
        config,
        &["-groups", "P-256", "-ciphersuites", "TLS_AES_256_GCM_SHA384"],
        CipherSuite::TlsAes256GcmSha384,
        |_, _| Err("unexpected client cert request".into()),
    )?;
    Ok(())
}

#[test]
fn openssl_x25519_chacha20_poly1305_sha256() -> TestResult {
    let config = TlsConfig::default();
    let _ = round_trip_rev_echo(
        config,
        &["-groups", "X25519", "-ciphersuites", "TLS_CHACHA20_POLY1305_SHA256"],
        CipherSuite::TlsChacha20Poly1305Sha256,
        |_, _| Err("unexpected client cert request".into()),
    )?;
    Ok(())
}

#[test]
fn openssl_client_cert_rsa_pss_verified() -> TestResult {
    let dir = TempDir::new("mtls_rsa")?;
    let (cli_key, cli_cert, cli_der) = generate_rsa_cert(dir.path(), "client_rsa")?;
    let cli_cert_s = cli_cert.to_string_lossy().to_string();

    let config = TlsConfig {
        client_cert_der: Some(cli_der),
        client_sig_schemes: vec![SIG_RSA_PSS_RSAE_SHA256],
        ..TlsConfig::default()
    };
    let mut signed = false;
    let _ = round_trip_rev_echo(
        config,
        &["-Verify", "1", "-CAfile", &cli_cert_s, "-ciphersuites", "TLS_AES_128_GCM_SHA256"],
        CipherSuite::TlsAes128GcmSha256,
        |scheme, input| {
            assert_eq!(scheme, SIG_RSA_PSS_RSAE_SHA256);
            signed = true;
            let in_file = dir.path().join("cv_input.bin");
            let sig_file = dir.path().join("cv_sig.bin");
            fs::write(&in_file, input)?;
            let key_s = cli_key.to_string_lossy().to_string();
            let in_s = in_file.to_string_lossy().to_string();
            let sig_s = sig_file.to_string_lossy().to_string();
            run_openssl(&[
                "dgst",
                "-sha256",
                "-sigopt",
                "rsa_padding_mode:pss",
                "-sigopt",
                "rsa_pss_saltlen:digest",
                "-sign",
                &key_s,
                "-out",
                &sig_s,
                &in_s,
            ])?;
            Ok(fs::read(&sig_file)?)
        },
    )?;
    assert!(signed, "expected server CertificateRequest to trigger RSA-PSS signing");
    Ok(())
}

#[test]
fn openssl_client_cert_ecdsa_p256_verified() -> TestResult {
    let dir = TempDir::new("mtls_ec")?;
    let generated = generate_p256_cert(dir.path(), "client_ec")?;
    let cli_cert_s = generated.cert_pem.to_string_lossy().to_string();

    let config = TlsConfig {
        client_cert_der: Some(generated.cert_der),
        client_sig_schemes: vec![SIG_ECDSA_SECP256R1_SHA256],
        ..TlsConfig::default()
    };
    let mut signed = false;
    let _ = round_trip_rev_echo(
        config,
        &["-Verify", "1", "-CAfile", &cli_cert_s, "-ciphersuites", "TLS_AES_128_GCM_SHA256"],
        CipherSuite::TlsAes128GcmSha256,
        |scheme, input| {
            assert_eq!(scheme, SIG_ECDSA_SECP256R1_SHA256);
            signed = true;
            let sig: p256::ecdsa::Signature = generated.signing_key.sign(input);
            Ok(sig.to_der().as_bytes().to_vec())
        },
    )?;
    assert!(signed, "expected server CertificateRequest to trigger ECDSA P-256 signing");
    Ok(())
}

#[test]
fn openssl_key_update_bidirectional_rotation() -> TestResult {
    let dir = TempDir::new("key_update")?;
    let (srv_key, srv_cert, _) = generate_rsa_cert(dir.path(), "server_ku")?;
    let port = pick_free_port()?;

    let (_guard, _rx) = spawn_s_server(
        port,
        &srv_cert,
        &srv_key,
        &["-rev", "-ciphersuites", "TLS_AES_128_GCM_SHA256"],
    )?;

    let mut stream = TcpStream::connect(("127.0.0.1", port))?;
    let mut client = TlsClient::new(TlsConfig::default())?;
    drive_handshake(&mut stream, &mut client, |_, _| Err("unexpected cert req".into()))?;

    // Exchange before KeyUpdate.
    client.write_app_data(b"before-ku\n")?;
    stream.write_all(&client.drain_outbound())?;
    stream.flush()?;
    let first = read_until_bytes(&mut stream, &mut client, 10)?;
    assert_eq!(first, b"uk-erofeb\n");

    // Request peer key update (rotates both client write key and server read key).
    client.request_key_update(true)?;
    client.write_app_data(b"after-ku-123\n")?;
    stream.write_all(&client.drain_outbound())?;
    stream.flush()?;

    // OpenSSL processes KeyUpdate(1), responds with KeyUpdate(0) (rotating server write key),
    // and replies with the reversed line encrypted under the new server write key.
    let second = read_until_bytes(&mut stream, &mut client, 13)?;
    assert_eq!(second, b"321-uk-retfa\n");

    client.close_notify()?;
    stream.write_all(&client.drain_outbound())?;
    stream.flush()?;
    Ok(())
}

#[test]
fn openssl_export_keying_material_exact_match() -> TestResult {
    let dir = TempDir::new("ekm")?;
    let (srv_key, srv_cert, _) = generate_rsa_cert(dir.path(), "server_ekm")?;
    let keylog = dir.path().join("keylog.txt");
    let keylog_s = keylog.to_string_lossy().to_string();
    let port = pick_free_port()?;

    let (_guard, rx) = spawn_s_server(
        port,
        &srv_cert,
        &srv_key,
        &[
            "-keymatexport",
            "EXPERIMENTAL-adb-test",
            "-keymatexportlen",
            "64",
            "-keylogfile",
            &keylog_s,
            "-ciphersuites",
            "TLS_AES_128_GCM_SHA256",
        ],
    )?;

    let mut stream = TcpStream::connect(("127.0.0.1", port))?;
    let mut client = TlsClient::new(TlsConfig::default())?;
    drive_handshake(&mut stream, &mut client, |_, _| Err("unexpected cert req".into()))?;

    let rust_ekm = client.export_keying_material(b"EXPERIMENTAL-adb-test", None, 64)?;
    let rust_adb_ekm = client.export_keying_material(b"adb-label\0", None, 64)?;
    let rust_exporter_secret =
        client.exporter_master_secret().ok_or("missing exporter_master_secret")?.to_vec();

    // Send one line and close cleanly so s_server finishes printing keymatexport + keylog.
    client.write_app_data(b"ping\n")?;
    stream.write_all(&client.drain_outbound())?;
    stream.flush()?;
    client.close_notify()?;
    stream.write_all(&client.drain_outbound())?;
    stream.flush()?;
    drop(stream);

    // Parse OpenSSL's printed `Keying material: <hex>` line.
    let mut openssl_ekm_hex = None;
    let deadline = Instant::now() + Duration::from_secs(3);
    while Instant::now() < deadline {
        match rx.recv_timeout(Duration::from_millis(200)) {
            Ok(line) => {
                if let Some(rest) = line.trim().strip_prefix("Keying material:") {
                    openssl_ekm_hex = Some(rest.trim().to_string());
                    break;
                }
            }
            Err(_) => {
                if openssl_ekm_hex.is_some() {
                    break;
                }
            }
        }
    }
    let openssl_ekm =
        hex_decode(&openssl_ekm_hex.ok_or("s_server did not print Keying material")?)?;
    assert_eq!(rust_ekm, openssl_ekm, "EKM must match OpenSSL -keymatexport byte-for-byte");

    // Parse OpenSSL's `-keylogfile` `EXPORTER_SECRET <client_random> <secret_hex>` line.
    let keylog_text = fs::read_to_string(&keylog)?;
    let mut openssl_exporter_hex = None;
    for line in keylog_text.lines() {
        let mut parts = line.split_whitespace();
        if parts.next() == Some("EXPORTER_SECRET") {
            let _rand = parts.next();
            if let Some(hex) = parts.next() {
                openssl_exporter_hex = Some(hex.to_string());
                break;
            }
        }
    }
    let openssl_exporter =
        hex_decode(&openssl_exporter_hex.ok_or("keylog missing EXPORTER_SECRET")?)?;
    assert_eq!(
        rust_exporter_secret, openssl_exporter,
        "exporter_master_secret must match OpenSSL EXPORTER_SECRET byte-for-byte"
    );

    // Independently derive RFC 8446 §7.5 EKM for `"adb-label\0"` from OpenSSL's EXPORTER_SECRET.
    let expected_adb_ekm = cipher::export_keying_material(
        CipherSuite::TlsAes128GcmSha256.hash_alg(),
        &openssl_exporter,
        b"adb-label\0",
        None,
        64,
    )?;
    assert_eq!(rust_adb_ekm, expected_adb_ekm);
    Ok(())
}
