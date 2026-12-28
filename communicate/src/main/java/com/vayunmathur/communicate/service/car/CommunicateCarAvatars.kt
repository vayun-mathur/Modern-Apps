package com.vayunmathur.communicate.service.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.telephony.PhoneNumberUtils
import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.collection.LruCache
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallState
import java.util.Locale

/**
 * Deterministic colored circular monogram avatars, relative timestamps,
 * phone formatting, and call-state labels shared by `:communicate` car screens.
 */
internal object CommunicateCarAvatars {
    private const val AVATAR_SIZE_PX = 128
    private const val RING_STROKE_PX = 4f
    private const val INT_POSITIVE_MASK = 0x7fffffff
    private const val AVATAR_TEXT_FRACTION = 0.42f
    private const val CACHE_MAX_ENTRIES = 64
    private const val MINUTE_MS = 60_000L
    private const val HOUR_MS = 3_600_000L
    private const val DAY_MS = 86_400_000L
    private const val WEEK_MS = 7 * DAY_MS

    val AVATAR_PALETTE =
        intArrayOf(
            0xFF5C6BC0.toInt(), // Indigo
            0xFF26A69A.toInt(), // Teal
            0xFFEF5350.toInt(), // Coral Red
            0xFFAB47BC.toInt(), // Purple
            0xFF42A5F5.toInt(), // Sky Blue
            0xFF66BB6A.toInt(), // Emerald
            0xFFFF7043.toInt(), // Deep Orange
            0xFFEC407A.toInt(), // Rose
            0xFF26C6DA.toInt(), // Cyan
            0xFFFFA726.toInt(), // Amber
        )

    private val bitmapCache = LruCache<String, Bitmap>(CACHE_MAX_ENTRIES)

    /** Extracts 1–2 uppercase initials (or `#` for blank/symbol-only inputs). */
    fun monogramInitials(name: String): String {
        val parts = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val letters =
            parts.mapNotNull { part ->
                part.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()
            }
        return when {
            letters.size >= 2 -> "${letters[0]}${letters[1]}"
            letters.size == 1 -> letters[0].toString()
            else -> "#"
        }
    }

    /** Deterministic color from [AVATAR_PALETTE] keyed by [seed]. */
    fun monogramColor(seed: String): Int {
        val key = seed.trim().lowercase(Locale.US)
        val index = (key.hashCode() and INT_POSITIVE_MASK) % AVATAR_PALETTE.size
        return AVATAR_PALETTE[index]
    }

    /** Renders (or fetches from cache) a circular colored monogram bitmap for [name]. */
    fun monogramBitmap(name: String): Bitmap {
        val cacheKey = name.trim().ifBlank { "#" }
        bitmapCache[cacheKey]?.let { return it }

        val initials = monogramInitials(cacheKey)
        val size = AVATAR_SIZE_PX
        val center = size / 2f
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)

        val fillPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = monogramColor(cacheKey)
                style = Paint.Style.FILL
            }
        canvas.drawCircle(center, center, center - RING_STROKE_PX / 2f, fillPaint)

        val ringPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x33FFFFFF
                style = Paint.Style.STROKE
                strokeWidth = RING_STROKE_PX
            }
        canvas.drawCircle(center, center, center - RING_STROKE_PX, ringPaint)

        val textPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = size * AVATAR_TEXT_FRACTION
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }
        val baseline = center - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(initials, center, baseline, textPaint)

        bitmapCache.put(cacheKey, bitmap)
        return bitmap
    }

    /** Builds a [CarIcon] using [avatarUrl] if resolvable, else a colored circular monogram. */
    fun avatarIcon(
        name: String,
        avatarUrl: String? = null,
    ): CarIcon {
        val photo =
            avatarUrl?.takeIf { it.isNotBlank() }?.let { url ->
                runCatching { IconCompat.createWithContentUri(url.toUri()) }.getOrNull()
            }
        return CarIcon.Builder(photo ?: IconCompat.createWithBitmap(monogramBitmap(name))).build()
    }

    /** Builds a monochrome vector [CarIcon] with optional [tint]. */
    fun drawableIcon(
        carContext: CarContext,
        @DrawableRes resId: Int,
        tint: CarColor? = null,
    ): CarIcon =
        CarIcon
            .Builder(IconCompat.createWithResource(carContext, resId))
            .apply { tint?.let { setTint(it) } }
            .build()

    /** Glanceable relative timestamp for car rows (e.g. `"Just now"`, `"2m ago"`, `"3h ago"`). */
    fun formatRelativeTimestamp(
        timestampMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ): String {
        if (timestampMillis <= 0L) return ""
        val delta = (nowMillis - timestampMillis).coerceAtLeast(0L)
        return when {
            delta < MINUTE_MS -> "Just now"
            delta < HOUR_MS -> "${delta / MINUTE_MS}m ago"
            delta < DAY_MS -> "${delta / HOUR_MS}h ago"
            delta < 2 * DAY_MS -> "Yesterday"
            delta < WEEK_MS -> "${delta / DAY_MS}d ago"
            else -> "${delta / WEEK_MS}w ago"
        }
    }

    /** Formats a dialable phone number for readable car display, keeping raw fallback. */
    fun formatCarPhoneNumber(
        raw: String,
        countryIso: String = Locale.getDefault().country.ifBlank { "US" },
    ): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return runCatching {
            PhoneNumberUtils.formatNumber(trimmed, countryIso)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: trimmed
    }

    /** Human-readable subtitle for a live call state. */
    fun callStateSubtitle(live: InAppCallState): String =
        when {
            live.phase == InAppCallPhase.Incoming -> "Incoming"
            live.held -> "On Hold"
            live.phase == InAppCallPhase.Outgoing -> "Calling…"
            live.phase == InAppCallPhase.Connecting -> "Connecting…"
            live.phase == InAppCallPhase.Active -> "Active"
            else -> live.phase.name
        }

    /** Resolved caller title for a live call (contact name or formatted phone number). */
    fun resolvedCallerName(live: InAppCallState): String =
        live.peerName.takeIf { it.isNotBlank() }
            ?: formatCarPhoneNumber(live.peerId).ifBlank { "Call" }

    /** Formatted phone number subtitle when distinct from [resolvedName]. */
    fun formattedCallerNumber(
        live: InAppCallState,
        resolvedName: String,
    ): String? {
        val formatted = formatCarPhoneNumber(live.peerId)
        return formatted.takeIf { it.isNotBlank() && it != resolvedName }
    }

    /** Top frequent contacts from call history for 1-tap quick-dial favorites. */
    fun frequentContacts(
        entries: List<com.vayunmathur.communicate.data.CommunicateCallLogEntry>,
        maxCount: Int = 4,
    ): List<com.vayunmathur.communicate.data.CommunicateCallLogEntry> =
        entries
            .groupBy { it.phoneNumber.filter(Char::isDigit).ifEmpty { it.phoneNumber } }
            .values
            .sortedWith(
                compareByDescending<List<com.vayunmathur.communicate.data.CommunicateCallLogEntry>> { it.size }
                    .thenByDescending { it.first().timestampMillis },
            ).take(maxCount)
            .map { it.first() }

    /** Renders a call-log [Row] with circular monogram avatar, call type, and relative time. */
    fun callLogRow(
        entry: com.vayunmathur.communicate.data.CommunicateCallLogEntry,
        includeNumber: Boolean = true,
        onClick: () -> Unit,
    ): androidx.car.app.model.Row {
        val formatted = formatCarPhoneNumber(entry.phoneNumber)
        val title = entry.displayName?.takeIf { it.isNotBlank() } ?: formatted.ifBlank { entry.phoneNumber }
        val relTime = formatRelativeTimestamp(entry.timestampMillis)
        val details =
            listOfNotNull(
                entry.type.name,
                relTime.takeIf { it.isNotBlank() },
                if (includeNumber && !entry.displayName.isNullOrBlank()) formatted.takeIf { it.isNotBlank() } else null,
            ).joinToString(" · ")
        val row =
            androidx.car.app.model.Row
                .Builder()
                .setTitle(title)
                .apply { if (details.isNotBlank()) addText(details) }
        runCatching { row.setImage(avatarIcon(title), androidx.car.app.model.Row.IMAGE_TYPE_LARGE) }
        row.setOnClickListener(onClick)
        return row.build()
    }
}
