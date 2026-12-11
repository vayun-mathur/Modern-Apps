package com.vayunmathur.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.data.ExerciseLapData
import com.vayunmathur.health.data.ExerciseSegmentData
import com.vayunmathur.health.data.Record
import com.vayunmathur.health.sync.exerciseSegmentTypeName
import com.vayunmathur.health.sync.exerciseTypeName
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconDirectionsWalk
import com.vayunmathur.library.ui.IconLocationOn
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberIs24Hour
import com.vayunmathur.library.util.DateNameStyle
import com.vayunmathur.library.util.localizedDayOfWeekNames
import com.vayunmathur.library.util.localizedMonthNames
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.format.DateTimeFormat
import kotlinx.datetime.format.DayOfWeekNames
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.format.Padding
import kotlinx.serialization.json.Json
import java.time.ZoneId

private val exerciseDateFormatter: DateTimeFormat<LocalDate>
    get() = LocalDate.Format {
        dayOfWeek(DayOfWeekNames(localizedDayOfWeekNames(DateNameStyle.FULL)))
        chars(", ")
        monthName(MonthNames(localizedMonthNames(DateNameStyle.SHORT)))
        chars(" ")
        day(Padding.NONE)
        chars(", ")
        year()
    }

@Composable
internal fun ExerciseSessionCard(record: Record) {
    val exercise = record.exerciseData
    val fallbackWorkout = stringResource(R.string.workout_fallback)
    val exerciseName = exercise?.title
        ?: exercise?.let { exerciseTypeName(it.exerciseType) }
        ?: record.metadata
        ?: fallbackWorkout
    val typeName = exercise?.let { exerciseTypeName(it.exerciseType) } ?: fallbackWorkout

    val startZdt = record.startTime.atZone(ZoneId.systemDefault())
    val endZdt = record.endTime.atZone(ZoneId.systemDefault())
    val is24 = rememberIs24Hour()
    val durationMinutes = record.value.toLong()

    val segments = remember(exercise?.segmentsJson) {
        exercise?.segmentsJson?.let {
            runCatching { Json.decodeFromString<List<ExerciseSegmentData>>(it) }
                .onFailure { err -> Log.status("ExerciseSessionCard", "Could not decode exercise segments", err) }
                .getOrNull()
        }
    }
    val laps = remember(exercise?.lapsJson) {
        exercise?.lapsJson?.let {
            runCatching { Json.decodeFromString<List<ExerciseLapData>>(it) }
                .onFailure { err -> Log.status("ExerciseSessionCard", "Could not decode exercise laps", err) }
                .getOrNull()
        }
    }

    DashboardSection(accentColor = HealthColors.Activity) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(HealthColors.Activity.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    IconDirectionsWalk(modifier = Modifier.size(22.dp), tint = HealthColors.Activity)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        exerciseName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (exerciseName != typeName) {
                        Text(
                            typeName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    com.vayunmathur.health.platform.formatDuration(durationMinutes),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = HealthColors.Activity,
                )
            }

            Spacer(Modifier.height(8.dp))

            Text(
                exerciseDateFormatter.format(LocalDate(startZdt.year, startZdt.monthValue, startZdt.dayOfMonth)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "${DateString.time(LocalTime(startZdt.hour, startZdt.minute), is24)} – " +
                    DateString.time(LocalTime(endZdt.hour, endZdt.minute), is24),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
            )

            exercise?.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(notes, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
                }
            }

            if (exercise?.hasRoute == true) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconLocationOn(tint = HealthColors.Activity, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(R.string.route_recorded),
                        style = MaterialTheme.typography.labelMedium,
                        color = HealthColors.Activity,
                    )
                }
            }

            if (!segments.isNullOrEmpty()) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.segments),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                segments.forEach { segment ->
                    val segDuration = (segment.endTimeMillis - segment.startTimeMillis) / 60000
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                exerciseSegmentTypeName(segment.segmentType),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (segment.repetitions > 0) {
                                Text(
                                    stringResource(R.string.reps, segment.repetitions),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                        Text(
                            com.vayunmathur.health.platform.formatDuration(segDuration),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (!laps.isNullOrEmpty()) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.laps),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                laps.forEachIndexed { idx, lap ->
                    val lapDuration = (lap.endTimeMillis - lap.startTimeMillis) / 60000
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.lap, idx + 1),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            lap.lengthMeters?.let { meters ->
                                val display = if (meters >= 1000) {
                                    "%.2f km".format(meters / 1000.0)
                                } else {
                                    "%.0f m".format(meters)
                                }
                                Text(
                                    display,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                com.vayunmathur.health.platform.formatDuration(lapDuration),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
