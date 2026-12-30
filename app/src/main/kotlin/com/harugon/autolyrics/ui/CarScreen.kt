package com.harugon.autolyrics.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.harugon.autolyrics.R
import com.harugon.autolyrics.core.model.CarConditions
import com.harugon.autolyrics.core.model.CarLink
import com.harugon.autolyrics.widget.CarDiagnostics
import com.harugon.autolyrics.widget.WidgetInstance

/** 画面に出す記録の行数。コピーには全件を含める。 */
private const val LOG_SHOWN = 40

/** 仕様書P0の実機確認で、ホストの対応状況を記録するための画面。 */
@Composable
fun CarScreen(
    conditions: CarConditions,
    /** テスト用ビルドでの表示の有無。それ以外のビルドではnull。 */
    testLyrics: Boolean?,
    onTestLyrics: (Boolean) -> Unit,
    /** 車載画面の表示の記録。記録がなければ項目ごと出さない。 */
    displayLog: List<String> = emptyList(),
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
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Box(Modifier.padding(horizontal = 12.dp)) { Body(stringResource(R.string.car_intro)) }
        Section(R.string.car_verdict) {
            if (testLyrics == null) {
                Body(stringResource(R.string.car_verdict_off))
            } else {
                Toggle(R.string.car_test, testLyrics, onTestLyrics)
                Body(stringResource(R.string.car_test_note))
            }
        }
        if (testLyrics != null) Section(R.string.car_app_title) { Body(stringResource(R.string.car_app_steps)) }
        Section(R.string.car_environment) { environment.forEach { Item(it) } }
        Section(stringResource(R.string.car_instances, instances.size)) {
            if (instances.isEmpty()) Body(stringResource(R.string.car_no_instances))
            instances.forEach { Item(it) }
        }
        if (displayLog.isNotEmpty()) Section(R.string.car_display_log) {
            Body(stringResource(R.string.car_display_log_note))
            Body(displayLog.takeLast(LOG_SHOWN).joinToString("\n"))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ diagnostics = collect() }, ButtonDefaults.shapes()) { Text(stringResource(R.string.car_reload)) }
            FilledTonalButton({
                val report = ((environment + instances).map { "${it.first}: ${it.second}" } + displayLog).joinToString("\n")
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("diagnostics", report))
                toast(context, R.string.copied)
            }, ButtonDefaults.shapes()) { Text(stringResource(R.string.car_copy)) }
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
