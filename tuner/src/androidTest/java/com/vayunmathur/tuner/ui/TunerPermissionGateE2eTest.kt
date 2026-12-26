package com.vayunmathur.tuner.ui

import android.Manifest
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.ui.AppPermissionsGate
import com.vayunmathur.library.ui.AppPermissionsSpec
import com.vayunmathur.library.ui.PermissionRequirement
import com.vayunmathur.tuner.R
import com.vayunmathur.tuner.platform.TunerUiState
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Verifies `:tuner`'s `RECORD_AUDIO` permission gate in both denied and granted states without
 * calling `pm revoke` against an already-granted instrumentation process (which triggers Android's
 * `killUid` and crashes the shared `am instrument` runner).
 */
@RunWith(AndroidJUnit4::class)
class TunerPermissionGateE2eTest {
    @Before
    fun resetPrefsBefore() {
        TunerE2eHarness.resetInstrumentPref()
    }

    @After
    fun restoreAfter() {
        TunerE2eHarness.resetInstrumentPref()
        TunerE2eHarness.grantAllRequestedPermissions()
    }

    @Test
    fun micPermissionGate_blocksContentWhenDenied_andUnlocksOnGrant() {
        // Path 1: When RECORD_AUDIO starts ungranted (e.g. fresh `pm clear` before any grant),
        // exercise real MainActivity first, then grant via `pm grant` (which never kills the UID).
        if (!TunerE2eHarness.hasRecordAudioPermission()) {
            TunerE2eHarness.launchMainActivity(grantPermissions = false)
            assertNotNull(
                "MainActivity must show AppPermissionsGate when RECORD_AUDIO is denied",
                TunerE2eHarness.waitText(TunerE2eHarness.PERMISSION_GATE_TITLE),
            )
            assertNotNull(
                "Microphone row missing on permission gate",
                TunerE2eHarness.waitText(TunerE2eHarness.PERMISSION_ROW_MICROPHONE),
            )
            assertNotNull(
                "Audio recording purpose missing on permission gate",
                TunerE2eHarness.waitText(TunerE2eHarness.PERMISSION_PURPOSE_MICROPHONE),
            )
            assertNotNull(
                "Grant button missing on permission gate",
                TunerE2eHarness.waitText(TunerE2eHarness.PERMISSION_ACTION_GRANT),
            )
            assertNull(
                "Note tab must not compose while RECORD_AUDIO is denied",
                TunerE2eHarness.waitText(
                    TunerE2eHarness.str(R.string.tab_note),
                    TunerE2eHarness.ABSENCE_TIMEOUT_MS,
                ),
            )
            assertNull(
                "must not fabricate a detected note while permission is denied",
                TunerE2eHarness.waitText(
                    TunerE2eHarness.str(R.string.in_tune),
                    TunerE2eHarness.ABSENCE_TIMEOUT_MS,
                ),
            )

            TunerE2eHarness.launchMainActivity(grantPermissions = true)
            assertNotNull(
                "Note tab should appear immediately after granting RECORD_AUDIO",
                TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.tab_note)),
            )
            assertNull(
                "permission gate must disappear once RECORD_AUDIO is granted",
                TunerE2eHarness.waitText(
                    TunerE2eHarness.PERMISSION_GATE_TITLE,
                    TunerE2eHarness.ABSENCE_TIMEOUT_MS,
                ),
            )
        }

        // Path 2: Deterministic in-process AppPermissionsGate test that ALWAYS runs even after
        // earlier tests granted RECORD_AUDIO, verifying gate UI, blocked content, and ON_RESUME unlock.
        val simulatedGranted = AtomicBoolean(false)
        val catalog = TunerE2eHarness.loadCatalog()
        val listeningState =
            TunerUiState(
                instrument = TunerE2eHarness.guitar(catalog),
                instruments = catalog.instruments,
                listening = true,
            )
        lateinit var testOwner: TestLifecycleOwner
        TunerE2eHarness.instrumentation.runOnMainSync {
            testOwner = TestLifecycleOwner()
            testOwner.handleEvent(Lifecycle.Event.ON_CREATE)
            testOwner.handleEvent(Lifecycle.Event.ON_START)
            testOwner.handleEvent(Lifecycle.Event.ON_RESUME)
        }

        TunerE2eHarness.withComposeHost(
            content = {
                val base = LocalContext.current
                val permissionContext =
                    object : ContextWrapper(base) {
                        override fun checkPermission(
                            permission: String,
                            pid: Int,
                            uid: Int,
                        ): Int =
                            if (permission == Manifest.permission.RECORD_AUDIO) {
                                if (simulatedGranted.get()) {
                                    PackageManager.PERMISSION_GRANTED
                                } else {
                                    PackageManager.PERMISSION_DENIED
                                }
                            } else {
                                super.checkPermission(permission, pid, uid)
                            }
                    }
                CompositionLocalProvider(
                    LocalContext provides permissionContext,
                    LocalLifecycleOwner provides testOwner,
                ) {
                    AppPermissionsGate(
                        spec =
                            AppPermissionsSpec(
                                title = stringResource(R.string.permission_title),
                                requirements =
                                    listOf(
                                        PermissionRequirement.Runtime(
                                            arrayOf(Manifest.permission.RECORD_AUDIO),
                                        ),
                                    ),
                            ),
                    ) {
                        NoteScreen(state = listeningState)
                    }
                }
            },
        ) {
            assertNotNull(
                "AppPermissionsGate title missing when RECORD_AUDIO denied",
                TunerE2eHarness.waitText(TunerE2eHarness.PERMISSION_GATE_TITLE),
            )
            assertNotNull(
                "Microphone row missing on AppPermissionsGate",
                TunerE2eHarness.waitText(TunerE2eHarness.PERMISSION_ROW_MICROPHONE),
            )
            assertNotNull(
                "Audio recording purpose missing on AppPermissionsGate",
                TunerE2eHarness.waitText(TunerE2eHarness.PERMISSION_PURPOSE_MICROPHONE),
            )
            assertNotNull(
                "Grant button missing on AppPermissionsGate",
                TunerE2eHarness.waitText(TunerE2eHarness.PERMISSION_ACTION_GRANT),
            )
            assertNull(
                "gated NoteScreen must not compose while RECORD_AUDIO is denied",
                TunerE2eHarness.waitText(
                    TunerE2eHarness.str(R.string.listening),
                    TunerE2eHarness.ABSENCE_TIMEOUT_MS,
                ),
            )

            simulatedGranted.set(true)
            TunerE2eHarness.instrumentation.runOnMainSync {
                testOwner.handleEvent(Lifecycle.Event.ON_PAUSE)
                testOwner.handleEvent(Lifecycle.Event.ON_RESUME)
            }
            assertNotNull(
                "gated NoteScreen should appear once RECORD_AUDIO is granted and resumed",
                TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.listening)),
            )
            assertNull(
                "permission gate must clear after grant",
                TunerE2eHarness.waitText(
                    TunerE2eHarness.PERMISSION_GATE_TITLE,
                    TunerE2eHarness.ABSENCE_TIMEOUT_MS,
                ),
            )
        }
    }

    private class TestLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)

        override val lifecycle: Lifecycle
            get() = registry

        fun handleEvent(event: Lifecycle.Event) {
            registry.handleLifecycleEvent(event)
        }
    }
}
