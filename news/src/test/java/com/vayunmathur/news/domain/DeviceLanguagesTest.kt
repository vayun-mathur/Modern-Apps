package com.vayunmathur.news.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceLanguagesTest {
    @Test
    fun primaryLanguagesExtractsAndNormalises() {
        assertEquals(
            setOf("en", "es", "he", "pt"),
            DeviceLanguages.primaryLanguages(listOf("en-US", "es_419", "iw", "pt-BR", "en-GB", "")),
        )
    }

    @Test
    fun allowsMatchesPrimarySubtagOnly() {
        val allowed = setOf("en", "de")
        assertTrue(DeviceLanguages.allows("en-GB", allowed))
        assertTrue(DeviceLanguages.allows("de", allowed))
        assertFalse(DeviceLanguages.allows("fr-FR", allowed))
        // Unknown language and an empty allowlist never hide a story.
        assertTrue(DeviceLanguages.allows(null, allowed))
        assertTrue(DeviceLanguages.allows("fr", emptySet()))
    }

    @Test
    fun storyMatchesWhenAnyMemberLanguageIsAllowed() {
        val story =
            StoryGrouping
                .group(
                    listOf(
                        FeedArticle(
                            "https://a.example/1",
                            "bbc",
                            "English story headline",
                            1L,
                            language = "en",
                            serverStoryId = "s-1",
                        ),
                        FeedArticle(
                            "https://a.example/2",
                            "dw",
                            "Deutsche Schlagzeile hier",
                            2L,
                            language = "de",
                            serverStoryId = "s-1",
                        ),
                    ),
                ).single()
        assertTrue(story.matchesLanguages(setOf("de")))
        assertFalse(story.matchesLanguages(setOf("fr")))
        assertTrue(story.matchesLanguages(emptySet()))
    }
}
