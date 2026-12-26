package com.vayunmathur.health.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.Route
import com.vayunmathur.health.data.HealthDatabase
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.RepeatUnit
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.health.ui.components.DosageTimingSection
import com.vayunmathur.health.ui.components.ReminderToggleSection
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.databases
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScheduleAndTodayPageTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setup() {
        synchronized(databases) {
            if (databases[HealthDatabase::class] == null) {
                databases[HealthDatabase::class] = Room
                    .inMemoryDatabaseBuilder(context, HealthDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            }
        }
        com.vayunmathur.health.data.HealthAPI.initLocal(context, HealthRepository.get(context))
        kotlinx.coroutines.runBlocking { HealthRepository.get(context).getLastRecord(com.vayunmathur.health.data.RecordType.Steps) }
    }

    private fun vm(): HealthViewModel = HealthViewModel(context, HealthRepository.get(context))

    @Test
    fun `reminder toggle shows only the toggle`() {
        var draft = MedicalViewModel.MedicationDraft(remindersEnabled = false)
        rule.setContent {
            ReminderToggleSection(draft = draft, onEdit = { draft = it(draft) })
        }
        rule.onNodeWithText("Remind me", substring = true).assertIsDisplayed()
        // Reminders are literally just a toggle: no end date, no schedule fields.
        rule.onNodeWithText("Until", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Times of day", substring = true).assertDoesNotExist()
    }

    @Test
    fun `dosage timing daily shows dose times and interval`() {
        var draft = MedicalViewModel.MedicationDraft(remindersEnabled = true, repeatUnit = RepeatUnit.Daily, interval = 2, times = listOf(8 * 3600))
        rule.setContent {
            DosageTimingSection(draft = draft, onEdit = { draft = it(draft) }, onPickTime = {})
        }
        rule.onNodeWithText("Times of day", substring = true).assertExists()
    }

    @Test
    fun `dosage timing weekly shows day toggles`() {
        var draft = MedicalViewModel.MedicationDraft(remindersEnabled = true, repeatUnit = RepeatUnit.Weekly, daysOfWeek = 0b0000011, times = listOf(9 * 3600, 21 * 3600))
        var pickedTime: Int? = null
        rule.setContent {
            DosageTimingSection(draft = draft, onEdit = { draft = it(draft) }, onPickTime = { pickedTime = it })
        }
        rule.onNodeWithText("On these days", substring = true).assertExists()
        assertEquals(null, pickedTime)
    }

    @Test
    fun `today page binding shows rings and navigates on sleep click`() {
        com.vayunmathur.health.data.HealthPrefs.setTodayShowAllMetrics(context, false)
        val backStack = NavBackStack<Route>(arrayOf(Route.Today))
        rule.setContent { TodayPage(backStack, vm()) }
        rule.onNodeWithText("Available").assertIsDisplayed()
        rule.onNodeWithText("All").performClick()
        rule.onNodeWithText("Last night").assertIsDisplayed()
        rule.onNodeWithText("Sleep").performClick()
        assertEquals(Route.SleepDetails, backStack.last())
        com.vayunmathur.health.data.HealthPrefs.setTodayShowAllMetrics(context, false)
    }

}
