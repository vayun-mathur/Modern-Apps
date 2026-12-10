package com.vayunmathur.launcher.domain

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One installed watch-face service, as PackageManager reports it. Pure data. */
data class WearWatchFace(
    val packageName: String,
    val className: String,
    val label: String,
    /** Resource id (in the face's own package) of its declared preview drawable, 0 when none. */
    val previewResourceId: Int = 0,
)

/**
 * Which installed face is the user's selected face, from a system hint.
 *
 * Wear OS gives third parties no public API for the currently selected
 * watch face: the face is chosen and hosted by the privileged system
 * runtime (`com.google.wear.watchface.runtime` / sysui on Pixel Watch),
 * and no `Settings.Secure` key, `androidx.wear.watchface` client session
 * or PackageManager flag publicly names the selection. The only signals
 * a third party may legitimately read are (a) the set of installed
 * watch-face services and their declared preview art (public
 * PackageManager metadata) and (b) undocumented secure/global keys some
 * builds mirror the selection into. This function is the pure matcher
 * for (b): [hint] may be a flattened component (`pkg/class`), a package
 * name, or a class name; an exact component match wins, then a package
 * match. No hint, no match: null — the caller must not guess, because
 * presenting a non-selected face's preview as "your watch face" would
 * be a lie the user can see.
 */
fun selectWearWatchFace(faces: List<WearWatchFace>, hint: String?): WearWatchFace? {
    val raw = hint?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val h = if ("/." in raw) {
        val pkg = raw.substringBefore("/.")
        val shortClass = raw.substringAfter("/")
        "$pkg/$pkg$shortClass"
    } else {
        raw
    }
    faces.firstOrNull { "${it.packageName}/${it.className}" == h }?.let { return it }
    faces.firstOrNull { it.packageName == h }?.let { return it }
    faces.firstOrNull { it.className == h || it.className.endsWith(".$h") }?.let { return it }
    return null
}

/** Large-clock time text for the watch-face home surface. */
fun wearFaceTimeText(epochMillis: Long, zoneId: String, is24Hour: Boolean): String {
    val pattern = if (is24Hour) "HH:mm" else "h:mm"
    return DateTimeFormatter.ofPattern(pattern, Locale.US)
        .format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.of(zoneId)))
}

/** Date line under the time, e.g. `Sun, Dec 6`. */
fun wearFaceDateText(epochMillis: Long, zoneId: String): String =
    DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
        .format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.of(zoneId)))
