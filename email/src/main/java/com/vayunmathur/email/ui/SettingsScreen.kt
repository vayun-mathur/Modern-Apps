package com.vayunmathur.email.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.email.R
import com.vayunmathur.email.platform.EmailViewModel
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.ui.R as UiR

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
                viewModel.reauthAccount(email, password)
                AppMessages.show(resources.getString(R.string.password_saved))
            },
        )
    }
}
