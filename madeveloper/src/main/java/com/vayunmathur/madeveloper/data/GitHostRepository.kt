package com.vayunmathur.madeveloper.data

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.madeveloper.domain.CatalogApp
import com.vayunmathur.madeveloper.domain.GitCommit
import com.vayunmathur.madeveloper.domain.GitFile
import com.vayunmathur.madeveloper.domain.GitIssue
import com.vayunmathur.madeveloper.domain.GitParsers
import com.vayunmathur.madeveloper.domain.GitPr
import com.vayunmathur.madeveloper.domain.GitRepo
import com.vayunmathur.madeveloper.domain.RepoDetail
import com.vayunmathur.madeveloper.domain.TestsStatus
import com.vayunmathur.madeveloper.domain.TreeEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** A parsed payload plus provenance: [stale] means it came from the last-good disk cache. */
data class LastGoodResult<T>(
    val value: T,
    val stale: Boolean,
    val fetchedAtMillis: Long?,
)

/** Cached home payloads read from the local last-good disk store without network I/O. */
data class CachedHomeData(
    val repos: List<GitRepo> = emptyList(),
    val tests: TestsStatus? = null,
    val issues: List<GitIssue> = emptyList(),
    val prs: List<GitPr> = emptyList(),
)

/** Result of a conditional GET against the git host or F-Droid catalog. */
data class HostFetchResponse(
    val notModified: Boolean = false,
    val body: String = "",
    val etag: String? = null,
    val lastModified: String? = null,
)

/**
 * Reads the maproj git host through [NetworkClient.execute] (FIRST_PARTY trust
 * is set once by the activity) so concurrent requests multiplex over the shared
 * HTTP/2 connection pool and reuse cached payloads via `If-None-Match` /
 * `If-Modified-Since` (`304 Not Modified`). Repositories, branches, commits,
 * trees and files all come from the host's first-party JSON API under
 * `/api/repos`; CI, issues, pull requests and the F-Droid catalog keep their
 * existing endpoints. The JSON API may not be deployed yet — callers surface
 * the HTTP error (e.g. 404) rather than falling back to any mirror.
 */
class GitHostRepository(
    // The one network seam: how a URL (plus optional validators) becomes its
    // response. Production goes through NetworkClient.execute (below); tests
    // substitute canned host replies so parsing, conditional caching and error
    // behaviour run off-device.
    private val conditionalFetcher: suspend (
        url: String,
        ifNoneMatch: String?,
        ifModifiedSince: String?,
    ) -> HostFetchResponse = ::fetchViaNetwork,
    // Disk last-good store for conditional revalidation and the outage path;
    // null in tests that do not exercise it. The in-memory tree/file caches
    // below stay as-is.
    private val lastGood: LastGoodStore? = null,
) {
    /** Test seam accepting a plain URL-to-body fetcher (always 200 OK without validators). */
    constructor(
        fetcher: suspend (String) -> String,
        lastGood: LastGoodStore? = null,
    ) : this(
        conditionalFetcher = { url, _, _ -> HostFetchResponse(body = fetcher(url)) },
        lastGood = lastGood,
    )

    private val treeCache = ConcurrentHashMap<String, List<TreeEntry>>()
    private val fileCache = ConcurrentHashMap<String, GitFile>()

    /**
     * Fetch [url] live (sending `If-None-Match` / `If-Modified-Since` when
     * [lastGood] holds validators for [key]), persisting the raw JSON and
     * validators under [key]. On HTTP 304 Not Modified the cached payload is
     * reused as fresh (`stale = false`) with a refreshed timestamp; on any
     * failure the persisted last-good is served as stale instead. Rethrows when
     * no last-good exists, so first-run outages still surface as errors.
     */
    private suspend fun <T> fetchLastGood(
        key: String,
        url: String,
        parse: (String) -> T,
    ): LastGoodResult<T> {
        val cached = withContext(Dispatchers.IO) { lastGood?.read(key) }
        return try {
            val response = conditionalFetcher(url, cached?.etag, cached?.lastModified)
            if (response.notModified) {
                resolveNotModified(key, url, cached, response, parse)
            } else {
                persistFreshPayload(key, response, parse)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            fallbackLastGood(key, cached, parse, e)
        } catch (e: IllegalArgumentException) {
            fallbackLastGood(key, cached, parse, e)
        }
    }

    private suspend fun <T> resolveNotModified(
        key: String,
        url: String,
        cached: LastGoodEntry?,
        response: HostFetchResponse,
        parse: (String) -> T,
    ): LastGoodResult<T> {
        if (cached == null) {
            throw IOException("Unexpected HTTP 304 without cached '$key' for $url")
        }
        val reused =
            withContext(Dispatchers.IO) {
                try {
                    val parsed = parse(cached.text)
                    val now = System.currentTimeMillis()
                    lastGood?.updateMeta(
                        key = key,
                        fetchedAtMillis = now,
                        etag = response.etag ?: cached.etag,
                        lastModified = response.lastModified ?: cached.lastModified,
                    )
                    LastGoodResult(parsed, stale = false, fetchedAtMillis = now)
                } catch (parseError: IllegalArgumentException) {
                    runCatching { Log.error(TAG, "Cached '$key' payload was corrupt on 304; refetching", parseError) }
                    null
                }
            }
        if (reused != null) return reused
        val fresh = conditionalFetcher(url, null, null)
        if (fresh.notModified) throw IOException("Unexpected HTTP 304 on unconditional refetch for $url")
        return persistFreshPayload(key, fresh, parse)
    }

    private suspend fun <T> persistFreshPayload(
        key: String,
        response: HostFetchResponse,
        parse: (String) -> T,
    ): LastGoodResult<T> =
        withContext(Dispatchers.IO) {
            val parsed = parse(response.body)
            val now = System.currentTimeMillis()
            lastGood?.write(key, response.body, now, response.etag, response.lastModified)
            LastGoodResult(parsed, stale = false, fetchedAtMillis = now)
        }

    private suspend fun <T> fallbackLastGood(
        key: String,
        preReadCached: LastGoodEntry?,
        parse: (String) -> T,
        cause: Exception,
    ): LastGoodResult<T> =
        withContext(Dispatchers.IO) {
            val cached = preReadCached ?: lastGood?.read(key) ?: throw cause
            try {
                runCatching { Log.status(TAG, "Serving cached '$key' after live fetch failure: ${cause.message}") }
                LastGoodResult(parse(cached.text), stale = true, fetchedAtMillis = cached.fetchedAtMillis)
            } catch (parseError: IllegalArgumentException) {
                runCatching { Log.error(TAG, "Cached '$key' payload was corrupt", parseError) }
                throw cause
            }
        }

    /** Reads any previously persisted home payloads from [lastGood] without hitting the network. */
    suspend fun cachedHome(): CachedHomeData? =
        withContext(Dispatchers.IO) {
            val store = lastGood ?: return@withContext null
            val repos = parseCached(store, "repos", GitParsers::parseRepos)
            val tests = parseCached(store, "tests", GitParsers::parseTests)
            val issues = parseCached(store, "issues", GitParsers::parseIssues)
            val prs = parseCached(store, "prs", GitParsers::parsePrs)
            if (listOf(repos, tests, issues, prs).all { it == null }) return@withContext null
            CachedHomeData(
                repos = repos.orEmpty(),
                tests = tests,
                issues = issues.orEmpty(),
                prs = prs.orEmpty(),
            )
        }

    private fun <T> parseCached(
        store: LastGoodStore,
        key: String,
        parse: (String) -> T,
    ): T? {
        val entry = store.read(key) ?: return null
        return try {
            parse(entry.text)
        } catch (e: IllegalArgumentException) {
            runCatching { Log.status(TAG, "Ignoring malformed cached '$key'", e) }
            null
        }
    }

    /** Repositories from `GET /api/repos`. */
    suspend fun repos(): List<GitRepo> = reposResult().value

    /** Repositories with last-good provenance, for the stale indicator. */
    suspend fun reposResult(): LastGoodResult<List<GitRepo>> =
        fetchLastGood("repos", "$GIT_HOST/api/repos", GitParsers::parseRepos)

    /** Branches and recent commits from `GET /api/repos/<repo>`. */
    suspend fun repo(name: String): RepoDetail =
        withContext(Dispatchers.IO) {
            GitParsers.parseRepoDetail(fetchText("$GIT_HOST/api/repos/${enc(name)}"))
        }

    /** One page of commits; [after] is the previous page's last sha. */
    suspend fun commits(
        name: String,
        branch: String,
        limit: Int,
        after: String?,
    ): List<GitCommit> {
        val query =
            buildString {
                append("?branch=").append(enc(branch)).append("&limit=").append(limit)
                if (!after.isNullOrBlank()) append("&after=").append(enc(after))
            }
        val url = "$GIT_HOST/api/repos/${enc(name)}/commits$query"
        return withContext(Dispatchers.IO) { GitParsers.parseCommits(fetchText(url)) }
    }

    /** CI status from `/tests.json`. */
    suspend fun tests(): TestsStatus = testsResult().value

    /** CI status with last-good provenance, for the stale indicator. */
    suspend fun testsResult(): LastGoodResult<TestsStatus> =
        fetchLastGood("tests", "$GIT_HOST/tests.json", GitParsers::parseTests)

    /** Open issues from `/issues.json?view=open`. */
    suspend fun issues(): List<GitIssue> = issuesResult().value

    /** Open issues with last-good provenance, for the stale indicator. */
    suspend fun issuesResult(): LastGoodResult<List<GitIssue>> =
        fetchLastGood("issues", "$GIT_HOST/issues.json?view=open", GitParsers::parseIssues)

    /** Open pull requests from `/prs.json`. */
    suspend fun prs(): List<GitPr> = prsResult().value

    /** Open pull requests with last-good provenance, for the stale indicator. */
    suspend fun prsResult(): LastGoodResult<List<GitPr>> =
        fetchLastGood("prs", "$GIT_HOST/prs.json", GitParsers::parsePrs)

    /** Available builds from the first-party F-Droid repo (read-only catalog). */
    suspend fun catalog(): List<CatalogApp> = catalogResult().value

    /** Catalog with last-good provenance, for the stale indicator. */
    suspend fun catalogResult(): LastGoodResult<List<CatalogApp>> =
        fetchLastGood(
            "catalog",
            "$FDROID_BASE/index-v2.json",
        ) { text -> GitParsers.parseFdroidIndex(text, FDROID_BASE) }

    /** Tree of [path] in [repo] on [branch]; cached per repo+branch+path. */
    suspend fun tree(
        repo: String,
        branch: String,
        path: String,
    ): List<TreeEntry> {
        val key = "$repo:$branch:$path"
        treeCache[key]?.let { return it }
        val url = "$GIT_HOST/api/repos/${enc(repo)}/tree?branch=${enc(branch)}&path=${enc(path)}"
        val entries = withContext(Dispatchers.IO) { GitParsers.parseTree(fetchText(url), path) }
        treeCache[key] = entries
        return entries
    }

    /** File at [path] in [repo] on [branch]; cached per repo+branch+path. */
    suspend fun file(
        repo: String,
        branch: String,
        path: String,
    ): GitFile {
        val key = "$repo:$branch:$path"
        fileCache[key]?.let { return it }
        val url = "$GIT_HOST/api/repos/${enc(repo)}/file?branch=${enc(branch)}&path=${enc(path)}"
        val file = withContext(Dispatchers.IO) { GitParsers.parseFile(fetchText(url)) }
        fileCache[key] = file
        return file
    }

    private suspend fun fetchText(url: String): String {
        val response = conditionalFetcher(url, null, null)
        if (response.notModified) throw IOException("Unexpected HTTP 304 for $url")
        return response.body
    }

    /** Hosts and endpoints this app talks to. */
    companion object {
        private const val TAG = "GitHostRepository"
        const val GIT_HOST = "https://git.maproj.org"
        const val FDROID_BASE = "https://static.maproj.org/fdroid/repo"
        const val DEV_WS_URL = "wss://api.maproj.org/dev/ws"
        const val DEV_REGISTER_URL = "https://api.maproj.org/dev/register"

        /** Default commits page size for the commits screen. */
        const val COMMITS_PAGE_SIZE = 30
    }
}

/** Production [GitHostRepository] fetch: pooled HTTP/2 [NetworkClient.execute] with conditional-GET validators. */
private suspend fun fetchViaNetwork(
    url: String,
    ifNoneMatch: String? = null,
    ifModifiedSince: String? = null,
): HostFetchResponse {
    val headers = mapOf("Accept" to "application/json", "User-Agent" to "MADeveloper/1.0")
    val response =
        NetworkClient.execute(
            url = url,
            headers = headers,
            ifNoneMatch = ifNoneMatch,
            ifModifiedSince = ifModifiedSince,
        )
    if (response.isNotModified) {
        return HostFetchResponse(
            notModified = true,
            etag = response.etag,
            lastModified = response.lastModified,
        )
    }
    if (!response.isSuccess) throw IOException("HTTP " + response.status + " for " + url)
    return HostFetchResponse(
        notModified = false,
        body = response.text,
        etag = response.etag,
        lastModified = response.lastModified,
    )
}

/** URL-encodes one path segment or query value. */
private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
