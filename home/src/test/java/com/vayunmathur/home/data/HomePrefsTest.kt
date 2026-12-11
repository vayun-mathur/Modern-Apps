package com.vayunmathur.home.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.home.domain.AutomationActionKind
import com.vayunmathur.home.domain.AutomationRule
import com.vayunmathur.home.domain.AutomationRunResult
import com.vayunmathur.home.domain.AutomationTrigger
import com.vayunmathur.home.domain.HomeNetwork
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

/** Corruption recovery and atomic edit tests for [HomePrefs]. */
@RunWith(RobolectricTestRunner::class)
class HomePrefsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun decodeListReturnsEmptyOnBlankOrCorruptJson() {
        assertEquals(emptyList(), HomePrefs.decodeList(null, HomeNetwork.serializer()))
        assertEquals(emptyList(), HomePrefs.decodeList("   ", HomeNetwork.serializer()))
        assertEquals(emptyList(), HomePrefs.decodeList("{not-a-json-array", HomeNetwork.serializer()))
        assertEquals(emptyList(), HomePrefs.decodeList("[{\"broken\":true}]", AutomationRule.serializer()))
    }

    @Test
    fun decodeListPreservesValidEntriesAndIgnoresUnknownFields() {
        val raw = """[{"ssid":"Casa","bssid":"aa:bb:cc:dd:ee:ff","futureField":123}]"""
        assertEquals(
            listOf(HomeNetwork(ssid = "Casa", bssid = "aa:bb:cc:dd:ee:ff")),
            HomePrefs.decodeList(raw, HomeNetwork.serializer()),
        )
    }

    @Test
    fun upsertRecordAndDeleteRuleAreAtomic() =
        runBlocking {
            val prefs = HomePrefs(context)
            val rule =
                AutomationRule(
                    id = "rule-1",
                    name = "Welcome",
                    trigger = AutomationTrigger.ARRIVE_HOME,
                    actionKind = AutomationActionKind.NOTIFICATION,
                    text = "Home",
                )
            val result = AutomationRunResult(ruleId = "rule-1", firedAtMs = 1_000L, ok = true, detail = "OK")

            prefs.upsertRule(rule)
            prefs.recordResult(result)
            assertEquals(listOf(rule), prefs.automationRules.first())
            assertEquals(listOf(result), prefs.automationResults.first())

            prefs.deleteRule(rule.id)
            assertEquals(emptyList(), prefs.automationRules.first())
            assertEquals(emptyList(), prefs.automationResults.first())
        }
}
