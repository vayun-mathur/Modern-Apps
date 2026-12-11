package com.vayunmathur.news.domain

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class DateParsingTest {
    @Test fun dateOnlyIsoParsesAsMidnightUtc() {
        // Sitemap <lastmod> values are W3C Datetime, which permits the
        // date-only form YYYY-MM-DD (used by plain urlsets).
        val parsed = DateParsing.parseMillis("2026-11-22")
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-11-22T00:00:00Z").toEpochMilli(), parsed)
    }

    @Test fun offsetLessIsoDateTimeParsesAsUtc() {
        val parsed = DateParsing.parseMillis("2026-11-22T09:30:00")
        assertNotNull(parsed)
        assertEquals(Instant.parse("2026-11-22T09:30:00Z").toEpochMilli(), parsed)
    }

    @Test fun sitemapArticleWithDateOnlyLastmodKeepsItsDate() {
        val xml =
            """
            <urlset>
              <url><loc>https://example.com/dated</loc><lastmod>2026-11-22</lastmod></url>
            </urlset>
            """.trimIndent()
        val parsed = SitemapParser.parse(xml, "ex")
        assertEquals(1, parsed.articles.size)
        assertEquals(
            Instant.parse("2026-11-22T00:00:00Z").toEpochMilli(),
            parsed.articles[0].publishedAtMillis,
        )
    }

    @Test fun existingFormatsStillParse() {
        assertEquals(
            Instant.parse("2026-11-22T09:30:00Z").toEpochMilli(),
            DateParsing.parseMillis("2026-11-22T09:30:00Z"),
        )
        assertEquals(
            Instant.parse("2026-11-22T09:30:00Z").toEpochMilli(),
            DateParsing.parseMillis("2026-11-22 09:30:00"),
        )
        assertEquals(null, DateParsing.parseMillis("not a date"))
        assertEquals(null, DateParsing.parseMillis(""))
        assertEquals(null, DateParsing.parseMillis(null))
    }
}
