package com.vayunmathur.networklocation

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.networklocation.platform.NetworkLocationViewModel
import com.vayunmathur.networklocation.platform.OfflineDatabases
import com.vayunmathur.networklocation.service.NetworkLocationService
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ServicesAndNavigationTest {
    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun clearDbs() {
        for (n in listOf(OfflineDatabases.GEOCODER, OfflineDatabases.WIFI, OfflineDatabases.CELL)) {
            OfflineDatabases.file(context, n).delete()
        }
    }

    private fun installAllDbs() {
        writeGeocoderDb(OfflineDatabases.file(context, OfflineDatabases.GEOCODER))
        OfflineDatabases.file(context, OfflineDatabases.WIFI).writeBytes(byteArrayOf(1))
        OfflineDatabases.file(context, OfflineDatabases.CELL).writeBytes(byteArrayOf(1))
    }

    @Test
    fun `network location service validates bind intent and destroys cleanly`() {
        val service = NetworkLocationService()
        assertNull(service.onBind(null), "no provider exists until onCreate runs")
        assertNull(
            service.onBind(android.content.Intent("com.example.WRONG_ACTION")),
            "unexpected bind action must be rejected",
        )
        service.onDestroy()
    }

    @Test
    fun `navigation starts on setup while databases are missing`() {
        clearDbs()
        val viewModel = NetworkLocationViewModel(context as Application)
        rule.setContent { Navigation(viewModel) }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Offline databases").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(viewModel.hasLoaded.value)
        assertFalse(viewModel.allDatabasesPresent.value)
        rule.onNodeWithText("Offline databases").assertIsDisplayed()
        rule.onNodeWithText("Download offline databases").assertExists()
    }

    @Test
    fun `navigation starts on status once databases are installed`() {
        installAllDbs()
        val viewModel = NetworkLocationViewModel(context as Application)
        rule.setContent { Navigation(viewModel) }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Offline databases").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(viewModel.hasLoaded.value)
        assertTrue(viewModel.allDatabasesPresent.value)
        rule.onNodeWithText("Offline databases").assertIsDisplayed()
        rule.onNodeWithText("All databases installed.").assertIsDisplayed()
    }

    @Test
    fun `main activity creates its content`() {
        clearDbs()
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()
        org.junit.Assert.assertEquals(
            "com.vayunmathur.networklocation.MainActivity",
            activity.javaClass.name,
        )
        controller.destroy()
    }
}
