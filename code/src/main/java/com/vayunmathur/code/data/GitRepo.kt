package com.vayunmathur.code.data

import com.vayunmathur.code.domain.DiffRow
import com.vayunmathur.code.domain.parseUnifiedDiff
import com.vayunmathur.code.network.Networking
import com.vayunmathur.code.platform.GitNative
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException

/** Current repository status: the branch plus the three change buckets, each a list of paths. */
@Serializable
data class GitStatus(
    val branch: String,
    val staged: List<String>,
    val unstaged: List<String>,
    val untracked: List<String>,
) {
    val isClean: Boolean get() = staged.isEmpty() && unstaged.isEmpty() && untracked.isEmpty()
}

/** One entry in the commit log. */
@Serializable
data class GitCommitInfo(
    val shortId: String,
    val message: String,
    val author: String,
    val timeSeconds: Long,
)

/**
 * IO-only facade over the pure-Rust Git engine (`libcode_git.so` via [GitNative]). Every call
 * opens the repository fresh on disk so callers hold no native handles; all methods block and
 * must run off the main thread (the ViewModel dispatches them on `Dispatchers.IO`).
 *
 * Remote auth is HTTPS + Personal Access Token (Smart HTTP v1 via [Networking] and
 * `:library:network`) plus local filesystem / `file://` remotes.
 */
@Suppress("TooManyFunctions")
object GitRepo {
    /** Abbreviated commit id length shown in the log. */
    const val SHORT_ID_LENGTH = 7

    private val json = Json { ignoreUnknownKeys = true }

    /** True if [dir] contains a `.git` directory or gitdir file. */
    fun isRepo(dir: File): Boolean =
        if (GitNative.available) {
            GitNative.isRepo(dir.absolutePath)
        } else {
            File(dir, ".git").exists()
        }

    /** Initializes a standard working-tree Git repository at [dir]. */
    fun init(dir: File) {
        decodeUnit(GitNative.init(dir.absolutePath, bare = false))
    }

    /** Initializes a bare Git repository at [dir]. */
    fun initBare(dir: File) {
        decodeUnit(GitNative.init(dir.absolutePath, bare = true))
    }

    /** Returns the active branch short name (or detached commit hex) for [dir]. */
    fun currentBranch(dir: File): String = decode(GitNative.currentBranch(dir.absolutePath), String.serializer())

    /** Computes staged, unstaged, and untracked changes for [dir]. */
    fun status(dir: File): GitStatus = decode(GitNative.status(dir.absolutePath), GitStatus.serializer())

    /** Stages [path] (or its deletion if absent on disk) in [dir]. */
    fun stage(
        dir: File,
        path: String,
    ) {
        decodeUnit(GitNative.stage(dir.absolutePath, path))
    }

    /** Unstages [path], restoring its index entry to `HEAD` (or removing it if unborn/new). */
    fun unstage(
        dir: File,
        path: String,
    ) {
        decodeUnit(GitNative.unstage(dir.absolutePath, path))
    }

    /** Commits the current index in [dir] and returns the [SHORT_ID_LENGTH]-char short SHA. */
    fun commit(
        dir: File,
        message: String,
        name: String,
        email: String,
    ): String = decode(GitNative.commit(dir.absolutePath, message, name, email), String.serializer())

    /** Returns up to [max] commits reachable from `HEAD` (empty on an unborn repository). */
    fun log(
        dir: File,
        max: Int = 50,
    ): List<GitCommitInfo> = decode(GitNative.log(dir.absolutePath, max), ListSerializer(GitCommitInfo.serializer()))

    /** Unified diff for [path]; [staged] chooses the index-vs-HEAD diff over the worktree one. */
    fun diff(
        dir: File,
        path: String,
        staged: Boolean,
    ): String = decode(GitNative.diff(dir.absolutePath, path, staged), String.serializer())

    /** The [diff] for [path] parsed into aligned rows for the side-by-side viewer. */
    fun structuredDiff(
        dir: File,
        path: String,
        staged: Boolean,
    ): List<DiffRow> = parseUnifiedDiff(diff(dir, path, staged))

    /** Lists local branch short names sorted ascending. */
    fun branches(dir: File): List<String> =
        decode(GitNative.branches(dir.absolutePath), ListSerializer(String.serializer()))

    /** Creates local branch [name] at the current `HEAD` commit. */
    fun createBranch(
        dir: File,
        name: String,
    ) {
        decodeUnit(GitNative.createBranch(dir.absolutePath, name))
    }

    /** Checks out existing local branch [name], updating `HEAD`, index, and working tree. */
    fun checkout(
        dir: File,
        name: String,
    ) {
        decodeUnit(GitNative.checkout(dir.absolutePath, name))
    }

    /** Clones [url] (HTTPS Smart Protocol v1 or local path/`file://`) into [dir]. */
    fun clone(
        url: String,
        dir: File,
        username: String,
        token: String,
    ) {
        Networking.ensureNativeBridgeReady()
        decodeUnit(GitNative.clone(url, dir.absolutePath, username, token))
    }

    /** Pulls from the configured remote into [dir]. */
    fun pull(
        dir: File,
        username: String,
        token: String,
    ) {
        Networking.ensureNativeBridgeReady()
        decodeUnit(GitNative.pull(dir.absolutePath, username, token))
    }

    /** Pushes the active branch of [dir] to its configured remote. */
    fun push(
        dir: File,
        username: String,
        token: String,
    ) {
        Networking.ensureNativeBridgeReady()
        decodeUnit(GitNative.push(dir.absolutePath, username, token))
    }

    private fun decodeUnit(raw: String) {
        decode(raw, Boolean.serializer())
    }

    private fun <T> decode(
        raw: String,
        deserializer: DeserializationStrategy<T>,
    ): T {
        val obj = parseEnvelopeObject(raw) ?: throw IllegalStateException("Malformed Git native response")
        throwIfEnvelopeError(obj)
        val payload = obj["ok"]
        return payload?.let { decodeElementSafe(it, deserializer) }
            ?: throw IllegalStateException("Failed to decode Git native payload")
    }

    private fun throwIfEnvelopeError(obj: JsonObject) {
        val err = obj["err"]?.jsonPrimitive?.contentOrNull ?: return
        val kind = obj["kind"]?.jsonPrimitive?.contentOrNull
        if (kind == "io") throw IOException(err)
        throw IllegalStateException(err)
    }

    private fun parseEnvelopeObject(raw: String): JsonObject? =
        runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()

    private fun <T> decodeElementSafe(
        element: JsonElement,
        deserializer: DeserializationStrategy<T>,
    ): T? = runCatching { json.decodeFromJsonElement(deserializer, element) }.getOrNull()
}
