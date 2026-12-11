package com.vayunmathur.translate.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.translate.domain.Languages
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Isolated JVM test proving [TranslateSettings]'s `ReplaceFileCorruptionHandler`
 * resets a corrupt `translate_settings.preferences_pb` on first open and allows
 * subsequent writes to persist cleanly.
 */
@RunWith(RobolectricTestRunner::class)
class TranslateSettingsCorruptionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `settings recovers from corrupt preferences file and persists later writes`() =
        runBlocking {
            val file = File(context.filesDir, "datastore/translate_settings.preferences_pb")
            file.parentFile?.mkdirs()
            file.writeBytes(byteArrayOf(0xFF.toByte(), 0x01, 0x02, 0x03, 0x04))

            val settings = TranslateSettings(context)
            assertEquals(Languages.AUTO.code, settings.source())
            assertEquals("es", settings.target())

            settings.setSource("ja")
            settings.setTarget("fr")
            assertEquals("ja", settings.source())
            assertEquals("fr", settings.target())
        }
}
