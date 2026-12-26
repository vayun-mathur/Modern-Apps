package com.vayunmathur.contacts

import android.Manifest
import android.app.Application
import android.net.Uri
import android.provider.ContactsContract
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.contacts.data.FakeProviderPass2Test
import com.vayunmathur.contacts.data.SimProviderPass2Test
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.ui.finishImportVcfAfterSuccess
import com.vayunmathur.library.util.NavBackStack
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.setMain
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowContentResolver

/** W5: every Navigation entry rendered through the real NavGraph with a fake provider. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NavigationRoutesW5Test {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.WRITE_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE,
        )
        ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY, FakeProviderPass2Test.FakeContactsProvider()
        )
        ShadowContentResolver.registerProviderInternal("icc", SimProviderPass2Test.FakeIccProvider())
    }

    private fun render(route: Route?) {
        val vm = ContactViewModel(app)
        rule.setContent { Navigation(vm, initialRoute = route) }
        rule.waitForIdle()
        assertTrue(rule.onAllNodes(isRoot()).fetchSemanticsNodes().isNotEmpty(), "route $route should render")
    }

    @Test fun loadingRoute() = render(Route.Loading)
    @Test fun contactsListRoute() = render(Route.ContactsList)

    @Test
    fun tabSelectSwapsToGroupsTab() {
        val vm = ContactViewModel(app)
        rule.setContent { Navigation(vm, initialRoute = Route.ContactsList) }
        rule.waitForIdle()
        rule.onNodeWithText("Groups").performClick()
        rule.waitForIdle()
        // The Groups sibling destination renders its groups.
        rule.onNodeWithText("Family").assertIsDisplayed()
    }
    @Test fun settingsRoute() = render(Route.Settings)
    @Test fun groupsRoute() = render(Route.GroupsList(11L))
    @Test fun contactDetailRoute() = render(Route.ContactDetail(7L))
    @Test fun editContactRoute() = render(Route.EditContact(7L))
    @Test fun newContactRoute() = render(Route.EditContact(null))
    @Test fun insertOrEditRoute() = render(Route.InsertOrEditContact())
    @Test fun cropPhotoRoute() = render(Route.CropPhoto("file:///tmp/none.jpg"))
    @Test fun importVcfRoute() = render(Route.ImportVcf(emptyList()))

    @Test
    fun finishImportVcfAfterSuccess_preservesNonEmptyBackStack() {
        val rootImport = NavBackStack<Route>(arrayOf(Route.ImportVcf(listOf("content://test/a.vcf"))))
        finishImportVcfAfterSuccess(rootImport)
        assertEquals(listOf<Route>(Route.ContactsList), rootImport.backStack)

        val stackedImport =
            NavBackStack<Route>(arrayOf(Route.Settings, Route.ImportVcf(listOf("content://test/a.vcf"))))
        finishImportVcfAfterSuccess(stackedImport)
        assertEquals(listOf<Route>(Route.Settings), stackedImport.backStack)
    }

    @Test
    fun importVcfColdLaunch_saveLandsOnContactsListAndClearsImportUris() {
        val vcf =
            File(app.cacheDir, "nav-cold-import.vcf").apply {
                writeText(
                    "BEGIN:VCARD\r\nVERSION:3.0\r\nN:Cold;Vcf;;;\r\nFN:Vcf Cold\r\n" +
                        "TEL;TYPE=CELL:5550199911\r\nEND:VCARD\r\n",
                )
            }
        try {
            val vm = ContactViewModel(app)
            var cleared = false
            rule.setContent {
                Navigation(
                    viewModel = vm,
                    initialRoute = Route.ImportVcf(listOf(Uri.fromFile(vcf).toString())),
                    onImportClear = { cleared = true },
                )
            }
            rule.waitUntil(10_000) {
                rule.onAllNodesWithText("Vcf Cold", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithContentDescription("Save").performClick()
            rule.waitUntil(10_000) {
                rule.onAllNodesWithText("Contacts").fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText("Contacts").assertIsDisplayed()
            assertTrue(cleared, "leaving ImportVcf must invoke onImportClear")
        } finally {
            vcf.delete()
        }
    }

    @Test
    fun importVcfColdLaunch_navigateBackCallsOnExitWithoutEmptyingStack() {
        val vm = ContactViewModel(app)
        var exited = false
        rule.setContent {
            Navigation(
                viewModel = vm,
                initialRoute = Route.ImportVcf(emptyList()),
                onExit = { exited = true },
            )
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()
        assertTrue(exited, "back from cold-launched ImportVcf must invoke onExit without crashing")
    }
}
