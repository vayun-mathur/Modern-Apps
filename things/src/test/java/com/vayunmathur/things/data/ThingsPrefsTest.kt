package com.vayunmathur.things.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.things.platform.Sex
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ThingsPrefsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `corrupt typed preferences recover to defaults and clear poisoned keys`() {
        val prefs = ThingsPrefs.open(context)
        prefs
            .edit()
            .clear()
            .putInt("bad_string", 123)
            .putString("bad_int", "not-an-int")
            .putString("bad_long", "not-a-long")
            .putString("bad_bool", "not-a-bool")
            .putString("bad_sex", "Alien")
            .putInt("bad_sex_type", 99)
            .putString("bad_athlete", "maybe")
            .putBoolean("legacy_athlete", true)
            .commit()

        assertNull(ThingsPrefs.getString(prefs, "bad_string"))
        assertFalse(prefs.contains("bad_string"))

        assertNull(ThingsPrefs.getIntOrNull(prefs, "bad_int"))
        assertFalse(prefs.contains("bad_int"))

        assertNull(ThingsPrefs.getLongOrNull(prefs, "bad_long"))
        assertFalse(prefs.contains("bad_long"))

        assertFalse(ThingsPrefs.getBoolean(prefs, "bad_bool", default = false))
        assertFalse(prefs.contains("bad_bool"))

        assertEquals(Sex.Male, ThingsPrefs.getSex(prefs, "bad_sex"))
        assertFalse(prefs.contains("bad_sex"))

        assertEquals(Sex.Female, ThingsPrefs.getSex(prefs, "bad_sex_type", default = Sex.Female))
        assertFalse(prefs.contains("bad_sex_type"))

        assertFalse(ThingsPrefs.getAthlete(prefs, "bad_athlete"))
        assertFalse(prefs.contains("bad_athlete"))

        assertTrue(ThingsPrefs.getAthlete(prefs, "legacy_athlete"))
    }
}
