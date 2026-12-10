package com.vayunmathur.games.hub.provider

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.hub.data.GamesHubDatabase
import com.vayunmathur.games.hub.data.GamesHubRepository
import com.vayunmathur.library.util.databases
import com.vayunmathur.sdk.games.GameHubContract
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regression: a session reported already-completed in a single insert
 * (end_time/duration_ms present) must count toward the per-game playtime
 * aggregate on hub_games, exactly as a session ended via update does.
 */
@RunWith(RobolectricTestRunner::class)
class HubCompletedSessionInsertTest {
    companion object { private var sharedDb: GamesHubDatabase? = null }
    private lateinit var repo: GamesHubRepository
    private lateinit var provider: GamesHubProvider

    @BeforeTest fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val mem = sharedDb ?: Room.inMemoryDatabaseBuilder(app, GamesHubDatabase::class.java)
            .setSingleConnectionPool().allowMainThreadQueries().build().also { sharedDb = it }
        synchronized(databases) { databases[GamesHubDatabase::class] = mem }
        repo = GamesHubRepository.get(app)
        provider = GamesHubProvider()
    }

    private fun v(block: ContentValues.() -> Unit) = ContentValues().apply(block)
    private fun uri(path: String) = Uri.parse("content://${GameHubContract.AUTHORITY}/$path")

    @Test fun completedItemInsertCountsPerGamePlaytimeOnce() = runBlocking {
        val gameId = "completed-item-game"
        val sessionUri = uri("sessions/$gameId/done-1")
        val values = v {
            put(GameHubContract.Sessions.START_TIME, 1_000_000L)
            put(GameHubContract.Sessions.END_TIME, 1_060_000L)
            put(GameHubContract.Sessions.DURATION_MS, 60_000L)
        }
        with(provider) { insertSessionItem(sessionUri, values, repo, repo.database) }
        val game = repo.games.getGame(gameId)!!
        assertEquals(1, game.totalSessions)
        assertEquals(60_000L, game.totalPlaytimeMs)
        // A retried completed insert must not add the playtime (or session) twice.
        with(provider) { insertSessionItem(sessionUri, values, repo, repo.database) }
        val afterRetry = repo.games.getGame(gameId)!!
        assertEquals(1, afterRetry.totalSessions)
        assertEquals(60_000L, afterRetry.totalPlaytimeMs)
    }

    @Test fun completedBulkInsertDerivesDurationFromEndTime() = runBlocking {
        val gameId = "completed-bulk-game"
        with(provider) {
            insertSession(
                uri("sessions/$gameId"),
                v {
                    put(GameHubContract.Sessions.SESSION_ID, "done-bulk-1")
                    put(GameHubContract.Sessions.START_TIME, 2_000_000L)
                    put(GameHubContract.Sessions.END_TIME, 2_060_000L)
                },
                repo,
                repo.database,
            )
        }
        assertEquals(60_000L, repo.games.getGame(gameId)?.totalPlaytimeMs)
        // The stored row carries the derived duration, so the sessions-side
        // aggregate (SUM(durationMs)) agrees with the per-game aggregate.
        val stored = repo.sessions.getSessionById("done-bulk-1")!!
        assertEquals(60_000L, stored.durationMs)
        assertEquals(
            60_000L,
            repo.sessions.sessionsByGameFlow(gameId).first().sumOf { it.durationMs ?: 0L },
        )
    }

    @Test fun inProgressInsertStillCountsPlaytimeOnlyOnUpdateEnd() = runBlocking {
        val gameId = "inprogress-then-end-game"
        val sessionUri = uri("sessions/$gameId/live-1")
        with(provider) {
            insertSessionItem(
                sessionUri,
                v { put(GameHubContract.Sessions.START_TIME, 3_000_000L) },
                repo,
                repo.database,
            )
        }
        assertEquals(0L, repo.games.getGame(gameId)?.totalPlaytimeMs)
        with(provider) {
            updateSession(
                sessionUri,
                v { put(GameHubContract.Sessions.END_TIME, 3_060_000L) },
                repo,
                repo.database,
            )
        }
        assertEquals(60_000L, repo.games.getGame(gameId)?.totalPlaytimeMs)
    }

    @Test fun lateRetriedStartInsertDoesNotWipeEndedSessionOrDoubleCountPlaytime() = runBlocking {
        val gameId = "retry-after-end-game"
        val sessionUri = uri("sessions/$gameId/ended-1")
        with(provider) {
            insertSessionItem(
                sessionUri,
                v { put(GameHubContract.Sessions.START_TIME, 4_000_000L) },
                repo,
                repo.database,
            )
            updateSession(
                sessionUri,
                v { put(GameHubContract.Sessions.END_TIME, 4_060_000L) },
                repo,
                repo.database,
            )
            // Late retry of the initial open insert must not erase endTime/durationMs.
            insertSessionItem(
                sessionUri,
                v { put(GameHubContract.Sessions.START_TIME, 4_000_000L) },
                repo,
                repo.database,
            )
            // A subsequent end update must remain idempotent.
            updateSession(
                sessionUri,
                v { put(GameHubContract.Sessions.END_TIME, 4_060_000L) },
                repo,
                repo.database,
            )
        }
        val stored = repo.sessions.getSessionById("ended-1")!!
        assertEquals(4_060_000L, stored.endTime)
        assertEquals(60_000L, stored.durationMs)
        assertEquals(60_000L, repo.games.getGame(gameId)?.totalPlaytimeMs)
    }
}
