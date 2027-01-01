# AGENTS.md — library/room/ (':library:room')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/room/` + allowed shared modules. Do not root-scan.

- Gradle: :library:room / dir: library/room/
- Package roots present: (pure-Kotlin Room3 + `sqlite-framework` wiring — single package)
- Entry files: RoomRepository.kt (no MainActivity/Route — library)
- Deps: :library (permission-free; `SqlCipherDbCodec` implements base's `DbBackupCodec`), `androidx.sqlite:sqlite-framework`
- Metadata: metadata_data/library-room.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** Room 3 + Android framework SQLite (`AndroidSQLiteDriver`) wiring for every app database, plus a pure-Kotlin, cryptographically verified SQLCipher v4 -> plaintext SQLite migrator for pre-existing encrypted databases. Apps never call `buildDatabase()` — they subclass `RoomRepository` and apply `implementRoom(libs)`.
**How to use:** `abstract class XxxRepository : RoomRepository` -> `implementRoom(libs)` in the module build file -> committed schemas under the app's `schemas/` (read single files only, never scan).
**Entry points:** `RoomRepository.kt` -> `SqlCipher.kt` -> `SqlCipherMigrator.kt` -> `SqlCipherV4Decryptor.kt` / `SqlCipherRawKey.kt`.
**Storage & SQLCipher v4 migration:** All new and migrated Room databases open directly on Android's OS `sqlite-framework` (`AndroidSQLiteDriver`) with Room's default WAL multi-connection pool and zero third-party native SQLite binaries (relying on Android's file-based encryption; `:photos`'s `VaultRepository` additionally encrypts `VaultPhoto.name` with AES-256-GCM under the vault password alongside encrypted vault files). When an existing SQLCipher v4 database file is encountered on open, `SqlCipherMigrator` runs an atomic, fail-closed migration: it refuses if a hot rollback journal (`-journal`) is present, replays any committed frames from an uncheckpointed `-wal` sidecar (discarding uncommitted or corrupt trailing frames), verifies per-page HMAC-SHA512 before AES-256-CBC decryption (supporting both `DatabaseHelper` cached 32-byte raw keys and PBKDF2-HMAC-SHA512 256,000-iteration passphrase derivation), fsyncs the candidate plaintext `.tmp` file, verifies `PRAGMA integrity_check` == `"ok"` and `sqlite_master` readability, and atomically swaps via `.sqlcipher-bak-*` backups with full rollback on any error. `SqlCipherDbCodec` (`RoomDbCodec`) exports consistent WAL-checkpointed plaintext SQLite backups (or transparently decrypts unmigrated SQLCipher databases) and restores both plaintext and legacy SQLCipher v4 backups using the same verified temp-swap contract.
**Seccomp:** `:library:room` declares no seccomp `<meta-data>` overrides and requires no `mlock`/`munlock` syscalls.
**Gotchas:** The literal string `androidx.room.` is lint-flagged even in comments — write `Room` in prose. Schema migrations must be tested with the actual old DB, not fresh installs.

## Key files
- `src/main/AndroidManifest.xml` — minimal empty library manifest (no `ALLOW_MLOCK`)
- com/vayunmathur/library/room/RoomRepository.kt — subclass this, never `buildDatabase()`
- com/vayunmathur/library/room/SqlCipher.kt — `buildDatabase` / `buildDatabaseUncached` over `AndroidSQLiteDriver`, Direct Boot move, and automatic SQLCipher v4 migration hook
- com/vayunmathur/library/room/SqlCipherMigrator.kt — fail-closed migration orchestration, `PRAGMA integrity_check` verification, and atomic `.sqlcipher-bak-*` swap/rollback
- com/vayunmathur/library/room/SqlCipherV4Decryptor.kt — pure-Kotlin SQLCipher v4 page + WAL decryptor (HMAC-SHA512 verify, AES-256-CBC decrypt, WAL frame/checksum replay, hot-journal detection)
- com/vayunmathur/library/room/SqlCipherRawKey.kt — SQLCipher v4 PBKDF2-HMAC-SHA512 key derivation and header-salt inspection
- com/vayunmathur/library/room/SqlCipherDbCodec.kt — `DbBackupCodec` (`SqlCipherDbCodec` / `RoomDbCodec`) for plaintext and legacy SQLCipher v4 backup export/import
- com/vayunmathur/library/util/RoomHelpers.kt — shared Room 3 `ManyManyMatching`, `MatchingDao`, `databases`/`closeCachedDatabase`, `DatabaseMigrations`, and `DefaultConverters`
- `src/test/resources/sqlcipher_fixtures/` — real SQLCipher 4.22.0 binary fixtures (ASCII passphrase, Unicode passphrase, raw key, uncheckpointed WAL with uncommitted tail, FTS4 `EmailMessageFts`) verified against `BundledSQLiteDriver` in `SqlCipherV4DecryptorTest.kt`

## Verify (this module only)
```
./gradlew :library:room:testDevUnitTest :library:room:lint :library:room:detekt :library:room:ktlintCheck -PformFactor=phone
```
