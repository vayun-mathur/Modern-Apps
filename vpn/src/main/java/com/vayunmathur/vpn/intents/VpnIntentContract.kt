package com.vayunmathur.vpn.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.vayunmathur.vpn.data.VpnConfig
import com.vayunmathur.vpn.service.VpnTunnelService
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * Validated IPC contract for every exported entry point in `:vpn`:
 * - [MainActivity] launch, App Info preferences, and `.conf`/`.mavpn` `ACTION_VIEW` intents
 * - [VpnTunnelService] connect, disconnect, and Always-On restore commands
 *
 * All exported entry points consume only validated values produced here. Raw
 * payloads (which may carry WireGuard private keys or preshared keys) are
 * never echoed in error messages.
 */
object VpnIntentContract {
    /** Maximum byte size for a single WireGuard `.conf` import. */
    const val MAX_CONF_BYTES: Int = 65_536

    /** Maximum byte size for a `.mavpn` ZIP bundle import. */
    const val MAX_BUNDLE_BYTES: Int = 1_048_576

    /** Maximum character length for a serialized [VpnConfig] service extra. */
    const val MAX_CONFIG_JSON_CHARS: Int = 65_536

    private val ALLOWED_IMPORT_SCHEMES = setOf("content", "file")
    private val SYSTEM_FORBIDDEN_ROOTS = listOf("/proc", "/sys")

    /** Validated outcome of parsing a [MainActivity] launch or `onNewIntent` [Intent]. */
    sealed interface LaunchIntent {
        /** Open the normal Tunnels home destination. */
        data object OpenMain : LaunchIntent

        /** Open directly to Settings (`ACTION_APPLICATION_PREFERENCES`). */
        data object OpenSettings : LaunchIntent

        /** Import a validated `.conf` or `.mavpn` URI. */
        data class ImportConfig(
            val uri: Uri,
        ) : LaunchIntent

        /** Reject an unsafe or malformed `ACTION_VIEW` import intent with a user-safe message. */
        data class RejectedImport(
            val message: String,
        ) : LaunchIntent
    }

    /** Validated outcome of parsing a [VpnTunnelService] `onStartCommand` [Intent]. */
    sealed interface TunnelCommand {
        /** System-initiated Always-On or sticky restart (null intent or null action). */
        data object SystemRestore : TunnelCommand

        /** Stop the active tunnel (`ACTION_DISCONNECT`). */
        data object Disconnect : TunnelCommand

        /** Connect the validated [config] (`ACTION_CONNECT`). */
        data class Connect(
            val config: VpnConfig,
        ) : TunnelCommand

        /** Rejected `ACTION_CONNECT` payload; [reason] never contains config contents. */
        data class InvalidConnect(
            val reason: String,
        ) : TunnelCommand

        /** Unrecognized action; ignored safely. */
        data object Unknown : TunnelCommand
    }

    /** Parses and validates an incoming [MainActivity] [Intent]. */
    fun parseLaunchIntent(
        context: Context,
        intent: Intent?,
    ): LaunchIntent {
        intent ?: return LaunchIntent.OpenMain
        return when (intent.action) {
            Intent.ACTION_APPLICATION_PREFERENCES -> LaunchIntent.OpenSettings
            Intent.ACTION_VIEW -> {
                val uri = intent.data
                    ?: return LaunchIntent.RejectedImport("Import failed: missing file")
                validateImportUri(context, uri).fold(
                    onSuccess = { LaunchIntent.ImportConfig(it) },
                    onFailure = {
                        LaunchIntent.RejectedImport(
                            "Import failed: ${it.message ?: "unsupported file source"}",
                        )
                    },
                )
            }
            else -> LaunchIntent.OpenMain
        }
    }

    /**
     * Validates an import [uri] before opening any stream:
     * - Restricts schemes to `content://` and `file://`.
     * - Rejects `content://` URIs whose authority belongs to this app.
     * - Canonicalizes `file://` paths and rejects anything under app-private
     *   storage (`dataDir`, `filesDir`, `cacheDir`, `codeCacheDir`,
     *   `noBackupFilesDir`, `/data/data/<pkg>`, `/data/user/<id>/<pkg>`,
     *   `/data/user_de/<id>/<pkg>`) or `/proc` / `/sys`.
     */
    fun validateImportUri(
        context: Context,
        uri: Uri,
    ): Result<Uri> {
        val scheme = uri.scheme?.lowercase()
        if (scheme !in ALLOWED_IMPORT_SCHEMES) {
            return Result.failure(IllegalArgumentException("unsupported file source"))
        }
        if (scheme == "content") {
            return validateContentUri(context, uri)
        }
        return validateFileUri(context, uri)
    }

    /** Parses and validates a [VpnTunnelService] command [Intent]. */
    fun parseTunnelCommand(intent: Intent?): TunnelCommand {
        if (intent == null || intent.action == null) return TunnelCommand.SystemRestore
        return when (intent.action) {
            VpnTunnelService.ACTION_DISCONNECT -> TunnelCommand.Disconnect
            VpnTunnelService.ACTION_CONNECT -> parseConnectCommand(intent)
            else -> TunnelCommand.Unknown
        }
    }

    private fun parseConnectCommand(intent: Intent): TunnelCommand {
        val raw = intent.getStringExtra(VpnTunnelService.EXTRA_CONFIG_JSON)
        if (raw.isNullOrBlank()) {
            return TunnelCommand.InvalidConnect("missing config payload")
        }
        if (raw.length > MAX_CONFIG_JSON_CHARS) {
            return TunnelCommand.InvalidConnect("config payload too large")
        }
        return try {
            TunnelCommand.Connect(Json.decodeFromString<VpnConfig>(raw))
        } catch (_: SerializationException) {
            TunnelCommand.InvalidConnect("malformed config payload")
        } catch (_: IllegalArgumentException) {
            TunnelCommand.InvalidConnect("invalid config payload")
        }
    }

    private fun validateContentUri(
        context: Context,
        uri: Uri,
    ): Result<Uri> {
        val authority = uri.authority.orEmpty()
        val pkg = context.packageName
        val isOwnAuthority =
            authority.equals(pkg, ignoreCase = true) ||
                authority.startsWith("$pkg.", ignoreCase = true)
        if (isOwnAuthority) {
            return Result.failure(SecurityException("app-private files cannot be imported"))
        }
        return Result.success(uri)
    }

    private fun validateFileUri(
        context: Context,
        uri: Uri,
    ): Result<Uri> {
        val rawPath = uri.path
        if (rawPath.isNullOrBlank() || '\u0000' in rawPath) {
            return Result.failure(IllegalArgumentException("invalid file path"))
        }
        val canonical =
            try {
                File(rawPath).canonicalPath
            } catch (_: IOException) {
                return Result.failure(IllegalArgumentException("invalid file path"))
            }
        if (isForbiddenPath(context, canonical)) {
            return Result.failure(SecurityException("app-private files cannot be imported"))
        }
        return Result.success(uri)
    }

    private fun isForbiddenPath(
        context: Context,
        canonicalPath: String,
    ): Boolean {
        val appRoots = appPrivateCanonicalRoots(context)
        if (appRoots.any { root -> isInsideRoot(canonicalPath, root) }) return true
        if (SYSTEM_FORBIDDEN_ROOTS.any { root -> isInsideRoot(canonicalPath, root) }) return true
        val pkg = context.packageName
        if (isInsideRoot(canonicalPath, "/data/data/$pkg")) return true
        val userDataPattern = Regex("^/data/user(?:_de)?/\\d+/${Regex.escape(pkg)}(?:/|$)")
        return userDataPattern.containsMatchIn(canonicalPath)
    }

    private fun appPrivateCanonicalRoots(context: Context): List<String> {
        val dirs =
            listOfNotNull(
                context.dataDir,
                context.filesDir,
                context.cacheDir,
                context.codeCacheDir,
                context.noBackupFilesDir,
                context.applicationInfo?.dataDir?.let(::File),
                context.applicationInfo?.deviceProtectedDataDir?.let(::File),
            )
        return dirs.mapNotNull { dir ->
            try {
                dir.canonicalPath
            } catch (_: IOException) {
                dir.absolutePath
            }
        }.distinct()
    }

    private fun isInsideRoot(
        canonicalPath: String,
        root: String,
    ): Boolean {
        val normalized = root.trimEnd('/')
        if (normalized.isEmpty()) return false
        return canonicalPath == normalized || canonicalPath.startsWith("$normalized/")
    }
}
