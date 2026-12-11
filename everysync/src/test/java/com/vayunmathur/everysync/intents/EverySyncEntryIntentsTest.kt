package com.vayunmathur.everysync.intents

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.everysync.sync.RelayBlobStore
import com.vayunmathur.everysync.sync.SnapshotStore
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class EverySyncEntryIntentsTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun parseJoinLinkIntentAcceptsValidDeepLinks() {
        val intent = Intent(
            Intent.ACTION_VIEW,
            "everysync://join/vault-123?owner=device_abc&type=notes".toUri(),
        )
        assertEquals(
            EverySyncEntryIntents.JoinLinkRequest("vault-123", "device_abc", "notes"),
            EverySyncEntryIntents.parseJoinLinkIntent(intent),
        )

        val noType = Intent(
            Intent.ACTION_VIEW,
            "everysync://join/vault-456?owner=device_xyz".toUri(),
        )
        assertEquals(
            EverySyncEntryIntents.JoinLinkRequest("vault-456", "device_xyz", ""),
            EverySyncEntryIntents.parseJoinLinkIntent(noType),
        )
    }

    @Test
    fun parseJoinLinkIntentRejectsUntrustedActionsPathsAndIds() {
        val wrongAction = Intent(
            Intent.ACTION_SEND,
            "everysync://join/vault-1?owner=dev-1&type=notes".toUri(),
        )
        assertNull(EverySyncEntryIntents.parseJoinLinkIntent(wrongAction))

        val multiSegment = Intent(
            Intent.ACTION_VIEW,
            "everysync://join/a/b?owner=dev-1&type=notes".toUri(),
        )
        assertNull(EverySyncEntryIntents.parseJoinLinkIntent(multiSegment))

        val traversal = Intent(
            Intent.ACTION_VIEW,
            "everysync://join/..?owner=dev-1&type=notes".toUri(),
        )
        assertNull(EverySyncEntryIntents.parseJoinLinkIntent(traversal))

        val colonInjection = Intent(
            Intent.ACTION_VIEW,
            "everysync://join/vault:other?owner=dev-1&type=notes".toUri(),
        )
        assertNull(EverySyncEntryIntents.parseJoinLinkIntent(colonInjection))

        val unknownType = Intent(
            Intent.ACTION_VIEW,
            "everysync://join/vault-1?owner=dev-1&type=invalid_type".toUri(),
        )
        assertNull(EverySyncEntryIntents.parseJoinLinkIntent(unknownType))

        val oversized = "a".repeat(200)
        assertNull(
            EverySyncEntryIntents.parseJoinLinkParts("everysync", "join", oversized, "dev-1", "notes"),
        )
    }

    @Test
    fun parseBootBroadcastValidatesKnownActionsOnly() {
        assertEquals(
            EverySyncEntryIntents.BootAction.BOOT_COMPLETED,
            EverySyncEntryIntents.parseBootBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED)),
        )
        assertEquals(
            EverySyncEntryIntents.BootAction.PACKAGE_REPLACED,
            EverySyncEntryIntents.parseBootBroadcast(Intent(Intent.ACTION_MY_PACKAGE_REPLACED)),
        )
        assertNull(EverySyncEntryIntents.parseBootBroadcast(Intent("com.example.SPOOFED")))
        assertNull(EverySyncEntryIntents.parseBootBroadcast(null))
    }

    @Test
    fun unsafeVaultIdsCannotReachBlobOrSnapshotStorage() = runBlocking {
        assertFalse(EverySyncEntryIntents.isSafeId("../escape"))
        assertFalse(EverySyncEntryIntents.isSafeId(".."))
        assertFalse(EverySyncEntryIntents.isSafeId("a/b"))
        assertFalse(EverySyncEntryIntents.isSafeId("vault:inject"))
        assertTrue(EverySyncEntryIntents.isSafeId("550e8400-e29b-41d4-a716-446655440000"))

        RelayBlobStore.writeLocal(ctx, "../escape", "img.png", byteArrayOf(1, 2, 3))
        assertNull(RelayBlobStore.readLocal(ctx, "../escape", "img.png"))
        assertFalse(SnapshotStore.snapshotVault(ctx, "../escape", "notes", 1_700_000_000_000L))
        assertNull(
            SnapshotStore.restore(
                ctx,
                SnapshotStore.SnapshotMeta("../escape", "notes", 1_700_000_000_000L, 1),
            ),
        )
    }
}
