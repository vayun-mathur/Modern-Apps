package com.vayunmathur.calendar.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vayunmathur.calendar.R
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ProvideTextStyle

@Composable
internal fun Item(icon: @Composable () -> Unit = {}, left: @Composable () -> Unit, right: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProvideTextStyle(MaterialTheme.typography.bodyLarge) {
            Box(Modifier.size(24.dp)) {
                icon()
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                left()
            }
            right()
        }
    }
}

/** Common reminder offsets, in minutes before the event start. */
val REMINDER_PRESETS = listOf(0, 5, 10, 15, 30, 60, 120, 1440)

fun reminderLabel(context: Context, minutes: Int): String = when {
    minutes <= 0 -> context.getString(R.string.reminder_at_time_of_event)
    minutes % 1440 == 0 -> context.resources.getQuantityString(R.plurals.reminder_days_before, minutes / 1440, minutes / 1440)
    minutes % 60 == 0 -> context.resources.getQuantityString(R.plurals.reminder_hours_before, minutes / 60, minutes / 60)
    else -> context.resources.getQuantityString(R.plurals.reminder_minutes_before, minutes, minutes)
}
