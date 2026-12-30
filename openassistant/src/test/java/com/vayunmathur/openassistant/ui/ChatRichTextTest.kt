package com.vayunmathur.openassistant.ui

import android.app.Application
import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.openassistant.data.Message
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ChatRichTextTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test fun doubleBracketCitationKeepsBracketsAndFiresClickCallback() {
        val opened = mutableListOf<String>()
        val annotated =
            buildRichChatText(
                text = "Bitcoin is **$92,450** *today* [[1]](https://coinmarketcap.com/currencies/bitcoin/).",
                linkColor = Color.Blue,
                citationBackground = Color.Cyan,
                onOpenUrl = { opened += it },
            )
        assertTrue(annotated.text.contains("[1]"), annotated.text)
        assertFalse(annotated.text.contains("coinmarketcap.com"), annotated.text)

        val links = annotated.getLinkAnnotations(0, annotated.length)
        assertEquals(1, links.size)
        val range = links.single()
        assertEquals("[1]", annotated.text.substring(range.start, range.end))
        val clickable = range.item as LinkAnnotation.Clickable
        clickable.linkInteractionListener?.onClick(clickable)
        assertEquals(listOf("https://coinmarketcap.com/currencies/bitcoin/"), opened)

        // Surrounding bold and italic styles remain intact after placeholder expansion.
        assertTrue(annotated.spanStyles.any { it.item.fontWeight == FontWeight.Bold })
        assertTrue(annotated.spanStyles.any { it.item.fontStyle == FontStyle.Italic })
    }

    @Test fun standardAndNumericMarkdownLinksAreClickable() {
        val opened = mutableListOf<String>()
        val annotated =
            buildRichChatText(
                text = "Check [CoinMarketCap](https://coinmarketcap.com/) or [2](https://coinbase.com/price/bitcoin).",
                linkColor = Color.Blue,
                onOpenUrl = { opened += it },
            )
        val links = annotated.getLinkAnnotations(0, annotated.length)
        assertEquals(2, links.size)
        assertEquals("CoinMarketCap", annotated.text.substring(links[0].start, links[0].end))
        assertEquals("2", annotated.text.substring(links[1].start, links[1].end))
        links.forEach { range ->
            val clickable = range.item as LinkAnnotation.Clickable
            clickable.linkInteractionListener?.onClick(clickable)
        }
        assertEquals(
            listOf("https://coinmarketcap.com/", "https://coinbase.com/price/bitcoin"),
            opened,
        )
    }

    @Test fun disallowedSchemesProduceNoLinks() {
        val opened = mutableListOf<String>()
        val annotated =
            buildRichChatText(
                text = "No [js](javascript:alert(1)) or [[1]](file:///etc/passwd).",
                linkColor = Color.Blue,
                onOpenUrl = { opened += it },
            )
        assertTrue(annotated.getLinkAnnotations(0, annotated.length).isEmpty())
        assertTrue(annotated.text.contains("js") && annotated.text.contains("[1]"), annotated.text)
        assertFalse(annotated.text.contains("javascript:"), annotated.text)
        assertFalse(annotated.text.contains("file:///"), annotated.text)
        assertTrue(opened.isEmpty())
    }

    @Test fun openWebLinkLaunchesViewIntentWithNewTaskAndBlocksNonWeb() {
        Shadows.shadowOf(app).clearNextStartedActivities()
        openWebLink(app, "javascript:alert(1)", "Couldn't open link")
        openWebLink(app, "file:///etc/passwd", "Couldn't open link")
        assertEquals(null, Shadows.shadowOf(app).nextStartedActivity)

        openWebLink(app, "https://coinmarketcap.com/currencies/bitcoin/", "Couldn't open link")
        val started = Shadows.shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started?.action)
        assertEquals("https://coinmarketcap.com/currencies/bitcoin/", started?.dataString)
        assertTrue((started?.flags ?: 0) and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun chatBubbleRendersInlineCitationWithoutLeakingUrl() {
        rule.setContent {
            DynamicTheme {
                ChatBubble(
                    Message(
                        1L,
                        "Bitcoin is $92,450 [[1]](https://coinmarketcap.com/currencies/bitcoin/).",
                        "assistant",
                        id = 51L,
                    ),
                )
            }
        }
        rule.onNodeWithText("[1]", substring = true).assertIsDisplayed()
        rule.onNodeWithText("coinmarketcap.com", substring = true).assertDoesNotExist()
    }
}
