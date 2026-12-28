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
import androidx.car.app.model.Tab
import androidx.car.app.model.TabContents
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.core.app.Person
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateCallLogEntry
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.SmsThread
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.communicate.data.call.isLiveCall

/**
 * Root Car App screen for `:communicate`: [TabTemplate] with `Messages` and
 * `Calls` tabs on API 6+, falling back to a flat [ListTemplate] on older hosts.
 *
 * Every thread and call row displays a deterministic colored circular monogram
 * `CarIcon` avatar, unread counts, relative timestamps, and tap-through actions.
 */
class CommunicateCarThreadListScreen(
    carContext: CarContext,
    private val session: CommunicateCarSession,
) : Screen(carContext) {
    private var threads: List<SmsThread> = emptyList()
    private var calls: List<CommunicateCallLogEntry> = emptyList()
    private var loadingThreads = true
    private var loadingCalls = true
    private var activeTabId: String = TAB_MESSAGES

    init {
        reloadThreads()
        session.refreshCalls {
            calls = it.take(MAX_CALLS_SHOWN)
            loadingCalls = false
            invalidate()
        }
    }

    private fun reloadThreads() {
        session.refreshThreads {
            threads = it
            loadingThreads = false
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        if (carContext.getCarAppApiLevel() >= CAR_API_TABS) {
            runCatching { return tabTemplate() }
        }
        if (carContext.getCarAppApiLevel() >= CAR_API_SECTIONED_LIST) {
            runCatching { return messagesSectionedTemplate(inTab = false) }
        }
        return legacyListTemplate(inTab = false)
    }

    private fun tabTemplate(): Template {
        val content =
            when (activeTabId) {
                TAB_CALLS -> callsTabContent()
                else -> messagesTabContent()
            }
        val messagesIcon = CommunicateCarAvatars.drawableIcon(carContext, R.drawable.ic_car_messages)
        val callsIcon = CommunicateCarAvatars.drawableIcon(carContext, R.drawable.ic_car_calls)
        return TabTemplate
            .Builder(
                object : TabTemplate.TabCallback {
                    override fun onTabSelected(tabContentId: String) {
                        activeTabId = tabContentId
                        invalidate()
                    }
                },
            ).addTab(
                Tab
                    .Builder()
                    .setTitle("Messages")
                    .setContentId(TAB_MESSAGES)
                    .setIcon(messagesIcon)
                    .build(),
            ).addTab(
                Tab
                    .Builder()
                    .setTitle("Calls")
                    .setContentId(TAB_CALLS)
                    .setIcon(callsIcon)
                    .build(),
            ).setTabContents(TabContents.Builder(content).build())
            .setActiveTabContentId(activeTabId)
            .setHeaderAction(Action.APP_ICON)
            .build()
    }

    private fun messagesTabContent(): Template {
        if (carContext.getCarAppApiLevel() >= CAR_API_SECTIONED_LIST) {
            runCatching { return messagesSectionedTemplate(inTab = true) }
        }
        if (carContext.getCarAppApiLevel() >= CAR_API_CONVERSATION_ITEM && !loadingThreads && threads.isNotEmpty()) {
            runCatching { return conversationItemListTemplate(inTab = true) }
        }
        return legacyListTemplate(inTab = true)
    }

    private fun messagesSectionedTemplate(inTab: Boolean): Template {
        val builder = SectionedItemTemplate.Builder().setLoading(loadingThreads)
        if (!inTab) {
            builder.setHeader(
                Header
                    .Builder()
                    .setStartHeaderAction(Action.APP_ICON)
                    .setTitle(if (loadingThreads) "Loading…" else "Messages")
                    .build(),
            )
        }
        if (!loadingThreads) {
            val sections = sectionsFor(threads)
            if (sections.isEmpty()) {
                builder.addSection(
                    RowSection
                        .Builder()
                        .setTitle("Messages")
                        .addItem(Row.Builder().setTitle("No messages").build())
                        .build(),
                )
            } else {
                for ((label, sectionThreads) in sections) {
                    builder.addSection(
                        RowSection
                            .Builder()
                            .setTitle(label)
                            .setItems(sectionThreads.map { threadRow(it) })
                            .build(),
                    )
                }
            }
        }
        return builder.build()
    }

    @OptIn(ExperimentalCarApi::class)
    private fun conversationItemListTemplate(inTab: Boolean): Template {
        val list = ItemList.Builder()
        for (thread in threads.take(MAX_THREADS_SHOWN)) {
            list.addItem(conversationItemFor(thread))
        }
        val builder = ListTemplate.Builder().setSingleList(list.build())
        if (!inTab) {
            builder.setHeader(
                Header
                    .Builder()
                    .setStartHeaderAction(Action.APP_ICON)
                    .setTitle("Messages")
                    .build(),
            )
        }
        return builder.build()
    }

    @OptIn(ExperimentalCarApi::class)
    internal fun conversationItemFor(thread: SmsThread): ConversationItem {
        val title = threadDisplayTitle(thread)
        val self =
            Person
                .Builder()
                .setName("You")
                .setKey("self")
                .build()
        val sender =
            Person
                .Builder()
                .setName(title)
                .setKey(thread.address)
                .build()
        val previewBody = thread.snippet.ifBlank { "No message preview" }
        val message =
            CarMessage
                .Builder()
                .setSender(sender)
                .setBody(CarText.create(previewBody))
                .setReceivedTimeEpochMillis(thread.timestampMillis)
                .setRead(thread.unreadCount <= 0)
                .build()
        return ConversationItem
            .Builder(
                thread.remoteId ?: thread.threadId.toString(),
                CarText.create(titleWithUnreadBadge(title, thread.unreadCount)),
                self,
                listOf(message),
                object : ConversationCallback {
                    override fun onMarkAsRead() {
                        session.markThreadRead(thread) { reloadThreads() }
                    }

                    override fun onTextReply(replyText: String) {
                        session.sendReply(thread, replyText) { reloadThreads() }
                    }
                },
            ).setIcon(CommunicateCarAvatars.avatarIcon(title, thread.avatarUrl))
            .setGroupConversation(thread.isGroup)
            .build()
    }

    private fun callsTabContent(): Template {
        val list = ItemList.Builder()
        val live = InAppCallRegistry.state.value
        if (live.phase.isLiveCall()) {
            val callerName = live.peerName.ifBlank { live.peerId }.ifBlank { "Active Call" }
            val stateLabel = CommunicateCarAvatars.callStateSubtitle(live)
            list.addItem(
                Row
                    .Builder()
                    .setTitle("$callerName · $stateLabel")
                    .addText("Tap to return to call controls")
                    .setImage(CommunicateCarAvatars.avatarIcon(callerName), Row.IMAGE_TYPE_LARGE)
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(CommunicateCarCallScreen(carContext, session)) }
                    .build(),
            )
        }
        list.addItem(
            Row
                .Builder()
                .setTitle("Dialpad & Call Controls")
                .addText("Place a new call")
                .setImage(
                    CommunicateCarAvatars.drawableIcon(carContext, R.drawable.ic_car_dialpad),
                    Row.IMAGE_TYPE_ICON,
                ).setBrowsable(true)
                .setOnClickListener { screenManager.push(CommunicateCarCallScreen(carContext, session)) }
                .build(),
        )
        if (!loadingCalls) {
            for (entry in calls) {
                list.addItem(
                    CommunicateCarAvatars.callLogRow(entry, includeNumber = false) {
                        session.placeCall(entry.phoneNumber, entry.line)
                    },
                )
            }
        }
        return ListTemplate
            .Builder()
            .setSingleList(list.build())
            .setLoading(false)
            .build()
    }

    private fun legacyListTemplate(inTab: Boolean): Template {
        val listBuilder = ListTemplate.Builder().setLoading(loadingThreads)
        if (!inTab) {
            listBuilder.setHeader(
                Header
                    .Builder()
                    .setStartHeaderAction(Action.APP_ICON)
                    .setTitle(if (loadingThreads) "Loading…" else "Messages")
                    .build(),
            )
        }
        if (!loadingThreads) {
            val list = ItemList.Builder()
            if (threads.isEmpty()) {
                list.addItem(Row.Builder().setTitle("No messages").build())
            } else {
                for (thread in threads.take(MAX_THREADS_SHOWN)) {
                    list.addItem(threadRow(thread))
                }
            }
            listBuilder.setSingleList(list.build())
        }
        return listBuilder.build()
    }

    private fun threadRow(thread: SmsThread): Row {
        val title = threadDisplayTitle(thread)
        val row = Row.Builder().setTitle(titleWithUnreadBadge(title, thread.unreadCount))
        val relTime = CommunicateCarAvatars.formatRelativeTimestamp(thread.timestampMillis)
        val preview =
            listOfNotNull(
                relTime.takeIf { it.isNotBlank() },
                thread.snippet.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
        if (preview.isNotBlank()) row.addText(preview)
        if (thread.unreadCount > 0) {
            row.addText("${thread.unreadCount} unread")
        }
        runCatching {
            row.setImage(CommunicateCarAvatars.avatarIcon(title, thread.avatarUrl), Row.IMAGE_TYPE_LARGE)
        }
        row.setBrowsable(true)
        row.setOnClickListener {
            screenManager.push(CommunicateCarConversationScreen(carContext, session, thread))
        }
        return row.build()
    }

    internal companion object {
        const val TAB_MESSAGES = "tab_messages"
        const val TAB_CALLS = "tab_calls"
        const val CAR_API_TABS = 6
        const val CAR_API_CONVERSATION_ITEM = 7
        const val CAR_API_SECTIONED_LIST = 8
        const val MAX_THREADS_SHOWN = 25
        const val MAX_CALLS_SHOWN = 15

        internal val LINE_ORDER: List<Pair<CommunicateLine, String>> =
            listOf(
                CommunicateLine.Sim to "SIM",
                CommunicateLine.GoogleVoice to "Google Voice",
                CommunicateLine.WhatsApp to "WhatsApp",
                CommunicateLine.Signal to "Signal",
                CommunicateLine.Rcs to "RCS",
            )

        internal fun threadDisplayTitle(thread: SmsThread): String =
            thread.groupTitle?.takeIf { it.isNotBlank() }
                ?: thread.displayName?.takeIf { it.isNotBlank() }
                ?: CommunicateCarAvatars.formatCarPhoneNumber(thread.address).ifBlank { thread.address }

        internal fun titleWithUnreadBadge(
            title: String,
            unreadCount: Int,
        ): String = if (unreadCount > 0) "$title ($unreadCount)" else title

        /** Non-empty per-line sections in [LINE_ORDER] order. */
        internal fun sectionsFor(threads: List<SmsThread>): List<Pair<String, List<SmsThread>>> =
            LINE_ORDER.mapNotNull { (line, label) ->
                val section = threads.filter { it.line == line }
                if (section.isEmpty()) null else label to section
            }
    }
}
