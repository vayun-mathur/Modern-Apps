package com.vayunmathur.openassistant.platform

import android.content.Context
import android.content.Intent
import android.icu.text.MessageFormat
import androidx.a2ui.engine.model.A2uiCoreSurfaceModel
import androidx.a2ui.engine.processor.A2uiCoreMessageProcessor
import androidx.a2ui.model.protocol.A2uiClientErrorMessage
import androidx.a2ui.model.protocol.A2uiClientEventMessage
import androidx.a2ui.model.protocol.A2uiDeleteSurfaceMessage
import androidx.core.net.toUri
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.data.Message
import com.vayunmathur.openassistant.domain.a2uiSurfaceId
import com.vayunmathur.openassistant.domain.actionTurnText
import com.vayunmathur.openassistant.domain.buildA2uiEnvelope
import com.vayunmathur.openassistant.domain.valueToJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Owns the A2UI engine for the app: feeds it the surfaces stored on assistant messages and
 * turns the events those surfaces fire into user turns via [onAction].
 *
 * Surfaces are keyed by message ([a2uiSurfaceId]), so [sync] is idempotent and reopening a
 * conversation recreates its surfaces from Room. When an action fires, the surface's current
 * data model is snapshotted through [onSurfaceData] (when set) so the host can persist it as
 * Message.a2uiData and replay it via the envelope's data seeding.
 */
class A2uiController(
    context: Context,
    scope: CoroutineScope,
    private val onHostAction: (
        (conversationId: Long, eventName: String, context: Map<String, Any?>) -> Boolean
    )? = null,
    private val onSurfaceData: ((messageId: Long, dataJson: String) -> Unit)? = null,
    private val onAction: (conversationId: Long, text: String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val processor = A2uiCoreMessageProcessor(
        catalogs = listOf(AssistantCatalog(::openUrl, ::formatMessage)),
        dataModelFactory = ::ComposeDataModel,
        componentRegistryFactory = ::ComposeComponentRegistry,
    )
    private val fed = HashMap<Long, String>()
    private val conversationOf = HashMap<String, Long>()
    private val messageOf = HashMap<String, Long>()

    val surfaces: StateFlow<Map<String, A2uiCoreSurfaceModel>> = processor.activeSurfaces
        .map { list -> list.filterIsInstance<A2uiCoreSurfaceModel>().associateBy { it.id } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    init {
        scope.launch { processor.collectMessages() }
        scope.launch {
            processor.outboundEvents.collect { event ->
                when (event) {
                    is A2uiClientEventMessage -> conversationOf[event.surfaceId]?.let { convId ->
                        // Snapshot the surface data before the turn, so typed/stepped
                        // values survive a restart even when they were not in the context.
                        messageOf[event.surfaceId]?.let { messageId ->
                            val data = surfaces.value[event.surfaceId]?.dataModel as? ComposeDataModel
                            if (onSurfaceData != null && data != null) {
                                onSurfaceData.invoke(messageId, valueToJson(data.snapshot()).toString())
                            }
                        }
                        val handled = onHostAction?.invoke(convId, event.type, event.context) ?: false
                        if (!handled) onAction(convId, actionTurnText(event.type, event.context))
                    }
                    is A2uiClientErrorMessage ->
                        Log.status(TAG, "${event.code} on ${event.surfaceId}: ${event.message}")
                }
            }
        }
    }

    /** Feeds any surface in [messages] the engine has not seen yet. Main thread only. */
    fun sync(messages: List<Message>) {
        for (message in messages) {
            val json = message.a2ui
            val fedKey = json?.let { it + "\u0000" + (message.a2uiData ?: "") }
            if (json != null && fed[message.id] != fedKey) feed(message, json)
        }
    }

    private fun feed(message: Message, json: String) {
        val surfaceId = a2uiSurfaceId(message.id)
        val fedKey = json + "\u0000" + (message.a2uiData ?: "")
        if (fed.put(message.id, fedKey) != null) processor.processMessage(A2uiDeleteSurfaceMessage(surfaceId))
        conversationOf[surfaceId] = message.conversationId
        messageOf[surfaceId] = message.id
        val envelope = buildA2uiEnvelope(surfaceId, AssistantCatalog.ID, json, dataOverride = message.a2uiData)
        if (envelope == null) {
            Log.status(TAG, "unusable a2ui block on message ${message.id}")
            return
        }
        envelope.forEach(processor::processMessage)
    }

    private fun openUrl(url: String) {
        val uri = runCatching { url.trim().toUri() }.getOrNull() ?: return
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            Log.status(TAG, "Refused non-web URL scheme '$scheme' from A2UI surface")
            return
        }
        try {
            if (!ExternalIntents.launch(appContext, Intent(Intent.ACTION_VIEW, uri))) {
                Log.status(TAG, "No app available to open $url")
            }
        } catch (expected: SecurityException) {
            Log.status(TAG, "Failed to open $url", expected)
            AppMessages.show(appContext.getString(R.string.error_open_link_failed))
        }
    }

    private fun formatMessage(pattern: String, locale: java.util.Locale, arguments: Map<String, Any>): String =
        runCatching { MessageFormat(pattern, locale).format(arguments) }.getOrDefault(pattern)

    private companion object {
        const val TAG = "A2uiController"
    }
}
