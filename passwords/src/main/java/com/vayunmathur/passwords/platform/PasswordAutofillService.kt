package com.vayunmathur.passwords.platform

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.graphics.drawable.Icon
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.Field
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.InlinePresentation
import android.service.autofill.Presentations
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import android.widget.inline.InlinePresentationSpec
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.vayunmathur.library.log.Log
import com.vayunmathur.passwords.R
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.data.PasswordRepository
import com.vayunmathur.passwords.data.VaultLockedException
import com.vayunmathur.passwords.data.VaultSession
import com.vayunmathur.passwords.domain.DomainMatch
import com.vayunmathur.passwords.sync.KdbxSyncScheduler
import com.vayunmathur.passwords.sync.KdbxSyncSettings
import com.vayunmathur.passwords.ui.AutofillAuthActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Password Autofill Service: biometric-gated autofill and save provider backed by [VaultSession]. */
class PasswordAutofillService : AutofillService() {
    private val tag = "AutofillService"

    private val repository by lazy { PasswordRepository.get(applicationContext) }

    // Evaluated per request (never `by lazy`): if the service binds before the
    // user first configures biometrics or unlocks MainActivity, caching false
    // would disable autofill until process death.
    private fun isVaultAvailable(): Boolean =
        VaultSession.isUnlocked || VaultSession.isBiometricKeyConfigured(applicationContext)

    // Owned by the service (no lifecycleScope on a Service): cancelled in
    // onDestroy. All repository work runs on Dispatchers.IO.
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback,
    ) {
        val unlocked = VaultSession.isUnlocked
        if (!unlocked && !VaultSession.isBiometricKeyConfigured(applicationContext)) {
            callback.onSuccess(null)
            return
        }
        val parser = AutofillStructureParser(request.fillContexts)
        val usernameId = parser.usernameId
        val passwordId = parser.passwordId

        if (passwordId == null && usernameId == null) {
            callback.onSuccess(null)
            return
        }

        val targetPackage =
            request.fillContexts
                .lastOrNull()
                ?.structure
                ?.activityComponent
                ?.packageName
        val targetWebDomain = parser.webDomain
        val inlineRequest = request.inlineSuggestionsRequest
        val inlineSpecs = inlineRequest?.inlinePresentationSpecs
        val maxInline = inlineRequest?.maxSuggestionCount ?: 0

        val job =
            serviceScope.launch {
                try {
                    val response =
                        buildFillResponseForRequest(
                            unlocked = unlocked,
                            usernameId = usernameId,
                            passwordId = passwordId,
                            targetPackage = targetPackage,
                            targetWebDomain = targetWebDomain,
                            inlineSpecs = inlineSpecs,
                            maxInline = maxInline,
                        )
                    callback.onSuccess(response)
                } catch (expected: CancellationException) {
                    throw expected
                } catch (expected: IllegalStateException) {
                    Log.error(tag, "Error in onFillRequest", expected)
                    callback.onSuccess(null)
                } catch (expected: Throwable) {
                    Log.error(tag, "Error in onFillRequest", expected)
                    callback.onSuccess(null)
                }
            }
        cancellationSignal.setOnCancelListener { job.cancel() }
    }

    @Suppress("LongParameterList")
    private suspend fun buildFillResponseForRequest(
        unlocked: Boolean,
        usernameId: AutofillId?,
        passwordId: AutofillId?,
        targetPackage: String?,
        targetWebDomain: String?,
        inlineSpecs: List<InlinePresentationSpec>?,
        maxInline: Int,
    ): FillResponse? {
        if (unlocked) {
            try {
                val matches =
                    repository.getAllPasswords().filter { pass ->
                        pass.websites.any { site -> autofillSiteMatches(site, targetPackage, targetWebDomain) }
                    }
                return buildUnlockedFillResponse(
                    context = applicationContext,
                    matches = matches,
                    usernameId = usernameId,
                    passwordId = passwordId,
                    inlineSpecs = inlineSpecs,
                    maxInline = maxInline,
                )
            } catch (_: VaultLockedException) {
                // Session expired between the availability check and repository read;
                // fall through cleanly to the locked non-secret index auth response.
            }
        }
        return buildLockedFillResponse(
            usernameId = usernameId,
            passwordId = passwordId,
            targetPackage = targetPackage,
            targetWebDomain = targetWebDomain,
            inlineSpecs = inlineSpecs,
            maxInline = maxInline,
        )
    }

    @Suppress("LongParameterList")
    private suspend fun buildLockedFillResponse(
        usernameId: AutofillId?,
        passwordId: AutofillId?,
        targetPackage: String?,
        targetWebDomain: String?,
        inlineSpecs: List<InlinePresentationSpec>?,
        maxInline: Int,
    ): FillResponse? {
        val matchedEntries =
            repository.getAutofillIndex().filter { entry ->
                entry.websites.any { site -> autofillSiteMatches(site, targetPackage, targetWebDomain) }
            }
        if (matchedEntries.isEmpty()) {
            return passwordId?.let {
                FillResponse.Builder().setSaveInfo(buildAutofillSaveInfo(usernameId, it)).build()
            }
        }
        val singleEntry = matchedEntries.singleOrNull()
        val authIntent =
            buildLockedFillAuthIntent(
                context = applicationContext,
                authTarget =
                    if (singleEntry != null) {
                        AutofillAuthActivity.AUTH_TARGET_DATASET
                    } else {
                        AutofillAuthActivity.AUTH_TARGET_RESPONSE
                    },
                entryId = singleEntry?.id,
                usernameId = usernameId,
                passwordId = passwordId,
                targetPackage = targetPackage,
                targetWebDomain = targetWebDomain,
                inlineSpecs = inlineSpecs,
                maxInline = maxInline,
            )
        val pendingIntent =
            PendingIntent.getActivity(
                applicationContext,
                autofillRequestCode(targetPackage, targetWebDomain, usernameId, passwordId),
                authIntent,
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val presentations =
            createAutofillPresentations(
                context = applicationContext,
                text = getString(R.string.unlock_database),
                inlineSpec = inlineSpecForIndex(inlineSpecs, maxInline, 0),
            )
        return assembleLockedFillResponse(
            singleMatch = singleEntry != null,
            usernameId = usernameId,
            passwordId = passwordId,
            presentations = presentations,
            authentication = pendingIntent.intentSender,
        )
    }

    override fun onSaveRequest(
        request: SaveRequest,
        callback: SaveCallback,
    ) {
        val parser = AutofillStructureParser(request.fillContexts)
        val username = parser.usernameText
        val password = parser.passwordText
        val targetPackage =
            request.fillContexts
                .lastOrNull()
                ?.structure
                ?.activityComponent
                ?.packageName
        val targetWebDomain = parser.webDomain

        if (username.isNullOrBlank() || password.isNullOrBlank()) {
            callback.onSuccess()
            return
        }

        if (VaultSession.isUnlocked) {
            serviceScope.launch {
                try {
                    saveAutofillCredential(
                        context = applicationContext,
                        repository = repository,
                        username = username,
                        password = password,
                        targetPackage = targetPackage,
                        targetWebDomain = targetWebDomain,
                    )
                    callback.onSuccess()
                } catch (expected: CancellationException) {
                    throw expected
                } catch (_: VaultLockedException) {
                    completeLockedSave(username, password, targetPackage, targetWebDomain, callback)
                } catch (expected: IllegalStateException) {
                    Log.error(tag, "Error in onSaveRequest", expected)
                    callback.onFailure("Unable to open vault")
                } catch (expected: Throwable) {
                    Log.error(tag, "Error in onSaveRequest", expected)
                    callback.onFailure("Unable to open vault")
                }
            }
            return
        }

        completeLockedSave(username, password, targetPackage, targetWebDomain, callback)
    }

    private fun completeLockedSave(
        username: String,
        password: String,
        targetPackage: String?,
        targetWebDomain: String?,
        callback: SaveCallback,
    ) {
        if (!VaultSession.isBiometricKeyConfigured(applicationContext)) {
            callback.onFailure("Unable to open vault")
            return
        }
        val token =
            AutofillPendingSaveStore.put(
                PendingAutofillSave(
                    username = username,
                    password = password,
                    targetPackage = targetPackage,
                    targetWebDomain = targetWebDomain,
                ),
            )
        val saveIntent =
            Intent(applicationContext, AutofillAuthActivity::class.java).apply {
                action = AutofillAuthActivity.ACTION_SAVE
                putExtra(AutofillAuthActivity.EXTRA_FLOW, AutofillAuthActivity.FLOW_SAVE)
                putExtra(AutofillAuthActivity.EXTRA_SAVE_TOKEN, token)
            }
        val pendingIntent =
            PendingIntent.getActivity(
                applicationContext,
                token.hashCode(),
                saveIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        callback.onSuccess(pendingIntent.intentSender)
    }

    private fun createPresentations(
        text: String,
        inlineSpec: InlinePresentationSpec?,
    ): Presentations = createAutofillPresentations(applicationContext, text, inlineSpec)

    private fun matchesContext(
        storedSite: String,
        currentPkg: String?,
        currentWeb: String?,
    ): Boolean = autofillSiteMatches(storedSite, currentPkg, currentWeb)
}

@Suppress("LongParameterList")
internal fun buildLockedFillAuthIntent(
    context: Context,
    authTarget: String,
    entryId: Long?,
    usernameId: AutofillId?,
    passwordId: AutofillId?,
    targetPackage: String?,
    targetWebDomain: String?,
    inlineSpecs: List<InlinePresentationSpec>?,
    maxInline: Int,
): Intent =
    Intent(context, AutofillAuthActivity::class.java).apply {
        action = AutofillAuthActivity.ACTION_FILL
        putExtra(AutofillAuthActivity.EXTRA_FLOW, AutofillAuthActivity.FLOW_FILL)
        putExtra(AutofillAuthActivity.EXTRA_AUTH_TARGET, authTarget)
        entryId?.let { putExtra(AutofillAuthActivity.EXTRA_ENTRY_ID, it) }
        usernameId?.let { putExtra(AutofillAuthActivity.EXTRA_USERNAME_ID, it) }
        passwordId?.let { putExtra(AutofillAuthActivity.EXTRA_PASSWORD_ID, it) }
        targetPackage?.let { putExtra(AutofillAuthActivity.EXTRA_TARGET_PACKAGE, it) }
        targetWebDomain?.let { putExtra(AutofillAuthActivity.EXTRA_TARGET_WEB_DOMAIN, it) }
        if (!inlineSpecs.isNullOrEmpty()) {
            putParcelableArrayListExtra(AutofillAuthActivity.EXTRA_INLINE_SPECS, ArrayList(inlineSpecs))
        }
        putExtra(AutofillAuthActivity.EXTRA_MAX_INLINE, maxInline)
    }

internal fun buildLockedDataset(
    usernameId: AutofillId?,
    passwordId: AutofillId?,
    presentations: Presentations,
    authentication: IntentSender,
): Dataset {
    val datasetBuilder = Dataset.Builder()
    if (usernameId != null) {
        datasetBuilder.setField(usernameId, Field.Builder().setPresentations(presentations).build())
    }
    if (passwordId != null) {
        datasetBuilder.setField(passwordId, Field.Builder().setPresentations(presentations).build())
    }
    datasetBuilder.setAuthentication(authentication)
    return datasetBuilder.build()
}

internal fun assembleLockedFillResponse(
    singleMatch: Boolean,
    usernameId: AutofillId?,
    passwordId: AutofillId?,
    presentations: Presentations,
    authentication: IntentSender,
): FillResponse {
    val responseBuilder = FillResponse.Builder()
    if (singleMatch) {
        responseBuilder.addDataset(
            buildLockedDataset(
                usernameId = usernameId,
                passwordId = passwordId,
                presentations = presentations,
                authentication = authentication,
            ),
        )
    } else {
        val authIds = listOfNotNull(usernameId, passwordId).distinct().toTypedArray()
        responseBuilder.setAuthentication(authIds, authentication, presentations)
    }
    if (passwordId != null) {
        responseBuilder.setSaveInfo(buildAutofillSaveInfo(usernameId, passwordId))
    }
    return responseBuilder.build()
}

private const val REQUEST_CODE_HASH_SEED = 17
private const val REQUEST_CODE_HASH_MULTIPLIER = 31

internal fun autofillRequestCode(
    targetPackage: String?,
    targetWebDomain: String?,
    usernameId: AutofillId?,
    passwordId: AutofillId?,
): Int {
    var hash = REQUEST_CODE_HASH_SEED
    hash = REQUEST_CODE_HASH_MULTIPLIER * hash + (targetPackage?.hashCode() ?: 0)
    hash = REQUEST_CODE_HASH_MULTIPLIER * hash + (targetWebDomain?.hashCode() ?: 0)
    hash = REQUEST_CODE_HASH_MULTIPLIER * hash + (usernameId?.hashCode() ?: 0)
    hash = REQUEST_CODE_HASH_MULTIPLIER * hash + (passwordId?.hashCode() ?: 0)
    return hash
}

internal fun createAutofillPresentations(
    context: Context,
    text: String,
    inlineSpec: InlinePresentationSpec?,
): Presentations {
    val remoteViews = RemoteViews(context.packageName, android.R.layout.simple_list_item_1)
    remoteViews.setTextViewText(android.R.id.text1, text)

    val builder =
        Presentations
            .Builder()
            .setMenuPresentation(remoteViews)

    if (inlineSpec != null) {
        try {
            val styles = UiVersions.getVersions(inlineSpec.style)
            if (styles.contains(UiVersions.INLINE_UI_VERSION_1)) {
                val attributionIntent =
                    PendingIntent.getActivity(
                        context,
                        0,
                        Intent(),
                        PendingIntent.FLAG_IMMUTABLE,
                    )
                val inlineContent: UiVersions.Content =
                    InlineSuggestionUi
                        .newContentBuilder(attributionIntent)
                        .setTitle(text)
                        .setStartIcon(Icon.createWithResource(context, R.drawable.key_24px))
                        .build()
                builder.setInlinePresentation(
                    InlinePresentation(inlineContent.slice, inlineSpec, false),
                )
            }
        } catch (expected: IllegalArgumentException) {
            Log.dev("AutofillService", "Could not create inline presentation", expected)
        }
    }

    return builder.build()
}

internal fun buildPasswordDataset(
    context: Context,
    pass: Password,
    usernameId: AutofillId?,
    passwordId: AutofillId?,
    inlineSpec: InlinePresentationSpec?,
): Dataset {
    val datasetBuilder = Dataset.Builder()
    val identity = pass.username.ifBlank { pass.email }
    val label = pass.name.ifBlank { identity }.ifBlank { "Saved Login" }
    val presentation = createAutofillPresentations(context, label, inlineSpec)

    if (usernameId != null) {
        val field =
            Field
                .Builder()
                .setValue(AutofillValue.forText(identity))
                .setPresentations(presentation)
                .build()
        datasetBuilder.setField(usernameId, field)
    }

    if (passwordId != null) {
        val passField =
            Field
                .Builder()
                .setValue(AutofillValue.forText(pass.password))
                .setPresentations(presentation)
                .build()
        datasetBuilder.setField(passwordId, passField)
    }

    return datasetBuilder.build()
}

@Suppress("LongParameterList")
internal fun buildUnlockedFillResponse(
    context: Context,
    matches: List<Password>,
    usernameId: AutofillId?,
    passwordId: AutofillId?,
    inlineSpecs: List<InlinePresentationSpec>?,
    maxInline: Int,
): FillResponse? {
    if (matches.isEmpty() && passwordId == null) return null
    val responseBuilder = FillResponse.Builder()
    if (passwordId != null) {
        responseBuilder.setSaveInfo(buildAutofillSaveInfo(usernameId, passwordId))
    }
    for ((index, pass) in matches.withIndex()) {
        responseBuilder.addDataset(
            buildPasswordDataset(
                context = context,
                pass = pass,
                usernameId = usernameId,
                passwordId = passwordId,
                inlineSpec = inlineSpecForIndex(inlineSpecs, maxInline, index),
            ),
        )
    }
    return responseBuilder.build()
}

@Suppress("LongParameterList")
internal suspend fun saveAutofillCredential(
    context: Context,
    repository: PasswordRepository,
    username: String,
    password: String,
    targetPackage: String?,
    targetWebDomain: String?,
) {
    val candidates = repository.getAllPasswords()
    val existing = findAutofillSaveTarget(candidates, username, targetPackage, targetWebDomain)
    if (existing != null) {
        repository.upsertPassword(existing.copy(password = password))
    } else {
        repository.upsertPassword(
            newAutofillSavedPassword(username, password, targetPackage, targetWebDomain),
        )
    }
    if (KdbxSyncSettings.enabled(context)) {
        KdbxSyncScheduler.scheduleDebounced(context)
    }
}

/**
 * Builds the [SaveInfo] attached to a fill response so Android invokes
 * [PasswordAutofillService.onSaveRequest] on both new logins and password updates.
 * Keeping [passwordId] required and [usernameId] optional lets save trigger even
 * on two-step or pre-filled-username forms.
 */
internal fun buildAutofillSaveInfo(
    usernameId: AutofillId?,
    passwordId: AutofillId,
): SaveInfo {
    val distinctUserId = usernameId?.takeIf { it != passwordId }
    val saveType =
        if (distinctUserId != null) {
            SaveInfo.SAVE_DATA_TYPE_USERNAME or SaveInfo.SAVE_DATA_TYPE_PASSWORD
        } else {
            SaveInfo.SAVE_DATA_TYPE_PASSWORD
        }
    val builder = SaveInfo.Builder(saveType, arrayOf(passwordId))
    if (distinctUserId != null) {
        builder.setOptionalIds(arrayOf(distinctUserId))
    }
    return builder.build()
}

/**
 * Resolves the [InlinePresentationSpec] for suggestion [index] per Android's
 * `InlineSuggestionsRequest` contract: reuse the last spec when fewer specs than
 * [maxSuggestionCount] are supplied, and return null once the ceiling is reached.
 */
internal fun inlineSpecForIndex(
    specs: List<InlinePresentationSpec>?,
    maxSuggestionCount: Int,
    index: Int,
): InlinePresentationSpec? {
    if (specs.isNullOrEmpty() || index < 0 || index >= maxSuggestionCount) return null
    return specs[minOf(index, specs.lastIndex)]
}

/**
 * True when a stored [storedSite] belongs to the autofill context identified
 * by [currentPkg] (the requesting app) and/or [currentWeb] (the page's web
 * domain). Pure and framework-free so the save/fill matching rules can be
 * unit tested without the vault.
 */
internal fun autofillSiteMatches(
    storedSite: String,
    currentPkg: String?,
    currentWeb: String?,
): Boolean {
    if (currentPkg != null) {
        val normalized = storedSite.trim().lowercase().removeSuffix("/")
        val pkg = currentPkg.lowercase()
        if (normalized == pkg || normalized == "android-app://$pkg") return true
    }

    if (currentWeb != null) {
        return DomainMatch.isSameSiteOrSubdomain(
            DomainMatch.normalizeSite(currentWeb),
            DomainMatch.normalizeSite(storedSite),
        )
    }

    return false
}

/**
 * The existing entry an autofill save for [username] may update, or null when
 * the save must create a new entry.
 */
internal fun findAutofillSaveTarget(
    candidates: List<Password>,
    username: String,
    targetPackage: String?,
    targetWebDomain: String?,
): Password? {
    val identityMatches = candidates.filter { it.username == username || it.email == username }
    if (identityMatches.isEmpty()) return null
    if (targetPackage == null && targetWebDomain == null) return identityMatches.first()
    return identityMatches.firstOrNull { entry ->
        entry.websites.any { site -> autofillSiteMatches(site, targetPackage, targetWebDomain) }
    }
}

/** The fresh entry an autofill save creates when [findAutofillSaveTarget] finds no target. */
internal fun newAutofillSavedPassword(
    username: String,
    password: String,
    targetPackage: String?,
    targetWebDomain: String?,
): Password {
    val looksLikeEmail = username.contains("@")
    return Password(
        name = "Saved Login",
        username = if (looksLikeEmail) "" else username,
        email = if (looksLikeEmail) username else "",
        password = password,
        totpSecret = null,
        websites = listOfNotNull(targetWebDomain ?: targetPackage?.let { "android-app://$it" }),
    )
}
