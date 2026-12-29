package com.vayunmathur.code.platform

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.log.NativeLoader

/**
 * Guarded JNI bridge to the pure-Rust Git engine (`libcode_git.so`, built from
 * `code/src/main/rust-git/`).
 *
 * Loads the native library once via [NativeLoader]; [available] reports whether the `.so` loaded
 * cleanly so class initialization never fails. Every mutating or fallible native method returns a
 * JSON envelope (`{"ok":...}` or `{"err":"...","kind":"io"|"state"}`) decoded by `GitRepo`.
 */
@Suppress("TooManyFunctions")
object GitNative {
    private const val TAG = "GitNative"

    /** True when `libcode_git.so` loaded successfully for the current ABI. */
    val available: Boolean = NativeLoader.load("code_git", TAG)

    @Volatile
    private var httpBridgeInitialized: Boolean = false

    private external fun nativeInitHttpBridge(): Boolean

    private external fun nativeIsRepo(dir: String): Boolean

    private external fun nativeInit(
        dir: String,
        bare: Boolean,
    ): String?

    private external fun nativeCurrentBranch(dir: String): String?

    private external fun nativeStatus(dir: String): String?

    private external fun nativeStage(
        dir: String,
        path: String,
    ): String?

    private external fun nativeUnstage(
        dir: String,
        path: String,
    ): String?

    private external fun nativeCommit(
        dir: String,
        message: String,
        name: String,
        email: String,
    ): String?

    private external fun nativeLog(
        dir: String,
        max: Int,
    ): String?

    private external fun nativeDiff(
        dir: String,
        path: String,
        staged: Boolean,
    ): String?

    private external fun nativeBranches(dir: String): String?

    private external fun nativeCreateBranch(
        dir: String,
        name: String,
    ): String?

    private external fun nativeCheckout(
        dir: String,
        name: String,
    ): String?

    private external fun nativeClone(
        url: String,
        dir: String,
        username: String,
        token: String,
    ): String?

    private external fun nativePull(
        dir: String,
        username: String,
        token: String,
    ): String?

    private external fun nativePush(
        dir: String,
        username: String,
        token: String,
    ): String?

    /** Caches the `NativeHttpBridge` JNI handle in Rust; safe to call repeatedly. */
    fun initHttpBridge(): Boolean {
        if (!available) return false
        if (httpBridgeInitialized) return true
        return try {
            val ok = nativeInitHttpBridge()
            if (ok) httpBridgeInitialized = true
            ok
        } catch (e: UnsatisfiedLinkError) {
            runCatching { Log.error(TAG, "Native HTTP bridge init unavailable", e) }
            false
        }
    }

    /** True if [dir] contains a `.git` directory or gitdir file. */
    fun isRepo(dir: String): Boolean {
        if (!available) return false
        return try {
            nativeIsRepo(dir)
        } catch (e: UnsatisfiedLinkError) {
            runCatching { Log.error(TAG, "nativeIsRepo unavailable", e) }
            false
        }
    }

    /** Initializes a normal or bare repository at [dir]. */
    fun init(
        dir: String,
        bare: Boolean,
    ): String = invoke("init") { nativeInit(dir, bare) }

    /** Returns the JSON envelope with the current branch name of [dir]. */
    fun currentBranch(dir: String): String = invoke("currentBranch") { nativeCurrentBranch(dir) }

    /** Returns the JSON envelope with repository status for [dir]. */
    fun status(dir: String): String = invoke("status") { nativeStatus(dir) }

    /** Stages [path] (or its deletion) in [dir]. */
    fun stage(
        dir: String,
        path: String,
    ): String = invoke("stage") { nativeStage(dir, path) }

    /** Unstages [path] in [dir]. */
    fun unstage(
        dir: String,
        path: String,
    ): String = invoke("unstage") { nativeUnstage(dir, path) }

    /** Commits staged index changes in [dir] and returns the short id envelope. */
    fun commit(
        dir: String,
        message: String,
        name: String,
        email: String,
    ): String = invoke("commit") { nativeCommit(dir, message, name, email) }

    /** Returns the JSON envelope with up to [max] commits from [dir]. */
    fun log(
        dir: String,
        max: Int,
    ): String = invoke("log") { nativeLog(dir, max) }

    /** Returns the JSON envelope with the unified diff for [path]. */
    fun diff(
        dir: String,
        path: String,
        staged: Boolean,
    ): String = invoke("diff") { nativeDiff(dir, path, staged) }

    /** Returns the JSON envelope with local branch names in [dir]. */
    fun branches(dir: String): String = invoke("branches") { nativeBranches(dir) }

    /** Creates branch [name] at HEAD in [dir]. */
    fun createBranch(
        dir: String,
        name: String,
    ): String = invoke("createBranch") { nativeCreateBranch(dir, name) }

    /** Checks out branch [name] in [dir]. */
    fun checkout(
        dir: String,
        name: String,
    ): String = invoke("checkout") { nativeCheckout(dir, name) }

    /** Clones [url] into [dir] with optional Basic-auth credentials. */
    fun clone(
        url: String,
        dir: String,
        username: String,
        token: String,
    ): String = invoke("clone") { nativeClone(url, dir, username, token) }

    /** Pulls from the configured remote into [dir]. */
    fun pull(
        dir: String,
        username: String,
        token: String,
    ): String = invoke("pull") { nativePull(dir, username, token) }

    /** Pushes the active branch of [dir] to its configured remote. */
    fun push(
        dir: String,
        username: String,
        token: String,
    ): String = invoke("push") { nativePush(dir, username, token) }

    private inline fun invoke(
        op: String,
        call: () -> String?,
    ): String {
        check(available) { "Git native engine unavailable" }
        val result =
            try {
                call()
            } catch (e: UnsatisfiedLinkError) {
                runCatching { Log.error(TAG, "Git native $op symbol unavailable", e) }
                throw IllegalStateException("Git native $op unavailable", e)
            }
        return checkNotNull(result) { "Git native $op returned null" }
    }
}
