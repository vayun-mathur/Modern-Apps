package com.vayunmathur.clock.intents

import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.data.Timer
import com.vayunmathur.clock.ui.components.sendTimerNotification
import com.vayunmathur.library.intents.clock.SetTimerData
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/**
 * Lets another app (e.g. OpenAssistant) start a countdown timer without any user
 * interaction. Saves a running timer and posts its notification, exactly like
 * the Clock UI does when the user starts a timer.
 */
@OptIn(InternalSerializationApi::class)
class SetTimerIntent :
    AssistantIntent<SetTimerData, Unit>(
        serializer<SetTimerData>(),
        serializer<Unit>(),
    ) {
    override suspend fun performCalculation(input: SetTimerData) {
        require(input.seconds in 1..ClockIntentContract.MAX_TIMER_SECONDS) {
            "timer seconds out of range: ${input.seconds}"
        }
        val length = input.seconds.seconds
        val timer =
            Timer(
                isRunning = true,
                name = ClockIntentContract.sanitizeLabel(input.label).orEmpty(),
                remainingStartTime = Clock.System.now(),
                remainingLength = length,
                totalLength = length,
                remainingStartElapsedRealtime =
                    com.vayunmathur.clock.platform.DualTimeBase
                        .elapsedRealtimeMs(),
            )
        val repository = ClockRepository.get(this)
        val id = repository.upsertTimer(timer)
        com.vayunmathur.clock.platform
            .createNotificationChannels(this)
        sendTimerNotification(this, timer.copy(id = id), true)
    }
}
