package com.vayunmathur.todo.intents

import android.content.Intent
import com.vayunmathur.library.intents.todo.AddGroceryItemsContract
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.todo.domain.TodoView

/**
 * Validated launch and share intent contract for [com.vayunmathur.todo.MainActivity] and
 * [com.vayunmathur.todo.sync.OpenOnPhoneReceiver].
 *
 * Every exported entry point consumes only values validated here: task sync ids and view keys are
 * length-bounded and format-checked, shared/quick-add text is sanitized and capped, and
 * `ACTION_SEND` payloads are accepted only for `text/plain` (or absent/text MIME types).
 */
object LaunchIntentContract {
    const val EXTRA_OPEN_TASK = "com.vayunmathur.todo.extra.OPEN_TASK"
    const val EXTRA_VIEW = "com.vayunmathur.todo.extra.VIEW"
    const val ACTION_QUICK_ADD = "com.vayunmathur.todo.action.QUICK_ADD"

    const val MAX_SYNC_ID_CHARS = 128
    const val MAX_VIEW_KEY_CHARS = 128
    const val MAX_QUICK_ADD_CHARS = 4_000
    const val MAX_QUICK_ADD_LINES = 50

    private val SYNC_ID_PATTERN = Regex("^[A-Za-z0-9._-]+$")
    private val SMART_VIEW_KEYS = TodoView.smartViews.map { it.key }.toSet()

    /** Validated action an incoming intent asks the UI to perform. */
    sealed interface Request {
        /** Open the task identified by its validated sync id. */
        data class OpenTask(
            val syncId: String,
        ) : Request

        /** Open the view identified by its validated stable view key. */
        data class OpenView(
            val viewKey: String,
        ) : Request

        /** Open quick-add pre-filled with sanitized [text] (several lines become several tasks). */
        data class QuickAdd(
            val text: String,
        ) : Request

        /** Insert validated grocery [items] directly into the Grocery smart view. */
        data class AddGroceryItems(
            val items: List<String>,
            val sourceLabel: String = "",
        ) : Request
    }

    /** Parses and validates an incoming [Intent], returning null if absent or malformed. */
    fun parse(intent: Intent?): Request? {
        if (intent == null) return null
        sanitizeSyncId(intent.getStringExtra(EXTRA_OPEN_TASK))?.let { return Request.OpenTask(it) }
        sanitizeSyncId(intent.getStringExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID))?.let {
            return Request.OpenTask(it)
        }
        sanitizeViewKey(intent.getStringExtra(EXTRA_VIEW))?.let { return Request.OpenView(it) }
        return when (intent.action) {
            ACTION_QUICK_ADD ->
                Request.QuickAdd(
                    sanitizeQuickAddText(intent.getStringExtra(Intent.EXTRA_TEXT)),
                )
            Intent.ACTION_SEND -> parseShareIntent(intent)
            AddGroceryItemsContract.ACTION_ADD_GROCERY_ITEMS ->
                AddGroceryItemsContract.parseIntent(intent)?.let {
                    Request.AddGroceryItems(it.items, it.sourceLabel)
                }
            else -> null
        }
    }

    private fun parseShareIntent(intent: Intent): Request.QuickAdd? {
        val type = intent.type
        if (type != null && !type.startsWith("text/", ignoreCase = true)) return null
        val rawText = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
        val rawSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        val combined = if (rawSubject != null && rawSubject !in rawText) "$rawSubject $rawText" else rawText
        val sanitized = sanitizeQuickAddText(combined)
        return Request.QuickAdd(sanitized)
    }

    /** Returns a trimmed sync id if it is non-blank, bounded, and contains only safe id characters. */
    fun sanitizeSyncId(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > MAX_SYNC_ID_CHARS) return null
        return trimmed.takeIf { SYNC_ID_PATTERN.matches(it) }
    }

    /** Returns a validated stable [TodoView.key], rejecting blank suffixes, control chars, or huge strings. */
    fun sanitizeViewKey(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > MAX_VIEW_KEY_CHARS) return null
        if (trimmed.any { it.isISOControl() }) return null
        return when {
            trimmed in SMART_VIEW_KEYS -> trimmed
            trimmed.startsWith("list:") -> {
                val id = sanitizeSyncId(trimmed.removePrefix("list:")) ?: return null
                "list:$id"
            }
            trimmed.startsWith("tag:") -> {
                val tag = trimmed.removePrefix("tag:").trim()
                if (tag.isEmpty()) null else "tag:$tag"
            }
            else -> TodoView.Inbox.key
        }
    }

    /** Strips control characters (keeping newlines and tabs) and caps total chars and line count. */
    fun sanitizeQuickAddText(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val cleaned =
            buildString(minOf(raw.length, MAX_QUICK_ADD_CHARS)) {
                for (ch in raw) {
                    if (length >= MAX_QUICK_ADD_CHARS) break
                    if (ch == '\n' || ch == '\t' || !ch.isISOControl()) append(ch)
                }
            }
        val lines = cleaned.lines()
        return if (lines.size > MAX_QUICK_ADD_LINES) {
            lines.take(MAX_QUICK_ADD_LINES).joinToString("\n")
        } else {
            cleaned
        }
    }
}
