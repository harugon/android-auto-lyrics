package io.github.harugon.autolyrics.ui

import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.harugon.autolyrics.AppContainer
import io.github.harugon.autolyrics.BuildConfig
import io.github.harugon.autolyrics.R
import io.github.harugon.autolyrics.core.playback.MediaAccessService
import io.github.harugon.autolyrics.widget.CarDiagnostics
import io.github.harugon.autolyrics.widget.LyricsWidgetReceiver
import kotlinx.coroutines.launch

private enum class Tab(@StringRes val label: Int, val symbol: String) {
    LYRICS(R.string.tab_lyrics, "♪"),
    SETTINGS(R.string.tab_settings, "⚙"),
    CAR(R.string.tab_car, "⌁"),
}

@Composable
fun AppRoot(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session by container.coordinator.session.collectAsStateWithLifecycle()
    val settings by container.settings.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.LYRICS) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var granted by remember { mutableStateOf(MediaAccessService.isGranted(context)) }
    LifecycleResumeEffect(Unit) {
        granted = MediaAccessService.isGranted(context)
        onPauseOrDispose {}
    }

    val track = session.track
    if (choosing && track != null) {
        BackHandler { choosing = false }
        CandidatesScreen(
            track = track,
            status = session.status,
            search = { title, artist -> container.repository.searchCandidates(track, title, artist) },
            onSelect = {
                choosing = false
                container.scope.launch { container.coordinator.select(track, it) }
            },
            onAutomatic = {
                choosing = false
                container.scope.launch { container.coordinator.clearSelection(track) }
            },
            onBack = { choosing = false },
        )
        return
    }

    BackHandler(enabled = tab != Tab.LYRICS) { tab = Tab.LYRICS }
    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach {
                    NavigationBarItem(
                        selected = tab == it,
                        onClick = { tab = it },
                        icon = { Text(it.symbol) },
                        label = { Text(stringResource(it.label)) },
                    )
                }
            }
        },
    ) { insets ->
        Box(Modifier.padding(insets)) {
            when (tab) {
                Tab.LYRICS -> LyricsScreen(
                    session = session,
                    settings = settings,
                    accessGranted = granted,
                    onGrant = { openAccessSettings(context) },
                    onChoose = { choosing = true },
                    onRefresh = {
                        if (!container.coordinator.refresh()) toast(context, R.string.refresh_too_soon)
                    },
                    onOffset = { offset ->
                        track?.let { container.scope.launch { container.coordinator.setOffset(it, offset) } }
                    },
                )
                Tab.SETTINGS -> {
                    val seen by container.playback.seenPackages.collectAsStateWithLifecycle()
                    SettingsScreen(
                        settings = settings,
                        accessGranted = granted,
                        seenPlayers = seen,
                        onChange = { change -> container.scope.launch { container.settingsStore.update(change) } },
                        onOpenAccess = { openAccessSettings(context) },
                        onPinWidget = { pinWidget(context) },
                        onClearCache = {
                            scope.launch {
                                container.lyricsStore.clearCache()
                                container.coordinator.reload()
                                toast(context, R.string.cleared)
                            }
                        },
                        onClearMatches = {
                            scope.launch {
                                container.lyricsStore.clearMatches()
                                container.lyricsStore.clearCache()
                                container.coordinator.reload()
                                toast(context, R.string.cleared)
                            }
                        },
                    )
                }
                Tab.CAR -> {
                    val conditions by container.carConditions.collectAsStateWithLifecycle()
                    CarScreen(
                        conditions,
                        testLyrics = settings.carLyricsTest.takeIf { BuildConfig.CAR_LYRICS_TEST },
                        onTestLyrics = { on -> scope.launch { container.settingsStore.update { it.copy(carLyricsTest = on) } } },
                    ) { CarDiagnostics.collect(context) }
                }
            }
        }
    }
}

internal fun toast(context: Context, @StringRes text: Int) =
    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

private fun openAccessSettings(context: Context) {
    val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
        MediaAccessService.component(context).flattenToString(),
    )
    try {
        context.startActivity(detail)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }
}

private fun pinWidget(context: Context) {
    AppWidgetManager.getInstance(context)
        .requestPinAppWidget(ComponentName(context, LyricsWidgetReceiver::class.java), null, null)
}
