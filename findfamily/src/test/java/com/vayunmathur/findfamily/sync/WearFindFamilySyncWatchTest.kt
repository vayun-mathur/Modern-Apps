package com.vayunmathur.findfamily.sync

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.findfamily.data.Coord
import com.vayunmathur.findfamily.data.LocationSource
import com.vayunmathur.findfamily.data.LocationValue
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.TestFindFamilyRepository
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.platform.LocationTrackingService
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.wearlink.conduit.ConduitSync
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class WearFindFamilySyncWatchTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val ctx: Context get() = app

    @Test
    fun buildPhoneSnapshotResolvesSelfIdFromDataStoreOnColdStart() = runBlocking {
        val repo = TestFindFamilyRepository.install(ctx)
        val selfId = 4242L
        val peerId = 9999L
        val fixedInstant = Instant.fromEpochMilliseconds(1_700_000_000_000L)

        // Cold start: Networking.init() has not run, so Networking.userid is 0L.
        assertEquals(0L, Networking.userid)
        DataStoreUtils.getInstance(ctx).setLong("userid", selfId)

        val sync = WearFindFamilySync.get(ctx)
        val prevRepo = sync.repositoryOverride
        sync.repositoryOverride = repo
        try {
            repo.upsertUser(
                User(
                    name = "Me",
                    photo = null,
                    locationName = "Home",
                    sendingEnabled = true,
                    requestStatus = RequestStatus.MUTUAL_CONNECTION,
                    lastLocationChangeTime = fixedInstant,
                    id = selfId,
                ),
            )
            repo.upsertUser(
                User(
                    name = "Alex",
                    photo = null,
                    locationName = "Work",
                    sendingEnabled = true,
                    requestStatus = RequestStatus.MUTUAL_CONNECTION,
                    lastLocationChangeTime = fixedInstant,
                    id = peerId,
                ),
            )
            repo.upsertLocation(
                LocationValue(
                    userid = selfId,
                    coord = Coord(37.7749, -122.4194),
                    acc = 10f,
                    timestamp = fixedInstant,
                    speed = 0f,
                    battery = 90f,
                    source = LocationSource.LIVE,
                ),
            )

            val snapshot = sync.buildPhoneSnapshot()
            val selfPerson = snapshot.people.firstOrNull { it.id == selfId }
            val peerPerson = snapshot.people.firstOrNull { it.id == peerId }
            assertTrue(selfPerson != null && selfPerson.isSelf, "expected selfId $selfId to have isSelf=true")
            assertTrue(peerPerson != null && !peerPerson.isSelf, "expected peer $peerId to have isSelf=false")
            assertEquals(true, snapshot.region.hasCenter)
            assertEquals(377_749_000, snapshot.region.centerLatE7)
        } finally {
            sync.repositoryOverride = prevRepo
        }
    }

    @Test
    fun conduitSyncTriggerReceiverOnWatchDoesNotStartPhoneSync() {
        Shadows.shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, true)
        runCatching {
            androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
        }
        val receiver = ConduitSyncTriggerReceiver()
        val intent = Intent(ConduitSync.ACTION).putExtra(ConduitSync.EXTRA_APP_ID, ConduitSyncTriggerHandler.APP_ID)
        // On watch, ConduitSyncTriggerReceiver arms watch background location sync, never phone WearFindFamilySync.
        receiver.onReceive(ctx, intent)
        assertFalse(WearFindFamilySync.get(ctx).isStarted)
    }

    @Test
    fun locationTrackingServiceStartsWearSyncOnPhoneOnly() {
        // On phone (FEATURE_WATCH = false), LocationTrackingService.onCreate() starts WearFindFamilySync.
        Shadows.shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_WATCH, false)
        val controller = Robolectric.buildService(LocationTrackingService::class.java)
        controller.create()
        assertTrue(WearFindFamilySync.get(ctx).isStarted)
        controller.destroy()
    }
}
