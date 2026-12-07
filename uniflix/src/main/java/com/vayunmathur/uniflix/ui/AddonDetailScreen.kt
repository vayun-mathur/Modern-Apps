package com.vayunmathur.uniflix.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.uniflix.platform.AddonsViewModel

/**
 * Per-addon detail host: resolves the row for [addonDbId] from the manager
 * ViewModel and renders the stateless [AddonDetailContent].
 */
@Composable
fun AddonDetailScreen(addonDbId: Long, onBack: () -> Unit) {
    val vm: AddonsViewModel = viewModel()
    val rows by vm.addons.collectAsState()
    val row = rows.firstOrNull { it.entity.dbId == addonDbId }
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
}
