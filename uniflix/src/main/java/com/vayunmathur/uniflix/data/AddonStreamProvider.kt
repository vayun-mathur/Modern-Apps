package com.vayunmathur.uniflix.data

import com.vayunmathur.uniflix.domain.AddonManifest
import com.vayunmathur.uniflix.domain.AddonStreamsResponse
import com.vayunmathur.uniflix.domain.ManifestError
import com.vayunmathur.uniflix.domain.MediaType
import com.vayunmathur.uniflix.domain.StreamProvider
import com.vayunmathur.uniflix.domain.VideoSource
import com.vayunmathur.uniflix.domain.addonResourceType
import com.vayunmathur.uniflix.domain.addonStreamId
import kotlinx.serialization.json.Json

private const val ADDON_TIMEOUT_MS = 15_000L
private const val ERROR_PREVIEW_CHARS = 120

/**
 * A user-installed URL addon (Stremio-style) as a [StreamProvider].
 *
 * Third parties publish a `manifest.json` over HTTPS; Uniflix fetches it once
 * at install/refresh (see [fetchManifest]) and resolves streams via
 * `GET {base}/stream/{type}/{id}.json`. No fork of Uniflix is needed to add one.
 *
 * The provider holds only the base URL + display name, so playback never
 * re-fetches the manifest — validation happens once at install time.
 */
class AddonStreamProvider(
    val baseUrl: String,
    val displayName: String,
) : StreamProvider() {
    override val name: String get() = displayName
    override val supports4k: Boolean = false

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun resolve(
        tmdbId: Int,
        mediaType: MediaType,
        season: Int,
        episode: Int,
        server: String?,
    ): VideoSource =
        fetchStreams(tmdbId, mediaType, season, episode).firstOrNull()
            ?: error("Addon '$displayName' has no streams for this title")

    override suspend fun alternates(
        tmdbId: Int,
        mediaType: MediaType,
        season: Int,
        episode: Int,
    ): List<VideoSource> =
        fetchStreams(tmdbId, mediaType, season, episode).drop(1)

    private suspend fun fetchStreams(
        tmdbId: Int,
        mediaType: MediaType,
        season: Int,
        episode: Int,
    ): List<VideoSource> {
        val streamId = addonStreamId(tmdbId, mediaType, season, episode)
        val url = "$baseUrl/stream/${addonResourceType(mediaType)}/$streamId.json"
        val resp = runCatching {
            uniflixGetAddon(url, connectTimeoutMs = ADDON_TIMEOUT_MS)
        }.getOrElse {
            error("Addon '$displayName' unreachable: ${it.message}")
        }
        if (!resp.isSuccess) {
            error("Addon '$displayName' returned ${resp.status}: ${resp.text.take(ERROR_PREVIEW_CHARS)}")
        }
        val parsed = runCatching {
            json.decodeFromString(AddonStreamsResponse.serializer(), resp.text)
        }.getOrElse {
            error("Addon '$displayName' returned malformed streams: ${it.message}")
        }
        return parsed.streams.mapNotNull { it.toVideoSource(displayName) }
    }

    /** Shared constants and helpers for AddonStreamProvider. */
    companion object {
        private val manifestJson = Json { ignoreUnknownKeys = true }

        private const val IPV4_PART_COUNT = 4
        private const val OCTET_MIN = 0
        private const val OCTET_MAX = 255

        /** Throws [error]; keeps throw sites out of the validated fetch paths. */
        private fun manifestFail(error: ManifestError): Nothing = throw error

        /** Fetches and validates the manifest at [manifestUrl] (bare base or full `.../manifest.json`). */
        suspend fun fetchManifest(manifestUrl: String): Pair<String, AddonManifest> {
            val base = normalizeBaseUrl(manifestUrl)
            val resp = runCatching {
                uniflixGetAddon("$base/manifest.json", connectTimeoutMs = ADDON_TIMEOUT_MS)
            }.getOrElse {
                manifestFail(ManifestError.Network("Could not reach $manifestUrl: ${it.message}"))
            }
            if (!resp.isSuccess) {
                manifestFail(ManifestError.Network("Manifest request failed: ${resp.status}"))
            }
            val manifest = runCatching {
                manifestJson.decodeFromString(AddonManifest.serializer(), resp.text).validate()
            }.getOrElse {
                if (it is ManifestError) manifestFail(it)
                manifestFail(ManifestError.Parse("Not a stream addon manifest: ${it.message}", it))
            }
            return base to manifest
        }

        /**
         * Normalizes user input to a bare base URL. Accepts a full manifest URL
         * or a bare host; enforces HTTPS except loopback/private (dev addons).
         */
        fun normalizeBaseUrl(input: String): String {
            val trimmed = input.trim().trimEnd('/')
            val withoutManifest = trimmed.removeSuffix("/manifest.json")
            val withScheme = if ("://" in withoutManifest) withoutManifest else "https://$withoutManifest"
            val uri = runCatching { java.net.URI(withScheme) }.getOrNull()
                ?: manifestFail(ManifestError.Parse("Not a valid addon URL: $input"))
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase()
                ?: manifestFail(ManifestError.Parse("Not a valid addon URL: $input"))
            if (scheme != "http" && scheme != "https") {
                manifestFail(ManifestError.Parse("Addon URL must be http(s): $input"))
            }
            validateAddonFetchUrl(withScheme)
            val cleanHost = host.removeSurrounding("[", "]")
            val hostPart = if (cleanHost.contains(':')) "[$cleanHost]" else host
            return "$scheme://$hostPart${if (uri.port != -1) ":${uri.port}" else ""}${uri.path.trimEnd('/')}"
        }

        private fun isLoopbackOrPrivate(host: String): Boolean {
            if (host == "localhost" || host.endsWith(".localhost")) return true
            // Literal IPs only: resolving a DNS name here would do network I/O
            // on the caller's thread (main, from the manager UI). Non-IP http
            // hosts stay rejected as insecure — use https or a literal IP.
            if (!isLiteralIp(host)) return false
            val addr = runCatching { java.net.InetAddress.getByName(host) }.getOrNull() ?: return false
            return addr.isLoopbackAddress || addr.isSiteLocalAddress
        }

        private fun isLiteralIp(host: String): Boolean {
            val cleaned = host.removePrefix("[").removeSuffix("]")
            if (cleaned.contains(':')) return true // IPv6 literal
            val parts = cleaned.split('.')
            return parts.size == IPV4_PART_COUNT && parts.all { it.toIntOrNull() in OCTET_MIN..OCTET_MAX }
        }

        /**
         * The one scheme/host policy for addon URLs and every redirect hop:
         * HTTPS, except plain http onto loopback/site-local dev hosts; and
         * no non-public IP literal on either scheme (DNS names stay
         * user-trusted, as documented — only literals are judged here).
         * Mirrors the IP-literal half of the JS `__ufetch` guard.
         */
        internal fun validateAddonFetchUrl(url: String) {
            val uri = runCatching { java.net.URI(url) }.getOrNull()
                ?: manifestFail(ManifestError.Parse("Not a valid addon URL: $url"))
            val scheme = uri.scheme?.lowercase()
                ?: manifestFail(ManifestError.Parse("Addon URL must be http(s): $url"))
            val host = uri.host?.lowercase()
                ?: manifestFail(ManifestError.Parse("Not a valid addon URL: $url"))
            if (scheme != "http" && scheme != "https") {
                manifestFail(ManifestError.Parse("Addon URL must be http(s): $url"))
            }
            if (scheme == "http" && !isLoopbackOrPrivate(host)) {
                manifestFail(ManifestError.InsecureUrl(url))
            }
            if (scheme == "https" && isLiteralIp(host) && isNonPublicIpLiteral(host)) {
                manifestFail(
                    ManifestError.Parse("Refusing non-public IP addon URL: $url"),
                )
            }
        }

        /** True when [url] is plain http onto a loopback/site-local dev host. */
        internal fun isDevExceptionUrl(url: String): Boolean {
            val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
            if (!uri.scheme.equals("http", ignoreCase = true)) return false
            val host = uri.host?.lowercase() ?: return false
            return isLoopbackOrPrivate(host)
        }

        /** Non-public IP literal check, aligned with the JS fetch policy. */
        private fun isNonPublicIpLiteral(host: String): Boolean {
            val h = host.removeSurrounding("[", "]")
            if (':' in h) {
                val lower = h.lowercase()
                return lower == "::1" || lower == "::" ||
                    lower.startsWith("fe8") || lower.startsWith("fe9") ||
                    lower.startsWith("fea") || lower.startsWith("feb") ||
                    lower.startsWith("fc") || lower.startsWith("fd") ||
                    lower.startsWith("::ffff:127.") || lower.startsWith("::ffff:10.") ||
                    lower.startsWith("::ffff:192.168.") || lower.startsWith("::ffff:169.254.")
            }
            val parts = h.split('.')
            if (parts.size != IPV4_PART_COUNT || parts.any { it.toIntOrNull() == null }) return false
            val a = parts[0].toInt()
            val b = parts[1].toInt()
            return a == 0 || a == 10 || a == 127 || a >= 224 ||
                (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
                (a == 169 && b == 254) || (a == 100 && b in 64..127)
        }
    }
}
