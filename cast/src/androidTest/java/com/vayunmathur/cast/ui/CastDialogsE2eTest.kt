package com.vayunmathur.cast.ui

import android.content.Context
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.cast.R
import com.vayunmathur.cast.domain.CastDevice
import com.vayunmathur.cast.domain.ClientPhase
import com.vayunmathur.cast.platform.CastController
import com.vayunmathur.cast.platform.CastPairActivity
import com.vayunmathur.cast.platform.CastPickerActivity
import com.vayunmathur.cast.platform.connect
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end coverage for `:cast` popup/picker dialogs and permission/settings flows:
 * - `CastPairActivity` (`CastPairDialog`) Cancel, Back dismissal, and PIN Confirm flows
 * - `CastPickerActivity` (`CastPickerContent`) empty/device list, Cancel, and PIN Confirm flows
 * - Local-network-blocked permission prompt and `Open settings` launch on both main and picker
 */
@RunWith(AndroidJUnit4::class)
class CastDialogsE2eTest {
    @Before
    fun setUp() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @After
    fun tearDown() {
        CastE2eHarness.resetCastState(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @Test
    fun pairDialog_cancelButton_dismissesAndDisconnects() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        CastE2eHarness.grantAllPermissions(instrumentation)
        val device = UiDevice.getInstance(instrumentation)
        val peer =
            LoopbackTvPeer(
                receiverId = "tv-e2e-dialog-cancel",
                receiverName = "Office TV",
            )
        try {
            connectUntilAwaitingCode(ctx, peer)
            ctx.startActivity(CastPairActivity.intent(ctx))

            val pairLabel = ctx.getString(R.string.cast_pair_submit)
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_title, peer.receiverName))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_hint))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_code_label))
            assertTrue(
                "Pair must start disabled in dialog",
                !CastE2eHarness.isControlEnabled(CastE2eHarness.waitText(device, pairLabel)),
            )

            CastE2eHarness.waitText(device, ctx.getString(R.string.cancel)).click()
            CastE2eHarness.waitGone(
                device,
                ctx.getString(R.string.cast_pair_title, peer.receiverName),
                CastE2eHarness.SHORT_TIMEOUT_MS,
            )
            assertTrue(
                "Cancel on CastPairActivity must disconnect the pending session",
                CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                    CastController.sessionState.value.phase == ClientPhase.Idle
                },
            )
        } finally {
            peer.close()
        }
    }

    @Test
    fun pairDialog_backPress_dismissesAndDisconnects() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        CastE2eHarness.grantAllPermissions(instrumentation)
        val device = UiDevice.getInstance(instrumentation)
        val peer =
            LoopbackTvPeer(
                receiverId = "tv-e2e-dialog-back",
                receiverName = "Study TV",
            )
        try {
            connectUntilAwaitingCode(ctx, peer)
            ctx.startActivity(CastPairActivity.intent(ctx))

            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_title, peer.receiverName))
            device.pressBack()
            CastE2eHarness.waitGone(
                device,
                ctx.getString(R.string.cast_pair_title, peer.receiverName),
                CastE2eHarness.SHORT_TIMEOUT_MS,
            )
            assertTrue(
                "Back press on CastPairActivity must disconnect the pending session",
                CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                    CastController.sessionState.value.phase == ClientPhase.Idle
                },
            )
        } finally {
            peer.close()
        }
    }

    @Test
    fun pairDialog_wrongThenValidPin_confirmsPairsAndAutoDismisses() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        CastE2eHarness.grantAllPermissions(instrumentation)
        val device = UiDevice.getInstance(instrumentation)
        val peer =
            LoopbackTvPeer(
                receiverId = "tv-e2e-dialog-confirm",
                receiverName = "Media Room TV",
                codes = listOf(LoopbackTvPeer.DEFAULT_CODE),
            )
        try {
            connectUntilAwaitingCode(ctx, peer)
            ctx.startActivity(CastPairActivity.intent(ctx))

            val pairLabel = ctx.getString(R.string.cast_pair_submit)
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_title, peer.receiverName))

            submitCode(device, "000000", pairLabel)
            CastE2eHarness.waitText(device, ctx.resources.getQuantityString(R.plurals.cast_pair_attempts, 2, 2))

            submitCode(device, LoopbackTvPeer.DEFAULT_CODE, pairLabel)
            assertTrue(
                "Confirming valid PIN in CastPairActivity should reach Paired",
                CastE2eHarness.pollUntil { CastController.sessionState.value.phase == ClientPhase.Paired },
            )
            CastE2eHarness.waitGone(
                device,
                ctx.getString(R.string.cast_pair_title, peer.receiverName),
                CastE2eHarness.SHORT_TIMEOUT_MS,
            )
        } finally {
            peer.close()
        }
    }

    @Test
    fun pickerActivity_devicesAndCancelDismisses() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        CastE2eHarness.grantAllPermissions(instrumentation)
        val device = UiDevice.getInstance(instrumentation)

        val pickerTitle = ctx.getString(R.string.cast_picker_title_generic)
        ctx.startActivity(
            Intent(ctx, CastPickerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        CastE2eHarness.waitText(device, pickerTitle)
        CastE2eHarness.waitDesc(device, CastE2eHarness.REFRESH_DESC)
        CastE2eHarness.waitAny(
            device,
            ctx.getString(R.string.cast_searching),
            ctx.getString(R.string.cast_no_devices),
            ctx.getString(R.string.cast_local_network_blocked),
        )

        val kitchen =
            CastDevice(
                id = "tv-e2e-picker-list",
                friendlyName = "Kitchen TV",
                host = "127.0.0.3",
                port = 49_020,
            )
        val discovery = CastController.discovery(ctx)
        discovery.localNetworkBlockedMutable.value = false
        discovery.devicesMutable.value = listOf(kitchen)

        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
        CastE2eHarness.waitText(device, kitchen.friendlyName)
        CastE2eHarness.waitText(device, kitchen.host)

        CastE2eHarness.waitText(device, ctx.getString(R.string.cancel)).click()
        CastE2eHarness.waitGone(device, pickerTitle, CastE2eHarness.SHORT_TIMEOUT_MS)
    }

    @Test
    fun pickerActivity_selectDevice_pairConfirmFinishesPicker() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        CastE2eHarness.grantAllPermissions(instrumentation)
        val device = UiDevice.getInstance(instrumentation)
        val peer =
            LoopbackTvPeer(
                receiverId = "tv-e2e-picker-confirm",
                receiverName = "Patio TV",
                codes = listOf(LoopbackTvPeer.DEFAULT_CODE),
            )
        try {
            val pickerTitle = ctx.getString(R.string.cast_picker_title_generic)
            ctx.startActivity(
                Intent(ctx, CastPickerActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            )
            CastE2eHarness.waitText(device, pickerTitle)
            CastE2eHarness.waitAny(
                device,
                ctx.getString(R.string.cast_searching),
                ctx.getString(R.string.cast_no_devices),
                ctx.getString(R.string.cast_local_network_blocked),
            )

            val discovery = CastController.discovery(ctx)
            discovery.localNetworkBlockedMutable.value = false
            discovery.devicesMutable.value =
                listOf(
                    CastDevice(
                        id = peer.receiverId,
                        friendlyName = peer.receiverName,
                        host = "127.0.0.1",
                        port = peer.port,
                    ),
                )
            CastE2eHarness.waitText(device, peer.receiverName).click()

            val pairLabel = ctx.getString(R.string.cast_pair_submit)
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pairing_with, peer.receiverName))
            CastE2eHarness.waitText(device, ctx.getString(R.string.cast_pair_title, peer.receiverName))
            assertTrue(
                "Pair must start disabled in picker",
                !CastE2eHarness.isControlEnabled(CastE2eHarness.waitText(device, pairLabel)),
            )

            submitCode(device, LoopbackTvPeer.DEFAULT_CODE, pairLabel)
            assertTrue(
                "Picker pairing confirmation should reach Paired",
                CastE2eHarness.pollUntil { CastController.sessionState.value.phase == ClientPhase.Paired },
            )
            CastE2eHarness.waitGone(device, pickerTitle, CastE2eHarness.SHORT_TIMEOUT_MS)
        } finally {
            peer.close()
        }
    }

    @Test
    fun localNetworkBlocked_mainAndPicker_openSettingsLaunchesAppInfo() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val device = CastE2eHarness.launchMain(instrumentation)
        CastE2eHarness.waitText(device, ctx.getString(R.string.cast_devices_heading))
        CastE2eHarness.waitAny(
            device,
            ctx.getString(R.string.cast_searching),
            ctx.getString(R.string.cast_no_devices),
            ctx.getString(R.string.cast_local_network_blocked),
        )

        val blockedTitle = ctx.getString(R.string.cast_local_network_blocked)
        val blockedHint = ctx.getString(R.string.cast_local_network_blocked_hint)
        val openSettings = ctx.getString(R.string.cast_open_settings)

        val discovery = CastController.discovery(ctx)
        discovery.localNetworkBlockedMutable.value = true
        CastE2eHarness.waitText(device, blockedTitle)
        CastE2eHarness.waitText(device, blockedHint)
        CastE2eHarness.waitText(device, openSettings).click()

        assertTrue(
            "Open settings should leave Cast for system app details",
            CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                device.currentPackageName != ctx.packageName
            },
        )
        device.pressBack()
        assertTrue(
            "Back from Settings should return to Cast",
            CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                device.currentPackageName == ctx.packageName
            },
        )
        CastE2eHarness.waitText(device, blockedTitle)

        // Verify the same permission prompt and Open settings flow in CastPickerActivity.
        val pickerTitle = ctx.getString(R.string.cast_picker_title_generic)
        ctx.startActivity(
            Intent(ctx, CastPickerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        CastE2eHarness.waitText(device, pickerTitle)
        CastE2eHarness.waitAny(
            device,
            ctx.getString(R.string.cast_searching),
            ctx.getString(R.string.cast_no_devices),
            blockedTitle,
        )
        discovery.localNetworkBlockedMutable.value = true
        CastE2eHarness.waitText(device, blockedTitle)
        CastE2eHarness.waitText(device, blockedHint)
        CastE2eHarness.waitText(device, openSettings).click()
        assertTrue(
            "Open settings in picker should open system app details",
            CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                device.currentPackageName != ctx.packageName
            },
        )
        device.pressBack()
        CastE2eHarness.waitText(device, pickerTitle)
        CastE2eHarness.waitText(device, ctx.getString(R.string.cancel)).click()
        CastE2eHarness.waitGone(device, pickerTitle, CastE2eHarness.SHORT_TIMEOUT_MS)
    }

    private fun connectUntilAwaitingCode(
        ctx: Context,
        peer: LoopbackTvPeer,
    ) {
        val target =
            CastDevice(
                id = peer.receiverId,
                friendlyName = peer.receiverName,
                host = "127.0.0.1",
                port = peer.port,
            )
        CastController.connect(ctx, target, thenMirror = false)
        assertTrue(
            "controller did not reach AwaitingCode for ${peer.receiverName}",
            CastE2eHarness.pollUntil { CastController.sessionState.value.phase == ClientPhase.AwaitingCode },
        )
    }

    private fun submitCode(
        device: UiDevice,
        code: String,
        pairLabel: String,
    ) {
        CastE2eHarness.setPairCode(device, code)
        assertTrue(
            "Pair button did not become enabled for 6-digit code",
            CastE2eHarness.pollUntil(CastE2eHarness.SHORT_TIMEOUT_MS) {
                device.findObject(By.text(pairLabel))?.let(CastE2eHarness::isControlEnabled) == true
            },
        )
        CastE2eHarness.waitText(device, pairLabel).click()
    }
}
