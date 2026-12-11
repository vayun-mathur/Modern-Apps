package com.vayunmathur.launcher.platform

import android.content.ComponentName
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/**
 * The drawer's predictions row and the launch counts behind it, split out so
 * LauncherViewModel.kt stays under the FileLength limit.
 *
 * Implemented as `internal` extensions on [LauncherViewModel]; the members they
 * touch are `internal` on the ViewModel for exactly this reason.
 */

/** A single row of the drawer's grid, which is all a predictions row should ever be. */
internal const val PREDICTION_COUNT = 5

internal const val KEY_LAUNCH_COUNTS = "launcher_launch_counts"

/**
 * The most-launched apps, as the predictions row.
 *
 * A launch count kept in the DataStore rather than the platform's `AppPredictionManager`, which
 * needs a system signature. Crude next to the real predictor, but it needs no permission, it is
 * right about the top few apps within a day of use, and it is the same shape of answer - so the
 * privileged predictor can replace the source without the row changing.
 */
internal fun LauncherViewModel.predictedApps(): List<DrawerApp> {
    if (launchCounts.isEmpty()) return emptyList()
    // Keyed by the full ComponentKey, profile included: the same activity in
    // the personal and work profiles is two different apps here, and keying
    // by flattened component alone lets whichever copy is listed last win
    // the slot. The winners then get dropped by the work-profile filter
    // below (losing the personal copy's prediction entirely), or, with the
    // listing order reversed, a work launch promotes its personal twin.
    val byKey = allApps.associateBy { it.key }
    return launchCounts.entries
        .sortedByDescending { it.value }
        .mapNotNull { byKey[it.key] }
        .filterNot { it.isWorkProfile }
        .take(PREDICTION_COUNT)
}

/**
 * Counts a launch, and remembers it.
 *
 * Flattened into one preference string rather than a row per app: it is a handful of counters
 * read whole and written whole, and a Room table for it would be a migration for nothing.
 */
internal fun LauncherViewModel.countLaunch(key: ComponentKey) {
    launchCounts[key] = (launchCounts[key] ?: 0) + 1
    drawerState.value = drawerState.value.copy(predictions = predictedApps())
    val serialized = serializeLaunchCounts(launchCounts)
    viewModelScope.launch {
        ds.setString(KEY_LAUNCH_COUNTS, serialized)
    }
}

internal fun LauncherViewModel.loadLaunchCounts() {
    val syncStored = ds.getString(KEY_LAUNCH_COUNTS).orEmpty()
    if (syncStored.isNotEmpty()) {
        launchCounts.putAll(parseLaunchCounts(syncStored))
    }
    viewModelScope.launch {
        val persisted = parseLaunchCounts(ds.getStringAwait(KEY_LAUNCH_COUNTS).orEmpty())
        if (persisted.isEmpty()) return@launch
        var changed = false
        for ((key, count) in persisted) {
            if (key !in launchCounts) {
                launchCounts[key] = count
                changed = true
            }
        }
        if (changed) {
            drawerState.value = drawerState.value.copy(predictions = predictedApps())
        }
    }
}

/**
 * One counter per line: flattened component, profile serial, count.
 *
 * The serial is part of the key because the count belongs to one profile's
 * copy of the activity (see [predictedApps]).
 */
internal fun serializeLaunchCounts(counts: Map<ComponentKey, Long>): String =
    counts.entries.joinToString("\n") { (key, count) ->
        "${key.componentName.flattenToShortString()}\t${key.profileSerial}\t$count"
    }

/**
 * Parses [serializeLaunchCounts] output, plus the legacy two-field lines
 * (`component<TAB>count`) written before the serial was part of the key.
 * Legacy counts were merged across profiles by construction, so they are
 * attributed to the primary profile (serial 0): that is the copy the
 * predictions row could ever show for them. Malformed lines are skipped
 * rather than failing the whole load.
 */
private const val V2_FIELD_COUNT = 3
private const val V1_FIELD_COUNT = 2

internal fun parseLaunchCounts(stored: String): MutableMap<ComponentKey, Long> {
    val counts = mutableMapOf<ComponentKey, Long>()
    stored.lineSequence().forEach { line ->
        val parts = line.split('\t')
        val (flattened, serial, count) = when (parts.size) {
            V2_FIELD_COUNT -> Triple(parts[0], parts[1].toLongOrNull(), parts[2].toLongOrNull())
            V1_FIELD_COUNT -> Triple(parts[0], 0L, parts[1].toLongOrNull())
            else -> return@forEach
        }
        val component = ComponentName.unflattenFromString(flattened) ?: return@forEach
        if (serial == null || count == null) return@forEach
        counts[ComponentKey(component, serial)] = count
    }
    return counts
}

internal fun LauncherViewModel.applyDrawerQuery(query: String) {
    val trimmed = query.trim()
    val matches = if (trimmed.isEmpty()) {
        allApps
    } else {
        // Prefix match first, then anywhere: typing "ca" should offer Calendar before
        // Vacation Planner.
        val (prefix, contains) = allApps
            .filter { it.label.contains(trimmed, ignoreCase = true) }
            .partition { it.label.startsWith(trimmed, ignoreCase = true) }
        prefix + contains
    }
    drawerState.value = drawerState.value.copy(
        query = query,
        apps = matches,
        predictions = predictedApps(),
        loading = false,
    )
}

