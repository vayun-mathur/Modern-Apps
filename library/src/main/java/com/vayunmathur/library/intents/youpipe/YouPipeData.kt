package com.vayunmathur.library.intents.youpipe

import kotlinx.serialization.Serializable

/**
 * Shared wire DTOs for youpipe's cross-app assistant intents
 * ([com.vayunmathur.library.util.AssistantIntent]): `GetSubscriptionsLatestIntent` in `com.vayunmathur.youpipe.intents`,
 * answered only for a co-signed caller behind
 * `com.vayunmathur.youpipe.permissions.ACCESS_YOUPIPE`.
 *
 * Read-only by design: these DTOs return the latest videos already
 * cached from the user's subscriptions. There is deliberately no playback,
 * download, subscribe/unsubscribe, transcript or description DTO — playback
 * is a visible act in YouPipe and text bodies would flood the model context.
 *
 * Every field has a default so older/newer callers can omit fields without
 * breaking decode (library DTO-compat rule). The provider clamps [limit]
 * to 1..10 and truncates titles to 120 chars and channel names to 80 chars
 * before anything crosses the wire.
 */

/**
 * Latest videos from the local subscription feed. [query] optionally
 * filters title/channel substring (case-insensitive); [category] optionally
 * restricts to subscriptions in that category. [limit] is clamped
 * provider-side to 1..10.
 */
@Serializable
data class SubsLatestQuery(
    val query: String? = null,
    val category: String? = null,
    val limit: Int = 5,
)

/**
 * One latest-video hit: metadata only. No description, transcript,
 * thumbnail or stream URL ever crosses.
 */
@Serializable
data class VideoHitData(
    val videoId: Long = 0,
    val title: String = "",
    val channelName: String = "",
    val publishedAtMillis: Long = 0,
    val durationSec: Long? = null,
)
