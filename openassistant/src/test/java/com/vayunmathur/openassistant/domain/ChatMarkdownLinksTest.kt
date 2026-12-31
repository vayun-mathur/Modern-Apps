package com.vayunmathur.openassistant.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatMarkdownLinksTest {
    @Test fun extractsDoubleBracketCitationsKeepingBrackets() {
        val input = "Bitcoin is $92,450 [[1]](https://coinmarketcap.com/currencies/bitcoin/) today."
        val extracted = ChatMarkdownLinks.extract(input)
        assertEquals(1, extracted.links.size)
        val link = extracted.links.single()
        assertEquals("[1]", link.label)
        assertEquals("https://coinmarketcap.com/currencies/bitcoin/", link.url)
        assertTrue(link.isCitation)
        assertEquals(
            "Bitcoin is $92,450 ${ChatMarkdownLinks.PLACEHOLDER_START}0${ChatMarkdownLinks.PLACEHOLDER_END} today.",
            extracted.placeholderText,
        )
    }

    @Test fun extractsStandardAndNumericMarkdownLinks() {
        val input = "See [CoinMarketCap](https://coinmarketcap.com/currencies/bitcoin/) and [1](http://example.com/a)."
        val extracted = ChatMarkdownLinks.extract(input)
        assertEquals(
            listOf(
                ExtractedMarkdownLink("CoinMarketCap", "https://coinmarketcap.com/currencies/bitcoin/", false),
                ExtractedMarkdownLink("1", "http://example.com/a", false),
            ),
            extracted.links,
        )
    }

    @Test fun toleratesOptionalSingleSpaceBeforeCitationUrlOnlyForWebUrls() {
        val spaced = "Price is $92,450 [[2]] (https://www.coinbase.com/price/bitcoin)."
        val extracted = ChatMarkdownLinks.extract(spaced)
        assertEquals(
            listOf(ExtractedMarkdownLink("[2]", "https://www.coinbase.com/price/bitcoin", true)),
            extracted.links,
        )

        val prose = "See [[note]] (below) for details."
        val untouched = ChatMarkdownLinks.extract(prose)
        assertTrue(untouched.links.isEmpty())
        assertEquals(prose, untouched.placeholderText)
    }

    @Test fun handlesBalancedParenthesesInUrls() {
        val input = "Read [[1]](https://en.wikipedia.org/wiki/Bitcoin_(disambiguation)) here."
        val extracted = ChatMarkdownLinks.extract(input)
        assertEquals(
            listOf(
                ExtractedMarkdownLink(
                    "[1]",
                    "https://en.wikipedia.org/wiki/Bitcoin_(disambiguation)",
                    true,
                ),
            ),
            extracted.links,
        )
    }

    @Test fun rejectsNonWebSchemesAndFlattensToPlainLabel() {
        val input =
            "Bad [click](javascript:alert(1)), [[1]](file:///etc/passwd), " +
                "[data](data:text/html,hi), and [ftp](ftp://example.com/x)."
        val extracted = ChatMarkdownLinks.extract(input)
        assertTrue(extracted.links.isEmpty())
        assertEquals("Bad click, [1], data, and ftp.", extracted.placeholderText)
    }

    @Test fun skipsCodeBlocksAndInlineCode() {
        val input =
            "Inline `[[1]](https://example.com)` and:\n```kotlin\nval x = \"[a](https://example.com)\"\n```\n" +
                "Live [[1]](https://example.com/live)."
        val extracted = ChatMarkdownLinks.extract(input)
        assertEquals(1, extracted.links.size)
        assertEquals("https://example.com/live", extracted.links.single().url)
        assertTrue(extracted.placeholderText.contains("`[[1]](https://example.com)`"))
        assertTrue(extracted.placeholderText.contains("\"[a](https://example.com)\""))
    }

    @Test fun preservesFormattingAroundLinksAndIgnoresPlainCitations() {
        val input = "**Bitcoin** is *$92,450* [[1]](https://coinmarketcap.com/) and plain [5] stays plain."
        val extracted = ChatMarkdownLinks.extract(input)
        assertEquals(1, extracted.links.size)
        assertTrue(extracted.placeholderText.startsWith("**Bitcoin** is *$92,450* "))
        assertTrue(extracted.placeholderText.endsWith(" and plain [5] stays plain."))
    }

    @Test fun urlPolicyAcceptsOnlyHttpAndHttpsWithHost() {
        assertTrue(ChatMarkdownLinks.isAllowedWebUrl("https://coinmarketcap.com/currencies/bitcoin/"))
        assertTrue(ChatMarkdownLinks.isAllowedWebUrl("HTTP://example.com"))
        assertFalse(ChatMarkdownLinks.isAllowedWebUrl("javascript:alert(1)"))
        assertFalse(ChatMarkdownLinks.isAllowedWebUrl("file:///etc/passwd"))
        assertFalse(ChatMarkdownLinks.isAllowedWebUrl("https://"))
        assertFalse(ChatMarkdownLinks.isAllowedWebUrl("https://example.com/has space"))
        assertFalse(ChatMarkdownLinks.isAllowedWebUrl(""))
    }

    @Test fun carTtsStripsDoubleBracketCitationLinks() {
        val spoken =
            formatForCarTts(
                "Bitcoin is trading at **$92,450** [[1]](https://coinmarketcap.com/currencies/bitcoin/).",
            )
        assertEquals("Bitcoin is trading at $92,450.", spoken)
    }

    @Test fun resolvesModelAuthoredSourceCitationsAndKeepsPlainBracketsUntouched() {
        val urls =
            mapOf(
                1 to "https://coinpedia.org/crypto-live-news/why-is-bitcoin-price-going-up-today/",
                2 to "https://en.wikipedia.org/wiki/History%20of%20the%20World%20Wide%20Web",
            )
        val input =
            "Bitcoin rose to $51,189 [[1]](source:1), see [Wikipedia](source:2) and [[2]] (SOURCE:2). " +
                "Plain [1] and [[2]] stay plain, and [Direct](https://example.com/ok) stays untouched."
        val resolved = ChatMarkdownLinks.resolveSourceCitations(input, urls)
        assertEquals(
            "Bitcoin rose to $51,189 " +
                "[[1]](https://coinpedia.org/crypto-live-news/why-is-bitcoin-price-going-up-today/), " +
                "see [Wikipedia](https://en.wikipedia.org/wiki/History%20of%20the%20World%20Wide%20Web) " +
                "and [[2]](https://en.wikipedia.org/wiki/History%20of%20the%20World%20Wide%20Web). " +
                "Plain [1] and [[2]] stay plain, and [Direct](https://example.com/ok) stays untouched.",
            resolved,
        )
        val extracted = ChatMarkdownLinks.extract(resolved)
        assertEquals(4, extracted.links.size)
        assertEquals(
            ExtractedMarkdownLink(
                "[1]",
                "https://coinpedia.org/crypto-live-news/why-is-bitcoin-price-going-up-today/",
                true,
            ),
            extracted.links[0],
        )
        assertEquals(
            ExtractedMarkdownLink(
                "Wikipedia",
                "https://en.wikipedia.org/wiki/History%20of%20the%20World%20Wide%20Web",
                false,
            ),
            extracted.links[1],
        )
        assertEquals(
            ExtractedMarkdownLink(
                "[2]",
                "https://en.wikipedia.org/wiki/History%20of%20the%20World%20Wide%20Web",
                true,
            ),
            extracted.links[2],
        )
    }

    @Test fun flattensOutOfRangeInvalidAndUnsafeSourceTargetsAndSkipsCode() {
        val urls =
            mapOf(
                1 to "https://example.com/good",
                2 to "javascript:alert(1)",
            )
        val input =
            "Good [[1]](source:1), missing [[99]](source:99), bad [Name](source:0), " +
                "non-numeric [[3]](source:abc), unsafe [[2]](source:2), " +
                "inline `[[1]](source:1)` and:\n```\n[[1]](source:1)\n```"
        val resolved = ChatMarkdownLinks.resolveSourceCitations(input, urls)
        assertEquals(
            "Good [[1]](https://example.com/good), missing [99], bad Name, " +
                "non-numeric [3], unsafe [2], " +
                "inline `[[1]](source:1)` and:\n```\n[[1]](source:1)\n```",
            resolved,
        )
    }
}
