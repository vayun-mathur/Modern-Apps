package com.vayunmathur.communicate.ui

import android.app.role.RoleManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.communicate.R
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.AppMessages

@Composable
fun RoleGate(
    roleName: String,
    message: String,
    actionLabel: String,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit,
    content: @Composable (Int) -> Unit,
) {
    val context = LocalContext.current
    val roleRequestFailedMessage = stringResource(R.string.role_request_failed)
    val roleManager: RoleManager? = remember(context) {
        runCatching { context.getSystemService(RoleManager::class.java) }.getOrNull()
    }
    var roleRevision by remember { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { roleRevision++ }
    val available = roleManager?.isRoleAvailable(roleName) == true
    val held = roleManager?.isRoleHeld(roleName) == true

    if (held) {
        content(roleRevision)
    } else {
        RoleGatePrompt(
            message = message,
            actionLabel = actionLabel,
            available = available,
            icon = icon,
            onRequest = {
                val manager = roleManager ?: return@RoleGatePrompt
                runCatching {
                    launcher.launch(manager.createRequestRoleIntent(roleName))
                }.onFailure { error ->
                    Log.status("RoleGate", "Failed launching role request for $roleName", error)
                    AppMessages.show(roleRequestFailedMessage)
                }
            },
            modifier = modifier,
        )
    }
}

@Composable
internal fun RoleGatePrompt(
    message: String,
    actionLabel: String,
    available: Boolean,
    icon: @Composable () -> Unit,
    onRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EmptyState(
        title = stringResource(R.string.default_app_title),
        message = if (available) message else stringResource(R.string.default_role_unavailable),
        icon = icon,
        action = if (available) {
            {
                Button(onClick = onRequest) {
                    Text(actionLabel)
                }
            }
        } else {
            null
        },
        modifier = modifier.fillMaxSize(),
    )
}
