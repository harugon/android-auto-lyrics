package io.github.harugon.autolyrics.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.harugon.autolyrics.R
import io.github.harugon.autolyrics.core.model.CarConditions
import io.github.harugon.autolyrics.core.model.CarLink
import io.github.harugon.autolyrics.widget.CarDiagnostics
import io.github.harugon.autolyrics.widget.WidgetInstance

/** 仕様書P0の実機確認で、ホストの対応状況を記録するための画面。 */
@Composable
fun CarScreen(
    conditions: CarConditions,
    /** テスト用ビルドでの表示の有無。それ以外のビルドではnull。 */
    testLyrics: Boolean?,
    onTestLyrics: (Boolean) -> Unit,
    collect: () -> CarDiagnostics,
) {
    val context = LocalContext.current
    var diagnostics by remember { mutableStateOf(collect()) }
    val environment = listOf(
        stringResource(R.string.car_android) to diagnostics.android,
        stringResource(R.string.car_host_version) to
            (diagnostics.hostVersion ?: stringResource(R.string.car_not_installed)),
        stringResource(R.string.car_link) to stringResource(
            when (conditions.link) {
                CarLink.NOT_CONNECTED -> R.string.car_link_none
                CarLink.CONNECTED -> R.string.car_link_connected
                CarLink.UNKNOWN -> R.string.car_link_unknown
            },
        ),
        stringResource(R.string.car_parked) to stringResource(R.string.car_link_unknown),
        stringResource(R.string.car_remote_compose) to diagnostics.drawInstructionsVersion.toString(),
    )
    val instances = diagnostics.instances.map { "#${it.id}" to it.describe(context) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(32.dp),
    ) {
        Body(stringResource(R.string.car_intro))
        Section(R.string.car_verdict) {
            if (testLyrics == null) {
                Body(stringResource(R.string.car_verdict_off))
            } else {
                Row(
                    Modifier.fillMaxWidth().toggleable(testLyrics, role = Role.Switch, onValueChange = onTestLyrics),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.car_test), Modifier.weight(1f))
                    Switch(testLyrics, onCheckedChange = null)
                }
                Body(stringResource(R.string.car_test_note))
            }
        }
        if (testLyrics != null) Section(R.string.car_app_title) { Body(stringResource(R.string.car_app_steps)) }
        Section(R.string.car_environment) { environment.forEach { Item(it) } }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(R.string.car_instances, instances.size),
                style = MaterialTheme.typography.titleLarge,
            )
            if (instances.isEmpty()) Body(stringResource(R.string.car_no_instances))
            instances.forEach { Item(it) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ diagnostics = collect() }) { Text(stringResource(R.string.car_reload)) }
            OutlinedButton({
                val report = (environment + instances).joinToString("\n") { "${it.first}: ${it.second}" }
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("diagnostics", report))
                toast(context, R.string.copied)
            }) { Text(stringResource(R.string.car_copy)) }
        }
    }
}

@Composable
private fun Item(entry: Pair<String, String>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(entry.first, Modifier.weight(0.45f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(entry.second, Modifier.weight(0.55f))
    }
}

private fun WidgetInstance.describe(context: Context): String {
    val display = when (onPhone) {
        true -> context.getString(R.string.car_display_phone)
        false -> context.getString(R.string.car_display_external, displayId)
        null -> context.getString(R.string.car_display_unknown)
    }
    val size = "${widthDp.first}–${widthDp.last} × ${heightDp.first}–${heightDp.last} dp"
    return listOf(display, size, sizes.joinToString { "${it.width.toInt()}×${it.height.toInt()}" })
        .filter { it.isNotEmpty() }.joinToString("\n")
}
