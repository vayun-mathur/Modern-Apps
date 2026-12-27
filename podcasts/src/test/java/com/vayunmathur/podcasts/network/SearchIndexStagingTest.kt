package com.vayunmathur.podcasts.network

import com.vayunmathur.podcasts.domain.SearchArchiveManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SearchIndexStagingTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun decodesSearchArchiveManifestContract() {
        val raw =
            """
            {
              "version": "20261227",
              "url": "https://static.maproj.org/podcasts/v1/podcasts_search.db.gz",
              "sha256": "741d29b82134485ce721fb357bc590aeef877b07eb1d795a34ed52597fa66aa2",
              "size_bytes": 361612182,
              "feed_count": 853813
            }
            """.trimIndent()
        val manifest = json.decodeFromString(SearchArchiveManifest.serializer(), raw)
        assertEquals("20261227", manifest.version)
        assertEquals("https://static.maproj.org/podcasts/v1/podcasts_search.db.gz", manifest.url)
        assertEquals(361_612_182L, manifest.sizeBytes)
        assertEquals(853_813L, manifest.feedCount)
    }

    @Test
    fun enforcesStrictFirstPartyStaticHostPinning() {
        val ok =
            SearchIndexStaging.requireStaticFirstPartyHttps(
                "https://static.maproj.org/podcasts/v1/podcasts_search.db.gz",
                "static.maproj.org",
            )
        assertEquals("https://static.maproj.org/podcasts/v1/podcasts_search.db.gz", ok)

        assertFailsWith<IOException> {
            SearchIndexStaging.requireStaticFirstPartyHttps(
                "http://static.maproj.org/podcasts/v1/podcasts_search.db.gz",
                "static.maproj.org",
            )
        }
        assertFailsWith<IOException> {
            SearchIndexStaging.requireStaticFirstPartyHttps(
                "https://api.podcastindex.org/search",
                "static.maproj.org",
            )
        }
        assertFailsWith<IOException> {
            SearchIndexStaging.requireStaticFirstPartyHttps(
                "https://itunes.apple.com/search",
                "static.maproj.org",
            )
        }
    }

    @Test
    fun verifiesSha256GunzipsAndAtomicallySwapsFile() =
        runTest {
            val dir =
                File(System.getProperty("java.io.tmpdir"), "podcasts-staging-test").apply {
                    deleteRecursively()
                    mkdirs()
                }
            try {
                val payload = "SQLite format 3\u0000podcasts-offline-index-test-bytes".encodeToByteArray()
                val gzBytes =
                    ByteArrayOutputStream().use { bos ->
                        GZIPOutputStream(bos).use { it.write(payload) }
                        bos.toByteArray()
                    }
                val rawPart = File(dir, "podcasts_search.db.download.part").apply { writeBytes(gzBytes) }
                val finalPart = File(dir, "podcasts_search.db.part")
                val dest = File(dir, "podcasts_search.db")

                val digest = MessageDigest.getInstance("SHA-256").digest(gzBytes)
                val hex = digest.joinToString("") { "%02x".format(it) }
                SearchIndexStaging.verifySha256(digest, hex)
                assertFailsWith<IOException> {
                    SearchIndexStaging.verifySha256(digest, "deadbeef")
                }

                SearchIndexStaging.prepareSqliteFile(rawPart, finalPart, Dispatchers.IO)
                SearchIndexStaging.replaceAtomically(finalPart, dest)
                assertContentEquals(payload, dest.readBytes())
            } finally {
                dir.deleteRecursively()
            }
        }
}
