package com.vayunmathur.email.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.email.R
import com.vayunmathur.email.platform.EmailViewModel
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.util.AppMessages

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: EmailViewModel, onBack: () -> Unit) {
    val accounts by viewModel.accounts.collectAsStateWithLifecycle(emptyList())
    val blocked by viewModel.blockedSenders.collectAsStateWithLifecycle(emptyList())
    val context = LocalContext.current
    val resources = LocalResources.current
    val settings = remember(context) { com.vayunmathur.email.data.EmailSettings.get(context) }
    val loadRemoteImages by settings.loadRemoteImages.collectAsStateWithLifecycle()
    DetailScaffold(
        title = stringResource(UiR.string.settings),
        onNavigateBack = onBack,
    ) {
        SettingsContent(
            accounts = accounts,
            blocked = blocked,
            loadRemoteImages = loadRemoteImages,
            onLoadRemoteImagesChange = { settings.setLoadRemoteImages(it) },
            onSaveSignature = { email, sig ->
                viewModel.setSignature(email, sig)
                AppMessages.show(resources.getString(R.string.signature_saved))
            },
            onAllowInsecureChange = { email, v -> viewModel.setAllowInsecureCertificates(email, v) },
            onUnblock = { viewModel.unblockSender(it) },
            onReauth = { email, password ->
                viewModel.reauthAccount(email, password) { ok ->
                    AppMessages.show(
                        if (ok) {
                            resources.getString(R.string.password_saved)
                        } else {
                            resources.getString(R.string.save_failed, resources.getString(R.string.unknown_error))
                        },
                    )
                }
            },
        )
    }
}
