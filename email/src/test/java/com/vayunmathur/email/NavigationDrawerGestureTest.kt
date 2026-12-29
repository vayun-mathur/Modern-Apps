package com.vayunmathur.email

import com.vayunmathur.email.ui.isDrawerGestureEnabled
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NavigationDrawerGestureTest {
    @Test
    fun `closed drawer allows swipe gestures only on MessageList`() {
        assertTrue(isDrawerGestureEnabled(isDrawerOpen = false, currentRoute = Route.MessageList))

        val nonRootRoutes: List<Route?> =
            listOf(
                null,
                Route.Loading,
                Route.MessageThread(accountEmail = "user@example.com", threadId = "t-1"),
                Route.Composer(),
                Route.Settings,
                Route.Drafts,
                Route.Outbox,
                Route.AddAccount,
                Route.AddAccountForm(providerId = "custom"),
                Route.EmlViewer(uriString = "content://example/msg.eml"),
                Route.UnsubscribeDialog(kind = "open-web", target = "https://example.com/unsub"),
                Route.MessageDetailsDialog(
                    accountEmail = "user@example.com",
                    senderName = "Alice",
                    senderEmail = "alice@example.com",
                    date = "2026-12-12 10:00",
                    folderName = "INBOX",
                    toEmail = "user@example.com",
                ),
            )
        for (route in nonRootRoutes) {
            assertFalse(
                isDrawerGestureEnabled(isDrawerOpen = false, currentRoute = route),
                "expected drawer gestures disabled when closed on $route",
            )
        }
    }

    @Test
    fun `open drawer keeps swipe gestures enabled on every route so it can be dragged shut`() {
        val allRoutes: List<Route?> =
            listOf(
                null,
                Route.Loading,
                Route.MessageList,
                Route.MessageThread(accountEmail = "user@example.com", threadId = "t-1"),
                Route.Composer(),
                Route.Settings,
                Route.Drafts,
                Route.Outbox,
                Route.AddAccount,
                Route.AddAccountForm(providerId = "custom"),
                Route.EmlViewer(uriString = "content://example/msg.eml"),
                Route.UnsubscribeDialog(kind = "open-web", target = "https://example.com/unsub"),
                Route.MessageDetailsDialog(
                    accountEmail = "user@example.com",
                    senderName = "Alice",
                    senderEmail = "alice@example.com",
                    date = "2026-12-12 10:00",
                    folderName = "INBOX",
                    toEmail = "user@example.com",
                ),
            )
        for (route in allRoutes) {
            assertTrue(
                isDrawerGestureEnabled(isDrawerOpen = true, currentRoute = route),
                "expected drawer gestures enabled when open on $route",
            )
        }
    }
}
