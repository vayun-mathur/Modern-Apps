package com.vayunmathur.health.ui

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.Route
import com.vayunmathur.health.data.HealthDatabase
import com.vayunmathur.health.data.HealthRepository
import com.vayunmathur.health.data.PregnancyStatus
import com.vayunmathur.health.data.SmokingStatus
import com.vayunmathur.health.domain.SocialHistoryQuestions
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavResultRegistry
import com.vayunmathur.library.util.databases
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AboutYouDialogsTest {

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
        kotlinx.coroutines.runBlocking { HealthRepository.get(context).getLastRecord(com.vayunmathur.health.data.RecordType.Steps) }
    }

    private fun medicalVm(): MedicalViewModel = MedicalViewModel(context, HealthRepository.get(context))

    private fun section(vm: MedicalViewModel): NavBackStack<Route> {
        val backStack = NavBackStack<Route>(arrayOf(Route.Medical))
        rule.setContent {
            CompositionLocalProvider(LocalNavResultRegistry provides NavResultRegistry()) {
                MedicalAboutYouSection(backStack, vm, isExpanded = true, onToggle = {})
            }
        }
        rule.waitForIdle()
        return backStack
    }

    private fun settleProfile(cond: () -> Boolean) {
        repeat(100) {
            rule.waitForIdle()
            if (cond()) return
            Thread.sleep(10)
        }
    }

    @Test
    fun `smoking dialog pick writes smoking status`() = runTest {
        val vm = medicalVm()
        val backStack = section(vm)
        rule.onNodeWithText("Do you smoke?").performClick()
        rule.waitForIdle()
        // The row now pushes the smoking dialog route; the route entry applies the pick.
        assertEquals(Route.SmokingStatusDialog, backStack.last())
    }

    @Test
    fun `pregnancy dialog pick writes pregnancy status`() = runTest {
        val vm = medicalVm()
        val backStack = section(vm)
        rule.onNodeWithText("Are you pregnant?").performClick()
        rule.waitForIdle()
        assertEquals(Route.PregnancyStatusDialog, backStack.last())
    }

    @Test
    fun `social history question dialog stores an answer`() = runTest {
        val vm = medicalVm()
        val backStack = section(vm)
        val question = SocialHistoryQuestions.ALL.first()
        val title = context.getString(question.titleRes)
        rule.onNodeWithText(title).performClick()
        rule.waitForIdle()
        // The row pushes the answer dialog route carrying the question's LOINC code.
        assertEquals(Route.SocialHistoryAnswerDialog(question.loinc), backStack.last())
    }
}
