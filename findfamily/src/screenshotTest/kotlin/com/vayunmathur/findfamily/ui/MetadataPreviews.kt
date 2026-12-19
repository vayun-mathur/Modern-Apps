package com.vayunmathur.findfamily.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.data.Coord
import com.vayunmathur.findfamily.data.LocationValue
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.TemporaryLink
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.data.Waypoint
import com.vayunmathur.findfamily.platform.FamilyListActions
import com.vayunmathur.findfamily.platform.FamilyListUiState
import com.vayunmathur.findfamily.platform.MainPageActions
import com.vayunmathur.findfamily.platform.MainPageUiState
import com.vayunmathur.findfamily.platform.PersonActions
import com.vayunmathur.findfamily.platform.PersonUiState
import com.vayunmathur.findfamily.platform.WatchActions
import com.vayunmathur.findfamily.platform.WatchUiState
import com.vayunmathur.findfamily.platform.UwbSessionManager
import com.vayunmathur.findfamily.platform.RangingSample
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.HistoryScrubberCard
import com.vayunmathur.library.ui.HistoryStep
import com.vayunmathur.library.ui.rememberHistoryScrubberState
import androidx.compose.runtime.CompositionLocalProvider
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.domain.FirstRunStage
import com.vayunmathur.findfamily.domain.DeviceUwbState
import com.vayunmathur.findfamily.ui.dialogs.AddLinkContent
import com.vayunmathur.findfamily.ui.dialogs.ShareLinkContent
import com.vayunmathur.findfamily.ui.dialogs.AddTrackerContent
import com.vayunmathur.findfamily.ui.dialogs.NoShowAlertContent
import com.vayunmathur.findfamily.ui.dialogs.SecurityCodeContent
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.dialog.DatePickerDialog
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavResultRegistry
import com.vayunmathur.library.util.rememberNavBackStack
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlin.time.Duration.Companion.minutes

/** Phone-shaped, roughly 1080x2340 at xxhdpi — comfortably above the F-Droid minimum. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Expanded desktop window for the wide side-panel layout. */
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=420"

/**
 * Store listing images for `:findfamily`. See `common-conventions-preview-metadata`.
 *
 * The app's headline screen is a map with everyone's pins on it, and that is exactly the
 * part Layoutlib cannot draw: the map is a tile renderer fed from the network, and the
 * marker layer only appears once the camera projection resolves — neither happens in a
 * preview. So instead of drawing isolated bottom sheets, these render the *real* page
 * layout ([MainPageContent]) with a static, muted map backdrop injected into its `map`
 * slot. The app and these previews therefore share one layout with zero duplication: the
 * family list, the per-person sharing controls and the full-screen UWB Find Nearby view.
 *
 * Each preview needs @PreviewTest as well as @Preview: @Preview alone renders in Studio but
 * is not collected as a screenshot test. Previews must also be class members, not top-level
 * functions. Order comes from the function names (Preview1…, Preview2…).
 *
 * Only the screens a prospective user should judge the app by carry `group = "phone"` —
 * the map, a person, Find Nearby, a saved place, history and finding a watch — because
 * that bucket is the store / website carousel verbatim. Dialogs, the first-run and
 * loading sheets and the other non-store states render under `group = "translate"`
 * instead: they still get string captures for translators, but they never reach the
 * listing, where a cropped dialog card reads as a broken screenshot.
 */
class MetadataPreviews {

    // Fixed render instant so every fixture is deterministic; UserCard formats
    // relative ages against its own clock, so ages read as fixed offsets from this.
    private val now = Instant.parse("2026-02-13T17:41:09Z")

    private fun person(
        id: Long,
        name: String,
        place: String,
        arrivedMinutesAgo: Long,
        sendingEnabled: Boolean = true,
    ) = User(
        name = name,
        photo = null,
        locationName = place,
        sendingEnabled = sendingEnabled,
        requestStatus = RequestStatus.MUTUAL_CONNECTION,
        lastLocationChangeTime = now - arrivedMinutesAgo.minutes,
        id = id,
    )

    private fun report(
        userId: Long,
        lat: Double,
        lon: Double,
        speed: Float,
        battery: Float,
        minutesAgo: Long,
    ) = LocationValue(
        userid = userId,
        coord = Coord(lat, lon),
        speed = speed,
        acc = 6f,
        timestamp = now - minutesAgo.minutes,
        battery = battery,
        id = userId,
    )

    private val maya = person(1, "Maya Chen", "Home", arrivedMinutesAgo = 95)
    private val ravi = person(2, "Ravi Patel", "Lincoln High School", arrivedMinutesAgo = 210)
    private val dad = person(3, "Dad", "Market Street", arrivedMinutesAgo = 4)

    private val mayaLocation = report(1, 37.7749, -122.4194, speed = 0f, battery = 78f, minutesAgo = 3)

    private val sampleWaypoints = listOf(
        Waypoint("Home", 150.0, Coord(37.7749, -122.4194), id = 1),
        Waypoint("Lincoln High School", 250.0, Coord(37.7899, -122.4094), id = 2),
        Waypoint("Soccer practice", 120.0, Coord(37.7649, -122.4294), id = 3),
    )

    private fun sampleFamilyList() = FamilyListUiState(
        connectedUsers = listOf(maya, ravi, dad),
        awaitingRequestUsers = listOf(
            // Inbound requests are only known by their id until accepted.
            person(5_432_109L, "Grandma", "Unnamed Location", arrivedMinutesAgo = 0)
                .copy(requestStatus = RequestStatus.AWAITING_REQUEST)
        ),
        temporaryLinks = listOf(
            TemporaryLink(
                name = "Dog walker",
                deleteAt = now + 45.minutes,
                pqcPublicKey = "",
                pqcSeed = "",
                id = 91,
            ),
        ),
        waypoints = sampleWaypoints,
        locationByUser = mapOf(
            1L to mayaLocation,
            2L to report(2, 37.7899, -122.4094, speed = 0f, battery = 41f, minutesAgo = 12),
            3L to report(3, 37.7681, -122.4370, speed = 13.4f, battery = 16f, minutesAgo = 1),
        ),
        userNamesByLocationName = mapOf(
            "Home" to listOf("Maya Chen"),
            "Lincoln High School" to listOf("Ravi Patel"),
        ),
    )

    /**
     * Stands in for the live [MapView] in the `map` slot. Layoutlib cannot reach the network,
     * and the real [MapView] now draws through Vulkan besides, so instead of a synthetic grid
     * we bundle a real basemap mosaic (`preview_map_sf.png`, a screenshotTest-only classpath
     * resource centered on [mayaLocation]) and overlay the sample person marker exactly like
     * the app does. The mosaic is a JVM resource rather than an Android drawable so it never
     * ships in the app APK. Image + static overlays only — no network or effects — so it
     * renders under Layoutlib.
     *
     * **The mosaic is stale.** It is a CARTO Voyager capture, and the app no longer renders
     * CARTO tiles — it renders the self-hosted Protomaps archive. The attribution below still
     * credits CARTO because that is what this *image* is, and crediting Protomaps for a CARTO
     * capture would be a worse error than the staleness. Regenerating it means capturing the
     * Vulkan renderer on a device, which has to wait until that is verified on hardware; the
     * attribution moves to "© OpenStreetMap contributors · Protomaps" in the same change.
     */
    @Composable
    private fun StaticMapBackdrop(showMarker: Boolean = true, showWatchMarker: Boolean = false) {
        val mapImage = remember {
            val stream = MetadataPreviews::class.java.getResourceAsStream("/preview_map_sf.png")
                ?: error("preview_map_sf.png missing from screenshotTest resources")
            stream.use { BitmapFactory.decodeStream(it).asImageBitmap() }
        }
        Box(Modifier.fillMaxSize()) {
            Image(
                bitmap = mapImage,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            if (showWatchMarker) {
                Box(Modifier.align(Alignment.Center)) {
                    WatchPicture(64.dp)
                }
            } else if (showMarker) {
                // Sample person marker over the map point the mosaic is centered on.
                Box(Modifier.align(Alignment.Center)) {
                    UserPicture(maya, 64.dp)
                }
            }
            Text(
                text = "© CARTO © OpenStreetMap",
                color = Color.Black.copy(alpha = 0.7f),
                fontSize = 9.sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    // Clear the 200.dp collapsed sheet peek so the required attribution stays visible.
                    .padding(start = 8.dp, bottom = 208.dp)
                    .background(Color.White.copy(alpha = 0.6f))
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }

    @PreviewTest
    @Preview(name = "1-main-page", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1Family() {
        DynamicTheme(darkTheme = true) {
            MainPageContent(
                state = MainPageUiState(familyList = sampleFamilyList()),
                familyActions = FamilyListActions.Noop,
                actions = MainPageActions.Noop,
                map = { StaticMapBackdrop() },
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-person-sheet", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2Person() {
        DynamicTheme(darkTheme = true) {
            // Route.PersonSheet is an overlay route: preview the real panel
            // host with the person panel content supplied as the overlay.
            MainPageContent(
                state = MainPageUiState(
                    familyList = sampleFamilyList(),
                    selectedUserId = maya.id,
                    canFindNearby = true,
                ),
                familyActions = FamilyListActions.Noop,
                actions = MainPageActions.Noop,
                map = { StaticMapBackdrop() },
                overlayContent = {
                    PersonDetailSheet(
                        PersonUiState(user = maya, location = mayaLocation, waypoints = sampleWaypoints),
                        PersonActions.Noop,
                    )
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-uwb-ranging-page", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3FindNearby() {
        DynamicTheme(darkTheme = true) {
            UwbRangingContent(
                peerName = maya.name,
                session = UwbSessionManager.UwbSessionState.Ranging(
                    RangingSample(
                        distanceMeters = 4.2f,
                        azimuthDeg = -22.5f,
                        elevationDeg = 3.0f,
                        timestampNanos = 0L,
                    )
                ),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-expanded", device = EXPANDED, group = "large-tablet", showSystemUi = true)
    @Composable
    fun Preview4Expanded() {
        DynamicTheme(darkTheme = true) {
            FindFamilyWideLayout(
                map = { StaticMapBackdrop() },
                panel = {
                    FamilyListSheet(sampleFamilyList(), FamilyListActions.Noop)
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-first-run-sheet", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview5FirstRunSheet() {
        DynamicTheme(darkTheme = true) {
            FirstRunSheetContent(
                stage = FirstRunStage.PairFamily,
                onLater = {},
                onAddPerson = {},
                onEnableLocation = {},
                onDone = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "6-waypoint-sheet", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6WaypointSheet() {
        DynamicTheme(darkTheme = true) {
            // Route.WaypointSheet is an overlay route in the same host panel.
            MainPageContent(
                state = MainPageUiState(
                    familyList = sampleFamilyList(),
                    selectedWaypointId = 1L,
                ),
                familyActions = FamilyListActions.Noop,
                actions = MainPageActions.Noop,
                map = { StaticMapBackdrop() },
                overlayContent = {
                    WaypointSheetContent(
                        name = "Home",
                        range = "150",
                        showDelete = true,
                        onNameChange = {},
                        onRangeChange = {},
                        onCancel = {},
                        onSave = {},
                        onDelete = {},
                    )
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "7-user-page-history-date-picker", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview7HistoryDatePicker() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                DatePickerDialog(
                    backStack = rememberNavBackStack<Route>(
                        Route.MainPage,
                        Route.UserPageHistoryDatePicker(LocalDate(2026, 2, 13)),
                    ),
                    resultKey = "HistoryDatePicker",
                    initialDate = LocalDate(2026, 2, 13),
                    maxDate = LocalDate(2026, 2, 13),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "8-add-person-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview8AddPersonDialog() {
        DynamicTheme(darkTheme = true) {
            ShareLinkContent(onCopyLink = {})        }
    }

    @PreviewTest
    @Preview(name = "9-add-link-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview9AddLinkDialog() {
        DynamicTheme(darkTheme = true) {
            AddLinkContent(
                name = "Dog walker",
                expiryTime = "15 minutes",
                expiryOptions = listOf("15 minutes", "1 hour", "1 day"),
                failed = false,
                onNameChange = {},
                onExpiryChange = {},
                onCreate = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "10-add-tracker-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview10AddTrackerDialog() {
        DynamicTheme(darkTheme = true) {
            AddTrackerContent(
                name = "Bike tracker",
                deviceLabels = emptyList(),
                binding = false,
                failed = false,
                onNameChange = {},
                onDeviceClick = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "11-missing-features-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview11MissingFeaturesDialog() {
        DynamicTheme(darkTheme = true) {
            MissingFeaturesDialog(
                rememberNavBackStack<Route>(Route.MainPage, Route.MissingFeaturesDialog),
            )
        }
    }

    @PreviewTest
    @Preview(name = "12-person-history-page", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview12PersonHistory() {
        DynamicTheme(darkTheme = true) {
            // Route.PersonHistory is a full screen with its own map: preview
            // the real page layout over the static backdrop, with a scrubber
            // frozen at the fixture instant.
            PersonHistoryContent(
                userName = maya.name,
                onBack = {},
                map = { StaticMapBackdrop() },
                scrubber = {
                    val state = rememberHistoryScrubberState(
                        initialInstant = now,
                        initialNowMode = false,
                        disallowFuture = true,
                    )
                    HistoryScrubberCard(
                        state = state,
                        steps = listOf(
                            HistoryStep("-5m", -300L),
                            HistoryStep("-1m", -60L),
                            HistoryStep("-10s", -10L),
                            HistoryStep("+10s", 10L),
                            HistoryStep("+1m", 60L),
                            HistoryStep("+5m", 300L),
                        ),
                        onDateChipClick = {},
                    )
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "13-no-show-alert-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview13NoShowAlertDialog() {
        DynamicTheme(darkTheme = true) {
            NoShowAlertContent(
                user = maya,
                waypoints = sampleWaypoints,
                actions = PersonActions.Noop,
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "15-device-find-watch", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview15DeviceFindWatch() {
        DynamicTheme(darkTheme = true) {
            DeviceFindContent(state = DeviceUwbState.Ranging(2.5, 20.0), onBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "14-permission-upgrade-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview14PermissionUpgradeDialog() {
        DynamicTheme(darkTheme = true) {
            ConfirmDialog(
                title = stringResource(R.string.permission_upgrade_dialog_title),
                message = stringResource(R.string.permission_upgrade_dialog_message),
                confirmLabel = stringResource(R.string.permission_upgrade_dialog_confirm),
                dismissLabel = stringResource(R.string.permission_upgrade_dialog_dismiss),
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "16-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview16Loading() {
        DynamicTheme(darkTheme = true) {
            // Route.Loading is an overlay panel in MainPage's sheet over the live map.
            MainPageContent(
                state = MainPageUiState(isLoading = true),
                familyActions = FamilyListActions.Noop,
                actions = MainPageActions.Noop,
                map = { StaticMapBackdrop(showMarker = false) },
                overlayContent = { FindFamilyLoadingSheet() },
            )
        }
    }

    @PreviewTest
    @Preview(name = "17-security-code-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview17SecurityCodeDialog() {
        DynamicTheme(darkTheme = true) {
            SecurityCodeContent("12345 67890 12345 67890 12345 67890", "Maya Chen") {}
        }
    }

    @PreviewTest
    @Preview(name = "18-watch-sheet", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview18WatchSheet() {
        DynamicTheme(darkTheme = true) {
            // Route.WatchSheet is an overlay route in the same persistent host panel.
            MainPageContent(
                state = MainPageUiState(
                    familyList = sampleFamilyList(),
                    watchSelected = true,
                ),
                familyActions = FamilyListActions.Noop,
                actions = MainPageActions.Noop,
                map = { StaticMapBackdrop(showMarker = false, showWatchMarker = true) },
                overlayContent = {
                    WatchDetailSheet(
                        state = WatchUiState(
                            watchLocation = WearWatchLocation(
                                latE7 = 377_749_000,
                                lonE7 = -1_224_194_000,
                                accuracyMeters = 10,
                                updatedAtMillis = now.toEpochMilliseconds() - 120_000L,
                                batteryPercent = 82,
                                speedMps = 1.4f,
                            ),
                            placeName = "Home",
                            distanceMeters = 12.0,
                            isRinging = true,
                        ),
                        actions = WatchActions.Noop,
                    )
                },
            )
        }
    }
}
