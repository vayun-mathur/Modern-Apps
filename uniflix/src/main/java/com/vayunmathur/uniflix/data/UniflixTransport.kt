package com.vayunmathur.uniflix.data

import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.RawResponse

/**
 * Test seam for the module's plain-HTTP reads (TMDB catalog and addon
 * manifest/stream fetches): when set, requests are served by this handler
 * instead of the network, so tests never reach a real server (the CI box
 * has internet). Null in production, where [NetworkClient] serves them.
 */
internal var uniflixTransport: (suspend (url: String) -> RawResponse)? = null

internal suspend fun uniflixGet(url: String, connectTimeoutMs: Long? = null): RawResponse =
    uniflixTransport?.invoke(url)
        ?: NetworkClient.execute(url, connectTimeoutMs = connectTimeoutMs)

private const val MAX_ADDON_REDIRECTS = 5
private val ADDON_REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)

/** One addon fetch with no redirect following underneath. */
private suspend fun uniflixGetOnce(url: String, connectTimeoutMs: Long?): RawResponse =
    uniflixTransport?.invoke(url)
        ?: NetworkClient.execute(
            url,
            connectTimeoutMs = connectTimeoutMs,
            followRedirects = false,
            maxBodyBytes = MAX_FETCH_BYTES.toLong(),
        )

/**
 * Addon fetch with manual redirect handling: at most [MAX_ADDON_REDIRECTS]
 * hops, each `Location` resolved against the current URL and re-validated
 * with the same scheme/host policy as the initial URL
 * ([AddonStreamProvider.validateAddonFetchUrl]), so an addon cannot
 * redirect from a validated HTTPS URL onto a private or cleartext target.
 */
internal suspend fun uniflixGetAddon(url: String, connectTimeoutMs: Long? = null): RawResponse {
    AddonStreamProvider.validateAddonFetchUrl(url)
    var current = url
    var redirects = 0
    while (true) {
        val resp = uniflixGetOnce(current, connectTimeoutMs)
        if (resp.status !in ADDON_REDIRECT_STATUSES) return resp
        val location = resp.header("Location")?.takeIf { it.isNotBlank() } ?: return resp
        if (redirects >= MAX_ADDON_REDIRECTS) {
            error("Addon fetch exceeded $MAX_ADDON_REDIRECTS redirects")
        }
        val next = runCatching { java.net.URI(current).resolve(location).toString() }
            .getOrElse { error("Addon redirect to invalid Location: $location") }
        AddonStreamProvider.validateAddonFetchUrl(next)
        // No scheme downgrade except onto the documented dev-exception hosts,
        // which validateAddonFetchUrl already restricts plain http to.
        if (current.startsWith("https://", ignoreCase = true) &&
            next.startsWith("http://", ignoreCase = true) &&
            !AddonStreamProvider.isDevExceptionUrl(next)
        ) {
            error("Addon redirect downgrades https to http: $next")
        }
        current = next
        redirects++
    }
}

/** Builds a text response for [uniflixTransport] fakes. */
internal fun fakeHttpResponse(status: Int, body: String, url: String = ""): RawResponse =
    RawResponse(
        status = status,
        statusMessage = if (status in 200..299) "OK" else "Error",
        bytes = body.toByteArray(Charsets.UTF_8),
        headers = emptyMap(),
        url = url,
    )
