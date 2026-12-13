package com.vayunmathur.youpipe.platform

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.work.startRepeatedTask
import com.vayunmathur.youpipe.data.Subscription
import com.vayunmathur.youpipe.data.SubscriptionRepository
import com.vayunmathur.youpipe.data.SubscriptionVideo
import com.vayunmathur.youpipe.network.getChannelInfo
import com.vayunmathur.youpipe.network.getChannelVideos
import com.vayunmathur.youpipe.ui.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.hours

internal const val MAX_CONCURRENT_CHANNEL_FETCHES = 5

/**
 * Background worker that refreshes subscribed channels' video feeds with bounded
 * parallelism and persists resolved `@handle` -> `UC...` channel IDs so subsequent
 * runs skip the extra handle-resolution request.
 */
class SubscriptionFetchTask(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Log.dev("SubscriptionFetchTask", "Starting...")
        return try {
            val repository = SubscriptionRepository.get(applicationContext)

            val subscriptions = repository.subscriptionStore.getAllSubscriptions()
            Log.dev("SubscriptionFetchTask", "Fetched ${subscriptions.size} subscriptions")

            fetchAllSubscriptions(
                repository = repository,
                subscriptions = subscriptions,
                onProgress = { progress -> setProgress(workDataOf("progress" to progress)) },
            )
            Result.success()
        } catch (e: CancellationException) {
            Log.dev("SubscriptionFetchTask", "Task cancelled")
            throw e
        } catch (e: java.io.IOException) {
            Log.error("SubscriptionFetchTask", "Offline during fetch, retrying", e)
            Result.retry()
        } catch (e: IllegalStateException) {
            val message = e.message ?: e.javaClass.simpleName
            Log.error("SubscriptionFetchTask", "Error during fetch: $message", e)
            Result.retry()
        } catch (e: android.database.sqlite.SQLiteException) {
            val message = e.message ?: e.javaClass.simpleName
            Log.error("SubscriptionFetchTask", "Database error during fetch: $message", e)
            Result.retry()
        }
    }
}

internal suspend fun fetchAllSubscriptions(
    repository: SubscriptionRepository,
    subscriptions: List<Subscription>,
    maxConcurrency: Int = MAX_CONCURRENT_CHANNEL_FETCHES,
    resolveHandle: suspend (String) -> String = { handle -> getChannelInfo(handle).channelID },
    fetchVideos: suspend (String) -> List<VideoInfo> = { id -> getChannelVideos(id).toList() },
    onProgress: suspend (Float) -> Unit = {},
) {
    if (subscriptions.isEmpty()) return
    val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
    val completed = AtomicInteger(0)
    val progressMutex = Mutex()
    val total = subscriptions.size
    coroutineScope {
        subscriptions
            .map { sub ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        fetchAndStoreChannelVideos(repository, sub, resolveHandle, fetchVideos)
                    }
                    progressMutex.withLock {
                        val done = completed.incrementAndGet()
                        onProgress(done.toFloat() / total)
                    }
                }
            }.awaitAll()
    }
}

private suspend fun fetchAndStoreChannelVideos(
    repository: SubscriptionRepository,
    sub: Subscription,
    resolveHandle: suspend (String) -> String,
    fetchVideos: suspend (String) -> List<VideoInfo>,
) {
    try {
        val actualChannelID =
            if (sub.channelID.startsWith("@")) {
                val resolved = resolveHandle(sub.channelID)
                if (resolved.startsWith("UC") && resolved != sub.channelID) {
                    // Subscription.id (Long) is the PK referenced by SubscriptionVideo and
                    // SubscriptionCategory; updating channelID in place via @Upsert keeps the
                    // same row id and avoids cascading deletes.
                    repository.subscriptionStore.upsertSubscription(sub.copy(channelID = resolved))
                }
                resolved
            } else {
                sub.channelID
            }
        val channelVideos = fetchVideos(actualChannelID)
        val videosFromSub =
            channelVideos.map {
                SubscriptionVideo(
                    id = it.videoID,
                    name = it.name,
                    duration = it.duration,
                    views = it.views,
                    uploadDate = it.uploadDate,
                    thumbnailURL = it.thumbnailURL,
                    author = it.author,
                    channelID = sub.id,
                )
            }
        repository.subscriptionStore.upsertSubscriptionVideos(videosFromSub)
    } catch (e: java.nio.channels.UnresolvedAddressException) {
        // UnresolvedAddressException is unchecked (IllegalArgumentException), not an
        // IOException, so wrap it to reuse the offline retry path.
        throw offlineFetchException(sub.name, java.io.IOException("Unresolved address for ${sub.name}", e))
    } catch (e: java.net.UnknownHostException) {
        throw offlineFetchException(sub.name, e)
    } catch (e: org.schabi.newpipe.extractor.exceptions.ExtractionException) {
        // Best-effort per-channel fetch: one channel failing must not abort the rest.
        Log.error("SubscriptionFetchTask", "Failed to fetch videos for ${sub.name}", e)
    } catch (e: java.io.IOException) {
        // UnresolvedAddressException extends IOException, so offline DNS failures
        // land here too; log per-channel, retry at the WorkManager level.
        Log.error("SubscriptionFetchTask", "Failed to fetch videos for ${sub.name}", e)
    }
}

fun setupHourlyTask(context: Context) {
    // This worker does real sync work — a network fetch per subscribed
    // channel plus Room writes — so the inherited 15-minute cadence (the
    // WorkManager periodic floor) meant up to 96 full subscription sweeps
    // a day. Hourly matches the feed's freshness needs at a quarter of the
    // wakeups; startRepeatedTask already constrains the work to
    // NetworkType.CONNECTED. UPDATE (not the KEEP default) so installs
    // already carrying the 15-minute periodic work migrate to the new
    // interval instead of keeping the old cadence forever.
    startRepeatedTask<SubscriptionFetchTask>(
        context,
        "subscription_fetch",
        1.hours,
        periodicWorkPolicy = ExistingPeriodicWorkPolicy.UPDATE,
    )
}

private fun offlineFetchException(
    channelName: String,
    cause: java.io.IOException,
): java.io.IOException {
    Log.error("SubscriptionFetchTask", "Offline, retrying fetch for $channelName", cause)
    return cause
}
