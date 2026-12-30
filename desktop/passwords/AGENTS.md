# AGENTS.md — desktop/passwords/ (':desktop:passwords')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `desktop/passwords/` + allowed shared modules. Do not root-scan.

- Gradle: :desktop:passwords / dir: desktop/passwords/
- Targets: JVM desktop only (JDK 25 / Panama FFM; overrides `common-conventions-jvm` toolchain)
- Package roots present: com.vayunmathur.desktop.passwords (plain Kotlin, no Compose)
- Entry files: Main.kt, PasswordSync.kt, PasswordVault.kt, KdbxCompat.kt
- Deps: :library:everysync-core, kotlinx-coroutines-core, kotlinx-serialization-json (all via catalog)
- Metadata: none (CLI shell, no app metadata)
- Rust: no (consumes e2ee_pqc host lib via core's JvmPqcCrypto) / screenshotTest: no

## Overview
**Purpose:** Desktop JVM shell on the shared EverySync core for the passwords vault (Phase 2a). Syncs `RemotePassword` records over `JvmRelayTransport` through the shared `SyncDriver` + `PasswordKind` merge. No Compose UI yet — UI lands after the core proves.
**Key features:**
- File-backed `PasswordVault` implementing core `SyncSink<RemotePassword>` and `RelayStore<RemotePassword>` with hard-delete semantics, `Dispatchers.IO` file I/O, and batched `upsertLocal`
- One-shot `PasswordSync.syncOnce` via shared `SyncDriver` (null or partially-undecryptable pull aborts, never merges a failed pull)
- `KdbxCompat` KeePass-style CSV/JSON interchange using verbatim shared `EntryMapper` key names (handles UTF-8 BOM and multiline quoted fields)
- `Main.kt` CLI: init transport, resolve 32-byte vault key (CLI arg → `EVERYSYNC_VAULT_KEY_B64` → `vault-<vaultId>.key` → fresh key without clobbering corrupt key files), sync once, zero key bytes, print counts
**Architecture / data-flow:** `Main` (`FileSecureStore` + `JvmRelayTransport.init`) → `PasswordSync.syncOnce` (pullRecords since 0 → fold → `SyncDriver.drive` → append) → `PasswordVault` (`passwords-<vaultId>.json` rows + `snapshots-password-<vaultId>.tsv` baselines on disk).
**Entry points + reading order:** `Main.kt` → `PasswordSync.kt` → `PasswordVault.kt` → `KdbxCompat.kt`.
**Gotchas:**
- Passwords HARD-delete: `listLocal` never returns deleted rows; `delete()` removes the row and keeps the baseline snapshot so the merge reads "baseline present + row absent" as a local delete. Only explicit `deleted=true` relay envelopes delete (see `PasswordKind`).
- Relay log is append-only: `syncOnce` folds the FULL log (last envelope per uid wins) before driving; a null or partially-undecryptable pull aborts the cycle.
- Security & corruption hygiene: all local directories/files are created with owner-only POSIX permissions (`0700`/`0600`); `vaultId` is validated against path traversal and checked on every `SyncSink` call; corrupt `passwords-*.json` throws `LocalReadException` without quoting plaintext JSON and preserves the file; corrupt snapshot TSVs recover safely to an empty baseline; existing corrupt `vault-*.key` files are never overwritten.
- `KdbxCompat` carries field maps only — no new crypto, no KDBX encryption.
- JVM-only module: no `Toast`, no `Icon`/`Scaffold`, no Compose, no Room strings.

## Key files
- com/vayunmathur/desktop/passwords/PasswordVault.kt — file JSON store + SyncSink/RelayStore with hard-delete rule
- com/vayunmathur/desktop/passwords/PasswordSync.kt — owner-only atomic I/O, `FileSecureStore`, `VaultKeyFile`, `PasswordSync.syncOnce`
- com/vayunmathur/desktop/passwords/KdbxCompat.kt — KeePassXC-compat field-map import/export
- com/vayunmathur/desktop/passwords/Main.kt — CLI entry (sync once, print counts)

## Verify (this module only)
```
./gradlew :desktop:passwords:compileKotlin :desktop:passwords:test
```
