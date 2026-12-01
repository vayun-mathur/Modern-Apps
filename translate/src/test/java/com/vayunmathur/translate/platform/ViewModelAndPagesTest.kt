package com.vayunmathur.translate.platform

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.translate.data.TranslationRecord
import com.vayunmathur.translate.domain.Languages
import com.vayunmathur.translate.ui.HistoryPage
import com.vayunmathur.translate.ui.LanguagePickerPage
import com.vayunmathur.translate.ui.TextTranslatePage
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue


@RunWith(RobolectricTestRunner::class)
class ViewModelAndPagesTest {

    companion object {
        @org.junit.BeforeClass
        @JvmStatic
        fun installFakeKeyStore() = FakeAndroidKeyStore.install()
    }


    @get:Rule
    val rule = createComposeRule()

    private fun vm(): TranslateViewModel =
        TranslateViewModel(ApplicationProvider.getApplicationContext<Application>())

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    // --- ViewModel -------------------------------------------------------------------

    @Test
    fun `viewmodel defaults and language setters track state`() {
        val viewModel = vm()
        idle()
        assertTrue(viewModel.sourceLang.value in Languages.SOURCES.map { it.code })
        assertTrue(viewModel.targetLang.value in Languages.TARGETS.map { it.code })
        assertFalse(viewModel.translationAvailable.value)
        viewModel.setSource("fr")
        assertEquals("fr", viewModel.sourceLang.value)
        viewModel.setTarget("de")
        assertEquals("de", viewModel.targetLang.value)
        idle()
        // Persistence of that write (and the recents list) is asserted
        // deterministically in DataLayerTest; a second reader here raced the
        // DataStore actor under the full-class load and flaked, so this test
        // sticks to the synchronous StateFlow contract above.
    }

    @Test
    fun `viewmodel swap is a no-op for auto and swaps concrete pairs`() {
        val viewModel = vm()
        idle()
        viewModel.setSource(Languages.AUTO.code)
        viewModel.setTarget("es")
        viewModel.swap()
        assertEquals(Languages.AUTO.code, viewModel.sourceLang.value)
        assertEquals("es", viewModel.targetLang.value)
        viewModel.setSource("en")
        viewModel.setTarget("fr")
        viewModel.swap()
        assertEquals("fr", viewModel.sourceLang.value)
        assertEquals("en", viewModel.targetLang.value)
        viewModel.swap()
        assertEquals("en", viewModel.sourceLang.value)
        assertEquals("fr", viewModel.targetLang.value)
    }

    @Test
    fun `viewmodel translate fails closed without the model`() = runBlocking {
        val viewModel = vm()
        idle()
        assertNull(viewModel.translate("hello"))
        viewModel.setSource("en")
        assertNull(viewModel.translate("hello"))
        assertFalse(viewModel.translationAvailable.value)
    }

    @Test
    fun `viewmodel translator load terminates in failed without model and retry stays terminal`() {
        // #842: with no model downloaded the init attempt must land in Failed
        // (visible error + retry on screen), never linger in Loading.
        val viewModel = vm()
        waitForLoadTerminal(viewModel)
        assertEquals(
            com.vayunmathur.translate.platform.TranslatorLoadState.Failed,
            viewModel.translatorLoadState.value,
        )
        assertFalse(viewModel.translationAvailable.value)
        viewModel.retryTranslatorLoad()
        waitForLoadTerminal(viewModel)
        assertEquals(
            com.vayunmathur.translate.platform.TranslatorLoadState.Failed,
            viewModel.translatorLoadState.value,
        )
        viewModel.loadTranslator()
        waitForLoadTerminal(viewModel)
        assertEquals(
            com.vayunmathur.translate.platform.TranslatorLoadState.Failed,
            viewModel.translatorLoadState.value,
        )
    }

    private fun waitForLoadTerminal(viewModel: TranslateViewModel) {
        repeat(200) {
            if (viewModel.translatorLoadState.value !=
                com.vayunmathur.translate.platform.TranslatorLoadState.Loading
            ) {
                return
            }
            idle()
            Thread.sleep(10)
        }
    }

    @Test
    fun `viewmodel speak and stop delegate to tts safely`() {
        val viewModel = vm()
        idle()
        var missing = 0
        viewModel.speak("hola") { missing++ }
        viewModel.speak("hola", "fr") { missing++ }
        viewModel.stopSpeaking()
        idle()
    }

    // --- Pages ---------------------------------------------------------------------------

    @Test
    fun `language picker page selecting a row sets the language and goes back`() {
        val viewModel = vm()
        idle()
        var back = 0
        rule.setContent {
            LanguagePickerPage(viewModel = viewModel, forSource = false, onBack = { back++ })
        }
        rule.onNodeWithText(Languages.ALL.first().nativeName).performClick()
        assertEquals(Languages.ALL.first().code, viewModel.targetLang.value)
        assertEquals(1, back)
    }

    @Test
    fun `language picker page source mode search filters rows`() {
        val viewModel = vm()
        idle()
        rule.setContent {
            LanguagePickerPage(viewModel = viewModel, forSource = true, onBack = {})
        }
        rule.onNodeWithText("Search languages").performTextInput("German")
        rule.waitForIdle()
        rule.onNodeWithText(Languages.byCode("de").nativeName).assertIsDisplayed()
        assertTrue(rule.onAllNodesWithText(Languages.byCode("fr").nativeName).fetchSemanticsNodes().isEmpty())
    }

}
