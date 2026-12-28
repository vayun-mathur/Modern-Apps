package com.vayunmathur.communicate.service.car

import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.RowSection
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateCallLogEntry
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.communicate.data.call.InAppCallState
import com.vayunmathur.communicate.data.call.isLiveCall
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Live call card and quick-dial favorites/recents screen for Android Auto.
 *
 * When a call is live, renders caller monogram avatar, resolved name + formatted
 * number, clear call-state subtitle (`Incoming` / `Active` / `On Hold`), and
 * driving-safe Mute, Speaker, Hold, Answer (green), and End Call (red) actions.
 * When idle, offers Dialpad, frequent Favorites, and Recent calls with avatars.
 */
class CommunicateCarCallScreen(
    carContext: CarContext,
    private val session: CommunicateCarSession,
) : Screen(carContext) {
    private var entries: List<CommunicateCallLogEntry> = emptyList()
    private var loading = true
    private var dialNumber: String = ""
    private var liveCallJob: Job? = null

    init {
        session.refreshCalls { loaded ->
            entries = loaded.take(MAX_SHOWN)
            loading = false
            invalidate()
        }
        liveCallJob =
            session.scope.launch {
                InAppCallRegistry.state.collect { invalidate() }
            }
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    liveCallJob?.cancel()
                    liveCallJob = null
                }
            },
        )
    }

    @ExperimentalCarApi
    @OptIn(ExperimentalCarApi::class)
    override fun onGetTemplate(): Template {
        val live = InAppCallRegistry.state.value
        if (live.phase.isLiveCall()) {
            runCatching { return inCallTemplate(live) }
            return callCard(live)
        }
        return recentCallsTemplate()
    }

    /** Car-native in-call view with monogram avatar, formatted number, and color-coded controls. */
    @ExperimentalCarApi
    @OptIn(ExperimentalCarApi::class)
    private fun inCallTemplate(live: InAppCallState): Template {
        val callerName = CommunicateCarAvatars.resolvedCallerName(live)
        val formattedNumber = CommunicateCarAvatars.formattedCallerNumber(live, callerName)
        val statusText = CommunicateCarAvatars.callStateSubtitle(live)
        val builder =
            androidx.car.app.dialer.InCallTemplate
                .Builder()
                .setTitle(callerName)
                .setIcon(CommunicateCarAvatars.avatarIcon(callerName))
                .setHeader(
                    Header
                        .Builder()
                        .setStartHeaderAction(Action.BACK)
                        .setTitle(callerName)
                        .build(),
                ).addText(statusText)
        formattedNumber?.let { builder.addText(it) }

        if (live.phase == InAppCallPhase.Incoming) {
            builder.addAction(
                iconAction(R.drawable.ic_car_call_answer, CarColor.GREEN) {
                    InAppCallRegistry.answer("car")
                },
            )
            builder.addAction(
                iconAction(R.drawable.ic_car_call_end, CarColor.RED) {
                    InAppCallRegistry.reject("car")
                },
            )
        } else {
            val muteIcon = if (live.muted) R.drawable.ic_car_unmute else R.drawable.ic_car_mute
            val muteBg = if (live.muted) CarColor.PRIMARY else null
            builder.addAction(iconAction(muteIcon, muteBg) { InAppCallRegistry.toggleMuted() })
            val speakerBg = if (live.speaker) CarColor.PRIMARY else null
            builder.addAction(iconAction(R.drawable.ic_car_speaker, speakerBg) { InAppCallRegistry.toggleSpeaker() })
            val holdBg = if (live.held) CarColor.YELLOW else null
            builder.addAction(iconAction(R.drawable.ic_car_hold, holdBg) { InAppCallRegistry.toggleHeld() })
            builder.addAction(
                iconAction(R.drawable.ic_car_call_end, CarColor.RED) {
                    InAppCallRegistry.hangup("car")
                },
            )
        }
        return builder.build()
    }

    /** Dialpad for placing a new call. */
    @ExperimentalCarApi
    @OptIn(ExperimentalCarApi::class)
    fun keypadTemplate(): Template {
        val callIcon =
            runCatching {
                CommunicateCarAvatars.drawableIcon(carContext, R.drawable.ic_car_call_answer)
            }.getOrNull() ?: return recentCallsTemplate()
        return androidx.car.app.dialer.TelephoneKeypadTemplate
            .Builder(
                Action
                    .Builder()
                    .setIcon(callIcon)
                    .setBackgroundColor(CarColor.GREEN)
                    .setOnClickListener { session.placeCall(dialNumber) }
                    .build(),
                object : androidx.car.app.dialer.TelephoneKeypadTemplate.PhoneNumberChangeListener {
                    override fun onPhoneNumberChanged(number: String) {
                        dialNumber = number
                    }
                },
            ).setHeader(
                Header
                    .Builder()
                    .setStartHeaderAction(Action.BACK)
                    .setTitle("Dial")
                    .build(),
            ).setPhoneNumber(dialNumber)
            .build()
    }

    @ExperimentalCarApi
    @OptIn(ExperimentalCarApi::class)
    private fun recentCallsTemplate(): Template {
        if (carContext.getCarAppApiLevel() >= CAR_API_SECTIONED && !loading && entries.isNotEmpty()) {
            runCatching { return sectionedCallsTemplate() }
        }
        val list = ItemList.Builder()
        list.addItem(dialpadRow())
        for (entry in entries) {
            list.addItem(callLogRow(entry))
        }
        return ListTemplate
            .Builder()
            .setSingleList(list.build())
            .setTitle(if (loading) "Loading…" else "Recent calls")
            .setHeaderAction(Action.BACK)
            .build()
    }

    @ExperimentalCarApi
    @OptIn(ExperimentalCarApi::class)
    private fun sectionedCallsTemplate(): Template {
        val builder =
            SectionedItemTemplate
                .Builder()
                .setHeader(
                    Header
                        .Builder()
                        .setStartHeaderAction(Action.BACK)
                        .setTitle("Recent calls")
                        .build(),
                )
        val favorites = CommunicateCarAvatars.frequentContacts(entries)
        val quickDialRows =
            buildList {
                add(dialpadRow())
                favorites.forEach { add(callLogRow(it)) }
            }
        builder.addSection(
            RowSection
                .Builder()
                .setTitle("Quick Dial")
                .setItems(quickDialRows)
                .build(),
        )
        builder.addSection(
            RowSection
                .Builder()
                .setTitle("Recent Calls")
                .setItems(entries.map(::callLogRow))
                .build(),
        )
        return builder.build()
    }

    @ExperimentalCarApi
    @OptIn(ExperimentalCarApi::class)
    private fun dialpadRow(): Row =
        Row
            .Builder()
            .setTitle("Dialpad")
            .addText("Enter a phone number")
            .setImage(CommunicateCarAvatars.drawableIcon(carContext, R.drawable.ic_car_dialpad), Row.IMAGE_TYPE_ICON)
            .setBrowsable(true)
            .setOnClickListener { screenManager.push(CommunicateCarKeypadScreen(carContext, this)) }
            .build()

    private fun callLogRow(
        entry: CommunicateCallLogEntry,
        includeNumber: Boolean = true,
    ): Row = CommunicateCarAvatars.callLogRow(entry, includeNumber) { session.placeCall(entry.phoneNumber, entry.line) }

    /** PaneTemplate fallback for live calls (strictly <= 2 pane actions + ActionStrip icons). */
    internal fun callCard(live: InAppCallState): PaneTemplate {
        val callerName = CommunicateCarAvatars.resolvedCallerName(live)
        val formattedNumber = CommunicateCarAvatars.formattedCallerNumber(live, callerName)
        val statusText = CommunicateCarAvatars.callStateSubtitle(live)
        val pane = Pane.Builder()
        runCatching { pane.setImage(CommunicateCarAvatars.avatarIcon(callerName)) }
        val infoRow =
            Row
                .Builder()
                .setTitle(callerName)
                .addText(statusText)
                .apply { formattedNumber?.let { addText(it) } }
                .build()
        pane.addRow(infoRow)

        var strip: ActionStrip? = null
        if (live.phase == InAppCallPhase.Incoming) {
            pane.addAction(
                Action
                    .Builder()
                    .setTitle("Answer")
                    .setIcon(CommunicateCarAvatars.drawableIcon(carContext, R.drawable.ic_car_call_answer))
                    .setBackgroundColor(CarColor.GREEN)
                    .setOnClickListener { InAppCallRegistry.answer("car") }
                    .build(),
            )
            pane.addAction(
                Action
                    .Builder()
                    .setTitle("Decline")
                    .setIcon(CommunicateCarAvatars.drawableIcon(carContext, R.drawable.ic_car_call_end))
                    .setBackgroundColor(CarColor.RED)
                    .setOnClickListener { InAppCallRegistry.reject("car") }
                    .build(),
            )
        } else {
            val muteIcon = if (live.muted) R.drawable.ic_car_unmute else R.drawable.ic_car_mute
            pane.addAction(
                Action
                    .Builder()
                    .setTitle(if (live.muted) "Unmute" else "Mute")
                    .setIcon(CommunicateCarAvatars.drawableIcon(carContext, muteIcon))
                    .setOnClickListener { InAppCallRegistry.toggleMuted() }
                    .build(),
            )
            pane.addAction(
                Action
                    .Builder()
                    .setTitle("End Call")
                    .setIcon(CommunicateCarAvatars.drawableIcon(carContext, R.drawable.ic_car_call_end))
                    .setBackgroundColor(CarColor.RED)
                    .setOnClickListener { InAppCallRegistry.hangup("car") }
                    .build(),
            )
            strip =
                ActionStrip
                    .Builder()
                    .addAction(iconAction(R.drawable.ic_car_speaker, null) { InAppCallRegistry.toggleSpeaker() })
                    .addAction(iconAction(R.drawable.ic_car_hold, null) { InAppCallRegistry.toggleHeld() })
                    .build()
        }
        val builder =
            PaneTemplate
                .Builder(pane.build())
                .setTitle("Call")
                .setHeaderAction(Action.BACK)
        strip?.let { builder.setActionStrip(it) }
        return builder.build()
    }

    private fun iconAction(
        @DrawableRes iconRes: Int,
        backgroundColor: CarColor?,
        onClick: () -> Unit,
    ): Action =
        Action
            .Builder()
            .setIcon(CommunicateCarAvatars.drawableIcon(carContext, iconRes))
            .apply { backgroundColor?.let { setBackgroundColor(it) } }
            .setOnClickListener(onClick)
            .build()

    @ExperimentalCarApi
    @OptIn(ExperimentalCarApi::class)
    private class CommunicateCarKeypadScreen(
        carContext: CarContext,
        private val parent: CommunicateCarCallScreen,
    ) : Screen(carContext) {
        override fun onGetTemplate(): Template = parent.keypadTemplate()
    }

    internal companion object {
        const val MAX_SHOWN = 25
        private const val CAR_API_SECTIONED = 8
    }
}
