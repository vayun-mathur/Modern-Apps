package com.vayunmathur.news.domain

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Load-cost guard for the bundled catalog asset: decompressing
 * `/source_catalog.tsv.br` stays cheap at the current catalog size.
 */
@RunWith(RobolectricTestRunner::class)
class SourceCatalogLoadTest {
    @Test fun catalogLoadStaysCheapAtCurrentSize() {
        // The lazy catalog may already be warm in this JVM fork, so the
        // measured cost is the asset's full Brotli decompression (the
        // runtime's dominant load cost at this size) done explicitly.
        val start = System.nanoTime()
        val bytes =
            SourceCatalog::class.java
                .getResourceAsStream("/source_catalog.tsv.br")!!
                .let {
                    org.brotli.dec
                        .BrotliInputStream(it)
                        .readAllBytes()
                }
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        println("SourceCatalog asset: ${bytes.size} bytes decompressed in ${elapsedMs}ms")
        assertEquals(11378, SourceCatalog.sources.size)
        assertTrue(elapsedMs < 5_000, "decompression took ${elapsedMs}ms")
    }
}
