package com.vayunmathur.euicc.ui

import android.os.SystemClock
import androidx.compose.runtime.mutableStateOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.euicc.R
import com.vayunmathur.euicc.platform.DownloadState
import com.vayunmathur.euicc.ui.download.CompleteContent
import com.vayunmathur.euicc.ui.download.ConfirmCarrierContent
import com.vayunmathur.euicc.ui.download.ConfirmationCodeContent
import com.vayunmathur.euicc.ui.download.FailedContent
import com.vayunmathur.euicc.ui.download.InstallingContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Deterministic on-device E2E coverage for `DownloadScreen` and every phase
 * content composable under `ui/download/`: `ConfirmCarrierContent`,
 * `ConfirmationCodeContent`, `InstallingContent`, `CompleteContent`, and
 * `FailedContent`.
 */
@RunWith(AndroidJUnit4::class)
class DownloadFlowE2eTest {
    @Test
    fun confirmCarrierContent_displaysDetailsAndTriggersConfirmAndCancel() {
        var confirms = 0
        var cancels = 0
        val carrier = mutableStateOf<String?>("Example Mobile")
        val profileName = mutableStateOf<String?>("Global Prepaid")

        EuiccE2eSupport.withComposeHost(
            content = {
                ConfirmCarrierContent(
                    carrier = carrier.value,
                    profileName = profileName.value,
                    onConfirm = { confirms++ },
                    onCancel = { cancels++ },
                )
            },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.carrier_confirm_title))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.carrier_confirm_subtitle))
            EuiccE2eSupport.waitText("Example Mobile")
            EuiccE2eSupport.waitText("Global Prepaid")

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.download_esim_button))
            assertEquals(1, confirms)
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
            assertEquals(1, cancels)

            // When carrier and profileName are absent, title and actions still render cleanly.
            EuiccE2eSupport.instrumentation.runOnMainSync {
                carrier.value = null
                profileName.value = null
            }
            EuiccE2eSupport.waitGone("Example Mobile")
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.carrier_confirm_title))
        }
    }

    @Test
    fun confirmationCodeContent_validatesTrimmedInputShowsErrorAndCancels() {
        val carrier = mutableStateOf<String?>("Example Mobile")
        val hasError = mutableStateOf(false)
        var submittedCode: String? = null
        var cancels = 0

        EuiccE2eSupport.withComposeHost(
            content = {
                ConfirmationCodeContent(
                    carrier = carrier.value,
                    error = hasError.value,
                    onSubmit = { submittedCode = it },
                    onCancel = { cancels++ },
                )
            },
        ) {
            val continueLabel = EuiccE2eSupport.str(R.string.continue_label)
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.confirmation_code_title))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.confirmation_code_text, "Example Mobile"))
            assertFalse(EuiccE2eSupport.isControlEnabled(EuiccE2eSupport.waitText(continueLabel)))

            // Whitespace-only input keeps Continue disabled.
            EuiccE2eSupport.fillField(0, "   ")
            EuiccE2eSupport.waitCondition("Continue must remain disabled for whitespace") {
                !EuiccE2eSupport.isControlEnabled(EuiccE2eSupport.device.findObject(By.text(continueLabel)))
            }

            // Valid code enables Continue and submits trimmed text.
            EuiccE2eSupport.fillField(0, "  ${EuiccE2eSupport.FIXED_CONFIRMATION_CODE}  ")
            EuiccE2eSupport.waitCondition("Continue must enable for non-blank code") {
                EuiccE2eSupport.isControlEnabled(EuiccE2eSupport.device.findObject(By.text(continueLabel)))
            }
            EuiccE2eSupport.clickText(continueLabel)
            assertEquals(EuiccE2eSupport.FIXED_CONFIRMATION_CODE, submittedCode)

            // Error state without carrier shows fallback subtitle + incorrect code text.
            EuiccE2eSupport.instrumentation.runOnMainSync {
                carrier.value = null
                hasError.value = true
            }
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.confirmation_code_text_no_carrier))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.confirmation_code_wrong))

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
            assertEquals(1, cancels)
        }
    }

    @Test
    fun installingContent_indeterminateAndDeterminateProgress_omitsCancelAction() {
        val progress = mutableStateOf<Float?>(null)

        EuiccE2eSupport.withComposeHost(
            content = { InstallingContent(progress = progress.value) },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.installing_title))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.installing_text))
            EuiccE2eSupport.waitDesc(EuiccE2eSupport.str(R.string.installing_title))
            assertNull(
                "Installing phase must not expose a Cancel button",
                EuiccE2eSupport.device.findObject(By.text(EuiccE2eSupport.str(R.string.cancel))),
            )

            EuiccE2eSupport.instrumentation.runOnMainSync { progress.value = 0.45f }
            EuiccE2eSupport.waitDesc(EuiccE2eSupport.str(R.string.installing_progress_description, 45))
        }
    }

    @Test
    fun completeContent_withAndWithoutCarrier_triggersDone() {
        val carrier = mutableStateOf<String?>("Example Mobile")
        var dones = 0

        EuiccE2eSupport.withComposeHost(
            content = {
                CompleteContent(
                    carrier = carrier.value,
                    onDone = { dones++ },
                )
            },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.download_complete_title))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.download_complete_text))
            EuiccE2eSupport.waitText("Example Mobile")

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.done))
            assertEquals(1, dones)

            EuiccE2eSupport.instrumentation.runOnMainSync { carrier.value = null }
            EuiccE2eSupport.waitGone("Example Mobile")
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.done))
            assertEquals(2, dones)
        }
    }

    @Test
    fun failedContent_withAndWithoutMessage_triggersRetryAndCancel() {
        val message = mutableStateOf<String?>("SM-DP+ rejected activation code")
        var retries = 0
        var cancels = 0

        EuiccE2eSupport.withComposeHost(
            content = {
                FailedContent(
                    message = message.value,
                    onRetry = { retries++ },
                    onCancel = { cancels++ },
                )
            },
        ) {
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.download_fail_dialog_title))
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.download_fail_generic))
            EuiccE2eSupport.waitText("SM-DP+ rejected activation code")

            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.try_again))
            assertEquals(1, retries)
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
            assertEquals(1, cancels)

            EuiccE2eSupport.instrumentation.runOnMainSync { message.value = null }
            EuiccE2eSupport.waitGone("SM-DP+ rejected activation code")
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.download_fail_generic))
        }
    }

    @Test
    fun downloadScreen_phaseTransitionsSwallowBackWhenBusyAndHandleRetryAndCancel() {
        val phase = mutableStateOf<DownloadState>(DownloadState.Idle)
        val enteredCodes = mutableListOf<String>()
        val retriedCodes = mutableListOf<String>()
        var confirms = 0
        var submittedCode: String? = null
        var sessionCancels = 0
        var dones = 0

        EuiccE2eSupport.withComposeHost(
            content = {
                DownloadScreen(
                    activationCode = EuiccE2eSupport.VALID_LPA_CODE,
                    imei = EuiccE2eSupport.FIXED_IMEI,
                    confirmationCode = null,
                    state = phase.value,
                    onStart = { code, _, _ -> retriedCodes += code },
                    onEnter = { code, _, _ ->
                        enteredCodes += code
                        phase.value = DownloadState.Preparing
                    },
                    onConfirm = { confirms++ },
                    onSubmitCode = { submittedCode = it },
                    onCancelSession = { sessionCancels++ },
                    onDone = { dones++ },
                )
            },
        ) { activity ->
            // Idle enters download -> Preparing renders installing progress and swallows Back.
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.installing_title))
            assertEquals(listOf(EuiccE2eSupport.VALID_LPA_CODE), enteredCodes)
            EuiccE2eSupport.device.pressBack()
            SystemClock.sleep(300)
            assertFalse("Back press must be swallowed during Preparing", activity.isFinishing)
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.installing_title))

            // Confirm phase -> confirm and cancel callbacks wire properly.
            EuiccE2eSupport.instrumentation.runOnMainSync {
                phase.value = DownloadState.Confirm("Example Mobile", "Travel Plan")
            }
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.carrier_confirm_title))
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.download_esim_button))
            assertEquals(1, confirms)
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
            assertEquals(1, sessionCancels)

            // Confirmation-code phase -> submit valid code.
            EuiccE2eSupport.instrumentation.runOnMainSync {
                phase.value = DownloadState.AwaitingConfirmationCode("Example Mobile", error = true)
            }
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.confirmation_code_wrong))
            EuiccE2eSupport.fillField(0, EuiccE2eSupport.FIXED_CONFIRMATION_CODE)
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.continue_label))
            assertEquals(EuiccE2eSupport.FIXED_CONFIRMATION_CODE, submittedCode)

            // Installing phase -> determinate progress and Back swallowed.
            EuiccE2eSupport.instrumentation.runOnMainSync {
                phase.value = DownloadState.Installing(0.65f)
            }
            EuiccE2eSupport.waitDesc(EuiccE2eSupport.str(R.string.installing_progress_description, 65))
            EuiccE2eSupport.device.pressBack()
            SystemClock.sleep(300)
            assertFalse("Back press must be swallowed during Installing", activity.isFinishing)

            // Complete phase -> Done invokes onDone.
            EuiccE2eSupport.instrumentation.runOnMainSync {
                phase.value = DownloadState.Complete("Example Mobile")
            }
            EuiccE2eSupport.waitText(EuiccE2eSupport.str(R.string.download_complete_title))
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.done))
            assertEquals(1, dones)

            // Failed phase -> Try again invokes onStart, Cancel invokes onDone.
            EuiccE2eSupport.instrumentation.runOnMainSync {
                phase.value = DownloadState.Failed("SM-DP+ unreachable")
            }
            EuiccE2eSupport.waitText("SM-DP+ unreachable")
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.try_again))
            assertEquals(listOf(EuiccE2eSupport.VALID_LPA_CODE), retriedCodes)
            EuiccE2eSupport.clickText(EuiccE2eSupport.str(R.string.cancel))
            assertEquals(2, dones)
        }
    }
}
