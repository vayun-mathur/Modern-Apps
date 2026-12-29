# AGENTS.md — library/room/ (':library:room')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/room/` + allowed shared modules. Do not root-scan.

- Gradle: :library:room / dir: library/room/
- Package roots present: (pure-Kotlin Room3 + SQLCipher wiring — single package)
- Entry files: RoomRepository.kt (no MainActivity/Route — library)
- Deps: :library (permission-free; SqlCipherDbCodec implements base's DbBackupCodec)
- Metadata: metadata_data/library-room.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** Room 3 + SQLCipher wiring for every app database. Apps never call `buildDatabase()` — they subclass `RoomRepository` and apply `implementRoom(libs)`.
**How to use:** `abstract class XxxRepository : RoomRepository` → `implementRoom(libs)` in the module build file → committed schemas under the app's `schemas/` (read single files only, never scan).
**Entry points:** `RoomRepository.kt` → `SqlCipher.kt` → `SqlCipherRawKey.kt`.
**Encryption & startup KDF:** Auto-managed Keystore databases (`encryptionPassword == null`) read the 16-byte SQLCipher v4 salt from header bytes `0..15` (or mint one for a brand-new database), derive the 32-byte PBKDF2-HMAC-SHA512 (256,000-iteration) key once, cache it wrapped by `DatabaseHelper`'s AndroidKeyStore AES-GCM key in `secure_prefs`, and pass SQLCipher's 99-byte `x'<64hex><32hex>'` raw-key+salt literal to `SQLCipherDriver`. Subsequent opens skip PBKDF2 and use Room's default WAL multi-connection pool; `SqlCipherDbCodec` backups remain passphrase-compatible because the header salt matches the derived key. Explicit user-password opens (`encryptionPassword != null`) and any raw-key fallback pass the passphrase directly, never cache raw keys, and cap Room at a single connection.
**Seccomp metadata:** `src/main/AndroidManifest.xml` declares `<meta-data android:name="com.vayunmathur.seccomp.ALLOW_MLOCK" android:value="true" />` so apps bundling `:library:room` automatically authorize `mlock`/`munlock` for SQLCipher key pinning in `:library:seccomp` without adding a Gradle dependency between the two libraries.
**Gotchas:** The literal string `androidx.room.` is lint-flagged even in comments — write `Room` in prose. Schema migrations must be tested with the actual old DB, not fresh installs.

## Key files
- `src/main/AndroidManifest.xml` — merges `com.vayunmathur.seccomp.ALLOW_MLOCK` metadata into Room/SQLCipher apps
- com/vayunmathur/library/room/RoomRepository.kt — subclass this, never `buildDatabase()`
- com/vayunmathur/library/room/SqlCipher.kt
- com/vayunmathur/library/room/SqlCipherRawKey.kt — SQLCipher v4 PBKDF2 derivation, header-salt inspection, raw-key literal formatting, and `DatabaseHelper` cache lookup
- com/vayunmathur/library/room/SqlCipherDbCodec.kt

## Verify (this module only)
```
./gradlew :library:room:compileDevKotlin
./gradlew :library:room:lint
```
