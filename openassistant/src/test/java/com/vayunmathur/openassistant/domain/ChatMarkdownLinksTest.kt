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
}
