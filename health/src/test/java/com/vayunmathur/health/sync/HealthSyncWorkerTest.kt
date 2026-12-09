@file:OptIn(androidx.health.connect.client.ExperimentalMatchmakingApi::class)

package com.vayunmathur.health.sync

import android.app.Application
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.aggregate.AggregationResultGroupedByDuration
import androidx.health.connect.client.aggregate.AggregationResultGroupedByPeriod
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.records.Record as HcRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ChangesResponse
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.response.ReadRecordResponse
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.data.HealthDatabase
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.RecordType
import com.vayunmathur.library.util.databases
import java.time.Instant
import java.time.ZoneOffset
import kotlin.reflect.KClass
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Tests [HealthSyncWorker.syncHealthConnect]: initial backfill ordering (token acquired before
 * reading), incremental upserts/deletes, and recovery when Health Connect expires a changes token.
 */
@RunWith(RobolectricTestRunner::class)
class HealthSyncWorkerTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val t0: Instant = Instant.parse("2026-04-10T08:00:00Z")
    private val t1: Instant = Instant.parse("2026-04-10T09:00:00Z")

    private class FakeSyncClient : HealthConnectClient {
        val events = mutableListOf<String>()
        val stepsToBackfill = mutableListOf<StepsRecord>()
        val changesByToken = mutableMapOf<String, ChangesResponse>()
        var nextIssuedTokenIndex = 1

        override val permissionController: PermissionController
            get() = throw UnsupportedOperationException("not used")

        override suspend fun insertRecords(records: List<HcRecord>): InsertRecordsResponse =
            throw UnsupportedOperationException("not used")

        override suspend fun updateRecords(records: List<HcRecord>) =
            throw UnsupportedOperationException("not used")

        override suspend fun deleteRecords(
            recordType: KClass<out HcRecord>,
            recordIdsList: List<String>,
            clientRecordIdsList: List<String>,
        ) = throw UnsupportedOperationException("not used")

        override suspend fun deleteRecords(
            recordType: KClass<out HcRecord>,
            timeRangeFilter: TimeRangeFilter,
        ) = throw UnsupportedOperationException("not used")

        override suspend fun <T : HcRecord> readRecord(
            recordType: KClass<T>,
            recordId: String,
        ): ReadRecordResponse<T> = throw UnsupportedOperationException("not used")

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T : HcRecord> readRecords(
            request: ReadRecordsRequest<T>,
        ): ReadRecordsResponse<T> {
            if (events.lastOrNull() != "readRecords") events += "readRecords"
            val rows = if (request.recordType == StepsRecord::class) {
                stepsToBackfill.toList() as List<T>
            } else {
                emptyList()
            }
            return ReadRecordsResponse(rows, pageToken = null)
        }

        override suspend fun aggregate(request: AggregateRequest): AggregationResult =
            throw UnsupportedOperationException("not used")

        override suspend fun aggregateGroupByDuration(
            request: AggregateGroupByDurationRequest,
        ): List<AggregationResultGroupedByDuration> = throw UnsupportedOperationException("not used")

        override suspend fun aggregateGroupByPeriod(
            request: AggregateGroupByPeriodRequest,
        ): List<AggregationResultGroupedByPeriod> = throw UnsupportedOperationException("not used")

        override suspend fun getChangesToken(request: ChangesTokenRequest): String {
            events += "getChangesToken"
            return "tok-${nextIssuedTokenIndex++}"
        }

        override suspend fun getChanges(changesToken: String): ChangesResponse {
            events += "getChanges:$changesToken"
            return changesByToken[changesToken] ?: ChangesResponse(
                changes = emptyList(),
                nextChangesToken = changesToken,
                hasMore = false,
                changesTokenExpired = false,
            )
        }

        override suspend fun getChanges(changesToken: String, pageSize: Int): ChangesResponse =
            getChanges(changesToken)
    }

    @BeforeTest
    fun setup() {
        synchronized(databases) {
            if (databases[HealthDatabase::class] == null) {
                databases[HealthDatabase::class] = Room
                    .inMemoryDatabaseBuilder(context, HealthDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            }
        }
    }

    private fun repo(): HealthRepository = HealthRepository.get(context)

    private fun steps(id: String, count: Long) = StepsRecord(
        startTime = t0,
        startZoneOffset = ZoneOffset.UTC,
        endTime = t1,
        endZoneOffset = ZoneOffset.UTC,
        count = count,
        metadata = Metadata.manualEntryWithId(id),
    )

    @Test
    fun `initial sync acquires token before backfill and saves updated token`() = runTest {
        val client = FakeSyncClient().apply {
            stepsToBackfill += steps("sync-backfill-1", 1234)
            changesByToken["tok-1"] = ChangesResponse(
                changes = listOf(UpsertionChange(steps("sync-inc-1", 500))),
                nextChangesToken = "tok-2",
                hasMore = false,
                changesTokenExpired = false,
            )
        }
        var storedToken: String? = null
        HealthSyncWorker.syncHealthConnect(
            healthConnectClient = client,
            repository = repo(),
            getToken = { storedToken },
            saveToken = { storedToken = it },
        )

        // Token must be acquired BEFORE readRecords so writes during backfill are never missed.
        assertEquals(listOf("getChangesToken", "readRecords", "getChanges:tok-1"), client.events)
        assertEquals("tok-2", storedToken)
        val stored = repo().getRecordsFlow(RecordType.Steps).first().associate { it.id to it.value }
        assertEquals(1234.0, stored["sync-backfill-1"])
        assertEquals(500.0, stored["sync-inc-1"])
    }

    @Test
    fun `expired changes token triggers full backfill and replaces expired token`() = runTest {
        val client = FakeSyncClient().apply {
            stepsToBackfill += steps("sync-recovered-1", 4321)
            changesByToken["expired-tok"] = ChangesResponse(
                changes = emptyList(),
                nextChangesToken = "",
                hasMore = false,
                changesTokenExpired = true,
            )
            changesByToken["tok-1"] = ChangesResponse(
                changes = emptyList(),
                nextChangesToken = "tok-fresh",
                hasMore = false,
                changesTokenExpired = false,
            )
        }
        var storedToken: String? = "expired-tok"
        HealthSyncWorker.syncHealthConnect(
            healthConnectClient = client,
            repository = repo(),
            getToken = { storedToken },
            saveToken = { storedToken = it },
        )

        assertEquals("tok-fresh", storedToken)
        val stored = repo().getRecordsFlow(RecordType.Steps).first()
        assertTrue(stored.any { it.id == "sync-recovered-1" && it.value == 4321.0 })
    }

    @Test
    fun `repeatedly expired token stops after one backfill without infinite loop`() = runTest {
        val client = FakeSyncClient().apply {
            changesByToken["expired-1"] = ChangesResponse(
                changes = emptyList(),
                nextChangesToken = "",
                hasMore = false,
                changesTokenExpired = true,
            )
            changesByToken["tok-1"] = ChangesResponse(
                changes = emptyList(),
                nextChangesToken = "",
                hasMore = false,
                changesTokenExpired = true,
            )
        }
        var storedToken: String? = "expired-1"
        HealthSyncWorker.syncHealthConnect(
            healthConnectClient = client,
            repository = repo(),
            getToken = { storedToken },
            saveToken = { storedToken = it },
        )
        // Fresh backfill token was persisted and never overwritten with the empty expired token.
        assertEquals("tok-1", storedToken)
        assertEquals(
            listOf("getChanges:expired-1", "getChangesToken", "readRecords", "getChanges:tok-1"),
            client.events,
        )
    }

    @Test
    fun `incremental sync applies deletions`() = runTest {
        val repo = repo()
        repo.upsert(steps("sync-del-1", 999).toRecord())
        val client = FakeSyncClient().apply {
            changesByToken["tok-del"] = ChangesResponse(
                changes = listOf(DeletionChange("sync-del-1")),
                nextChangesToken = "tok-del-next",
                hasMore = false,
                changesTokenExpired = false,
            )
        }
        var storedToken: String? = "tok-del"
        HealthSyncWorker.syncHealthConnect(
            healthConnectClient = client,
            repository = repo,
            getToken = { storedToken },
            saveToken = { storedToken = it },
        )
        assertEquals("tok-del-next", storedToken)
        assertTrue(repo.getRecordsFlow(RecordType.Steps).first().none { it.id == "sync-del-1" })
    }
}
