package com.harugon.autolyrics.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.autolyrics.R
import com.harugon.updater.UpdateError
import com.harugon.updater.UpdateManager
import com.harugon.updater.UpdateSettings
import com.harugon.updater.UpdateState
import com.harugon.updater.UpdateStatus
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

/** 設定画面に表示する、独自アップデータ（:updater）の状態と設定。 */
@Composable
internal fun UpdateSettingsSection(manager: UpdateManager) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by manager.state.collectAsStateWithLifecycle()
    val settings by manager.settings.collectAsStateWithLifecycle(initialValue = UpdateSettings())
    val lastChecked by manager.lastCheckedAt.collectAsStateWithLifecycle(initialValue = null)
    val hasToken by manager.hasAccessToken.collectAsStateWithLifecycle(initialValue = false)
    val history by manager.history.collectAsStateWithLifecycle(initialValue = emptyList())
    var canInstall by remember { mutableStateOf(manager.canRequestPackageInstalls()) }
    var showTokenDialog by remember { mutableStateOf(false) }

    LifecycleResumeEffect(manager) {
        canInstall = manager.canRequestPackageInstalls()
        onPauseOrDispose {}
    }

    val busy = state.status.isBusy

    Section(R.string.section_self_update) {
        Text(statusText(state, manager.installedVersionCode))
        state.target?.let { target ->
            Body(stringResource(R.string.updater_available_version, target.versionName, target.versionCode))
        }
        if (state.status == UpdateStatus.DOWNLOADING) {
            val progress = state.progress
            if (progress != null) {
                LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        Body(
            stringResource(
                R.string.updater_last_checked,
                lastChecked?.let(::formatTime) ?: stringResource(R.string.updater_not_checked),
            ),
        )
        when (state.status) {
            UpdateStatus.UPDATE_AVAILABLE, UpdateStatus.READY_TO_INSTALL ->
                Button({ scope.launch { manager.downloadAndInstall() } }, ButtonDefaults.shapes(), enabled = !busy) {
                    Text(stringResource(R.string.updater_update_now))
                }
            UpdateStatus.FAILED, UpdateStatus.PENDING_USER_ACTION ->
                Button({ scope.launch { manager.retryInstall() } }, ButtonDefaults.shapes(), enabled = !busy) {
                    Text(stringResource(R.string.updater_retry))
                }
            else ->
                FilledTonalButton({ scope.launch { manager.checkNow() } }, ButtonDefaults.shapes(), enabled = !busy) {
                    Text(stringResource(R.string.updater_check_now))
                }
        }

        if (!canInstall) {
            Body(stringResource(R.string.updater_allow_install_note))
            Button(
                { context.startActivity(manager.unknownSourcesSettingsIntent()) },
                ButtonDefaults.shapes(),
            ) {
                Text(stringResource(R.string.updater_allow_install))
            }
        }

        Toggle(R.string.updater_auto, settings.autoUpdate) { on ->
            scope.launch { manager.updateSettings { it.copy(autoUpdate = on) } }
        }
        Body(stringResource(R.string.updater_auto_note))
        Toggle(R.string.updater_on_launch, settings.checkOnLaunch) { on ->
            scope.launch { manager.updateSettings { it.copy(checkOnLaunch = on) } }
        }
        Toggle(R.string.updater_wifi_only, settings.unmeteredOnly) { on ->
            scope.launch { manager.updateSettings { it.copy(unmeteredOnly = on) } }
        }
        Toggle(R.string.updater_silent, settings.silentUpdate) { on ->
            scope.launch { manager.updateSettings { it.copy(silentUpdate = on) } }
        }
        Body(stringResource(R.string.updater_silent_note))

        FilledTonalButton({ showTokenDialog = true }, ButtonDefaults.shapes()) {
            Text(stringResource(R.string.updater_token_title))
        }
        Body(stringResource(if (hasToken) R.string.updater_token_set else R.string.updater_token_unset))

        if (history.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.updater_history), style = MaterialTheme.typography.titleSmall)
                history.take(5).forEach { entry ->
                    Body(
                        stringResource(
                            R.string.updater_history_row,
                            formatTime(entry.atEpochMillis),
                            entry.versionName,
                            entry.versionCode,
                            entry.result,
                        ),
                    )
                }
            }
        }
    }

    if (showTokenDialog) {
        AccessTokenDialog(
            hasToken = hasToken,
            onDismiss = { showTokenDialog = false },
            onSave = { token ->
                scope.launch { manager.setAccessToken(token) }
                showTokenDialog = false
            },
        )
    }
}

@Composable
private fun AccessTokenDialog(hasToken: Boolean, onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.updater_token_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.trim() },
                label = { Text(stringResource(R.string.updater_token_label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton({ onSave(text) }, ButtonDefaults.shapes(), enabled = text.isNotEmpty()) {
                Text(stringResource(R.string.updater_save))
            }
        },
        dismissButton = {
            if (hasToken) {
                TextButton({ onSave(null) }, ButtonDefaults.shapes()) { Text(stringResource(R.string.updater_delete_token)) }
            } else {
                TextButton(onDismiss, ButtonDefaults.shapes()) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

@Composable
private fun statusText(state: UpdateState, installedVersionCode: Long): String = when (state.status) {
    UpdateStatus.IDLE, UpdateStatus.UP_TO_DATE -> stringResource(R.string.updater_status_up_to_date, installedVersionCode)
    UpdateStatus.CHECKING -> stringResource(R.string.updater_status_checking)
    UpdateStatus.DISABLED -> stringResource(R.string.updater_status_disabled)
    UpdateStatus.UPDATE_AVAILABLE -> stringResource(R.string.updater_status_available)
    UpdateStatus.DOWNLOADING -> stringResource(R.string.updater_status_downloading)
    UpdateStatus.VERIFYING -> stringResource(R.string.updater_status_verifying)
    UpdateStatus.READY_TO_INSTALL -> stringResource(R.string.updater_status_ready)
    UpdateStatus.INSTALLING -> stringResource(R.string.updater_status_installing)
    UpdateStatus.PENDING_USER_ACTION -> stringResource(R.string.updater_status_pending)
    UpdateStatus.SUCCESS -> stringResource(R.string.updater_status_success)
    UpdateStatus.ERROR, UpdateStatus.FAILED -> errorText(state.error)
}

@Composable
private fun errorText(error: UpdateError?): String = when (error) {
    UpdateError.NETWORK -> stringResource(R.string.updater_error_network)
    UpdateError.SERVER -> stringResource(R.string.updater_error_server)
    UpdateError.UNAUTHORIZED -> stringResource(R.string.updater_error_unauthorized)
    UpdateError.STORAGE -> stringResource(R.string.updater_error_storage)
    UpdateError.VERIFICATION -> stringResource(R.string.updater_error_verification)
    UpdateError.INSTALL -> stringResource(R.string.updater_error_install)
    UpdateError.PERMISSION -> stringResource(R.string.updater_error_permission)
    UpdateError.UNKNOWN, null -> stringResource(R.string.updater_error_unknown)
}

private fun formatTime(ms: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))
