package com.vayunmathur.travel.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics { heading() },
    )
}
// --- Formatting helpers ------------------------------------------------------
// (fare/money/duration/countdown labels now live in TravelFormat.kt)

/** "2026-09-01T10:00:00" -> "10:00" / "10:00 AM"; falls back to the raw time part. */
fun formatTime(iso: String, is24Hour: Boolean): String = runCatching {
    DateString.time(LocalDateTime.parse(iso.take(19)).time, is24Hour)
}.getOrDefault(iso.substringAfter('T').take(5))

/** Format an ISO-8601 UTC instant (e.g. offer expiry) in [zone]; falls back to [formatTime]. */
fun formatInstantTime(
    iso: String,
    is24Hour: Boolean,
    zone: TimeZone = TimeZone.currentSystemDefault(),
): String = runCatching {
    val local = Instant.parse(iso).toLocalDateTime(zone)
    DateString.time(local.time, is24Hour)
}.getOrElse { formatTime(iso, is24Hour) }

/** Whole seconds from now until an ISO-8601 instant; [Long.MAX_VALUE] if unparseable. */
fun secondsUntil(iso: String): Long = runCatching {
    (Instant.parse(iso) - Clock.System.now()).inWholeSeconds
}.getOrDefault(Long.MAX_VALUE)
