package com.vayunmathur.email.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.email.Navigation
import com.vayunmathur.email.Route
import com.vayunmathur.email.data.EmailSettings
import com.vayunmathur.email.data.needsReauth
import com.vayunmathur.email.platform.addAccountEntries
import com.vayunmathur.email.platform.EmailViewModel
import com.vayunmathur.email.platform.IntentState
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack

@Composable
fun MainContent(viewModel: EmailViewModel) {
    val accounts by viewModel.accounts.collectAsStateWithLifecycle(emptyList())
    val hasLoaded by viewModel.hasLoaded.collectAsStateWithLifecycle()
    // Contextual notification ask (todo/files pattern: system request only at
    // first use, never on first frame): once a first account exists, mail
    // notifications become relevant, so ask once then and persist that we asked.
    val context = LocalContext.current
    val settings = remember(context) { EmailSettings.get(context) }
    val hasAskedNotifications by settings.hasAskedNotifications.collectAsStateWithLifecycle()
    val notificationsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {}
    LaunchedEffect(accounts.isNotEmpty(), hasAskedNotifications) {
        if (accounts.isNotEmpty() && !hasAskedNotifications &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            settings.setHasAskedNotifications()
            if (ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    // Restored accounts arrive without credentials (passwords are sealed
    // by the old device's Keystore and never back up): prompt once per
    // launch until each is re-authenticated in Settings, rather than
    // letting sync fail silently.
    val needsReauthAccounts = accounts.filter { it.needsReauth() }
    LaunchedEffect(needsReauthAccounts.map { it.email }) {
        if (needsReauthAccounts.isNotEmpty()) {
            com.vayunmathur.library.util.AppMessages.show(
                context.getString(com.vayunmathur.email.R.string.accounts_restored_need_password),
            )
        }
    }
    val navigationRoute = IntentState.navigationRoute
    // Hold an EML viewer URI locally while no accounts exist so clearing
    // IntentState (or rotation/process death) does not drop back to AddAccount.
    var standaloneEmlUri by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(navigationRoute, hasLoaded, accounts.isEmpty()) {
        val pendingEml = standaloneEmlUri
        if (hasLoaded && accounts.isEmpty() && navigationRoute is Route.EmlViewer) {
            standaloneEmlUri = navigationRoute.uriString
            IntentState.navigationRoute = null
        } else if (accounts.isNotEmpty() && pendingEml != null) {
            IntentState.navigationRoute = Route.EmlViewer(pendingEml)
            standaloneEmlUri = null
        }
    }

    if (hasLoaded && accounts.isEmpty()) {
        val emlUri = standaloneEmlUri
        if (emlUri != null) {
            EmlViewerScreen(
                uriString = emlUri,
                onBack = { standaloneEmlUri = null },
                onComposeForward = { _, _ -> },
            )
        } else {
            // First-run gate: no account yet, so there is no main graph to
            // push the add-account form onto. Host the same two destinations
            // on a gate-local stack instead; saving an account fills
            // `accounts` and swaps this for the main Navigation, so the
            // form's onAccountAdded has nothing to do here. The picker is
            // the gate root and keeps its no-back presentation.
            val gateStack = rememberNavBackStack<Route>(Route.AddAccount)
            MainNavigation(gateStack) {
                addAccountEntries(gateStack, onPickBack = null, onAccountAdded = {})
            }
        }
    } else {
        Navigation(viewModel = viewModel)
    }
}
