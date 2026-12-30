package com.harugon.autolyrics.ui

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarDefaults
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.WideNavigationRail
import androidx.compose.material3.WideNavigationRailDefaults
import androidx.compose.material3.WideNavigationRailItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.autolyrics.AppContainer
import com.harugon.autolyrics.BuildConfig
import com.harugon.autolyrics.R
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.model.PlayState
import com.harugon.autolyrics.core.model.PlaybackSource
import com.harugon.autolyrics.core.playback.MediaAccessService
import com.harugon.autolyrics.core.storage.ThemeMode
import com.harugon.autolyrics.firebase.UpdateResult
import com.harugon.autolyrics.widget.CarDiagnostics
import com.harugon.autolyrics.widget.LyricsWidgetReceiver
import kotlinx.coroutines.launch

private enum class Tab(@StringRes val label: Int, @DrawableRes val icon: Int) {
    /** 最初に開く画面。ナビ版では歌詞を出さず、操作だけにする。 */
    LYRICS(
        if (BuildConfig.NAV_APP) R.string.tab_controls else R.string.tab_lyrics,
        if (BuildConfig.NAV_APP) R.drawable.ic_play_arrow else R.drawable.ic_lyrics,
    ),
    SETTINGS(R.string.tab_settings, R.drawable.ic_settings),
    CAR(R.string.tab_car, R.drawable.ic_directions_car),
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
    var notifications by remember { mutableStateOf(canNotify(context)) }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifications = it }
    LifecycleResumeEffect(Unit) {
        granted = MediaAccessService.isGranted(context)
        notifications = canNotify(context)
        onPauseOrDispose {}
    }

    val track = session.track
    val cover by container.cover.collectAsStateWithLifecycle()
    // 高コントラストでは、読みやすさを優先して黒地のままにする。
    val coverColors = cover?.colors
        ?.takeIf { tab == Tab.LYRICS && !choosing && track != null && settings.theme != ThemeMode.HIGH_CONTRAST }
    SystemBars(dark = coverColors != null || settings.theme.isDark(isSystemInDarkTheme()))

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
    val wide = isWide()
    CoverTheme(coverColors, moving = settings.animationEnabled && session.isPlaying) {
        Scaffold(
            containerColor = if (coverColors != null) Color.Transparent else MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            // 横向きではカメラの切り欠きも避ける。
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!wide) {
                    ShortNavigationBar(
                        containerColor = if (coverColors != null) Color.Transparent else ShortNavigationBarDefaults.containerColor,
                    ) {
                        Tab.entries.forEach {
                            ShortNavigationBarItem(
                                selected = tab == it,
                                onClick = { tab = it },
                                icon = { Icon(painterResource(it.icon), null) },
                                label = { Text(stringResource(it.label)) },
                            )
                        }
                    }
                }
            },
        ) { insets ->
            Row(Modifier.padding(insets)) {
                if (wide) {
                    WideNavigationRail(
                        colors = WideNavigationRailDefaults.colors(containerColor = Color.Transparent),
                        windowInsets = WindowInsets(),
                        arrangement = Arrangement.Center,
                    ) {
                        Tab.entries.forEach {
                            WideNavigationRailItem(
                                selected = tab == it,
                                onClick = { tab = it },
                                icon = { Icon(painterResource(it.icon), null) },
                                label = { Text(stringResource(it.label)) },
                                railExpanded = false,
                            )
                        }
                    }
                }
                Box(Modifier.weight(1f)) {
                    when (tab) {
                        Tab.LYRICS -> {
                            val onGrant = { openAccessSettings(context) }
                            val onChoose = { choosing = true }
                            val onRefresh = {
                                if (!container.coordinator.refresh()) toast(context, R.string.refresh_too_soon)
                            }
                            val onOffset = { offset: Long ->
                                track?.let { container.scope.launch { container.coordinator.setOffset(it, offset) } }
                                Unit
                            }
                            val onCommand = container.playback::send
                            if (BuildConfig.NAV_APP) {
                                ControlScreen(session, settings, cover, granted, onGrant, onChoose, onRefresh, onOffset, onCommand)
                            } else {
                                LyricsScreen(session, settings, cover, granted, onGrant, onChoose, onRefresh, onOffset, onCommand)
                            }
                        }
                        Tab.SETTINGS -> {
                            val seen by container.playback.seenPackages.collectAsStateWithLifecycle()
                            SettingsScreen(
                                settings = settings,
                                accessGranted = granted,
                                seenPlayers = seen,
                                onChange = { change -> container.scope.launch { container.settingsStore.update(change) } },
                                onOpenAccess = { openAccessSettings(context) },
                                notificationsAllowed = notifications,
                                onAllowNotifications = { askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                onCheckUpdate = if (BuildConfig.IN_APP_UPDATE && container.firebase.available) {
                                    { container.firebase.checkForUpdate { toast(context, it.message()) } }
                                } else {
                                    null
                                },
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
                            val displayLog by container.carDisplayLog.entries.collectAsStateWithLifecycle()
                            CarScreen(
                                conditions,
                                displayLog = displayLog,
                                testLyrics = settings.carLyricsTest.takeIf { BuildConfig.CAR_LYRICS_TEST },
                                onTestLyrics = { on -> scope.launch { container.settingsStore.update { it.copy(carLyricsTest = on) } } },
                            ) { CarDiagnostics.collect(context) }
                        }
                    }
                }
            }
        }
    }
}

internal val LyricsSession.isPlaying: Boolean
    get() = (source as? PlaybackSource.Active)?.snapshot?.state == PlayState.PLAYING

/** 背景の明るさに合わせて、ステータスバーとナビゲーションバーのアイコンの色を変える。 */
@Composable
private fun SystemBars(dark: Boolean) {
    val window = LocalActivity.current?.window ?: return
    LaunchedEffect(window, dark) {
        WindowCompat.getInsetsController(window, window.decorView).run {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}

private fun canNotify(context: Context) =
    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

@StringRes
private fun UpdateResult.message(): Int = when (this) {
    UpdateResult.UNAVAILABLE -> R.string.update_unavailable
    UpdateResult.UP_TO_DATE -> R.string.update_none
    UpdateResult.CANCELED -> R.string.update_canceled
    UpdateResult.FAILED -> R.string.update_failed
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
