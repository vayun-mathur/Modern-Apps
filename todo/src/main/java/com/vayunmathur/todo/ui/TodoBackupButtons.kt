package com.vayunmathur.todo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.ui.BackupButtons
import com.vayunmathur.todo.data.todoDbConfigs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Binds the repository-backed config to the shared backup buttons, loading KeyStore off-main. */
@Composable
fun TodoBackupButtons() {
    val context = LocalContext.current
    val dbConfigs by produceState<List<Pair<String, String>>?>(initialValue = null, key1 = context) {
        value = withContext(Dispatchers.IO) { todoDbConfigs(context.applicationContext) }
    }
    val readyConfigs = dbConfigs ?: return
    BackupButtons(
        dbConfigs = readyConfigs,
        // TodoSettings lives in the shared datastore_default file; omitting it drops
        // settings on manual restore.
        datastoreNames = listOf("datastore_default"),
        dbCodec = SqlCipherDbCodec,
        extraFiles = emptyList(),
    )
}
