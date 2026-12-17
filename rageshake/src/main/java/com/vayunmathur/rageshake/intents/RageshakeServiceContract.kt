package com.vayunmathur.rageshake.intents

import android.content.Intent
import android.os.Message
import android.os.Messenger
import com.vayunmathur.library.rageshake.RageshakeContract

/**
 * Validated IPC contract for the exported [com.vayunmathur.rageshake.service.RageshakeService].
 * Rejects unknown bind actions and malformed Messenger payloads before the service acts on them.
 */
object RageshakeServiceContract {
    /** Validated commands accepted by [com.vayunmathur.rageshake.service.RageshakeService]. */
    sealed interface Command {
        /** Subscribe [replyTo] to shake triggers. */
        data class Register(
            val replyTo: Messenger,
        ) : Command

        /** Unsubscribe [replyTo] from shake triggers. */
        data class Unregister(
            val replyTo: Messenger,
        ) : Command
    }

    /** True only when [intent] carries the expected bind action. */
    fun isValidBindIntent(intent: Intent?): Boolean = intent?.action == RageshakeContract.ACTION_RAGESHAKE_SERVICE

    /** Parses an incoming Messenger [msg], returning null for unknown codes or missing `replyTo`. */
    fun parseMessage(msg: Message): Command? {
        val replyTo = msg.replyTo ?: return null
        return when (msg.what) {
            RageshakeContract.MSG_REGISTER -> Command.Register(replyTo)
            RageshakeContract.MSG_UNREGISTER -> Command.Unregister(replyTo)
            else -> null
        }
    }
}
