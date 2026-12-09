package com.vayunmathur.screentime.platform

import android.app.AlarmManager
import android.app.Application
import android.content.Intent
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.util.databases
import com.vayunmathur.screentime.data.ScreenTimeDatabase
import com.vayunmathur.screentime.data.ScreenTimeRules
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.testsupport.awaitWithMainIdle
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Android 15 unarchive (and an app update) wipes AlarmManager alarms and
 * usage observers but fires MY_PACKAGE_REPLACED, never a boot broadcast:
 * BootReceiver must reconcile on it exactly as on BOOT_COMPLETED. The
 * observable proof is the daily-midnight reconcile alarm WindowScheduler
 * arms on every reconcile.
 */
@RunWith(RobolectricTestRunner::class)
class BootReceiverPackageReplacedTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @BeforeTest fun setUp() {
        FakeAndroidKeyStore.install()
        resetRulesSingleton()
        synchronized(databases) {
            runCatching { databases[ScreenTimeDatabase::class]?.close() }
            databases[ScreenTimeDatabase::class] =
                Room.inMemoryDatabaseBuilder(app, ScreenTimeDatabase::class.java)
                    .allowMainThreadQueries().build()
        }
    }

    @AfterTest fun tearDown() {
        resetRulesSingleton()
        synchronized(databases) {
            runCatching { databases[ScreenTimeDatabase::class]?.close() }
            databases.remove(ScreenTimeDatabase::class)
        }
    }

    private fun resetRulesSingleton() {
        runCatching {
            val field = ScreenTimeRules::class.java.getDeclaredField("instance")
            field.isAccessible = true
            field.set(null, null)
        }
    }

    @Test fun packageReplacedReconcilesAndArmsMidnightAlarm() {
        BootReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        val shadow = Shadows.shadowOf(app.getSystemService(AlarmManager::class.java))
        awaitWithMainIdle("midnight alarm armed after package replaced") {
            shadow.scheduledAlarms.isNotEmpty()
        }
        assertTrue(shadow.scheduledAlarms.isNotEmpty(), "package replaced should reconcile and arm the midnight alarm")
    }
}
