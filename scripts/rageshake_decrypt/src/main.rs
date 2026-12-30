#![forbid(unsafe_code)]

//! CLI for decrypting MARSPQC1 Rageshake reports and managing ML-KEM-768 keypairs.

use base64::engine::general_purpose::STANDARD as BASE64;
use base64::Engine as _;
use rageshake_decrypt::zip_io::{extract_entry, is_zip, validate_zip};
use rageshake_decrypt::{decrypt_payload, generate_keypair, key_id};
use std::env;
use std::fs;
use std::path::{Path, PathBuf};
use std::process::ExitCode;

fn default_priv_key_path() -> Result<PathBuf, String> {
    let home = env::var("HOME").map_err(|_| "HOME environment variable is not set".to_string())?;
    Ok(PathBuf::from(home).join(".config/ma-rageshake/mlkem768-priv.der"))
}

fn default_output_path(input: &Path) -> PathBuf {
    let parent = input.parent().unwrap_or_else(|| Path::new("."));
    let stem = input.file_stem().and_then(|s| s.to_str()).unwrap_or("rageshake");
    parent.join(format!("{stem}-decrypted.zip"))
}

#[cfg(unix)]
fn set_mode(path: &Path, mode: u32) -> Result<(), String> {
    use std::os::unix::fs::PermissionsExt;
    fs::set_permissions(path, fs::Permissions::from_mode(mode))
        .map_err(|e| format!("failed to chmod {}: {e}", path.display()))
}

#[cfg(not(unix))]
fn set_mode(_path: &Path, _mode: u32) -> Result<(), String> {
    Ok(())
}

fn run_keygen(args: &[String]) -> Result<(), String> {
    let mut priv_path: Option<PathBuf> = None;
    let mut pub_path: Option<PathBuf> = None;
    let mut force = false;
    let mut i = 0;
    while i < args.len() {
        match args[i].as_str() {
            "--priv" => {
                i += 1;
                priv_path = Some(PathBuf::from(
                    args.get(i).ok_or_else(|| "--priv requires a path".to_string())?,
                ));
            }
            "--pub" => {
                i += 1;
                pub_path = Some(PathBuf::from(
                    args.get(i).ok_or_else(|| "--pub requires a path".to_string())?,
                ));
            }
            "--force" => force = true,
            other => return Err(format!("unknown keygen flag: {other}")),
        }
        i += 1;
    }
    let priv_path = priv_path.ok_or_else(|| "keygen requires --priv <path>".to_string())?;
    let pub_path = pub_path.ok_or_else(|| "keygen requires --pub <path>".to_string())?;
    if !force && (priv_path.exists() || pub_path.exists()) {
        return Err("key file already exists (pass --force to overwrite)".to_string());
    }
    if let Some(parent) = priv_path.parent() {
        fs::create_dir_all(parent)
            .map_err(|e| format!("failed to create {}: {e}", parent.display()))?;
    }
    if let Some(parent) = pub_path.parent() {
        fs::create_dir_all(parent)
            .map_err(|e| format!("failed to create {}: {e}", parent.display()))?;
    }

    let (pub_der, priv_der, id) = generate_keypair();
    fs::write(&priv_path, &priv_der)
        .map_err(|e| format!("failed to write {}: {e}", priv_path.display()))?;
    set_mode(&priv_path, 0o600)?;
    fs::write(&pub_path, &pub_der)
        .map_err(|e| format!("failed to write {}: {e}", pub_path.display()))?;
    set_mode(&pub_path, 0o644)?;

    println!("priv: {}", priv_path.display());
    println!("pub:  {}", pub_path.display());
    println!("key_id: {id}");
    println!("pub_der_len: {}", pub_der.len());
    println!("priv_der_len: {}", priv_der.len());
    println!("pub_b64: {}", BASE64.encode(&pub_der));
    Ok(())
}

fn run_key_info(args: &[String]) -> Result<(), String> {
    let pub_path =
        args.first().ok_or_else(|| "usage: rageshake_decrypt key-info <pub.der>".to_string())?;
    let pub_der = fs::read(pub_path).map_err(|e| format!("failed to read {pub_path}: {e}"))?;
    println!("key_id: {}", key_id(&pub_der));
    println!("pub_der_len: {}", pub_der.len());
    println!("pub_b64: {}", BASE64.encode(&pub_der));
    Ok(())
}

fn run_decrypt(args: &[String]) -> Result<(), String> {
    let mut key_path: Option<PathBuf> = None;
    let mut positional: Vec<PathBuf> = Vec::new();
    let mut i = 0;
    while i < args.len() {
        match args[i].as_str() {
            "--key" | "-k" => {
                i += 1;
                key_path = Some(PathBuf::from(
                    args.get(i).ok_or_else(|| "--key requires a path".to_string())?,
                ));
            }
            "-h" | "--help" => {
                print_usage();
                return Ok(());
            }
            other if other.starts_with('-') => {
                return Err(format!("unknown option: {other}"));
            }
            other => positional.push(PathBuf::from(other)),
        }
        i += 1;
    }
    if positional.is_empty() || positional.len() > 2 {
        print_usage();
        return Err("expected <encrypted.zip|payload.enc> [out.zip]".to_string());
    }

    let input_path = &positional[0];
    let output_path = positional.get(1).cloned().unwrap_or_else(|| default_output_path(input_path));
    let key_path = match key_path {
        Some(p) => p,
        None => default_priv_key_path()?,
    };

    let priv_der = fs::read(&key_path)
        .map_err(|e| format!("failed to read private key {}: {e}", key_path.display()))?;
    let input_bytes = fs::read(input_path)
        .map_err(|e| format!("failed to read input {}: {e}", input_path.display()))?;

    let payload_bytes = if is_zip(&input_bytes) {
        extract_entry(&input_bytes, "payload.enc")?
    } else {
        input_bytes
    };

    let inner_zip = decrypt_payload(&payload_bytes, &priv_der)?;
    let entry_names = validate_zip(&inner_zip)?;

    if let Some(parent) = output_path.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)
                .map_err(|e| format!("failed to create {}: {e}", parent.display()))?;
        }
    }
    fs::write(&output_path, &inner_zip)
        .map_err(|e| format!("failed to write {}: {e}", output_path.display()))?;

    println!(
        "Decrypted {} ({} bytes, {} entries) -> {}",
        input_path.display(),
        inner_zip.len(),
        entry_names.len(),
        output_path.display()
    );
    Ok(())
}

fn print_usage() {
    eprintln!("Usage:");
    eprintln!(
        "  rageshake_decrypt [--key <mlkem768-priv.der>] <encrypted.zip|payload.enc> [out.zip]"
    );
    eprintln!("  rageshake_decrypt keygen --priv <priv.der> --pub <pub.der> [--force]");
    eprintln!("  rageshake_decrypt key-info <pub.der>");
}

fn main() -> ExitCode {
    let args: Vec<String> = env::args().skip(1).collect();
    let res = match args.first().map(String::as_str) {
        Some("keygen") => run_keygen(&args[1..]),
        Some("key-info") => run_key_info(&args[1..]),
        _ => run_decrypt(&args),
    };
    match res {
        Ok(()) => ExitCode::SUCCESS,
        Err(msg) => {
            eprintln!("error: {msg}");
            ExitCode::FAILURE
        }
    }
}
