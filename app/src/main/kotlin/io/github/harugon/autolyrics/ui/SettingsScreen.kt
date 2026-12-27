package io.github.harugon.autolyrics.ui

import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.harugon.autolyrics.R
import io.github.harugon.autolyrics.core.storage.AppSettings
import io.github.harugon.autolyrics.core.storage.ThemeMode
import kotlin.math.roundToInt

private val knownPlayers = listOf(
    "com.apple.android.music",
    "com.spotify.music",
    "com.google.android.apps.youtube.music",
    "com.amazon.mp3",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    accessGranted: Boolean,
    seenPlayers: Set<String>,
    onChange: ((AppSettings) -> AppSettings) -> Unit,
    onOpenAccess: () -> Unit,
    onPinWidget: () -> Unit,
    onClearCache: () -> Unit,
    onClearMatches: () -> Unit,
) {
    val context = LocalContext.current
    var confirming by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(32.dp),
    ) {
        Section(R.string.section_access) {
            Text(stringResource(if (accessGranted) R.string.access_granted else R.string.access_denied))
            Body(stringResource(R.string.grant_explanation))
            if (accessGranted) {
                OutlinedButton(onOpenAccess) { Text(stringResource(R.string.open_access_settings)) }
            } else {
                Button(onOpenAccess) { Text(stringResource(R.string.open_access_settings)) }
            }
        }

        Section(R.string.section_widget) {
            Body(stringResource(R.string.widget_steps))
            OutlinedButton(onPinWidget) { Text(stringResource(R.string.pin_widget)) }
        }

        Section(R.string.section_player) {
            val players = remember(seenPlayers, settings.playerPackage) {
                (knownPlayers.filter { label(context, it) != null } + seenPlayers + listOfNotNull(settings.playerPackage))
                    .distinct()
                    .map { it to (label(context, it) ?: it) }
            }
            Column(Modifier.selectableGroup()) {
                Choice(stringResource(R.string.player_auto), settings.playerPackage == null) {
                    onChange { it.copy(playerPackage = null) }
                }
                players.forEach { (id, name) ->
                    Choice(name, settings.playerPackage == id) { onChange { it.copy(playerPackage = id) } }
                }
            }
        }

        Section(R.string.section_display) {
            Text(stringResource(R.string.theme))
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.theme == mode,
                        onClick = { onChange { it.copy(theme = mode) } },
                        label = { Text(stringResource(mode.label())) },
                    )
                }
            }
            // 操作中は手元の値を表示し、指を離したときに保存する。
            var scale by remember(settings.textScale) { mutableFloatStateOf(settings.textScale) }
            Text(stringResource(R.string.text_scale, (scale * 100).roundToInt()))
            Slider(
                value = scale,
                onValueChange = { scale = it },
                onValueChangeFinished = { onChange { it.copy(textScale = scale) } },
                valueRange = AppSettings.TEXT_SCALE_RANGE,
                steps = 7,
            )
            var context by remember(settings.contextLines) { mutableFloatStateOf(settings.contextLines.toFloat()) }
            Text(stringResource(R.string.context_lines, context.roundToInt()))
            Slider(
                value = context,
                onValueChange = { context = it },
                onValueChangeFinished = { onChange { it.copy(contextLines = context.roundToInt()) } },
                valueRange = AppSettings.CONTEXT_LINES_RANGE.let { it.first.toFloat()..it.last.toFloat() },
                steps = AppSettings.CONTEXT_LINES_RANGE.count() - 2,
            )
            Row(
                Modifier.fillMaxWidth().toggleable(settings.animationEnabled, role = Role.Switch) { on ->
                    onChange { it.copy(animationEnabled = on) }
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.animation), Modifier.weight(1f))
                Switch(settings.animationEnabled, onCheckedChange = null)
            }
        }

        Section(R.string.section_data) {
            Body(stringResource(R.string.data_explanation))
            OutlinedButton(onClearCache) { Text(stringResource(R.string.clear_cache)) }
            OutlinedButton({ confirming = true }) { Text(stringResource(R.string.clear_matches)) }
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            text = { Text(stringResource(R.string.clear_matches_confirm)) },
            confirmButton = {
                TextButton({ confirming = false; onClearMatches() }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton({ confirming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
internal fun Section(@StringRes title: Int, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        content()
    }
}

@Composable
internal fun Body(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Choice(name: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onSelect).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected, onClick = null)
        Text(name)
    }
}

@StringRes
private fun ThemeMode.label() = when (this) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
    ThemeMode.HIGH_CONTRAST -> R.string.theme_contrast
}

private fun label(context: Context, packageName: String): String? = try {
    context.packageManager.run { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() }
} catch (_: PackageManager.NameNotFoundException) {
    null
}
