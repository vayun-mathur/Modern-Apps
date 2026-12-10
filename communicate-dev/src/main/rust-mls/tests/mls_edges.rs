//! Boundary and malformed-input tests for the communicate MLS crate.
//!
//! Extends `src/tests.rs` without duplicating it: that suite covers identity, snapshot, the
//! happy-path closed loop and garbage framing. These tests cover key-package validation,
//! welcome/message envelope boundaries, member removal, and snapshot/identity parser edges.

use communicate_mls::group;
use communicate_mls::keys;
use communicate_mls::message::{payload_kind, PayloadKind};
use communicate_mls::store::SnapshotProvider;

fn alice_id() -> Result<Vec<u8>, String> {
    Ok(keys::serialize_identity(
        &keys::generate_identity("+15550001111").map_err(|e| e.to_string())?,
    ))
}

fn bob_parts() -> Result<(Vec<u8>, Vec<u8>), String> {
    let bob = keys::generate_identity("+15550002222").map_err(|e| e.to_string())?;
    Ok((SnapshotProvider::fresh().snapshot(), keys::serialize_identity(&bob)))
}

#[test]
fn key_package_rejects_bad_snapshot_and_identity() -> Result<(), String> {
    let (_, bob_id) = bob_parts()?;
    assert!(group::build_key_package(b"not-a-snapshot-at-all!!!!!!!!!!!!!!", &bob_id).is_err());
    assert!(group::build_key_package(&[], b"short").is_err());
    assert!(group::build_key_package(&[], &[]).is_err());
    Ok(())
}

#[test]
fn add_members_rejects_empty_key_packages() -> Result<(), String> {
    let store = SnapshotProvider::fresh().snapshot();
    let alice = alice_id()?;
    let created = group::create_group(&store, &alice).map_err(|e| e.to_string())?;
    assert!(group::add_members(&created.storage, &alice, &created.group_id, &[]).is_err());
    Ok(())
}

#[test]
fn create_group_rejects_empty_identity_and_bad_storage() -> Result<(), String> {
    assert!(group::create_group(&[], &[]).is_err());
    assert!(group::create_group(&SnapshotProvider::fresh().snapshot(), b"junk").is_err());
    Ok(())
}

#[test]
fn welcome_envelope_boundaries_are_rejected() -> Result<(), String> {
    let (store_bob, bob_id) = bob_parts()?;
    let alice = alice_id()?;
    let (store_bob_after, bob_kp) =
        group::build_key_package(&store_bob, &bob_id).map_err(|e| e.to_string())?;
    let created = group::create_group(&[], &alice).map_err(|e| e.to_string())?;
    let added = group::add_members(&created.storage, &alice, &created.group_id, &[bob_kp])
        .map_err(|e| e.to_string())?;
    assert_eq!(payload_kind(&added.welcome), PayloadKind::Welcome);
    let mut truncated = added.welcome.clone();
    truncated.truncate(added.welcome.len() / 2);
    assert!(group::join_group(&store_bob_after, &truncated).is_err());
    let mut bad_magic = added.welcome.clone();
    if let Some(first) = bad_magic.get_mut(0) {
        *first = b'X';
    }
    assert!(group::join_group(&store_bob_after, &bad_magic).is_err());
    let mut trailing = added.welcome.clone();
    trailing.push(0xFF);
    assert!(group::join_group(&store_bob_after, &trailing).is_err());
    assert!(group::join_group(&store_bob_after, &[]).is_err());
    Ok(())
}

#[test]
fn message_envelope_boundaries_are_rejected() -> Result<(), String> {
    let (store_bob, bob_id) = bob_parts()?;
    let alice = alice_id()?;
    let (store_bob_after, bob_kp) =
        group::build_key_package(&store_bob, &bob_id).map_err(|e| e.to_string())?;
    let created = group::create_group(&[], &alice).map_err(|e| e.to_string())?;
    let added = group::add_members(&created.storage, &alice, &created.group_id, &[bob_kp])
        .map_err(|e| e.to_string())?;
    let (_, bob_gid) =
        group::join_group(&store_bob_after, &added.welcome).map_err(|e| e.to_string())?;
    let enc = group::encrypt(&added.storage, &alice, &created.group_id, b"ping")
        .map_err(|e| e.to_string())?;
    assert_eq!(payload_kind(&enc.payload), PayloadKind::Message);
    let mut tampered = enc.payload.clone();
    if let Some(last) = tampered.last_mut() {
        *last ^= 1;
    }
    assert!(group::decrypt(&store_bob_after, &bob_gid, &tampered).is_err());
    let mut bad_magic = enc.payload.clone();
    if let Some(first) = bad_magic.get_mut(0) {
        *first = b'X';
    }
    assert!(group::decrypt(&store_bob_after, &bob_gid, &bad_magic).is_err());
    assert!(group::decrypt(&store_bob_after, &bob_gid, &[]).is_err());
    assert!(group::decrypt(&store_bob_after, b"unknown-group", &enc.payload).is_err());
    Ok(())
}

#[test]
fn removed_member_can_no_longer_decrypt() -> Result<(), String> {
    let (store_bob, bob_id) = bob_parts()?;
    let alice = alice_id()?;
    let (store_bob_after, bob_kp) =
        group::build_key_package(&store_bob, &bob_id).map_err(|e| e.to_string())?;
    let created = group::create_group(&[], &alice).map_err(|e| e.to_string())?;
    let added = group::add_members(&created.storage, &alice, &created.group_id, &[bob_kp])
        .map_err(|e| e.to_string())?;
    let (store_bob_joined, bob_gid) =
        group::join_group(&store_bob_after, &added.welcome).map_err(|e| e.to_string())?;
    let (storage_after_remove, _commit) =
        group::remove_members(&added.storage, &alice, &created.group_id, &[1])
            .map_err(|e| e.to_string())?;
    assert!(group::remove_members(&added.storage, &alice, &created.group_id, &[]).is_err());
    let enc = group::encrypt(&storage_after_remove, &alice, &created.group_id, b"after removal")
        .map_err(|e| e.to_string())?;
    assert!(group::decrypt(&store_bob_joined, &bob_gid, &enc.payload).is_err());
    Ok(())
}

#[test]
fn remaining_member_merges_framed_add_and_remove_commits() -> Result<(), String> {
    let (store_bob, bob_id) = bob_parts()?;
    let carol = keys::generate_identity("+15550003333").map_err(|e| e.to_string())?;
    let carol_id = keys::serialize_identity(&carol);
    let alice = alice_id()?;

    let (store_bob, bob_kp) =
        group::build_key_package(&store_bob, &bob_id).map_err(|e| e.to_string())?;
    let (store_carol, carol_kp) =
        group::build_key_package(&[], &carol_id).map_err(|e| e.to_string())?;

    // Alice creates group and adds Bob.
    let created = group::create_group(&[], &alice).map_err(|e| e.to_string())?;
    let added_bob = group::add_members(&created.storage, &alice, &created.group_id, &[bob_kp])
        .map_err(|e| e.to_string())?;
    assert_eq!(payload_kind(&added_bob.commit), PayloadKind::Message);
    let (store_bob, bob_gid) =
        group::join_group(&store_bob, &added_bob.welcome).map_err(|e| e.to_string())?;

    // Alice adds Carol; Bob merges the framed add-commit to advance epochs.
    let added_carol =
        group::add_members(&added_bob.storage, &alice, &created.group_id, &[carol_kp])
            .map_err(|e| e.to_string())?;
    assert_eq!(payload_kind(&added_carol.commit), PayloadKind::Message);
    let merged_add =
        group::decrypt(&store_bob, &bob_gid, &added_carol.commit).map_err(|e| e.to_string())?;
    assert!(!merged_add.is_application);
    let (store_carol, carol_gid) =
        group::join_group(&store_carol, &added_carol.welcome).map_err(|e| e.to_string())?;

    // Alice removes Carol (leaf 2); Bob merges the framed removal commit and keeps reading.
    let (store_alice_after, remove_commit) =
        group::remove_members(&added_carol.storage, &alice, &created.group_id, &[2])
            .map_err(|e| e.to_string())?;
    assert_eq!(payload_kind(&remove_commit), PayloadKind::Message);
    let merged_remove =
        group::decrypt(&merged_add.storage, &bob_gid, &remove_commit).map_err(|e| e.to_string())?;
    assert!(!merged_remove.is_application);

    let enc = group::encrypt(&store_alice_after, &alice, &created.group_id, b"post-remove")
        .map_err(|e| e.to_string())?;
    let dec_bob = group::decrypt(&merged_remove.storage, &bob_gid, &enc.payload)
        .map_err(|e| e.to_string())?;
    assert!(dec_bob.is_application);
    assert_eq!(dec_bob.plaintext, b"post-remove");
    assert!(group::decrypt(&store_carol, &carol_gid, &enc.payload).is_err());
    Ok(())
}

#[test]
fn identity_and_snapshot_reject_mismatched_keypair_and_trailing_bytes() -> Result<(), String> {
    let mut state = keys::generate_identity("+15550004444").map_err(|e| e.to_string())?;
    let mut serialized = keys::serialize_identity(&state);
    serialized.push(0xAA);
    assert!(keys::parse_identity(&serialized).is_err());

    if let Some(first) = state.sign_public.get_mut(0) {
        *first ^= 0xFF;
    }
    let bad_pair = keys::serialize_identity(&state);
    assert!(keys::parse_identity(&bad_pair).is_err());

    let mut snap = SnapshotProvider::fresh().snapshot();
    snap.push(0x42);
    assert!(SnapshotProvider::restore(&snap).is_err());
    Ok(())
}
