package com.vayunmathur.code.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.code.R
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconMerge
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconRemove
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.OverflowMenu
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton

/** Every value the git panel draws, so previews can supply literals. */
data class GitValues(
    val isRepo: Boolean,
    val busy: Boolean,
    val message: String?,
    val branch: String,
    val branches: List<String>,
    val staged: List<String>,
    val unstaged: List<String>,
    val isClean: Boolean,
    val username: String,
    val token: String,
    val authorName: String,
    val authorEmail: String,
)

/** The git panel's callbacks, grouped so the content stays stateless. */
class GitActions(
    val onClearMessage: () -> Unit,
    val onInit: () -> Unit,
    val onClone: (String) -> Unit,
    val onCheckout: (String) -> Unit,
    val onNewBranch: () -> Unit,
    val onPull: () -> Unit,
    val onPush: () -> Unit,
    val onCommit: (String) -> Unit,
    val onStage: (String) -> Unit,
    val onUnstage: (String) -> Unit,
    val onLoadDiff: (String, Boolean) -> Unit,
    val onLoadSideBySideDiff: (String, Boolean) -> Unit,
    val onUsername: (String) -> Unit,
    val onToken: (String) -> Unit,
    val onAuthorName: (String) -> Unit,
    val onAuthorEmail: (String) -> Unit,
)

/** Stateless git panel body, rendered directly by screenshot previews. */
@Composable
fun GitContent(
    values: GitValues,
    actions: GitActions,
    modifier: Modifier = Modifier,
) {
    val dismissErrorCd = stringResource(R.string.dismiss_error)
    Column(modifier.verticalScroll(rememberScrollState())) {
        values.message?.let { message ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                IconButton(
                    onClick = actions.onClearMessage,
                    modifier = Modifier.semantics { contentDescription = dismissErrorCd },
                ) { IconClose(Modifier.clearAndSetSemantics {}) }
            }
        }

        if (values.isRepo) {
            RepoSection(values, actions)
        } else {
            NoRepoSection(values.busy, actions)
        }

        CredentialsSection(values, actions)
    }
}

@Composable
private fun NoRepoSection(
    busy: Boolean,
    actions: GitActions,
) {
    var cloneUrl by rememberSaveable { mutableStateOf("") }
    SettingsSection(title = stringResource(R.string.source_control)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.not_a_git_repo),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = actions.onInit, enabled = !busy) { Text(stringResource(R.string.git_init)) }
            HorizontalDivider()
            OutlinedTextField(
                value = cloneUrl,
                onValueChange = { cloneUrl = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.clone_url_hint)) },
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions =
                    KeyboardActions(
                        onDone = { if (!busy && cloneUrl.isNotBlank()) actions.onClone(cloneUrl.trim()) },
                    ),
            )
            Button(
                onClick = { actions.onClone(cloneUrl.trim()) },
                enabled = !busy && cloneUrl.isNotBlank(),
            ) { Text(stringResource(R.string.git_clone)) }
        }
    }
}

@Composable
private fun RepoSection(
    values: GitValues,
    actions: GitActions,
) {
    var message by rememberSaveable { mutableStateOf("") }

    SettingsSection(title = stringResource(R.string.branch)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconMerge(Modifier.clearAndSetSemantics {})
            Spacer(Modifier.size(8.dp))
            Text(
                values.branch,
                Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            OverflowMenu(icon = { Text(stringResource(R.string.switch_branch)) }) {
                values.branches.forEach { branch ->
                    Item(text = branch) { actions.onCheckout(branch) }
                }
            }
            TextButton(onClick = actions.onNewBranch, enabled = !values.busy) {
                Text(stringResource(R.string.new_branch))
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = actions.onPull, enabled = !values.busy) { Text(stringResource(R.string.git_pull)) }
            Button(onClick = actions.onPush, enabled = !values.busy) { Text(stringResource(R.string.git_push)) }
        }
    }

    SettingsSection(title = stringResource(R.string.commit)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = message,
                onValueChange = { message = it },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 4,
                placeholder = { Text(stringResource(R.string.commit_message)) },
            )
            Button(
                onClick = {
                    actions.onCommit(message.trim())
                    message = ""
                },
                enabled = !values.busy && message.isNotBlank() && values.staged.isNotEmpty(),
            ) { Text(stringResource(R.string.commit)) }
        }
    }

    ChangeList(
        title = stringResource(R.string.staged_changes),
        paths = values.staged,
        staged = true,
        busy = values.busy,
        actions = actions,
    )
    ChangeList(
        title = stringResource(R.string.changes),
        paths = values.unstaged,
        staged = false,
        busy = values.busy,
        actions = actions,
    )
    if (values.isClean) {
        Text(
            stringResource(R.string.no_changes),
            Modifier.padding(16.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ChangeList(
    title: String,
    paths: List<String>,
    staged: Boolean,
    busy: Boolean,
    actions: GitActions,
) {
    if (paths.isEmpty()) return
    Text(
        text = title,
        modifier =
            Modifier
                .padding(start = 16.dp, top = 12.dp, bottom = 4.dp)
                .semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
    paths.forEach { path ->
        val actionCd =
            stringResource(
                if (staged) R.string.git_unstage_file_cd else R.string.git_stage_file_cd,
                path,
            )
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable { actions.onLoadDiff(path, staged) }
                .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(path, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            OverflowMenu(icon = { IconMoreVert() }) {
                Item(text = stringResource(R.string.diff)) { actions.onLoadDiff(path, staged) }
                Item(text = stringResource(R.string.side_by_side)) { actions.onLoadSideBySideDiff(path, staged) }
            }
            if (staged) {
                IconButton(
                    onClick = { actions.onUnstage(path) },
                    enabled = !busy,
                    modifier = Modifier.semantics { contentDescription = actionCd },
                ) { IconRemove(Modifier.clearAndSetSemantics {}) }
            } else {
                IconButton(
                    onClick = { actions.onStage(path) },
                    enabled = !busy,
                    modifier = Modifier.semantics { contentDescription = actionCd },
                ) { IconAdd(Modifier.clearAndSetSemantics {}) }
            }
        }
    }
}

@Composable
private fun CredentialsSection(
    values: GitValues,
    actions: GitActions,
) {
    SettingsSection(title = stringResource(R.string.git_credentials)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = values.username,
                onValueChange = actions.onUsername,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.git_username)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            OutlinedTextField(
                value = values.token,
                onValueChange = actions.onToken,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.git_token)) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next,
                    ),
            )
            OutlinedTextField(
                value = values.authorName,
                onValueChange = actions.onAuthorName,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.git_author_name)) },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.PersonName,
                        imeAction = ImeAction.Next,
                    ),
            )
            OutlinedTextField(
                value = values.authorEmail,
                onValueChange = actions.onAuthorEmail,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.git_author_email)) },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Done,
                    ),
            )
        }
    }
}
