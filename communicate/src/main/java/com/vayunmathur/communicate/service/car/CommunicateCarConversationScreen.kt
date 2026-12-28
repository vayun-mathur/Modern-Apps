package com.vayunmathur.communicate.service.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.messaging.model.CarMessage
import androidx.car.app.messaging.model.ConversationCallback
import androidx.car.app.messaging.model.ConversationItem
import androidx.car.app.model.Action
import androidx.car.app.model.CarText
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.RowSection
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.Template
import androidx.core.app.Person
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.SmsMessage
import com.vayunmathur.communicate.data.SmsThread
import com.vayunmathur.communicate.data.loadSmsMessagesMerged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Conversation view for Android Auto / MA Auto.
 *
 * Shows grouped recent messages (sender monogram, relative timestamp, text),
 * a prominent Read Aloud action, Mark as Read, car-native [ConversationItem]
 * hooks, and 1-tap driving-safe Quick Replies wired directly to send via
 * [CommunicateCarSession.sendReply].
 */
class CommunicateCarConversationScreen(
    carContext: CarContext,
    private val session: CommunicateCarSession,
    private val thread: SmsThread,
) : Screen(carContext) {
    private var messages: List<SmsMessage> = emptyList()
    private var loading = true

    init {
        refresh()
    }

    private fun refresh() {
        session.scope.launch(Dispatchers.IO) {
            val loaded =
                runCatching {
                    session.repository.loadSmsMessagesMerged(session.carContext, thread)
                }.getOrDefault(emptyList())
            session.scope.launch(Dispatchers.Main) {
                messages = loaded.takeLast(MAX_SHOWN)
                loading = false
                invalidate()
            }
        }
    }

    override fun onGetTemplate(): Template {
        if (carContext.getCarAppApiLevel() >= CAR_API_SECTIONED && !loading) {
            runCatching { return sectionedConversationTemplate() }
        }
        if (carContext.getCarAppApiLevel() >= CAR_API_REPLY_DIRECT && messages.isNotEmpty()) {
            runCatching { return conversationItemTemplate() }
        }
        return legacyListTemplate()
    }

    private fun sectionedConversationTemplate(): Template {
        val title = CommunicateCarThreadListScreen.threadDisplayTitle(thread)
        val builder =
            SectionedItemTemplate
                .Builder()
                .setHeader(
                    Header
                        .Builder()
                        .setStartHeaderAction(Action.BACK)
                        .setTitle(title)
                        .build(),
                ).addSection(actionsSection())

        if (session.canReply(thread)) {
            builder.addSection(quickReplySection())
        }

        val recentRows =
            if (messages.isEmpty()) {
                listOf(Row.Builder().setTitle("No messages yet").build())
            } else {
                messages.takeLast(MAX_SECTION_MESSAGES).reversed().map(::messageRow)
            }
        builder.addSection(
            RowSection
                .Builder()
                .setTitle("Recent Messages")
                .setItems(recentRows)
                .build(),
        )
        return builder.build()
    }

    private fun actionsSection(): RowSection {
        val rows = mutableListOf<Row>()
        val readAloudRow =
            Row
                .Builder()
                .setTitle("Read Aloud")
                .addText(readAloudSubtitle())
                .setImage(
                    CommunicateCarAvatars.drawableIcon(carContext, R.drawable.ic_car_read_aloud),
                    Row.IMAGE_TYPE_ICON,
                ).setOnClickListener { readConversationAloud() }
                .build()
        rows += readAloudRow

        if (thread.unreadCount > 0) {
            rows +=
                Row
                    .Builder()
                    .setTitle("Mark as Read")
                    .addText("${thread.unreadCount} unread")
                    .setOnClickListener {
                        session.markThreadRead(thread) { invalidate() }
                    }.build()
        }
        if (session.canReply(thread)) {
            rows +=
                Row
                    .Builder()
                    .setTitle("Voice / Dictate Reply")
                    .setImage(
                        CommunicateCarAvatars.drawableIcon(carContext, R.drawable.ic_car_reply),
                        Row.IMAGE_TYPE_ICON,
                    ).setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(CommunicateCarReplyScreen(carContext, session, thread) { refresh() })
                    }.build()
        }
        return RowSection
            .Builder()
            .setTitle("Actions")
            .setItems(rows)
            .build()
    }

    private fun quickReplySection(): RowSection {
        val replyIcon = CommunicateCarAvatars.drawableIcon(carContext, R.drawable.ic_car_reply)
        val rows =
            QUICK_REPLIES.map { text ->
                Row
                    .Builder()
                    .setTitle(text)
                    .setImage(replyIcon, Row.IMAGE_TYPE_ICON)
                    .setOnClickListener {
                        session.sendReply(thread, text) { refresh() }
                    }.build()
            }
        return RowSection
            .Builder()
            .setTitle("Quick Replies")
            .setItems(rows)
            .build()
    }

    private fun messageRow(message: SmsMessage): Row {
        val sender = senderLabel(message)
        val relTime = CommunicateCarAvatars.formatRelativeTimestamp(message.timestampMillis)
        val header = listOfNotNull(sender, relTime.takeIf { it.isNotBlank() }).joinToString(" · ")
        val row = Row.Builder().setTitle(header)
        message.body.takeIf { it.isNotBlank() }?.let { row.addText(it) }
        runCatching {
            row.setImage(CommunicateCarAvatars.avatarIcon(sender), Row.IMAGE_TYPE_SMALL)
        }
        return row.build()
    }

    /** Car-native [ConversationItem] template (API 7+). */
    @OptIn(ExperimentalCarApi::class)
    internal fun conversationItemTemplate(): Template {
        val title = CommunicateCarThreadListScreen.threadDisplayTitle(thread)
        if (messages.isEmpty()) return legacyListTemplate()
        val self =
            Person
                .Builder()
                .setName("You")
                .setKey("self")
                .build()
        val carMessages =
            messages.map { message ->
                val sender =
                    if (message.outgoing) {
                        null
                    } else {
                        val label = senderLabel(message)
                        Person
                            .Builder()
                            .setName(label)
                            .setKey(message.senderAddress ?: thread.address)
                            .build()
                    }
                CarMessage
                    .Builder()
                    .setSender(sender)
                    .setBody(CarText.create(message.body))
                    .setReceivedTimeEpochMillis(message.timestampMillis)
                    .setRead(message.read)
                    .build()
            }
        val item =
            ConversationItem
                .Builder(
                    thread.remoteId ?: thread.threadId.toString(),
                    CarText.create(title),
                    self,
                    carMessages,
                    object : ConversationCallback {
                        override fun onMarkAsRead() {
                            session.markThreadRead(thread) { refresh() }
                        }

                        override fun onTextReply(replyText: String) {
                            session.sendReply(thread, replyText) { refresh() }
                        }
                    },
                ).setIcon(CommunicateCarAvatars.avatarIcon(title, thread.avatarUrl))
                .setGroupConversation(thread.isGroup)
                .build()
        val list = ItemList.Builder().addItem(item).build()
        val listBuilder =
            ListTemplate
                .Builder()
                .setHeader(
                    Header
                        .Builder()
                        .setStartHeaderAction(Action.BACK)
                        .setTitle(title)
                        .build(),
                ).setLoading(loading)
        if (!loading) {
            listBuilder.setSingleList(list)
        }
        return listBuilder.build()
    }

    private fun legacyListTemplate(): Template {
        val list = ItemList.Builder()
        list.addItem(
            Row
                .Builder()
                .setTitle("Read Aloud")
                .addText(readAloudSubtitle())
                .setImage(
                    CommunicateCarAvatars.drawableIcon(carContext, R.drawable.ic_car_read_aloud),
                    Row.IMAGE_TYPE_ICON,
                ).setOnClickListener { readConversationAloud() }
                .build(),
        )
        if (session.canReply(thread)) {
            for (reply in QUICK_REPLIES) {
                list.addItem(
                    Row
                        .Builder()
                        .setTitle("Reply: $reply")
                        .setOnClickListener { session.sendReply(thread, reply) { refresh() } }
                        .build(),
                )
            }
        }
        for (message in messages.takeLast(MAX_LEGACY_MESSAGES).reversed()) {
            list.addItem(messageRow(message))
        }
        val title = CommunicateCarThreadListScreen.threadDisplayTitle(thread)
        return ListTemplate
            .Builder()
            .setSingleList(list.build())
            .setTitle(if (loading) "$title…" else title)
            .setHeaderAction(Action.BACK)
            .build()
    }

    private fun senderLabel(message: SmsMessage): String =
        if (message.outgoing) {
            "You"
        } else {
            message.senderAddress?.takeIf { it.isNotBlank() }
                ?: thread.displayName?.takeIf { it.isNotBlank() }
                ?: thread.address
        }

    private fun readAloudSubtitle(): String {
        val latest =
            messages.lastOrNull()?.body?.takeIf { it.isNotBlank() }
                ?: thread.snippet.takeIf { it.isNotBlank() }
        return latest ?: "Listen to recent messages"
    }

    private fun readConversationAloud() {
        val script =
            buildReadAloudScript(
                threadTitle = CommunicateCarThreadListScreen.threadDisplayTitle(thread),
                messages = messages,
                fallbackSnippet = thread.snippet,
            )
        session.speakAloud(script)
    }

    internal companion object {
        const val MAX_SHOWN = 25
        private const val MAX_SECTION_MESSAGES = 8
        private const val MAX_LEGACY_MESSAGES = 6
        private const val MAX_READ_ALOUD_MESSAGES = 3
        private const val CAR_API_REPLY_DIRECT = 7
        private const val CAR_API_SECTIONED = 8

        val QUICK_REPLIES: List<String> =
            listOf(
                "On my way",
                "Can't talk right now",
                "Call you soon",
                "OK",
            )

        internal fun buildReadAloudScript(
            threadTitle: String,
            messages: List<SmsMessage>,
            fallbackSnippet: String,
        ): String {
            val recent = messages.filter { it.body.isNotBlank() }.takeLast(MAX_READ_ALOUD_MESSAGES)
            if (recent.isEmpty()) {
                val snippet = fallbackSnippet.trim()
                return if (snippet.isNotEmpty()) "$threadTitle said: $snippet" else "No messages from $threadTitle"
            }
            return recent.joinToString(". ") { msg ->
                val speaker = if (msg.outgoing) "You" else msg.senderAddress ?: threadTitle
                "$speaker said: ${msg.body.trim()}"
            }
        }
    }
}
