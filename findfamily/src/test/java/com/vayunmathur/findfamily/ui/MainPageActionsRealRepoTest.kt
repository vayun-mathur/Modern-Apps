package com.vayunmathur.findfamily.ui

// FIXTURE RELATIVE-TIME EXCEPTION: timestamps are seeded relative to the wall clock the code under test reads internally, so the fresh/expired/relative-time branch under test keeps its meaning; a fixed past instant would silently change that branch.

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.findfamily.Route
import com.vayunmathur.findfamily.data.Coord
import com.vayunmathur.findfamily.data.FindFamilyRepository
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.TemporaryLink
import com.vayunmathur.findfamily.data.TestFindFamilyRepository
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.data.Waypoint
import com.vayunmathur.findfamily.data.awaitFamilyCondition
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.findfamily.platform.FindFamilyViewModel
import com.vayunmathur.findfamily.platform.MainPageActions
import com.vayunmathur.findfamily.platform.Platform
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.library.util.NavBackStack
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * Every action produced by [rememberMainPageActions], invoked for real:
 * navigation pushes land on the back stack, link copies land on the
 * clipboard, and deletes land in Room.
 */
@RunWith(AndroidJUnit4::class)
class MainPageActionsRealRepoTest {

    @get:Rule val rule = createComposeRule()
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val ctx: Context get() = app
    private lateinit var repo: FindFamilyRepository
    private lateinit var vm: FindFamilyViewModel

    @BeforeTest
    fun setup() {
        FakeAndroidKeyStore.install()
        runCatching { DatabaseHelper(app).storePassphrase("actions-test-pass") }
        runCatching {
            androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
        }
        repo = TestFindFamilyRepository.install(app)
        vm = FindFamilyViewModel(app, repo)
    }

    @Test fun allMainPageActionsTakeEffect() = runBlocking {
        val aliceId = repo.upsertUser(User(
            name = "Alice", photo = null, locationName = "Home", sendingEnabled = true,
            requestStatus = RequestStatus.MUTUAL_CONNECTION, lastLocationChangeTime = Clock.System.now(),
        ))
        val alice = repo.getUser(aliceId)!!
        val wpId = repo.waypointStore.upsert(Waypoint(name = "Home", range = 100.0, coord = Coord(1.0, 2.0)))
        val stack = NavBackStack<Route>(arrayOf(Route.MainPage))
        var gpsShown = false
        var captured: Pair<
            com.vayunmathur.findfamily.platform.FamilyListActions,
            MainPageActions>? = null
        rule.setContent {
            DynamicTheme {
                captured = rememberMainPageActions(
                    ffViewModel = vm, backStack = stack, platform = Platform(ctx),
                    onShowGpsWarning = { gpsShown = it },
                )
            }
        }
        rule.waitForIdle()
        val (family, main) = captured!!
        // Family actions: accepting a request pushes the prefilled Add Person dialog.
        family.acceptRequest(777L)
        assertEquals(Route.AddPersonDialog(777L), stack.last())
        stack.pop()
        // Copying links writes both URL shapes to the clipboard.
        val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        family.copyLink(TemporaryLink(name = "seeded", deleteAt = Clock.System.now(),
            pqcPublicKey = "bundle", pqcSeed = "seed-abc", id = 123L))
        assertTrue(clipboard.primaryClip?.getItemAt(0)?.text?.toString()?.endsWith("#s=seed-abc") == true)
        family.copyLink(TemporaryLink(name = "legacy", deleteAt = Clock.System.now(),
            pqcPublicKey = "bundle", pqcKey = "full-key", id = 124L))
        assertTrue(clipboard.primaryClip?.getItemAt(0)?.text?.toString()?.endsWith("#pqc_key=full-key") == true)
        family.deleteTemporaryLink(TemporaryLink(name = "x", deleteAt = Clock.System.now(), pqcPublicKey = "b", id = 1L))
        // Selection is navigation: tapping a person/waypoint pushes its sheet
        // destination (the stack is the only selection holder).
        family.selectUser(aliceId)
        assertEquals(Route.PersonSheet(aliceId), stack.last())
        stack.pop()
        family.selectWatch()
        assertEquals(Route.WatchSheet, stack.last())
        stack.pop()
        family.beginEditWaypoint(repo.waypointStore.get(wpId))
        assertEquals(Route.WaypointSheet(wpId), stack.last())
        assertEquals("Home", vm.waypointName.value)
        stack.pop()
        // Person-scoped actions live on the sheet destination / ViewModel.
        vm.setUserSharing(alice, false)
        assertTrue(awaitFamilyCondition { repo.getUser(aliceId)?.sendingEnabled == false })
        // Main actions: top-bar back / Find Nearby and the history FAB.
        main.onGpsWarningClick()
        assertTrue(gpsShown)
        family.selectUser(aliceId)
        assertEquals(Route.PersonSheet(aliceId), stack.last())
        main.findNearby()
        assertEquals(Route.UwbRangingPage(aliceId), stack.last())
        stack.pop()
        // The history FAB is navigation: it pushes the history screen for
        // the selected person, and back returns through the person sheet.
        main.showHistory()
        assertEquals(Route.PersonHistory(aliceId), stack.last())
        stack.pop()
        assertEquals(Route.PersonSheet(aliceId), stack.last())
        main.onNavigateBack()
        assertEquals(Route.MainPage, stack.last())
        // The historical pin is MapPageState, set by the history screen.
        vm.mapState.setHistoricalPosition(com.vayunmathur.library.map.GeoPoint(1.0, 2.0))
        assertEquals(com.vayunmathur.library.map.GeoPoint(1.0, 2.0), vm.historicalPosition.value)
        vm.mapState.clearHistoricalPosition()
        assertEquals(null, vm.historicalPosition.value)
        // Deletes remove the rows (sheet destinations pop themselves after).
        vm.deleteWaypoint(repo.waypointStore.get(wpId))
        vm.deleteUser(alice)
        assertTrue(awaitFamilyCondition { repo.getUser(aliceId) == null })
        Unit
    }
}
