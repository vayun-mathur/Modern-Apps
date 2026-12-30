package com.vayunmathur.communicate.ui

import android.Manifest
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.data.CommunicateContact
import com.vayunmathur.communicate.data.CommunicatePrefs
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.LineChoice
import com.vayunmathur.communicate.data.googlevoice.call.GoogleVoiceCallManager
import com.vayunmathur.communicate.data.loadContacts
import com.vayunmathur.communicate.data.placeCall
import com.vayunmathur.library.ui.AppScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DialerScreen() {
    val context = LocalContext.current
    val prefs = remember(context) { CommunicatePrefs.get(context) }
    val scope = rememberCoroutineScope()
    val lineChoices = rememberLineChoices()
    val persistedLineKey by prefs
        .dialerSelectedLineKeyFlow()
        .collectAsState(initial = prefs.dialerSelectedLineKey())
    var localSelectedLineKey by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedLine =
        remember(lineChoices, localSelectedLineKey, persistedLineKey) {
            resolveDialerLineChoice(
                lineChoices = lineChoices,
                localSelectedKey = localSelectedLineKey,
                persistedKey = persistedLineKey,
            )
        }

    fun place(target: String) {
        if (target.isBlank()) return
        val choice = selectedLine
        if (choice is LineChoice.GoogleVoice) {
            GoogleVoiceCallManager.init(context)
        }
        CommunicateRepository.placeCall(context, choice, target)
    }

    var isRefreshing by remember { mutableStateOf(false) }
    AppScaffold(
        title = stringResource(R.string.dialer_title),
        isRefreshing = isRefreshing,
        actions = {
            val sel = selectedLine
            if (lineChoices.size > 1 && sel != null) {
                LineSelector(
                    choices = lineChoices,
                    selected = sel,
                    onSelect = { choice ->
                        val key = lineChoiceKey(choice)
                        localSelectedLineKey = key
                        scope.launch { prefs.setDialerSelectedLineKey(key) }
                    },
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
        },
    ) { padding ->
        DefaultDialerGate(modifier = Modifier.padding(padding)) { roleRevision ->
            Column(
                modifier =
                    Modifier
                        .padding(padding)
                        .fillMaxSize(),
            ) {
                PermissionGate(
                    permission = Manifest.permission.READ_CONTACTS,
                    message = stringResource(R.string.permission_contacts_message),
                    modifier = Modifier.weight(1f),
                ) { permissionRevision ->
                    val contacts =
                        produceState<List<CommunicateContact>?>(
                            initialValue = null,
                            roleRevision,
                            permissionRevision,
                        ) {
                            value = withContext(Dispatchers.IO) { CommunicateRepository.loadContacts(context) }
                        }
                    androidx.compose.runtime.SideEffect { isRefreshing = contacts.value == null }
                    // Keyed on the contact list only: the query must never re-run the provider query.
                    val rows = contacts.value
                    DialerContent(
                        contacts = rows.orEmpty(),
                        onPlace = ::place,
                        selectedLine = selectedLine,
                        modifier = Modifier.weight(1f),
                        hasLoaded = rows != null,
                    )
                }
            }
        }
    }
}

internal fun resolveDialerLineChoice(
    lineChoices: List<LineChoice>,
    localSelectedKey: String?,
    persistedKey: String?,
): LineChoice? {
    if (lineChoices.isEmpty()) return null
    if (localSelectedKey != null) {
        lineChoices.firstOrNull { lineChoiceKey(it) == localSelectedKey }?.let { return it }
    }
    if (persistedKey != null) {
        lineChoices.firstOrNull { lineChoiceKey(it) == persistedKey }?.let { return it }
    }
    return lineChoices.firstOrNull { it is LineChoice.GoogleVoice } ?: lineChoices.firstOrNull()
}

internal fun lineChoiceKey(choice: LineChoice): String =
    when (choice) {
        is LineChoice.Sim -> "sim:${choice.subscriptionId}"
        LineChoice.GoogleVoice -> "gv"
        LineChoice.WhatsApp -> "wa"
        LineChoice.Signal -> "signal"
        LineChoice.Rcs -> "rcs"
    }
