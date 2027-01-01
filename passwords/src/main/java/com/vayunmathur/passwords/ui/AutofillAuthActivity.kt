package com.vayunmathur.passwords.ui

import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.widget.inline.InlinePresentationSpec
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.library.biometric.unlockDatabaseWithBiometrics
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.applyWindowHardening
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.passwords.data.PasswordRepository
import com.vayunmathur.passwords.data.VaultSession
import com.vayunmathur.passwords.platform.AutofillPendingSaveStore
import com.vayunmathur.passwords.platform.AutofillStructureParser
import com.vayunmathur.passwords.platform.autofillSiteMatches
import com.vayunmathur.passwords.platform.buildPasswordDataset
import com.vayunmathur.passwords.platform.buildUnlockedFillResponse
import com.vayunmathur.passwords.platform.inlineSpecForIndex
import com.vayunmathur.passwords.platform.saveAutofillCredential
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Translucent biometric authentication host invoked by Android Autofill when
 * [com.vayunmathur.passwords.platform.PasswordAutofillService] encounters a locked vault.
 *
 * Unwraps the biometric-bound vault DEK into [VaultSession] in memory, runs any pending legacy
 * plaintext migration, and for [FLOW_FILL] fulfills Android's `AutofillSession` authentication
 * contract based on [EXTRA_AUTH_TARGET]: returning a single decrypted `Dataset` when launched from
 * dataset-level authentication ([AUTH_TARGET_DATASET], selecting [EXTRA_ENTRY_ID] when present), or
 * a decrypted `FillResponse` when launched from response-level authentication
 * ([AUTH_TARGET_RESPONSE] or unspecified). For [FLOW_SAVE], commits a queued save from
 * [AutofillPendingSaveStore]. On biometric cancellation or error, finishes with `RESULT_CANCELED`
 * and zero extras while keeping [VaultSession] locked.
 */
class AutofillAuthActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        applyWindowHardening(hideOverlayWindows = true, hideRecentsScreenshot = true)

        try {
            if (VaultSession.isUnlocked) {
                completeFlow()
            } else {
                val unlocker = testBiometricUnlocker ?: ::unlockDatabaseWithBiometrics
                unlocker(
                    this,
                    { passphrase -> onBiometricUnlocked(passphrase) },
                    { message -> onBiometricFailed(message) },
                )
            }
        } catch (expected: Throwable) {
            Log.error(TAG, "Autofill auth setup failed", expected)
            consumePendingSave()
            setResult(RESULT_CANCELED)
            finish()
        }
    }

    private fun onBiometricUnlocked(passphrase: String) {
        val unlocked = runCatching { VaultSession.unlockFromPassphrase(passphrase) }
        if (unlocked.isFailure) {
            Log.error(TAG, "Vault unlock failed after biometric auth", unlocked.exceptionOrNull())
            consumePendingSave()
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    PasswordRepository.get(applicationContext).migrateLegacyPlaintextIfNeeded()
                }
            }.onFailure { Log.error(TAG, "Legacy vault migration failed", it) }
            completeFlow()
        }
    }

    private fun onBiometricFailed(message: String?) {
        consumePendingSave()
        message?.let { AppMessages.show(it) }
        setResult(RESULT_CANCELED)
        finish()
    }

    private fun completeFlow() {
        val flow = intent.getStringExtra(EXTRA_FLOW)
        lifecycleScope.launch {
            try {
                when (flow) {
                    FLOW_FILL -> handleFill()
                    FLOW_SAVE -> handleSave()
                    else -> {
                        Log.error(TAG, "Unknown autofill auth flow: $flow")
                        consumePendingSave()
                        setResult(RESULT_CANCELED)
                    }
                }
            } catch (expected: CancellationException) {
                throw expected
            } catch (expected: Throwable) {
                Log.error(TAG, "Error in autofill $flow flow", expected)
                consumePendingSave()
                setResult(RESULT_CANCELED)
            }
            finish()
        }
    }

    private suspend fun handleFill() {
        var usernameId = intent.getParcelableExtra(EXTRA_USERNAME_ID, AutofillId::class.java)
        var passwordId = intent.getParcelableExtra(EXTRA_PASSWORD_ID, AutofillId::class.java)
        var targetPackage = intent.getStringExtra(EXTRA_TARGET_PACKAGE)
        var targetWebDomain = intent.getStringExtra(EXTRA_TARGET_WEB_DOMAIN)
        val inlineSpecs = intent.getParcelableArrayListExtra(EXTRA_INLINE_SPECS, InlinePresentationSpec::class.java)
        val maxInline = intent.getIntExtra(EXTRA_MAX_INLINE, 0)

        if (usernameId == null && passwordId == null) {
            val structure =
                intent.getParcelableExtra(
                    AutofillManager.EXTRA_ASSIST_STRUCTURE,
                    AssistStructure::class.java,
                )
            if (structure != null) {
                val parsed = AutofillStructureParser.fromStructure(structure)
                usernameId = parsed.usernameId
                passwordId = parsed.passwordId
                if (targetWebDomain.isNullOrBlank()) targetWebDomain = parsed.webDomain
                if (targetPackage.isNullOrBlank()) targetPackage = structure.activityComponent?.packageName
            }
        }

        if (usernameId == null && passwordId == null) {
            setResult(RESULT_CANCELED)
            return
        }

        val repository = PasswordRepository.get(applicationContext)
        val matches =
            withContext(Dispatchers.IO) {
                repository.getAllPasswords().filter { pass ->
                    pass.websites.any { site -> autofillSiteMatches(site, targetPackage, targetWebDomain) }
                }
            }

        val authTarget = intent.getStringExtra(EXTRA_AUTH_TARGET)
        val reply = Intent()
        if (authTarget == AUTH_TARGET_DATASET) {
            val selectedEntry =
                intent
                    .takeIf { it.hasExtra(EXTRA_ENTRY_ID) }
                    ?.let { extraIntent ->
                        val requestedEntryId = extraIntent.getLongExtra(EXTRA_ENTRY_ID, -1L)
                        matches.firstOrNull { it.id == requestedEntryId }
                    }
                    ?: matches.firstOrNull()
            if (selectedEntry == null) {
                setResult(RESULT_CANCELED)
                return
            }
            val dataset =
                buildPasswordDataset(
                    context = applicationContext,
                    pass = selectedEntry,
                    usernameId = usernameId,
                    passwordId = passwordId,
                    inlineSpec = inlineSpecForIndex(inlineSpecs, maxInline, 0),
                )
            reply.putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset)
        } else {
            if (matches.isEmpty()) {
                setResult(RESULT_CANCELED)
                return
            }
            val response =
                buildUnlockedFillResponse(
                    context = applicationContext,
                    matches = matches,
                    usernameId = usernameId,
                    passwordId = passwordId,
                    inlineSpecs = inlineSpecs,
                    maxInline = maxInline,
                )
            if (response == null) {
                setResult(RESULT_CANCELED)
                return
            }
            reply.putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, response)
        }
        setResult(RESULT_OK, reply)
    }

    private suspend fun handleSave() {
        val pending = consumePendingSave()
        if (pending == null) {
            setResult(RESULT_CANCELED)
            return
        }
        val repository = PasswordRepository.get(applicationContext)
        withContext(Dispatchers.IO) {
            saveAutofillCredential(
                context = applicationContext,
                repository = repository,
                username = pending.username,
                password = pending.password,
                targetPackage = pending.targetPackage,
                targetWebDomain = pending.targetWebDomain,
            )
        }
        setResult(RESULT_OK)
    }

    private fun consumePendingSave() = AutofillPendingSaveStore.consume(intent.getStringExtra(EXTRA_SAVE_TOKEN))

    /** Intent extras, flow constants, and test hooks for [AutofillAuthActivity]. */
    companion object {
        const val ACTION_FILL = "com.vayunmathur.passwords.action.AUTOFILL_FILL"
        const val ACTION_SAVE = "com.vayunmathur.passwords.action.AUTOFILL_SAVE"
        const val EXTRA_FLOW = "autofill_flow"
        const val FLOW_FILL = "fill"
        const val FLOW_SAVE = "save"
        const val EXTRA_AUTH_TARGET = "autofill_auth_target"
        const val AUTH_TARGET_DATASET = "dataset"
        const val AUTH_TARGET_RESPONSE = "response"
        const val EXTRA_ENTRY_ID = "autofill_entry_id"
        const val EXTRA_USERNAME_ID = "autofill_username_id"
        const val EXTRA_PASSWORD_ID = "autofill_password_id"
        const val EXTRA_TARGET_PACKAGE = "autofill_target_package"
        const val EXTRA_TARGET_WEB_DOMAIN = "autofill_target_web_domain"
        const val EXTRA_INLINE_SPECS = "autofill_inline_specs"
        const val EXTRA_MAX_INLINE = "autofill_max_inline"
        const val EXTRA_SAVE_TOKEN = "autofill_save_token"

        private const val TAG = "AutofillAuthActivity"

        /** Deterministic test hook replacing hardware biometric prompts under Robolectric. */
        internal var testBiometricUnlocker: (
            (
                activity: FragmentActivity,
                onSuccess: (String) -> Unit,
                onFailure: (String?) -> Unit,
            ) -> Unit
        )? = null
    }
}
