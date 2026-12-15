package com.vayunmathur.contacts.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.wear.compose.material.MaterialTheme
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.contacts.data.WearSnapshot
import com.vayunmathur.contacts.platform.WearDeviceCapabilities
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.wearlink.contacts.WearContact

/** Round watch, 454x454px class (227dp at 320dpi). */
private const val ROUND = "spec:width=227dp,height=227dp,dpi=320"

private val fixtureContacts = listOf(
    WearContact(id = 1, name = "Ana Sol", phones = listOf("+1 555 0101"), emails = listOf("ana@example.com"), isFavorite = true),
    WearContact(id = 2, name = "Ben Carter", phones = listOf("+1 555 0102")),
    WearContact(id = 3, name = "Clara Diaz", phones = listOf("+1 555 0103"), emails = listOf("clara@example.com")),
)

/**
 * Store listing images for the watch experience of `:contacts` — every
 * top-level screen (list, detail). Both screens are already stateless, so
 * no Content extraction was needed.
 * `./gradlew :contacts:metadata` copies renders into `metadata_data/photos/contacts/wear/`.
 */
class WearMetadataPreviews {

    @PreviewTest
    @Preview(name = "1-list-round", device = ROUND, group = "wear")
    @Composable
    fun Preview1ListRound() {
        RoundPreview {
            WearContactListScreen(
                snapshot = WearSnapshot(contacts = fixtureContacts),
                query = "",
                onQueryChange = {},
                onContactClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-detail-round", device = ROUND, group = "wear")
    @Composable
    fun Preview2DetailRound() {
        RoundPreview {
            WearContactDetailScreen(
                contact = fixtureContacts[0],
                capabilities = WearDeviceCapabilities(hasTelephony = true, hasDialer = true, hasSmsHandler = true, hasEmailHandler = true, phoneReachable = true),
            )
        }
    }
}

/** Round-watch framing: clip Layoutlib's rectangular canvas to the watch shape. */
@Composable
private fun RoundPreview(content: @Composable () -> Unit) {
    PreviewStringCapture {
        MaterialTheme {
            Box(Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colors.background)) { content() }
        }
    }
}
