package com.vayunmathur.appstore.data.installer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.domain.UnarchiveRequest
import com.vayunmathur.appstore.platform.AppArchiving
import kotlin.test.Test
import kotlin.test.assertFalse
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The unarchive receivers against Robolectric's PackageManager.
 *
 * Robolectric has no archived-package shadow state and no real
 * PackageInstaller unarchive session, so what is pinned here is the
 * safety surface that must hold on every device: malformed or foreign
 * requests are dropped without crashing, and every API-35 call is gated
 * off below API 35. The full restore (archive a real app, tap it, watch
 * it reinstall with data) needs an API 35+ device/emulator and is not
 * claimed by this test.
 */
@RunWith(RobolectricTestRunner::class)
class UnarchiveReceiverTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun unarchiveIntent(
        pkg: String? = "com.example.app",
        id: Int = 3,
        action: String? = UnarchiveRequest.ACTION_UNARCHIVE_PACKAGE,
    ) = Intent(action).apply {
        if (pkg != null) putExtra(UnarchiveRequest.EXTRA_PACKAGE_NAME, pkg)
        putExtra(UnarchiveRequest.EXTRA_UNARCHIVE_ID, id)
    }

    @Test
    fun `a foreign or unarchived package request is handled without crashing`() {
        // Robolectric reports no archived package and no installer record
        // naming this store, so the provenance guard must reject the
        // request; reporting the generic error is best-effort and gated.
        UnarchiveReceiver().onReceive(context, unarchiveIntent())
    }

    @Test
    fun `malformed broadcasts are ignored`() {
        UnarchiveReceiver().onReceive(context, unarchiveIntent(action = Intent.ACTION_PACKAGE_REMOVED))
        UnarchiveReceiver().onReceive(context, unarchiveIntent(pkg = null))
        UnarchiveReceiver().onReceive(context, unarchiveIntent(id = -1))
        UnarchiveReceiver().onReceive(context, Intent())
    }

    @Test
    fun `status receiver ignores an ok verdict and a missing follow-up`() {
        val ok = Intent(UnarchiveStatusReceiver.ACTION_UNARCHIVE_STATUS).apply {
            putExtra(PackageInstaller.EXTRA_UNARCHIVE_STATUS, PackageInstaller.UNARCHIVAL_OK)
            putExtra(UnarchiveStatusReceiver.EXTRA_PACKAGE_NAME, "com.example.app")
        }
        UnarchiveStatusReceiver().onReceive(context, ok)
        val failedNoFollowUp = Intent(UnarchiveStatusReceiver.ACTION_UNARCHIVE_STATUS).apply {
            putExtra(
                PackageInstaller.EXTRA_UNARCHIVE_STATUS,
                PackageInstaller.UNARCHIVAL_ERROR_NO_CONNECTIVITY,
            )
        }
        UnarchiveStatusReceiver().onReceive(context, failedNoFollowUp)
    }

    @Test
    @Config(sdk = [34])
    fun `archiving is unsupported below api 35`() {
        assertFalse(AppArchiving.isSupported())
        // Every entry point is an inert no-op there: no API-35 member is
        // touched, so nothing throws on the older android-all runtime.
        assertFalse(AppArchiving.isArchived(context, "com.example.app"))
        assertFalse(AppArchiving.requestUnarchive(context, "com.example.app"))
        assertFalse(AppArchiving.requestArchive(context, "com.example.app"))
        UnarchiveReceiver().onReceive(context, unarchiveIntent())
    }
}
