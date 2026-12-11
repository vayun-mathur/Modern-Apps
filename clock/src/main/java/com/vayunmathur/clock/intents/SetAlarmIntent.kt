package com.vayunmathur.clock.intents

import com.vayunmathur.clock.data.Alarm
import com.vayunmathur.clock.data.ClockRepository
import com.vayunmathur.clock.platform.AlarmScheduler
import com.vayunmathur.library.intents.clock.SetAlarmData
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.datetime.LocalTime
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

/**
 * Lets another app (e.g. OpenAssistant) create an alarm without any user
 * interaction. Saves a one-time alarm at the requested time and schedules it,
 * exactly like the Clock UI does when the user adds an alarm.
 */
@OptIn(InternalSerializationApi::class)
class SetAlarmIntent :
    AssistantIntent<SetAlarmData, Unit>(
        serializer<SetAlarmData>(),
        serializer<Unit>(),
    ) {
    override suspend fun performCalculation(input: SetAlarmData) {
        require(input.hour in ClockIntentContract.MIN_HOUR..ClockIntentContract.MAX_HOUR) {
            "hour out of range: ${input.hour}"
        }
        require(input.minute in ClockIntentContract.MIN_MINUTE..ClockIntentContract.MAX_MINUTE) {
            "minute out of range: ${input.minute}"
        }
        val alarm =
            Alarm(
                time = LocalTime(input.hour, input.minute),
                name = ClockIntentContract.sanitizeLabel(input.label).orEmpty(),
                enabled = true,
                days = 0, // no repeat: rings once at the next occurrence
            )
        val repository = ClockRepository.get(this)
        val id = repository.upsertAlarm(alarm)
        AlarmScheduler.schedule(this, alarm.copy(id = id))
    }
}
