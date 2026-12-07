package com.vayunmathur.findfamily.ui

// FIXTURE RELATIVE-TIME EXCEPTION: seeded relative to the wall clock the code under test reads internally.
import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.findfamily.Navigation
import com.vayunmathur.findfamily.data.Coord
import com.vayunmathur.findfamily.data.FindFamilyRepository
import com.vayunmathur.findfamily.data.LocationSource
import com.vayunmathur.findfamily.data.LocationValue
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.TemporaryLink
import com.vayunmathur.findfamily.data.TestFindFamilyRepository
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.data.Waypoint
import com.vayunmathur.findfamily.platform.FindFamilyViewModel
import com.vayunmathur.findfamily.platform.Platform
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.DatabaseHelper
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Shadows
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Clock

@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.Config(qualifiers = "w411dp-h891dp-xxhdpi")
class MainPageSheetRealRepoTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var repo: FindFamilyRepository
    private lateinit var vm: FindFamilyViewModel

    @BeforeTest fun setup() {
        FakeAndroidKeyStore.install()
        runCatching { DatabaseHelper(app).storePassphrase("device-sheet-pass") }
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        repo = TestFindFamilyRepository.install(app)
        vm = FindFamilyViewModel(app, repo)
    }

    private fun user(name: String, status: RequestStatus = RequestStatus.MUTUAL_CONNECTION) = User(
        name = name, photo = null, locationName = "Home", sendingEnabled = true,
        requestStatus = status, lastLocationChangeTime = Clock.System.now(),
    )

    @Test fun realNavigationSheetDisplaysSeededPerson() = runBlocking {
        val alice = repo.upsertUser(user("Alice"))
        repo.upsertUser(user("Bob", RequestStatus.AWAITING_REQUEST))
        val now = Clock.System.now()
        repo.upsertLocation(
            LocationValue(
                userid = alice, coord = Coord(37.0, -122.0), speed = 1f, acc = 100f,
                timestamp = now, battery = 80f, reportedAt = now, source = LocationSource.LIVE,
            ),
        )
        repo.waypointStore.upsert(Waypoint(name = "Home", range = 150.0, coord = Coord(37.0, -122.0)))
        repo.temporaryLinkStore.upsert(TemporaryLink(name = "Trip Link", deleteAt = now, pqcPublicKey = "bundle", id = 91L))
        rule.setContent { DynamicTheme { Navigation(Platform(app), vm, showMissingFeatures = false) } }
        rule.waitForIdle()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        // The family list must be *displayed* in the bottom sheet at its
        // peek — not merely present in the semantics tree (an unplaced or
        // zero-height sheet still composes its content). At least one
        // "Alice" card must be fully inside the window in the sheet's
        // region, with a full card height visible.
        val root = rule.onRoot().fetchSemanticsNode()
        val aliceNodes = rule.onAllNodesWithText("Alice", substring = true).fetchSemanticsNodes()
        println("ALICE nodes=${aliceNodes.map { it.boundsInWindow }} root=${root.boundsInWindow}")
        kotlin.test.assertTrue(aliceNodes.isNotEmpty(), "seeded person should compose in the sheet")
        kotlin.test.assertTrue(
            aliceNodes.any {
                it.boundsInWindow.top >= root.boundsInWindow.height * 0.5f &&
                    it.boundsInWindow.height >= 150f &&
                    it.boundsInWindow.bottom <= root.boundsInWindow.bottom + 1f
            },
            "a full person card should be visible at the sheet peek: ${aliceNodes.map { it.boundsInWindow }}",
        )
        Unit
    }
}
