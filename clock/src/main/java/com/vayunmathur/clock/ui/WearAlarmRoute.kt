package com.vayunmathur.clock.ui

/**
 * Navigation destinations inside the standalone watch Alarm app
 * ([WearAlarmActivity]). Back from [Detail] pops to [List]; back from [List]
 * exits the Alarm task cleanly.
 */
sealed interface WearAlarmRoute {
    /** Root: synced alarms list with watch-arming status. */
    data object List : WearAlarmRoute

    /** One synced alarm's armed/display-only detail, by phone alarm id. */
    data class Detail(
        val alarmId: Long,
    ) : WearAlarmRoute
}
