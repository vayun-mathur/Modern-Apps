package com.vayunmathur.todo.platform

import android.content.Intent
import com.vayunmathur.todo.intents.LaunchIntentContract
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What an incoming intent asks the UI to do — open a task, open a view, or start a new task
 * with some text. MainActivity records it through [LaunchIntentContract]; the nav graph consumes it once.
 */
object IntentRouter {
    const val EXTRA_OPEN_TASK = LaunchIntentContract.EXTRA_OPEN_TASK
    const val EXTRA_VIEW = LaunchIntentContract.EXTRA_VIEW
    const val ACTION_QUICK_ADD = LaunchIntentContract.ACTION_QUICK_ADD

    /** What an incoming intent asks the UI to do. */
    sealed interface Request {
        /** Open the task identified by its sync id. */
        data class OpenTask(val syncId: String) : Request

        /** Open the view identified by its stable view key. */
        data class OpenView(val viewKey: String) : Request

        /** A new task; [text] pre-fills quick add, several lines become several tasks. */
        data class QuickAdd(val text: String) : Request

        /** Add validated grocery [items] directly into the Grocery smart view. */
        data class AddGroceryItems(val items: List<String>, val sourceLabel: String = "") : Request
    }

    private val _pending = MutableStateFlow<Request?>(null)
    val pending: StateFlow<Request?> = _pending

    fun handle(intent: Intent?) {
        val parsed = LaunchIntentContract.parse(intent) ?: return
        _pending.value = when (parsed) {
            is LaunchIntentContract.Request.OpenTask -> Request.OpenTask(parsed.syncId)
            is LaunchIntentContract.Request.OpenView -> Request.OpenView(parsed.viewKey)
            is LaunchIntentContract.Request.QuickAdd -> Request.QuickAdd(parsed.text)
            is LaunchIntentContract.Request.AddGroceryItems ->
                Request.AddGroceryItems(parsed.items, parsed.sourceLabel)
        }
    }

    fun consume() {
        _pending.value = null
    }
}
