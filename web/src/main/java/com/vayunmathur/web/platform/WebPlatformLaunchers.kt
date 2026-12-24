package com.vayunmathur.web.platform

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.CompletableDeferred

/** Bundle of Compose-hosted ActivityResult launchers shared by browser tabs and `PwaBrowser`. */
class WebPlatformLaunchers(
    val requestBluetoothPermissions: suspend () -> Boolean = { false },
    val requestNotificationPermission: suspend () -> Boolean = { true },
    val safLauncher: WebSafLauncher = NoOpSafLauncher,
    val launchContactPicker: suspend () -> Uri? = { null },
)

private class CreateDocumentRequest(
    val suggestedName: String,
    val mimeType: String,
)

private class CreateDocumentWithMimeContract : ActivityResultContract<CreateDocumentRequest, Uri?>() {
    override fun createIntent(context: Context, input: CreateDocumentRequest): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = input.mimeType
            putExtra(Intent.EXTRA_TITLE, input.suggestedName)
        }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

private class PickContactNoPermissionContract : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(Intent.ACTION_PICK, ContactsContract.Contacts.CONTENT_URI)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

/**
 * Registers all on-demand ActivityResult launchers needed by Hardware + Platform Web APIs:
 * - Bluetooth runtime permissions (`BLUETOOTH_SCAN` + `BLUETOOTH_CONNECT`, only on `requestDevice`)
 * - Android 13+ `POST_NOTIFICATIONS` (only on `Notification.requestPermission`)
 * - SAF `ACTION_OPEN_DOCUMENT` / `ACTION_CREATE_DOCUMENT` / `ACTION_OPEN_DOCUMENT_TREE`
 * - System Contact Picker (`ACTION_PICK`, zero `READ_CONTACTS` permission)
 */
@Composable
internal fun rememberWebPlatformLaunchers(): WebPlatformLaunchers {
    val requestBluetooth = rememberBluetoothPermissionRequester()

    val pendingNotif = remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        pendingNotif.value?.complete(granted)
        pendingNotif.value = null
    }

    val pendingOpenFiles = remember { mutableStateOf<CompletableDeferred<List<Uri>?>?>(null) }
    val openFilesLauncher = rememberLauncherForActivityResult(FilePickerContract()) { uris ->
        pendingOpenFiles.value?.complete(uris?.toList())
        pendingOpenFiles.value = null
    }

    val pendingCreateFile = remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    val createFileLauncher = rememberLauncherForActivityResult(CreateDocumentWithMimeContract()) { uri ->
        pendingCreateFile.value?.complete(uri)
        pendingCreateFile.value = null
    }

    val pendingOpenDir = remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    val openDirLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        pendingOpenDir.value?.complete(uri)
        pendingOpenDir.value = null
    }

    val pendingContact = remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    val contactLauncher = rememberLauncherForActivityResult(PickContactNoPermissionContract()) { uri ->
        pendingContact.value?.complete(uri)
        pendingContact.value = null
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingNotif.value?.complete(false)
            pendingNotif.value = null
            pendingOpenFiles.value?.complete(null)
            pendingOpenFiles.value = null
            pendingCreateFile.value?.complete(null)
            pendingCreateFile.value = null
            pendingOpenDir.value?.complete(null)
            pendingOpenDir.value = null
            pendingContact.value?.complete(null)
            pendingContact.value = null
        }
    }

    return remember(
        requestBluetooth,
        notifLauncher,
        openFilesLauncher,
        createFileLauncher,
        openDirLauncher,
        contactLauncher,
    ) {
        val saf = object : WebSafLauncher {
            override suspend fun openFiles(request: FilePickerRequest): List<Uri>? {
                pendingOpenFiles.value?.complete(null)
                val def = CompletableDeferred<List<Uri>?>()
                pendingOpenFiles.value = def
                runCatching { openFilesLauncher.launch(request) }.onFailure {
                    pendingOpenFiles.value = null
                    def.complete(null)
                }
                return def.await()
            }

            override suspend fun createFile(suggestedName: String, mimeType: String): Uri? {
                pendingCreateFile.value?.complete(null)
                val def = CompletableDeferred<Uri?>()
                pendingCreateFile.value = def
                runCatching { createFileLauncher.launch(CreateDocumentRequest(suggestedName, mimeType)) }.onFailure {
                    pendingCreateFile.value = null
                    def.complete(null)
                }
                return def.await()
            }

            override suspend fun openDirectory(): Uri? {
                pendingOpenDir.value?.complete(null)
                val def = CompletableDeferred<Uri?>()
                pendingOpenDir.value = def
                runCatching { openDirLauncher.launch(null) }.onFailure {
                    pendingOpenDir.value = null
                    def.complete(null)
                }
                return def.await()
            }
        }
        WebPlatformLaunchers(
            requestBluetoothPermissions = requestBluetooth,
            requestNotificationPermission = {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    true
                } else {
                    pendingNotif.value?.complete(false)
                    val def = CompletableDeferred<Boolean>()
                    pendingNotif.value = def
                    runCatching { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }.onFailure {
                        pendingNotif.value = null
                        def.complete(false)
                    }
                    def.await()
                }
            },
            safLauncher = saf,
            launchContactPicker = {
                pendingContact.value?.complete(null)
                val def = CompletableDeferred<Uri?>()
                pendingContact.value = def
                runCatching { contactLauncher.launch(Unit) }.onFailure {
                    pendingContact.value = null
                    def.complete(null)
                }
                def.await()
            },
        )
    }
}
