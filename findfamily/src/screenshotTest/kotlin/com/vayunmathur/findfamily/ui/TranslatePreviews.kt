package com.vayunmathur.findfamily.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme as WearMaterialTheme
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.data.Coord
import com.vayunmathur.findfamily.data.LocationSource
import com.vayunmathur.findfamily.data.LocationValue
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.TemporaryLink
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.data.Waypoint
import com.vayunmathur.findfamily.domain.DeviceUwbState
import com.vayunmathur.findfamily.domain.FirstRunStage
import com.vayunmathur.findfamily.platform.FamilyListActions
import com.vayunmathur.findfamily.platform.FamilyListUiState
import com.vayunmathur.findfamily.platform.MainPageActions
import com.vayunmathur.findfamily.platform.MainPageUiState
import com.vayunmathur.findfamily.platform.PersonActions
import com.vayunmathur.findfamily.platform.PersonUiState
import com.vayunmathur.findfamily.platform.WatchActions
import com.vayunmathur.findfamily.platform.WatchUiState
import com.vayunmathur.findfamily.platform.RangingSample
import com.vayunmathur.findfamily.platform.UwbSessionManager
import com.vayunmathur.findfamily.ui.dialogs.AcceptPersonContent
import com.vayunmathur.findfamily.ui.dialogs.AddLinkContent
import com.vayunmathur.findfamily.ui.dialogs.AddTrackerContent
import com.vayunmathur.findfamily.ui.dialogs.GpsFallbackWarningDialog
import com.vayunmathur.findfamily.ui.dialogs.KeyMismatchDialog
import com.vayunmathur.findfamily.ui.dialogs.NoShowAlertContent
import com.vayunmathur.findfamily.ui.dialogs.OutdatedPeerDialog
import com.vayunmathur.findfamily.ui.dialogs.SecurityCodeContent
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconBackup
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconLink
import com.vayunmathur.library.ui.IconLocationOn
import com.vayunmathur.library.ui.IconNavigationArrow
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.IconRestore
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.PermissionWall
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilySnapshot
import com.vayunmathur.library.wearlink.findfamily.WearRegion
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val WEAR_TALL = "spec:width=227dp,height=440dp,dpi=320"
private const val FIXED_NOW_MILLIS = 1795617660000L

/**
 * Translator-context screenshots (`group = "translate"`) covering non-store UI states:
 * permission walls, staged first-run steps, dialogs, empty/error states, snackbars,
 * UWB directions/statuses, Watch companion actions, and relative-time phrases.
 */
class TranslatePreviews {

    private val now = Instant.parse("2026-02-13T17:41:09Z")
    private val futureExpiry = Instant.parse("2099-01-01T00:00:00Z")

    private val maya = User(
        name = "Maya Chen",
        photo = null,
        locationName = "Home",
        sendingEnabled = true,
        requestStatus = RequestStatus.MUTUAL_CONNECTION,
        lastLocationChangeTime = now - 95.minutes,
        id = 1L,
    )

    private val ravi = User(
        name = "Ravi Patel",
        photo = null,
        locationName = "Lincoln High School",
        sendingEnabled = false,
        requestStatus = RequestStatus.MUTUAL_CONNECTION,
        lastLocationChangeTime = now - 40.minutes,
        sharingAutoToggleWaypointId = 1L,
        id = 2L,
    )

    private val mayaLocation = LocationValue(
        userid = 1L,
        coord = Coord(37.7749, -122.4194),
        speed = 0f,
        acc = 6f,
        timestamp = now - 3.minutes,
        battery = 78f,
        reportedAt = now - 1.minutes,
        source = LocationSource.LIVE,
        id = 1L,
    )

    private val sampleWaypoints = listOf(
        Waypoint("Home", 150.0, Coord(37.7749, -122.4194), id = 1L),
        Waypoint("Lincoln High School", 250.0, Coord(37.7899, -122.4094), id = 2L),
    )

    @Composable
    private fun StaticMapBackdrop() {
        val mapImage = remember {
            val stream = TranslatePreviews::class.java.getResourceAsStream("/preview_map_sf.png")
                ?: error("preview_map_sf.png missing from screenshotTest resources")
            stream.use { BitmapFactory.decodeStream(it).asImageBitmap() }
        }
        Image(
            bitmap = mapImage,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
    }

    @PreviewTest
    @Preview(name = "90-permission-wall", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90PermissionWall() {
        DynamicTheme(darkTheme = true) {
            val spec = findFamilyPermissionsSpec()
            Surface(Modifier.fillMaxSize()) {
                PermissionWall(
                    title = spec.title,
                    actionLabel = spec.title,
                    icon = spec.icon,
                    onRequest = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-first-run-location", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91FirstRunLocation() {
        DynamicTheme(darkTheme = true) {
            FirstRunSheetContent(
                stage = FirstRunStage.EnableLocationSharing,
                onLater = {},
                onAddPerson = {},
                onEnableLocation = {},
                onDone = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-first-run-done", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92FirstRunDone() {
        DynamicTheme(darkTheme = true) {
            FirstRunSheetContent(
                stage = FirstRunStage.Done,
                onLater = {},
                onAddPerson = {},
                onEnableLocation = {},
                onDone = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-add-tracker-binding-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93AddTrackerBindingFailed() {
        DynamicTheme(darkTheme = true) {
            AddTrackerContent(
                name = "Bike tracker",
                deviceLabels = listOf("Bike tracker" to "AA:BB:CC:DD:EE:FF"),
                binding = true,
                failed = true,
                onNameChange = {},
                onDeviceClick = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-expanded-fab-and-menus", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94ExpandedFabAndMenus() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                MainPageContent(
                    state = MainPageUiState(
                        familyList = FamilyListUiState(),
                        usingGpsFallback = true,
                    ),
                    familyActions = FamilyListActions.Noop,
                    actions = MainPageActions.Noop,
                    map = { StaticMapBackdrop() },
                )
                Card(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 84.dp, end = 16.dp)
                        .width(180.dp),
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.backup_menu_backup)) },
                        leadingIcon = { IconBackup() },
                        onClick = {},
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.backup_menu_restore)) },
                        leadingIcon = { IconRestore() },
                        onClick = {},
                    )
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 216.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FabMenuPill(stringResource(R.string.fab_person)) { IconPerson() }
                    FabMenuPill(stringResource(R.string.fab_location)) { IconLocationOn() }
                    FabMenuPill(stringResource(R.string.fab_link)) { IconLink() }
                    FabMenuPill(stringResource(R.string.fab_tracker)) { IconNavigationArrow() }
                    val closeDesc = stringResource(R.string.fab_add_menu_close)
                    FloatingActionButton(
                        onClick = {},
                        modifier = Modifier.semantics { contentDescription = closeDesc },
                    ) {
                        IconClose()
                    }
                }
            }
        }
    }

    @Composable
    private fun FabMenuPill(label: String, icon: @Composable () -> Unit) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                icon()
                Spacer(Modifier.width(8.dp))
                Text(label)
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-person-detail-auto-toggle", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95PersonDetailAndAutoToggle() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PersonDetailSheet(
                        state = PersonUiState(user = maya, location = mayaLocation, waypoints = sampleWaypoints),
                        actions = PersonActions.Noop,
                    )
                    AutoToggleRow(user = maya, waypoints = sampleWaypoints, actions = PersonActions.Noop)
                    AutoToggleRow(user = ravi, waypoints = sampleWaypoints, actions = PersonActions.Noop)
                    Card(Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.person_not_found),
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-user-cards-sources-links", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96UserCardsSourcesAndLinks() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val selfUser = maya.copy(id = 10L, name = stringResource(R.string.me_label))
                    val viewDetailsDesc = stringResource(R.string.view_person_details_content_description, maya.name)
                    Box(Modifier.semantics { contentDescription = viewDetailsDesc }) {
                        UserCard(selfUser, mayaLocation, showSupportingContent = true, onClick = {})
                    }
                    UserCard(
                        maya.copy(id = 11L),
                        mayaLocation.copy(source = LocationSource.SHUTDOWN, battery = 8f),
                        showSupportingContent = true,
                        onClick = {},
                    )
                    UserCard(
                        ravi.copy(id = 12L),
                        mayaLocation.copy(userid = 12L, source = LocationSource.BATTERY_LOW, battery = 11f),
                        showSupportingContent = true,
                        onClick = {},
                    )
                    UserCard(
                        maya.copy(id = 13L, name = "Dad"),
                        mayaLocation.copy(userid = 13L, source = LocationSource.NETWORK_SIGHTING),
                        showSupportingContent = true,
                        onClick = {},
                    )
                    TemporaryLinkCard(
                        temporaryLink = TemporaryLink(
                            name = "Weekend trip",
                            deleteAt = futureExpiry,
                            pqcPublicKey = "",
                            pqcSeed = "",
                            id = 92L,
                        ),
                        onCopy = {},
                        onDelete = {},
                    )
                    val editPlaceDesc = stringResource(R.string.edit_place_content_description)
                    Box(Modifier.semantics { contentDescription = editPlaceDesc }) {
                        WaypointCard(
                            waypoint = sampleWaypoints[0],
                            userNamesHere = listOf("Maya Chen", "Ravi Patel"),
                            onSelect = {},
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-watch-device-cards", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97WatchDeviceCards() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val sampleWatch = WearWatchLocation(
                        latE7 = 377_749_000,
                        lonE7 = -1_224_194_000,
                        accuracyMeters = 10,
                        updatedAtMillis = FIXED_NOW_MILLIS - 120_000L,
                        batteryPercent = 82,
                        speedMps = 1.4f,
                    )
                    WatchDeviceCard(
                        watchLocation = sampleWatch,
                        placeName = null,
                        onClick = {},
                    )
                    WatchDeviceCard(
                        watchLocation = null,
                        onClick = {},
                    )
                    WatchDetailSheet(
                        state = WatchUiState(
                            watchLocation = sampleWatch,
                            placeName = "Home",
                            distanceMeters = 12.0,
                            isRinging = true,
                        ),
                        actions = WatchActions.Noop,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-waypoint-errors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98WaypointValidationErrors() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                WaypointSheetContent(
                    name = "",
                    range = "abc",
                    showDelete = true,
                    onNameChange = {},
                    onRangeChange = {},
                    onCancel = {},
                    onSave = {},
                    onDelete = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99-add-link-error-expiries", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99AddLinkErrorAndExpiryOptions() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AddLinkContent(
                        name = "Dog walker",
                        expiryTime = stringResource(R.string.expiry_1_hour),
                        expiryOptions = listOf(stringResource(R.string.expiry_1_hour)),
                        failed = true,
                        onNameChange = {},
                        onExpiryChange = {},
                        onCreate = {},
                    )
                    Card(Modifier.fillMaxWidth()) {
                        val expiryRes = listOf(
                            R.string.expiry_1_hour,
                            R.string.expiry_2_hours,
                            R.string.expiry_4_hours,
                            R.string.expiry_6_hours,
                            R.string.expiry_12_hours,
                            R.string.expiry_1_day,
                            R.string.expiry_2_days,
                            R.string.expiry_1_week,
                        )
                        expiryRes.forEach { res ->
                            DropdownMenuItem(
                                text = { Text(stringResource(res)) },
                                onClick = {},
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "901-accept-person-dialogs", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview901AcceptPersonDialogs() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    val pickContactDesc = stringResource(R.string.pick_contact_action)
                    Box(Modifier.semantics { contentDescription = pickContactDesc }) {
                        AcceptPersonContent(
                            contactName = "Maya Chen",
                            isRequest = true,
                            connectEnabled = true,
                            onPickContact = {},
                            onConnect = {},
                        )
                    }
                    AcceptPersonContent(
                        contactName = "Ravi Patel",
                        isRequest = false,
                        connectEnabled = true,
                        onPickContact = {},
                        onConnect = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "902-noshow-grace-60", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview902NoShowGrace60() {
        DynamicTheme(darkTheme = true) {
            NoShowAlertContent(
                user = maya,
                waypoints = sampleWaypoints,
                actions = PersonActions.Noop,
                onDismiss = {},
                initialGraceMinutes = 60,
            )
        }
    }

    @PreviewTest
    @Preview(name = "903-gps-fallback-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview903GpsFallbackDialog() {
        DynamicTheme(darkTheme = true) {
            GpsFallbackWarningDialog(onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "904-key-mismatch-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview904KeyMismatchDialog() {
        DynamicTheme(darkTheme = true) {
            KeyMismatchDialog(onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "905-outdated-peer-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview905OutdatedPeerDialog() {
        DynamicTheme(darkTheme = true) {
            OutdatedPeerDialog(onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "906-security-code-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview906SecurityCodeUnavailable() {
        DynamicTheme(darkTheme = true) {
            SecurityCodeContent(code = null, name = "Maya Chen", onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "907-uwb-start", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview907UwbStart() {
        DynamicTheme(darkTheme = true) {
            UwbRangingContent(
                peerName = stringResource(R.string.unknown),
                session = UwbSessionManager.UwbSessionState.Idle,
                onBack = {},
                showStart = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "908-uwb-starting", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview908UwbStarting() {
        DynamicTheme(darkTheme = true) {
            UwbRangingContent(
                peerName = maya.name,
                session = UwbSessionManager.UwbSessionState.Starting,
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "909-uwb-waiting", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview909UwbWaiting() {
        DynamicTheme(darkTheme = true) {
            UwbRangingContent(
                peerName = maya.name,
                session = UwbSessionManager.UwbSessionState.WaitingForPeer,
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "910-uwb-disconnected", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview910UwbDisconnected() {
        DynamicTheme(darkTheme = true) {
            UwbRangingContent(
                peerName = maya.name,
                session = UwbSessionManager.UwbSessionState.PeerDisconnected,
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "911-uwb-unsupported", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview911UwbUnsupported() {
        DynamicTheme(darkTheme = true) {
            UwbRangingContent(
                peerName = maya.name,
                session = UwbSessionManager.UwbSessionState.Unsupported(null),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "912-uwb-peer-unsupported", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview912UwbPeerUnsupported() {
        DynamicTheme(darkTheme = true) {
            UwbRangingContent(
                peerName = maya.name,
                session = UwbSessionManager.UwbSessionState.PeerUnsupported,
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "913-uwb-failed", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview913UwbFailed() {
        DynamicTheme(darkTheme = true) {
            UwbRangingContent(
                peerName = maya.name,
                session = UwbSessionManager.UwbSessionState.Failed("Radio error"),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "914-uwb-right", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview914UwbRight() {
        DynamicTheme(darkTheme = true) {
            UwbRangingContent(
                peerName = maya.name,
                session = UwbSessionManager.UwbSessionState.Ranging(
                    RangingSample(distanceMeters = 3.1f, azimuthDeg = 90f, elevationDeg = 0f, timestampNanos = 0L),
                ),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "915-uwb-behind", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview915UwbBehind() {
        DynamicTheme(darkTheme = true) {
            UwbRangingContent(
                peerName = maya.name,
                session = UwbSessionManager.UwbSessionState.Ranging(
                    RangingSample(distanceMeters = 5.4f, azimuthDeg = 180f, elevationDeg = 0f, timestampNanos = 0L),
                ),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "916-uwb-left", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview916UwbLeft() {
        DynamicTheme(darkTheme = true) {
            UwbRangingContent(
                peerName = maya.name,
                session = UwbSessionManager.UwbSessionState.Ranging(
                    RangingSample(distanceMeters = 2.8f, azimuthDeg = 270f, elevationDeg = 0f, timestampNanos = 0L),
                ),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "917-uwb-unknown", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview917UwbUnknown() {
        DynamicTheme(darkTheme = true) {
            UwbRangingContent(
                peerName = maya.name,
                session = UwbSessionManager.UwbSessionState.Ranging(
                    RangingSample(distanceMeters = null, azimuthDeg = null, elevationDeg = null, timestampNanos = 0L),
                ),
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "918-device-find-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview918DeviceFindUnavailable() {
        DynamicTheme(darkTheme = true) {
            DeviceFindContent(state = DeviceUwbState.Unavailable, onBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "919-device-find-searching", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview919DeviceFindSearching() {
        DynamicTheme(darkTheme = true) {
            DeviceFindContent(state = DeviceUwbState.Searching, onBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "920-device-find-stale", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview920DeviceFindStale() {
        DynamicTheme(darkTheme = true) {
            DeviceFindContent(state = DeviceUwbState.Ranging(2.5, 20.0, stale = true), onBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "921-wear-phone-actions", device = WEAR_TALL, group = "translate")
    @Composable
    fun Preview921WearPhoneActions() {
        PreviewStringCapture {
            WearMaterialTheme {
                Box(Modifier.fillMaxSize().background(WearMaterialTheme.colors.background)) {
                    WearPeopleContent(
                        snapshot = WearFindFamilySnapshot(
                            generatedAtMillis = FIXED_NOW_MILLIS,
                            people = emptyList(),
                            sharingEnabled = true,
                            region = WearRegion(525200000, 134050000, 500, true),
                            totalPeople = 0,
                        ),
                        connected = true,
                        nowMillis = FIXED_NOW_MILLIS,
                        onOpenPerson = {},
                        onOpenMap = {},
                        onStopSharing = { true },
                        ringing = true,
                        uwbState = DeviceUwbState.Unavailable,
                    )
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "922-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview922Snackbars() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Snackbar { Text(stringResource(R.string.first_run_location_denied)) }
                    Snackbar { Text(stringResource(R.string.notifications_denied)) }
                    Snackbar { Text(stringResource(R.string.noshow_scheduled)) }
                    Snackbar { Text(stringResource(R.string.backup_export_success)) }
                    Snackbar { Text(stringResource(R.string.backup_export_failed_format, "permission denied")) }
                    Snackbar { Text(stringResource(R.string.backup_import_success)) }
                    Snackbar { Text(stringResource(R.string.backup_import_failed_format, "invalid file")) }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "924-backup-import-warning", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview924BackupImportWarning() {
        DynamicTheme(darkTheme = true) {
            ConfirmDialog(
                title = stringResource(R.string.backup_import_warning_title),
                message = stringResource(R.string.backup_import_warning_message),
                confirmLabel = stringResource(R.string.backup_import_continue),
                dismissLabel = stringResource(R.string.cancel),
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "923-relative-time-phrases", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview923RelativeTimePhrases() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.app_name)) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.since_just_now))
                            Text(pluralStringResource(R.plurals.since_minutes_ago, 5, 5))
                            Text(stringResource(R.string.since_time_date, "3:45 PM", "Jun 4"))
                            Text(stringResource(R.string.today))
                            Text(stringResource(R.string.yesterday))
                        }
                    }
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.time_just_now))
                            Text(pluralStringResource(R.plurals.time_minutes_ago, 5, 5))
                            Text(pluralStringResource(R.plurals.time_hours_ago, 2, 2))
                            Text(pluralStringResource(R.plurals.time_days_ago, 3, 3))
                        }
                    }
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.time_very_soon))
                            Text(pluralStringResource(R.plurals.time_in_minutes, 5, 5))
                            Text(pluralStringResource(R.plurals.time_in_hours, 2, 2))
                            Text(pluralStringResource(R.plurals.time_in_days, 3, 3))
                        }
                    }
                }
            }
        }
    }
}
