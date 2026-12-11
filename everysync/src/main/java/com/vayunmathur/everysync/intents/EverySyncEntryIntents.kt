package com.vayunmathur.everysync.intents

import android.content.Intent

/**
 * Validated contracts for every exported EverySync entry point:
 * - `MainActivity` deep links (`everysync://join/<vaultId>?owner=<ownerId>&type=<dataType>`)
 * - `BootReceiver` broadcasts (`ACTION_BOOT_COMPLETED`, `ACTION_MY_PACKAGE_REPLACED`)
 *
 * Untrusted callers can invoke exported components with arbitrary URIs, path
 * traversal segments, or oversized/malformed strings; entry points consume only
 * the validated types produced here.
 */
object EverySyncEntryIntents {
    const val SCHEME_EVERYSYNC = "everysync"
    const val HOST_JOIN = "join"
    const val PARAM_OWNER = "owner"
    const val PARAM_TYPE = "type"

    private const val MAX_ID_LENGTH = 128

    /** Matches safe public vault/device identifiers (no separators, colons, or whitespace). */
    private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9._-]+$")

    /** Allowed vault data types in join links and untrusted relay invites. */
    val VALID_DATA_TYPES: Set<String> = setOf("contacts", "calendar", "passwords", "notes", "todos")

    /** Validated deep-link request to join a shared E2EE vault. */
    data class JoinLinkRequest(
        val vaultId: String,
        val ownerId: String,
        val dataType: String,
    )

    /** Validated boot/upgrade broadcast actions accepted by `BootReceiver`. */
    enum class BootAction {
        BOOT_COMPLETED,
        PACKAGE_REPLACED,
    }

    /**
     * True when [value] is a safe opaque vault/device identifier suitable for
     * both relay channel names and filesystem subdirectories under `filesDir`.
     */
    fun isSafeId(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        if (value.length > MAX_ID_LENGTH) return false
        if (value == "." || value == "..") return false
        return SAFE_ID_REGEX.matches(value)
    }

    /**
     * True when [dataType] is either empty (omitted in a join link) or one of
     * the five supported vault types.
     */
    fun isValidOptionalDataType(dataType: String?): Boolean =
        dataType.isNullOrEmpty() || dataType in VALID_DATA_TYPES

    /**
     * Parses and validates a join-link intent delivered to `MainActivity`.
     * Returns null for non-VIEW actions, unknown schemes/hosts, multi-segment
     * paths, unsafe identifiers, or unknown data types.
     */
    fun parseJoinLinkIntent(intent: Intent?): JoinLinkRequest? {
        if (intent == null || intent.action != Intent.ACTION_VIEW) return null
        val data = intent.data ?: return null
        val segments = data.pathSegments
        if (segments.size != 1) return null
        return parseJoinLinkParts(
            scheme = data.scheme,
            host = data.host,
            vaultId = segments.firstOrNull(),
            ownerId = data.getQueryParameter(PARAM_OWNER),
            dataType = data.getQueryParameter(PARAM_TYPE),
        )
    }

    /** Pure validator for join-link URI components. */
    fun parseJoinLinkParts(
        scheme: String?,
        host: String?,
        vaultId: String?,
        ownerId: String?,
        dataType: String?,
    ): JoinLinkRequest? {
        if (scheme != SCHEME_EVERYSYNC || host != HOST_JOIN) return null
        val safeVaultId = vaultId?.takeIf { isSafeId(it) } ?: return null
        val safeOwnerId = ownerId?.takeIf { isSafeId(it) } ?: return null
        val normalizedType = dataType.orEmpty().trim()
        if (!isValidOptionalDataType(normalizedType)) return null
        return JoinLinkRequest(
            vaultId = safeVaultId,
            ownerId = safeOwnerId,
            dataType = normalizedType,
        )
    }

    /** Validates an incoming broadcast delivered to `BootReceiver`. */
    fun parseBootBroadcast(intent: Intent?): BootAction? =
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED -> BootAction.BOOT_COMPLETED
            Intent.ACTION_MY_PACKAGE_REPLACED -> BootAction.PACKAGE_REPLACED
            else -> null
        }
}
