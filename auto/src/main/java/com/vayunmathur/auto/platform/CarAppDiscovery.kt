package com.vayunmathur.auto.platform

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import androidx.car.app.CarAppService
import com.vayunmathur.auto.R
import com.vayunmathur.library.log.Log
import java.util.Locale

/** How the car launcher opens and hosts one discovered app. */
enum class CarAppKind {
    /** Hosted via [HostManager] / [HostSession] (`Route.App`). */
    CAR_APP_SERVICE,

    /** Hosted via [CarMediaBrowserHost] (`Route.MediaApp`). */
    MEDIA_BROWSER,

    /** Built-in Coolwalk Phone / Dialer (`Route.Phone`). */
    BUILT_IN_PHONE,
}

/**
 * One car-capable app: its service component, label, icon, declared categories,
 * and hosting [kind].
 */
data class DiscoveredApp(
    val component: ComponentName,
    val label: CharSequence,
    val icon: Drawable?,
    val categories: Set<String>,
    val kind: CarAppKind = CarAppKind.CAR_APP_SERVICE,
) {
    /** Stable pin id: `"builtin:phone"` for the built-in dialer, else flattened component string. */
    val id: String
        get() =
            if (kind == CarAppKind.BUILT_IN_PHONE) {
                CarAppDiscovery.BUILT_IN_PHONE_ID
            } else {
                component.flattenToString()
            }
}

/**
 * Universally discovers every Android Auto-compatible app installed on the phone:
 *
 * 1. Every `androidx.car.app.CarAppService` of ANY category (`NAVIGATION`, `POI`,
 *    `PARKING`, `CHARGING`, `IOT`, `WEATHER`, `MESSAGING`, `CALLING`, `MEDIA`, etc.)
 *    via a bare-action query (`GET_META_DATA or GET_RESOLVED_FILTER`).
 * 2. Every standard media app exposing `androidx.media3.session.MediaLibraryService`
 *    or `android.media.browse.MediaBrowserService` (Spotify, TIDAL, YouTube,
 *    YouTube Music, Apple Music, Pocket Casts, Audible, VLC, Plexamp, AntennaPod,
 *    MA Music, etc.), deduplicated per package and omitting non-launchable background
 *    services unless they explicitly declare `com.google.android.gms.car.application`.
 * 3. The built-in Coolwalk **Phone** app (`"builtin:phone"`, [CarAppKind.BUILT_IN_PHONE]).
 */
@OptIn(androidx.car.app.annotations.ExperimentalCarApi::class)
object CarAppDiscovery {
    /** Stable id for the built-in Coolwalk Phone / Dialer destination. */
    const val BUILT_IN_PHONE_ID = "builtin:phone"

    private const val BUILT_IN_PHONE_CLASS = "com.vayunmathur.auto.BuiltInPhone"
    private const val MEDIA_BROWSER_ACTION = "android.media.browse.MediaBrowserService"
    private const val MEDIA3_LIBRARY_ACTION = "androidx.media3.session.MediaLibraryService"
    private const val CAR_APP_META_DATA = "com.google.android.gms.car.application"
    private const val CATEGORY_MEDIA = "androidx.car.app.category.MEDIA"

    /** Standard CarAppService categories queried as a supplement when resolved filters omit them. */
    @androidx.car.app.annotations.ExperimentalCarApi
    val HOSTED_CATEGORIES: List<String> =
        listOf(
            CarAppService.CATEGORY_NAVIGATION_APP,
            CarAppService.CATEGORY_POI_APP,
            CarAppService.CATEGORY_PARKING_APP,
            CarAppService.CATEGORY_CHARGING_APP,
            CarAppService.CATEGORY_IOT_APP,
            CarAppService.CATEGORY_WEATHER_APP,
            CarAppService.CATEGORY_MESSAGING_APP,
            CarAppService.CATEGORY_CALLING_APP,
            CarAppService.CATEGORY_MEDIA_APP,
        )

    /**
     * Queries every installed `CarAppService` across ALL categories via a bare
     * action query, extracting declared categories from each resolved intent filter.
     */
    @androidx.car.app.annotations.ExperimentalCarApi
    fun query(context: Context): List<DiscoveredApp> {
        val pm = context.packageManager
        val merged = linkedMapOf<ComponentName, MutableSet<String>>()
        val flags = PackageManager.GET_META_DATA or PackageManager.GET_RESOLVED_FILTER
        val bareFound =
            runCatching {
                pm.queryIntentServices(Intent(CarAppService.SERVICE_INTERFACE), flags)
            }.getOrElse {
                Log.status(TAG, "could not query bare CarAppService", it)
                emptyList()
            }
        for (info in bareFound) {
            recordCarAppResolve(context, info, merged)
        }
        // Supplement category metadata when a platform/shadow omits resolved filter categories.
        for (category in HOSTED_CATEGORIES) {
            val intent = Intent(CarAppService.SERVICE_INTERFACE).addCategory(category)
            val found =
                runCatching { pm.queryIntentServices(intent, PackageManager.GET_META_DATA) }
                    .getOrDefault(emptyList())
            for (info in found) {
                recordCategoryResolve(context, info, category, merged)
            }
        }
        return merged
            .mapNotNull { (component, categories) ->
                buildCarAppEntry(context, pm, component, categories)
            }.sortedBy { it.label.toString().lowercase(Locale.ROOT) }
    }

    /**
     * Queries installed media apps declaring `MediaLibraryService` or
     * `MediaBrowserService`, excluding self, stock Android Auto, Bluetooth A2DP,
     * non-launchable background services without Android Auto metadata, and any
     * package already covered by a `MEDIA`-category `CarAppService`.
     */
    fun queryMediaApps(
        context: Context,
        excludedMediaPackages: Set<String> = emptySet(),
    ): List<DiscoveredApp> {
        val pm = context.packageManager
        val candidates = linkedMapOf<String, MediaCandidate>()
        // Query Media3 MediaLibraryService first so dual-service apps prefer Media3, then legacy MediaBrowserService.
        for (action in listOf(MEDIA3_LIBRARY_ACTION, MEDIA_BROWSER_ACTION)) {
            val found =
                runCatching { pm.queryIntentServices(Intent(action), PackageManager.GET_META_DATA) }
                    .getOrElse {
                        Log.status(TAG, "could not query media services for $action", it)
                        emptyList()
                    }
            for (info in found) {
                considerMediaCandidate(context, pm, info, excludedMediaPackages, candidates)
            }
        }
        return candidates.values
            .map { it.app }
            .sortedBy { it.label.toString().lowercase(Locale.ROOT) }
    }

    /** Returns the built-in Coolwalk Phone / Dialer app entry. */
    @androidx.car.app.annotations.ExperimentalCarApi
    fun builtInPhone(context: Context): DiscoveredApp =
        DiscoveredApp(
            component = ComponentName(context.packageName, BUILT_IN_PHONE_CLASS),
            label = context.getString(R.string.car_phone_title),
            icon = null,
            categories = setOf(CarAppService.CATEGORY_CALLING_APP),
            kind = CarAppKind.BUILT_IN_PHONE,
        )

    /**
     * Universal discovery combining every `CarAppService`, every compatible
     * `MediaBrowserService` / `MediaLibraryService`, and the built-in Phone app,
     * sorted alphabetically with no hardcoded app prioritization.
     */
    @androidx.car.app.annotations.ExperimentalCarApi
    fun queryAll(context: Context): List<DiscoveredApp> {
        val carApps = query(context)
        val mediaCarPackages =
            carApps
                .filter { CarAppService.CATEGORY_MEDIA_APP in it.categories || CATEGORY_MEDIA in it.categories }
                .map { it.component.packageName }
                .toSet()
        val mediaApps = queryMediaApps(context, excludedMediaPackages = mediaCarPackages)
        val byId = linkedMapOf<String, DiscoveredApp>()
        for (app in carApps) byId[app.id] = app
        for (app in mediaApps) byId.putIfAbsent(app.id, app)
        val phone = builtInPhone(context)
        byId[phone.id] = phone
        return byId.values.sortedBy { it.label.toString().lowercase(Locale.ROOT) }
    }

    private fun recordCategoryResolve(
        context: Context,
        info: ResolveInfo,
        category: String,
        merged: MutableMap<ComponentName, MutableSet<String>>,
    ) {
        val serviceInfo = info.serviceInfo ?: return
        val pkg = serviceInfo.packageName
        if (pkg == context.packageName || pkg in EXCLUDED_HOST_PACKAGES) return
        val component = ComponentName(pkg, serviceInfo.name)
        merged.getOrPut(component) { linkedSetOf() } += category
    }

    private fun recordCarAppResolve(
        context: Context,
        info: ResolveInfo,
        merged: MutableMap<ComponentName, MutableSet<String>>,
    ) {
        val serviceInfo = info.serviceInfo ?: return
        val pkg = serviceInfo.packageName
        if (pkg == context.packageName || pkg in EXCLUDED_HOST_PACKAGES) return
        val component = ComponentName(pkg, serviceInfo.name)
        val categories = merged.getOrPut(component) { linkedSetOf() }
        val iter = info.filter?.categoriesIterator()
        while (iter != null && iter.hasNext()) {
            val cat = iter.next()
            if (!cat.isNullOrBlank()) categories += cat
        }
    }

    private fun buildCarAppEntry(
        context: Context,
        pm: PackageManager,
        component: ComponentName,
        categories: Set<String>,
    ): DiscoveredApp? {
        if (RefusedCarApps.isRefused(context, component)) {
            Log.status(TAG, "hiding $component: it refused this host")
            return null
        }
        return runCatching {
            val info = pm.getServiceInfo(component, 0)
            DiscoveredApp(
                component = component,
                label = info.loadLabel(pm),
                icon = runCatching { info.loadIcon(pm) }.getOrNull(),
                categories = categories,
                kind = CarAppKind.CAR_APP_SERVICE,
            )
        }.getOrElse {
            Log.status(TAG, "could not load car app $component", it)
            null
        }
    }

    private fun considerMediaCandidate(
        context: Context,
        pm: PackageManager,
        info: ResolveInfo,
        excludedMediaPackages: Set<String>,
        candidates: MutableMap<String, MediaCandidate>,
    ) {
        val serviceInfo = info.serviceInfo ?: return
        val pkg = serviceInfo.packageName
        if (isExcludedMediaPackage(context, pkg, excludedMediaPackages)) return
        val appInfo =
            runCatching { pm.getApplicationInfo(pkg, PackageManager.GET_META_DATA) }.getOrNull()
                ?: serviceInfo.applicationInfo
                ?: return
        val hasCarMeta = hasCarApplicationMetaData(appInfo)
        val launchable = runCatching { pm.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)
        if (!launchable && !hasCarMeta) return
        val existing = candidates[pkg]
        if (existing != null && (!hasCarMeta || existing.hasCarMeta)) return
        val component = ComponentName(pkg, serviceInfo.name)
        val label =
            runCatching { appInfo.loadLabel(pm) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: runCatching { serviceInfo.loadLabel(pm) }.getOrNull()
                ?: pkg
        val icon =
            runCatching { pm.getApplicationIcon(appInfo) }.getOrNull()
                ?: runCatching { serviceInfo.loadIcon(pm) }.getOrNull()
        candidates[pkg] =
            MediaCandidate(
                hasCarMeta = hasCarMeta,
                app =
                    DiscoveredApp(
                        component = component,
                        label = label,
                        icon = icon,
                        categories = setOf(CATEGORY_MEDIA),
                        kind = CarAppKind.MEDIA_BROWSER,
                    ),
            )
    }

    private fun isExcludedMediaPackage(
        context: Context,
        packageName: String,
        excludedMediaPackages: Set<String>,
    ): Boolean =
        packageName == context.packageName ||
            packageName in EXCLUDED_MEDIA_PACKAGES ||
            packageName in excludedMediaPackages

    private fun hasCarApplicationMetaData(appInfo: ApplicationInfo): Boolean =
        appInfo.metaData?.containsKey(CAR_APP_META_DATA) == true

    private data class MediaCandidate(
        val hasCarMeta: Boolean,
        val app: DiscoveredApp,
    )

    private val EXCLUDED_HOST_PACKAGES = setOf("com.google.android.projection.gearhead")
    private val EXCLUDED_MEDIA_PACKAGES =
        setOf(
            "com.google.android.projection.gearhead",
            "com.android.bluetooth",
        )

    private const val TAG = "MaAuto.CarDiscovery"
}
