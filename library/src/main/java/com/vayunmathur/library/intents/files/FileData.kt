package com.vayunmathur.library.intents.files

import kotlinx.serialization.Serializable

/**
 * Shared wire DTOs for the files app's cross-app assistant intent
 * ([com.vayunmathur.library.util.AssistantIntent]): `SearchFilesIntent` in
 * `com.vayunmathur.files.intents`, answered only for a co-signed caller behind
 * `com.vayunmathur.files.permissions.ACCESS_FILES`.
 *
 * Name search only, metadata only by design: a hit carries the display name,
 * a short containing-folder label, size and modification time. It never
 * carries file contents, never a full path (the folder is a display label,
 * not a resolvable path), and there is no move/copy/delete or open-by-path
 * follow-up — the user acts on results in the Files app itself.
 *
 * Every field has a default so older/newer callers can omit fields without
 * breaking decode (library DTO-compat rule).
 */

/** Search file names containing [query] (case-insensitive); blank returns nothing provider-side. */
@Serializable
data class FileSearchQuery(
    val query: String = "",
    val limit: Int = 5,
)

/**
 * One file-name hit as the assistant sees it.
 *
 * @property name display file name (provider-truncated to 120 chars).
 * @property directoryLabel containing folder's display label only (e.g. `Download`),
 *  never a full or resolvable path; empty when unknown.
 * @property sizeBytes file size in bytes, or null for folders/unknown.
 * @property modifiedMillis last-modified time as epoch milliseconds (0 when unknown).
 */
@Serializable
data class FileHitData(
    val name: String = "",
    val directoryLabel: String = "",
    val sizeBytes: Long? = null,
    val modifiedMillis: Long = 0L,
    val isDirectory: Boolean = false,
)
