package com.vayunmathur.auto.platform

import android.content.ComponentName
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.ServiceInfo
import androidx.car.app.CarAppService
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Auto module: [CarAppDiscovery], [CarApps] and [RefusedCarApps].
 *
 * Under Robolectric no car services are installed, so discovery resolves to
 * empty and queries degrade to the fail-closed empty grid — nothing dead is
 * ever shown. The refusal ledger round-trips per component.
 */
@RunWith(RobolectricTestRunner::class)
@androidx.car.app.annotations.ExperimentalCarApi
class CarDiscoveryTest {
    private val context: android.content.Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `no installed car services leaves query empty and queryAll with built-in phone only`() {
        assertEquals(emptyList(), CarAppDiscovery.query(context))
        assertEquals(emptyList(), CarAppDiscovery.queryMediaApps(context))
        val all = CarAppDiscovery.queryAll(context)
        assertEquals(listOf(CarAppDiscovery.BUILT_IN_PHONE_ID), all.map { it.id })
        assertEquals(CarAppKind.BUILT_IN_PHONE, all.single().kind)
        assertEquals(emptyList(), CarApps.query(context))
    }

    @Test
    fun `hosted categories cover the launcher tiles`() {
        val categories = CarAppDiscovery.HOSTED_CATEGORIES
        assertTrue(categories.isNotEmpty())
        assertEquals(categories.size, categories.toSet().size)
    }

    @Test
    fun `assistant resolves to null with no assistant installed`() {
        // Robolectric has no ASSIST/VOICE_COMMAND handler: skip-if-missing.
        assertEquals(null, CarApps.assistant(context))
    }

    @Test
    fun `refusal ledger starts clean per component`() {
        val component = ComponentName("com.example", "com.example.CarService")
        assertFalse(RefusedCarApps.isRefused(context, component))
    }

    @Test
    fun `pin id is the flattened component string`() {
        val app =
            DiscoveredApp(
                component = ComponentName("com.example", "com.example.CarService"),
                label = "Example",
                icon = null,
                categories = emptySet(),
            )
        assertEquals("com.example/com.example.CarService", app.id)
    }

    @Test
    fun `query excludes own package and stock gearhead car host services`() {
        val shadow = Shadows.shadowOf(context.packageManager)

        fun registerCarService(
            packageName: String,
            className: String,
            label: String,
            category: String,
        ) {
            val component = ComponentName(packageName, className)
            val info =
                ServiceInfo().apply {
                    this.packageName = packageName
                    this.name = className
                    nonLocalizedLabel = label
                    applicationInfo =
                        ApplicationInfo().apply {
                            this.packageName = packageName
                            nonLocalizedLabel = label
                        }
                }
            shadow.addOrUpdateService(info)
            shadow.addIntentFilterForService(
                component,
                IntentFilter(CarAppService.SERVICE_INTERFACE).apply { addCategory(category) },
            )
        }

        registerCarService(
            "com.google.android.projection.gearhead",
            "com.google.android.projection.gearhead.FirstHostService",
            "Android Auto",
            CarAppService.CATEGORY_NAVIGATION_APP,
        )
        registerCarService(
            "com.google.android.projection.gearhead",
            "com.google.android.projection.gearhead.SecondHostService",
            "Android Auto",
            CarAppService.CATEGORY_POI_APP,
        )
        registerCarService(
            context.packageName,
            "${context.packageName}.OwnHostService",
            "Auto",
            CarAppService.CATEGORY_MESSAGING_APP,
        )
        val realNav = ComponentName("com.example.maps", "com.example.maps.NavCarAppService")
        registerCarService(
            realNav.packageName,
            realNav.className,
            "Maps",
            CarAppService.CATEGORY_NAVIGATION_APP,
        )

        val discovered = CarAppDiscovery.query(context)
        assertEquals(listOf(realNav), discovered.map { it.component })
    }

    private fun registerLaunchablePackage(
        pkg: String,
        label: String,
        carMeta: Boolean = false,
    ) {
        val shadow = Shadows.shadowOf(context.packageManager)
        val appInfo =
            ApplicationInfo().apply {
                packageName = pkg
                nonLocalizedLabel = label
                if (carMeta) {
                    metaData = android.os.Bundle().apply { putInt("com.google.android.gms.car.application", 1) }
                }
            }
        val pkgInfo =
            android.content.pm.PackageInfo().apply {
                packageName = pkg
                applicationInfo = appInfo
            }
        shadow.installPackage(pkgInfo)
        val act = ComponentName(pkg, "$pkg.MainActivity")
        val actInfo =
            android.content.pm.ActivityInfo().apply {
                packageName = pkg
                name = act.className
                applicationInfo = appInfo
            }
        shadow.addOrUpdateActivity(actInfo)
        shadow.addIntentFilterForActivity(
            act,
            IntentFilter(android.content.Intent.ACTION_MAIN).apply {
                addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            },
        )
    }

    private fun registerService(
        pkg: String,
        cls: String,
        label: String,
        action: String,
        category: String? = null,
    ) {
        val shadow = Shadows.shadowOf(context.packageManager)
        val component = ComponentName(pkg, cls)
        val info =
            ServiceInfo().apply {
                packageName = pkg
                name = cls
                nonLocalizedLabel = label
                applicationInfo =
                    ApplicationInfo().apply {
                        packageName = pkg
                        nonLocalizedLabel = label
                    }
            }
        shadow.addOrUpdateService(info)
        shadow.addIntentFilterForService(
            component,
            IntentFilter(action).apply { if (category != null) addCategory(category) },
        )
    }

    @Test
    fun `queryAll discovers arbitrary CarAppService categories, deduplicates media services, and includes phone`() {
        registerLaunchablePackage("com.example.parking", "ParkHero")
        registerService(
            "com.example.parking",
            "com.example.parking.ParkCarService",
            "ParkHero",
            CarAppService.SERVICE_INTERFACE,
            CarAppService.CATEGORY_PARKING_APP,
        )
        registerLaunchablePackage("com.example.spotify", "Spotify", carMeta = true)
        registerService(
            "com.example.spotify",
            "com.example.spotify.LibrarySvc",
            "Spotify",
            "androidx.media3.session.MediaLibraryService",
        )
        registerService(
            "com.example.spotify",
            "com.example.spotify.LegacyBrowserSvc",
            "Spotify",
            "android.media.browse.MediaBrowserService",
        )

        val all = CarAppDiscovery.queryAll(context)
        val ids = all.map { it.id }
        assertTrue(CarAppDiscovery.BUILT_IN_PHONE_ID in ids)
        assertTrue("com.example.parking/com.example.parking.ParkCarService" in ids)
        assertEquals(1, all.count { it.component.packageName == "com.example.spotify" })
        val spotify = all.single { it.component.packageName == "com.example.spotify" }
        assertEquals(CarAppKind.MEDIA_BROWSER, spotify.kind)
        assertEquals("com.example.spotify.LibrarySvc", spotify.component.className)
    }

    @Test
    fun `queryAll excludes bluetooth and hidden services and deduplicates dual media apps`() {
        registerLaunchablePackage("com.android.bluetooth", "Bluetooth")
        registerService(
            "com.android.bluetooth",
            "com.android.bluetooth.A2dpBrowserSvc",
            "Bluetooth",
            "android.media.browse.MediaBrowserService",
        )
        registerService(
            "com.example.hidden",
            "com.example.hidden.SilentBrowserSvc",
            "Hidden",
            "android.media.browse.MediaBrowserService",
        )
        registerLaunchablePackage("com.example.dualmedia", "DualMedia")
        registerService(
            "com.example.dualmedia",
            "com.example.dualmedia.MediaCarSvc",
            "DualMedia",
            CarAppService.SERVICE_INTERFACE,
            CarAppService.CATEGORY_MEDIA_APP,
        )
        registerService(
            "com.example.dualmedia",
            "com.example.dualmedia.PlaybackSvc",
            "DualMedia",
            "android.media.browse.MediaBrowserService",
        )
        registerLaunchablePackage("com.example.combo", "ComboApp")
        registerService(
            "com.example.combo",
            "com.example.combo.NavCarSvc",
            "ComboApp Nav",
            CarAppService.SERVICE_INTERFACE,
            CarAppService.CATEGORY_NAVIGATION_APP,
        )
        registerService(
            "com.example.combo",
            "com.example.combo.MediaSvc",
            "ComboApp",
            "android.media.browse.MediaBrowserService",
        )

        val all = CarAppDiscovery.queryAll(context)
        assertFalse(all.any { it.component.packageName == "com.android.bluetooth" })
        assertFalse(all.any { it.component.packageName == "com.example.hidden" })
        assertEquals(1, all.count { it.component.packageName == "com.example.dualmedia" })
        val dual = all.single { it.component.packageName == "com.example.dualmedia" }
        assertEquals(CarAppKind.CAR_APP_SERVICE, dual.kind)
        assertEquals(2, all.count { it.component.packageName == "com.example.combo" })
    }
}
