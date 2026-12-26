package com.vayunmathur.launcher.platform

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import com.vayunmathur.launcher.data.LauncherItemEntity
import com.vayunmathur.launcher.domain.CellRect
import com.vayunmathur.launcher.domain.ContainerRef
import com.vayunmathur.launcher.domain.GridSpec
import com.vayunmathur.launcher.domain.LauncherItemType
import com.vayunmathur.launcher.domain.PackageKey
import com.vayunmathur.launcher.domain.toRaw
import com.vayunmathur.library.util.DataStoreSnapshot
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// ------------------------------------------------------------------
// Lifecycle + preferences + workspace + first-run seeding — moved from
// LauncherViewModel.kt (TooManyFunctions split); behavior identical.
// ------------------------------------------------------------------

internal fun LauncherViewModel.onStartImpl() {
    widgetHost.startListeningSafely()
    refreshNotificationDotsImpl()
    notificationDotJob?.cancel()
    notificationDotJob = viewModelScope.launch {
        com.vayunmathur.launcher.notifications.NotificationDotState.packages.collect {
            refreshNotificationDotsImpl()
        }
    }
    appsMonitor.start(::onAppsChangedImpl)
}

internal fun LauncherViewModel.onStopImpl() {
    notificationDotJob?.cancel()
    notificationDotJob = null
    appsMonitor.stop()
    widgetHost.stopListeningSafely()
}

/**
 * Cold-start housekeeping: drop rows whose app is gone, hide rows whose app is merely away,
 * and hand back widget ids nothing references any more.
 *
 * Refuses to run while the app list is empty. An empty list is indistinguishable from "every
 * app has been uninstalled", and acting on it would delete the entire home screen - which is
 * exactly what happens if `getActivityList` fails transiently, or if this is called before
 * the first [LauncherAppsMonitor.refresh] has returned.
 */
internal fun LauncherViewModel.reconcileNowImpl() {
    val installed = appsMonitor.installedKeys()
    if (installed.isEmpty()) return
    viewModelScope.launch {
        val orphaned = repository.reconcile(
            installed = installed,
            unavailable = appsMonitor.unavailable.value,
            boundWidgetIds = widgetHost.boundIds(),
            unavailableProfiles = appsMonitor.unavailableProfileSerials(),
            installedActivities = appsMonitor.installedActivityKeys(),
        )
        orphaned.forEach(widgets::release)
        widgets.releaseOrphans(repository.usedWidgetIds())
        refreshDefaultHomeImpl()
    }
}

internal fun LauncherViewModel.onAppsChangedImpl(stale: PackageKey?) {
    // A package update changes its icon and flags, so the cached entries for it are stale now.
    stale?.let {
        systemApps.remove(it.packageName)
        iconCache.evictPackage(it.packageName, it.profileSerial)
        iconRevisionState.intValue += 1
    }
    allApps = appsMonitor.apps.value.map {
        DrawerApp(
            key = it.key,
            label = it.label,
            isWorkProfile = it.isWorkProfile,
            notificationDot = hasNotificationDotImpl(it.componentName.packageName),
        )
    }
    applyDrawerQuery(drawerState.value.query)
    val currentSaved = savedItems
    if (currentSaved.isNotEmpty()) {
        viewModelScope.launch {
            val next = withContext(Dispatchers.Default) { workspaceFromImpl(currentSaved) }
            if (savedItems === currentSaved) {
                homeState.value = homeState.value.copy(
                    pages = next.first,
                    hotseat = next.second,
                )
            }
        }
    }
    refreshWorkProfileImpl()
    seedIfEmptyImpl()
    reconcileNowImpl()
    addNewAppsToHomeImpl()
    refreshNotificationDotsImpl()
}

/** GrapheneOS `pref_add_icon_to_home`: place activities first seen after the seen-set was built. */
internal fun LauncherViewModel.addNewAppsToHomeImpl() {
    viewModelScope.launch {
        newAppsMutex.withLock {
            val apps = appsMonitor.apps.value
            if (apps.isEmpty()) return@withLock
            val current = apps.map { it.key.componentName.flattenToString() + "|" + it.profileSerial }
            val known = ds.getStringSetAwait(KEY_KNOWN_APPS)
            if (known.isEmpty()) {
                current.forEach { ds.addStringToSetIfAbsent(KEY_KNOWN_APPS, it) }
                return@withLock
            }
            val unseen = com.vayunmathur.launcher.domain.NewApps.unseen(known, current)
            unseen.forEach { ds.addStringToSetIfAbsent(KEY_KNOWN_APPS, it) }
            if (!settingsState.value.addAppsToHome || unseen.isEmpty()) return@withLock
            val placed = repository.getAll()
                .mapNotNull { e -> e.className?.let { "${e.packageName}/$it|${e.profileSerial}" } }
                .toSet()
            apps.filter { app ->
                (app.key.componentName.flattenToString() + "|" + app.profileSerial) in unseen &&
                    ("${app.componentName.packageName}/${app.componentName.className}|${app.profileSerial}") !in placed
            }.forEach { repository.addToFirstVacantCell(homeState.value.grid, entityForAppImpl(it)) }
        }
    }
}

/**
 * Whether the work profile is paused, for the drawer's Work tab.
 *
 * Left null unless this build can actually change it, so the tab has no switch on it rather than
 * one that does nothing.
 */
internal fun LauncherViewModel.refreshWorkProfileImpl() {
    val workApp = appsMonitor.apps.value.firstOrNull { it.isWorkProfile }
    val paused = if (workApp == null || !privilege.canToggleQuietMode()) {
        null
    } else {
        privilege.isQuietModeEnabled(workApp.user)
    }
    drawerState.value = drawerState.value.copy(workPaused = paused)
    homeState.value = homeState.value.copy(canExpandShade = privilege.canExpandNotificationShade())
}

internal fun LauncherViewModel.loadPreferencesImpl() {
    val columns = ds.getLong(KEY_COLUMNS)?.toInt() ?: DefaultGrid.columns
    val rows = ds.getLong(KEY_ROWS)?.toInt() ?: DefaultGrid.rows
    val hotseat = ds.getLong(KEY_HOTSEAT)?.toInt() ?: DefaultGrid.hotseatSlots
    val showLabels = ds.getBoolean(KEY_SHOW_LABELS, true)
    val iconScale = (ds.getDouble(KEY_ICON_SCALE) ?: 1.0).toFloat()
        .coerceIn(LauncherViewModel.MIN_ICON_SCALE, LauncherViewModel.MAX_ICON_SCALE)
    val drawerListLayout = ds.getBoolean(KEY_DRAWER_LIST_LAYOUT, false)
    val drawerTwoLine = ds.getBoolean(KEY_DRAWER_TWO_LINE, false)
    val addAppsToHome = ds.getBoolean(KEY_ADD_APPS_TO_HOME, true)
    val notifDots = ds.getBoolean(KEY_NOTIFICATION_DOTS, true)
    val themed = ds.getBoolean(KEY_THEMED_ICONS, false)
    val granted = com.vayunmathur.launcher.notifications.NotificationDotState.isGranted(getApplication())

    applyPreferencesSnapshot(
        columns = columns,
        rows = rows,
        hotseat = hotseat,
        showLabels = showLabels,
        iconScale = iconScale,
        drawerListLayout = drawerListLayout,
        drawerTwoLine = drawerTwoLine,
        addAppsToHome = addAppsToHome,
        notifDots = notifDots,
        granted = granted,
        themed = themed,
    )
    hydratePreferencesImpl()
}

private fun LauncherViewModel.applyPreferencesSnapshot(
    columns: Int,
    rows: Int,
    hotseat: Int,
    showLabels: Boolean,
    iconScale: Float,
    drawerListLayout: Boolean,
    drawerTwoLine: Boolean,
    addAppsToHome: Boolean,
    notifDots: Boolean,
    granted: Boolean,
    themed: Boolean,
) {
    settingsState.value = settingsState.value.copy(
        columns = columns,
        rows = rows,
        hotseatSlots = hotseat,
        showLabels = showLabels,
        iconScale = iconScale,
        drawerListLayout = drawerListLayout,
        drawerTwoLineLabels = drawerTwoLine,
        addAppsToHome = addAppsToHome,
        notificationDots = notifDots,
        notificationListenerGranted = granted,
        themedIcons = themed,
    )
    homeState.value = homeState.value.copy(
        grid = GridSpec(columns, rows, hotseat),
        showLabels = showLabels,
        iconScale = iconScale,
    )
    drawerState.value = drawerState.value.copy(
        showLabels = showLabels,
        iconScale = iconScale,
        listLayout = drawerListLayout,
        twoLineLabels = drawerTwoLine,
        columns = columns,
    )
}

private fun LauncherViewModel.hydrateInt(
    snap: DataStoreSnapshot,
    key: String,
    current: Int,
): Int = if (key in mutatedPrefKeys) current else snap.getLong(key)?.toInt()?.takeIf { it > 0 } ?: current

private fun LauncherViewModel.hydrateBool(
    snap: DataStoreSnapshot,
    key: String,
    default: Boolean,
    current: Boolean,
): Boolean = if (key in mutatedPrefKeys) current else snap.getBoolean(key, default)

private fun LauncherViewModel.hydrateIconScale(
    snap: DataStoreSnapshot,
    current: Float,
): Float = if (KEY_ICON_SCALE in mutatedPrefKeys) {
    current
} else {
    (snap.getDouble(KEY_ICON_SCALE)?.toFloat() ?: current)
        .coerceIn(LauncherViewModel.MIN_ICON_SCALE, LauncherViewModel.MAX_ICON_SCALE)
}

/**
 * Awaits DataStore hydration on cold start: [DataStoreUtils]'s synchronous getters read an
 * in-memory mirror that starts empty until the disk read finishes, so without this every
 * persisted grid/display setting falls back to defaults after a cold start.
 */
private fun LauncherViewModel.hydratePreferencesImpl() {
    viewModelScope.launch {
        try {
            applyHydratedPreferencesImpl()
        } finally {
            prefsLoadedState.value = true
        }
    }
}

internal suspend fun LauncherViewModel.applyHydratedPreferencesImpl(
    snapshotProvider: suspend () -> DataStoreSnapshot = { ds.snapshot() },
) {
    val snap = snapshotProvider()
    var themedChanged = false
    // Atomic CAS updates: check mutatedPrefKeys inside each update lambda so a concurrent
    // in-session setter can never be overwritten between reading state and writing it back.
    settingsState.update { c ->
        val themed = hydrateBool(snap, KEY_THEMED_ICONS, false, c.themedIcons)
        themedChanged = themed != c.themedIcons
        c.copy(
            columns = hydrateInt(snap, KEY_COLUMNS, c.columns),
            rows = hydrateInt(snap, KEY_ROWS, c.rows),
            hotseatSlots = hydrateInt(snap, KEY_HOTSEAT, c.hotseatSlots),
            showLabels = hydrateBool(snap, KEY_SHOW_LABELS, true, c.showLabels),
            iconScale = hydrateIconScale(snap, c.iconScale),
            drawerListLayout = hydrateBool(snap, KEY_DRAWER_LIST_LAYOUT, false, c.drawerListLayout),
            drawerTwoLineLabels = hydrateBool(snap, KEY_DRAWER_TWO_LINE, false, c.drawerTwoLineLabels),
            addAppsToHome = hydrateBool(snap, KEY_ADD_APPS_TO_HOME, true, c.addAppsToHome),
            notificationDots = hydrateBool(snap, KEY_NOTIFICATION_DOTS, true, c.notificationDots),
            themedIcons = themed,
        )
    }
    homeState.update { h ->
        h.copy(
            grid = GridSpec(
                columns = hydrateInt(snap, KEY_COLUMNS, h.grid.columns),
                rows = hydrateInt(snap, KEY_ROWS, h.grid.rows),
                hotseatSlots = hydrateInt(snap, KEY_HOTSEAT, h.grid.hotseatSlots),
            ),
            showLabels = hydrateBool(snap, KEY_SHOW_LABELS, true, h.showLabels),
            iconScale = hydrateIconScale(snap, h.iconScale),
        )
    }
    drawerState.update { d ->
        d.copy(
            showLabels = hydrateBool(snap, KEY_SHOW_LABELS, true, d.showLabels),
            iconScale = hydrateIconScale(snap, d.iconScale),
            listLayout = hydrateBool(snap, KEY_DRAWER_LIST_LAYOUT, false, d.listLayout),
            twoLineLabels = hydrateBool(snap, KEY_DRAWER_TWO_LINE, false, d.twoLineLabels),
            columns = hydrateInt(snap, KEY_COLUMNS, d.columns),
        )
    }
    if (themedChanged) {
        iconCache.clear()
        iconRevisionState.intValue += 1
    }
    refreshNotificationDotsImpl()
}

internal const val HOTSEAT_SYNC_DEBOUNCE_MS = 300L

internal data class HotseatSyncKey(
    val packageName: String?,
    val className: String?,
    val title: String?,
    val rank: Int,
    val hidden: Boolean,
)

internal fun hotseatSyncSignature(items: List<LauncherItemEntity>): List<HotseatSyncKey> =
    items
        .filter { it.container == ContainerRef.Hotseat && it.itemType == LauncherItemType.APPLICATION }
        .sortedBy { it.rank }
        .map { HotseatSyncKey(it.packageName, it.className, it.title, it.rank, it.hidden) }

internal fun LauncherViewModel.observeWorkspaceImpl(
    onHotseatChanged: () -> Unit = {
        val app = getApplication<Application>()
        if (!FormFactor.isWatch(app)) {
            com.vayunmathur.launcher.sync.WearLauncherSync.get(app).syncNow()
        }
    },
    debounceMs: Long = HOTSEAT_SYNC_DEBOUNCE_MS,
) {
    viewModelScope.launch {
        var lastHotseatSignature: List<HotseatSyncKey>? = null
        var hotseatSyncJob: Job? = null
        repository.items.collect { items ->
            savedItems = items
            // Mapped off the main thread: every row's label comes from the app list and every
            // app row asks the package manager whether it can be uninstalled, and this runs on
            // every single write - including each step of a drag commit.
            val next = withContext(Dispatchers.Default) { workspaceFromImpl(items) }
            homeState.value = homeState.value.copy(
                loading = false,
                pages = next.first,
                hotseat = next.second,
            )
            workspaceLoadedState.value = true
            val signature = hotseatSyncSignature(items)
            val previous = lastHotseatSignature
            lastHotseatSignature = signature
            if (previous != null && signature != previous) {
                hotseatSyncJob?.cancel()
                hotseatSyncJob = viewModelScope.launch {
                    delay(debounceMs)
                    onHotseatChanged()
                }
            }
        }
    }
}

/** The desktop by page and the hotseat in rank order, built from the saved rows. */
internal fun LauncherViewModel.workspaceFromImpl(
    items: List<LauncherItemEntity>,
): Pair<Map<Int, List<WorkspaceItem>>, List<WorkspaceItem>> {
    val byContainer = items.groupBy { it.container }
    val folderChildren = items
        .mapNotNull { item -> (item.container as? ContainerRef.Folder)?.let { it.id to item } }
        .groupBy({ it.first }, { it.second })
    // Memoised for the length of one rebuild, for APPLICATION rows only: a widget or shortcut
    // sharing a package with an app must not pollute the app's uninstallable result (or vice versa).
    val uninstallable = mutableMapOf<PackageKey, Boolean>()

    fun uninstallableFor(entity: LauncherItemEntity): Boolean {
        if (entity.itemType != LauncherItemType.APPLICATION) return false
        val pkg = entity.packageName ?: return false
        return uninstallable.getOrPut(PackageKey(pkg, entity.profileSerial)) {
            canUninstallImpl(entity)
        }
    }

    fun keyFor(entity: LauncherItemEntity): ComponentKey? {
        val pkg = entity.packageName ?: return null
        val cls = entity.className
        return when {
            cls != null -> ComponentKey(android.content.ComponentName(pkg, cls), entity.profileSerial)
            entity.itemType == LauncherItemType.DEEP_SHORTCUT ->
                ComponentKey(android.content.ComponentName(pkg, ""), entity.profileSerial)
            else -> null
        }
    }

    fun toUi(entity: LauncherItemEntity): WorkspaceItem {
        val itemKey = keyFor(entity)
        return WorkspaceItem(
            id = entity.id,
            type = entity.itemType,
            label = entity.title ?: labelForImpl(entity),
            screen = entity.screen,
            container = entity.container,
            rect = entity.rect,
            rank = entity.rank,
            key = itemKey,
            shortcutId = entity.shortcutId,
            appWidgetId = entity.appWidgetId,
            appWidgetProvider = entity.appWidgetProvider,
            hidden = entity.hidden,
            canUninstall = uninstallableFor(entity),
            notificationDot = hasNotificationDotImpl(itemKey?.componentName?.packageName),
            children = folderChildren[entity.id]
                ?.sortedBy { it.rank }
                ?.map { child ->
                    // One level only: folders cannot nest, so a child never has children.
                    val childKey = keyFor(child)
                    WorkspaceItem(
                        id = child.id,
                        type = child.itemType,
                        label = child.title ?: labelForImpl(child),
                        container = child.container,
                        rank = child.rank,
                        key = childKey,
                        shortcutId = child.shortcutId,
                        hidden = child.hidden,
                        canUninstall = uninstallableFor(child),
                        notificationDot = hasNotificationDotImpl(childKey?.componentName?.packageName),
                    )
                }
                .orEmpty(),
        )
    }

    val desktop = byContainer[ContainerRef.Desktop].orEmpty().map(::toUi)
    return desktop.groupBy { it.screen } to
        byContainer[ContainerRef.Hotseat].orEmpty().sortedBy { it.rank }.map(::toUi)
}

/**
 * Whether this row's app could be uninstalled from here.
 *
 * The same test the item popup applies, and the reason it is not just "is it an app": a system
 * app cannot be removed at all, and a copy in another profile cannot be removed from this one.
 */
internal fun LauncherViewModel.canUninstallImpl(entity: LauncherItemEntity): Boolean {
    if (entity.itemType != LauncherItemType.APPLICATION) return false
    val className = entity.className ?: return false
    val component = android.content.ComponentName(entity.packageName.orEmpty(), className)
    val entry = appsMonitor.entryFor(component, entity.profileSerial) ?: return false
    return !entry.isWorkProfile && !isSystemAppImpl(entry)
}

internal fun LauncherViewModel.labelForImpl(entity: LauncherItemEntity): String {
    val className = entity.className ?: return ""
    val component = android.content.ComponentName(entity.packageName.orEmpty(), className)
    return appsMonitor.entryFor(component, entity.profileSerial)?.label.orEmpty()
}

/**
 * Seeds a first run: the hotseat from the apps that answer the obvious intents, and one
 * row on the first page from what is left.
 *
 * An empty table cannot tell a first run from a user who removed every item, so the
 * decision rides on the persisted [KEY_SEEDED] flag: seeding sets it, and a non-empty
 * table sets it too, because a layout existing at all means the first run is over.
 * Without the flag, the next package event (or the next launch) would resurrect the
 * seeded layout over a home screen the user deliberately cleared.
 */
internal fun LauncherViewModel.seedIfEmptyImpl() {
    viewModelScope.launch {
        if (!repository.isEmpty()) {
            if (!ds.getBooleanAwait(KEY_SEEDED, false)) ds.setBoolean(KEY_SEEDED, true)
            return@launch
        }
        if (ds.getBooleanAwait(KEY_SEEDED, false)) return@launch
        val apps = appsMonitor.apps.value
        if (apps.isEmpty()) return@launch

        val spec = homeState.value.grid
        val hotseatApps = SEED_INTENTS
            .mapNotNull { resolveAppImpl(it) }
            .distinctBy { it.componentName }
            .take(spec.hotseatSlots)
        val hotseatComponents = hotseatApps.map { it.componentName }.toSet()
        val firstRow = apps
            .filter { it.componentName !in hotseatComponents && !it.isWorkProfile }
            .take(spec.columns)

        repository.seed(
            spec = spec,
            apps = firstRow.map(::entityForAppImpl),
            hotseat = hotseatApps.map(::entityForAppImpl),
        )
        ds.setBoolean(KEY_SEEDED, true)
    }
}

internal fun LauncherViewModel.entityForAppImpl(entry: AppEntry) = LauncherItemEntity(
    itemType = LauncherItemType.APPLICATION,
    containerId = ContainerRef.Desktop.toRaw(),
    packageName = entry.componentName.packageName,
    className = entry.componentName.className,
    profileSerial = entry.profileSerial,
)

internal fun LauncherViewModel.resolveAppImpl(intent: Intent): AppEntry? {
    val pm = getApplication<Application>().packageManager
    val resolved = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) ?: return null
    val packageName = resolved.activityInfo?.packageName ?: return null
    return appsMonitor.apps.value.firstOrNull {
        it.componentName.packageName == packageName && !it.isWorkProfile
    }
}

internal fun LauncherViewModel.entityForKeyImpl(key: ComponentKey) = LauncherItemEntity(
    itemType = LauncherItemType.APPLICATION,
    containerId = ContainerRef.Desktop.toRaw(),
    packageName = key.componentName.packageName,
    className = key.componentName.className,
    profileSerial = key.profileSerial,
)

internal fun LauncherViewModel.isSystemAppImpl(entry: AppEntry): Boolean =
    systemApps.getOrPut(entry.componentName.packageName) {
        runCatching {
            val flags = getApplication<Application>().packageManager
                .getApplicationInfo(entry.componentName.packageName, 0)
                .flags
            flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
        }.getOrDefault(true)
    }
