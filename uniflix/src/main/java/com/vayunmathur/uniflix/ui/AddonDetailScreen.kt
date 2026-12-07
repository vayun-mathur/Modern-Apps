package com.vayunmathur.uniflix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.uniflix.R
import com.vayunmathur.uniflix.platform.AddonsViewModel

/**
 * Per-addon detail host: resolves the row for [addonDbId] from the manager
 * ViewModel and renders the stateless [AddonDetailContent]. When sign-in
 * raised an Arkose challenge for this addon, the [ArkoseChallengeDialog]
 * is shown over the detail; its solved token retries the same sign-in.
 */
@Composable
fun AddonDetailScreen(addonDbId: Long, onBack: () -> Unit) {
    val vm: AddonsViewModel = viewModel()
    val rows by vm.addons.collectAsState()
    val row = rows.firstOrNull { it.entity.dbId == addonDbId }
    val messenger = rememberMessenger()
    val cancelledMessage = stringResource(R.string.arkose_security_check_cancelled)
    AddonDetailContent(
        row = row,
        onBack = onBack,
        onToggleEnabled = { vm.setEnabled(it, !it.entity.enabled) },
        onToggleDefault = { if (it.isDefault) vm.clearDefault() else vm.setDefault(it) },
        onTest = { vm.testAddon(it) },
        onRefresh = { vm.refreshManifest(it) },
        onSaveConfig = { dbId, config -> vm.updateConfig(dbId, config) },
        onRemove = { vm.remove(it); onBack() },
        onSignIn = { dbId, username, password -> vm.signInAddon(dbId, username, password) },
        onSignOut = { dbId -> vm.signOutAddon(dbId) },
        onCopyDiagnostics = { vm.copyAddonDiagnostics(it) },
        signingIn = vm.signingInDbId == addonDbId,
    )
    val challenge = vm.arkoseChallenge?.takeIf { it.dbId == addonDbId }
    if (challenge != null) {
        ArkoseChallengeDialog(
            siteKey = challenge.siteKey,
            apiDomain = challenge.apiDomain,
            blob = challenge.blob,
            language = challenge.language,
            onToken = { token -> vm.signInWithArkoseToken(token) },
            onDismiss = {
                vm.dismissArkoseChallenge()
                messenger.show(cancelledMessage)
            },
        )
    }
}
