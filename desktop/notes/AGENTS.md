# AGENTS.md — desktop/notes/ (':desktop:notes')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside
> `desktop/notes/` + `settings.gradle.kts` (append include only) plus
> read-only access to the shared contracts. Do NOT touch
> `library/everysync-core`, `todo/`, `notes/`, `desktop/passwords`, or Apple dirs.

- Gradle: :desktop:notes / dir: desktop/notes/
- Targets: JVM desktop only (JDK 25 / Panama FFM; overrides `common-conventions-jvm` toolchain, no Compose UI yet)
- Package: `com.vayunmathur.desktop.notes` (and `systemsinks/{linux,windows}`)
- Entry files: `Main.kt` (CLI), `NoteSync.kt` (driver), `NoteVault.kt`, `TodoView.kt`
- Deps: `:library:everysync-core` (merge, DTOs, `JvmRelayTransport`), kotlinx-coroutines-core
- Metadata: none (desktop shells have none by design)
- Rust: no (PQC via core's JVM actual)

## Overview
**Purpose:** Desktop Notes JVM shell on the shared core: syncs the
`notes:<vaultId>`, `todos:<vaultId>`, and `notes-blobs:<vaultId>` relay
channels once via `SyncDriver` and prints counts, and hosts the Linux EDS
(`systemsinks/linux/`) and Windows read-only mirror (`systemsinks/windows/`)
system-sink providers. Windows renders todos inside the Notes UI
(`TodoView.todosAsNotes` projection, writes back via `updateTodoFromNote`).

**Key files**
- `Main.kt` — CLI entry: syncs notes, todos, and blobs using persistent
  `FileSecureStore(dataDir)`; accepts vault key via CLI arg or
  `EVERYSYNC_VAULT_KEY_B64` (32-byte AES-256 base64), zeroes key bytes on exit.
- `NoteSync.kt` — `NoteSync` driver and `FileBlobStore`.
- `FileSecureStore.kt` — owner-only (`0600`) file-backed `SecureStore` under
  `dataDir/secure/`.
- `NoteVault.kt` — `SyncSink<RemoteNote>` + `RelayStore<RemoteNote>` with
  SOFT-delete (tombstones persist; `listLocal` includes deleted).
- `TodoView.kt` — `SyncSink<RemoteTodo>` + `RelayStore<RemoteTodo>`, same
  tombstone semantics, plus the Windows todos-view projection.
- `MarkdownBridge.kt` — `NoteBody` → markdown export (no Android deps).
- `systemsinks/FileStoreIo.kt` — shared path-safe ID validation, owner-only
  (`0700`/`0600`) atomic file I/O, and corrupt-safe TSV snapshot persistence.
- `systemsinks/JsonVaultStore.kt` — shared `Dispatchers.IO` JSON+snapshot store
  with batched upserts and secret-safe `LocalReadException` handling.
- `systemsinks/linux/` — `EdsBridge.kt` (Panama FFM stub for `ecal-2.0`/`ebook-2.0`),
  `EdsCalendarSink.kt`, `EdsContactsSink.kt`, `EdsTodoSink.kt`, `EdsSync.kt`.
- `systemsinks/windows/` — read-only `WindowsCalendarMirror`,
  `WindowsContactsMirror` (`WindowsMirrors.kt`), and `WindowsSync.kt`.

**Invariants:** failed/partially-undecryptable pull = abort, never empty;
tombstone-only delete; reorder is not an edit (`position` stripped from merge
hashes); `notes`/`createdAt` persist verbatim on todos; corrupt local JSON
throws `LocalReadException` without leaking file content or clobbering disk;
corrupt snapshot TSVs recover to empty baseline; all local files use owner-only
(`0600`) permissions inside `0700` directories; `CancellationException` always
propagates.

## Verify (this module only)
```
./gradlew :desktop:notes:compileKotlin :desktop:notes:test
```
Files <350 lines, no Android imports.
