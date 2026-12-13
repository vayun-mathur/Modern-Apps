package com.vayunmathur.youpipe.platform

import com.vayunmathur.library.log.Log
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.data.Playlist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import com.vayunmathur.library.ui.R as UiR

// --- Default startup page ("Open to" setting) ---

private const val TAB_INDEX_HOME = 0
private const val TAB_INDEX_SUBSCRIPTIONS = 1
private const val TAB_INDEX_HISTORY = 2
private const val TAB_INDEX_SAVED = 3
private const val TAB_INDEX_SETTINGS = 4
private const val PRUNE_RETENTION_DAYS = 30

/**
 * The sibling tab route for a legacy tab index (deep-link / default-page
 * `initialTab`): the index now only chooses the start route, never live
 * pager state. Out-of-range indices fall back to Home.
 */
fun tabRoute(initialTab: Int): Route =
    when (initialTab) {
        TAB_INDEX_SUBSCRIPTIONS -> Route.Subscriptions
        TAB_INDEX_HISTORY -> Route.History
        TAB_INDEX_SAVED -> Route.Saved
        TAB_INDEX_SETTINGS -> Route.Settings
        else -> Route.Home
    }

/** DataStore key holding the persisted default-page choice. */
const val DEFAULT_PAGE_KEY = "default_page"

const val DEFAULT_PAGE_HOME = "home"
const val DEFAULT_PAGE_SUBSCRIPTIONS = "subscriptions"
const val DEFAULT_PAGE_ALL_SUBSCRIPTIONS = "all_subscriptions"
const val DEFAULT_PAGE_HISTORY = "history"
const val DEFAULT_PAGE_DOWNLOADS = "downloads"
const val DEFAULT_PAGE_SAVED = "saved"
const val DEFAULT_PAGE_SETTINGS = "settings"

/**
 * Ordered options for the "Open to" picker: (persisted key, label string res).
 * Stable string keys are used instead of [Route] objects so the choice
 * serializes cleanly and survives refactors.
 */
val DEFAULT_PAGE_OPTIONS: List<Pair<String, Int>> =
    listOf(
        DEFAULT_PAGE_HOME to UiR.string.home,
        DEFAULT_PAGE_SUBSCRIPTIONS to R.string.title_subscriptions,
        DEFAULT_PAGE_ALL_SUBSCRIPTIONS to R.string.label_all_subscriptions,
        DEFAULT_PAGE_HISTORY to R.string.title_history,
        DEFAULT_PAGE_SAVED to UiR.string.saved,
        DEFAULT_PAGE_SETTINGS to UiR.string.settings,
    )

/** Map a persisted default-page key to the initial backstack to launch with. */
fun defaultBackStack(key: String?): List<Route> =
    when (key) {
        DEFAULT_PAGE_SUBSCRIPTIONS -> listOf(tabRoute(TAB_INDEX_SUBSCRIPTIONS))
        // Seed the Subscriptions root beneath the all-subscriptions feed so Back
        // returns to the Subscriptions list instead of exiting the app.
        DEFAULT_PAGE_ALL_SUBSCRIPTIONS ->
            listOf(tabRoute(TAB_INDEX_SUBSCRIPTIONS), Route.SubscriptionVideosPage(null))
        DEFAULT_PAGE_HISTORY -> listOf(tabRoute(TAB_INDEX_HISTORY))
        // Both the legacy "downloads" key and the new "saved" key open the Saved hub.
        DEFAULT_PAGE_DOWNLOADS, DEFAULT_PAGE_SAVED -> listOf(tabRoute(TAB_INDEX_SAVED))
        DEFAULT_PAGE_SETTINGS -> listOf(tabRoute(TAB_INDEX_SETTINGS))
        else -> listOf(tabRoute(TAB_INDEX_HOME)) // home / unset / unknown
    }

/**
 * Awaits only the local table(s) needed by the initial start route so startup
 * `Route.Loading` is not blocked by secondary tabs' tables or maintenance writes.
 * Returns true if the mandatory Watch later playlist was already seeded here.
 */
internal suspend fun YouPipeViewModel.awaitInitialRouteData(defaultPageKey: String?): Boolean =
    when (defaultPageKey) {
        DEFAULT_PAGE_SUBSCRIPTIONS -> {
            combine(repository.subscriptions, repository.subscriptionCategories) { _, _ -> Unit }.first()
            false
        }
        DEFAULT_PAGE_ALL_SUBSCRIPTIONS -> {
            combine(
                repository.subscriptionVideos,
                repository.subscriptions,
                repository.subscriptionCategories,
            ) { _, _, _ -> Unit }.first()
            false
        }
        DEFAULT_PAGE_HISTORY -> {
            repository.historyVideos.first()
            false
        }
        DEFAULT_PAGE_DOWNLOADS, DEFAULT_PAGE_SAVED -> {
            seedMandatoryWatchLaterPlaylist()
            combine(repository.playlists, repository.downloadedVideos) { _, _ -> Unit }.first()
            true
        }
        DEFAULT_PAGE_SETTINGS -> false
        else -> {
            repository.historyVideos.first()
            false
        }
    }

/** Seeds the mandatory "Watch later" playlist if absent. */
internal suspend fun YouPipeViewModel.seedMandatoryWatchLaterPlaylist() {
    if (repository.playlistStore.getAllPlaylists().none { it.mandatory }) {
        repository.playlistStore.upsertPlaylist(
            Playlist(name = "Watch later", position = 0.0, mandatory = true),
        )
    }
}

/** Deferred post-startup housekeeping run only after [YouPipeViewModel.hasLoaded] is true. */
internal suspend fun YouPipeViewModel.runPostStartupMaintenance(seedWatchLater: Boolean) {
    try {
        if (seedWatchLater) {
            seedMandatoryWatchLaterPlaylist()
        }
        val cutoff = Clock.System.now() - PRUNE_RETENTION_DAYS.days
        repository.recommendationStore.deleteCachedRelatedOlderThan(cutoff)
        repository.recommendationStore.deleteRecommendationImpressionsOlderThan(cutoff)
        aiModels()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalStateException) {
        Log.error("YouPipeViewModel", "Post-startup maintenance error", e)
    } catch (e: android.database.SQLException) {
        Log.error("YouPipeViewModel", "Post-startup maintenance error", e)
    }
}
