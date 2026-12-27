package io.github.harugon.autolyrics.widget

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.widget.RemoteViews
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProviders
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.material3.ColorProviders
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import io.github.harugon.autolyrics.MainActivity
import io.github.harugon.autolyrics.R
import io.github.harugon.autolyrics.appContainer
import io.github.harugon.autolyrics.core.lyrics.Notice
import io.github.harugon.autolyrics.core.lyrics.WidgetContent
import io.github.harugon.autolyrics.core.model.LyricMotion
import io.github.harugon.autolyrics.core.storage.AppSettings
import io.github.harugon.autolyrics.core.storage.ThemeMode
import io.github.harugon.autolyrics.ui.HighContrastColors
import io.github.harugon.autolyrics.ui.colorSchemeFor
import kotlin.math.roundToInt

class LyricsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = LyricsWidget()
}

class LyricsWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = context.appContainer
        provideContent {
            val content by container.widgetContent.collectAsState()
            val settings by container.settings.collectAsState()
            val configuration by container.configuration.collectAsState()
            key(configuration) {
                WidgetTheme(settings.theme) {
                    WidgetBody(content, settings) { container.widgetAnimation.value = false }
                }
            }
        }
    }
}

@Composable
private fun WidgetTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors: ColorProviders = when (mode) {
        ThemeMode.SYSTEM -> GlanceTheme.colors
        ThemeMode.LIGHT -> ColorProviders(colorSchemeFor(context, dark = false))
        ThemeMode.DARK -> ColorProviders(colorSchemeFor(context, dark = true))
        ThemeMode.HIGH_CONTRAST -> ColorProviders(HighContrastColors)
    }
    GlanceTheme(colors, content)
}

@Composable
internal fun WidgetBody(content: WidgetContent, settings: AppSettings, onDocumentFailed: () -> Unit = {}) {
    val document = if (content.flow == null || content.restricted) null else document(content, settings, onDocumentFailed)
    if (document != null) FlowingBody(content, document) else StaticBody(content, settings)
}

/** ホスト側で動く歌詞。文字を含むすべてを[LyricsDocument]が描く。 */
@Composable
private fun FlowingBody(content: WidgetContent, document: RemoteViews) = Box(
    GlanceModifier
        .fillMaxSize()
        .appWidgetBackground()
        .background(GlanceTheme.colors.widgetBackground)
        .cornerRadius(android.R.dimen.system_app_widget_background_radius)
        .let { if (content.inCar) it else it.clickable(actionStartActivity<MainActivity>()) }
        .semantics { contentDescription = listOfNotNull(content.title, content.artist).joinToString(" — ") },
) {
    AndroidRemoteViews(document, GlanceModifier.fillMaxSize())
}

@Composable
private fun document(content: WidgetContent, settings: AppSettings, onFailed: () -> Unit): RemoteViews? {
    val context = LocalContext.current
    val size = LocalSize.current
    val colors = GlanceTheme.colors
    val flow = content.flow ?: return null
    return remember(content, settings, size, colors) {
        val metrics = context.resources.displayMetrics
        val style = DocumentStyle(
            width = (size.width.value * metrics.density).roundToInt(),
            height = (size.height.value * metrics.density).roundToInt(),
            density = metrics.density,
            densityDpi = metrics.densityDpi,
            fontScale = context.resources.configuration.fontScale,
            textScale = settings.textScale,
            contextLines = settings.contextLines,
            background = colors.widgetBackground.getColor(context).toArgb(),
            foreground = colors.onSurface.getColor(context).toArgb(),
            secondary = colors.onSurfaceVariant.getColor(context).toArgb(),
            dim = if (settings.theme == ThemeMode.HIGH_CONTRAST) 0.62f else LyricMotion.DIM_ALPHA,
        )
        // 区間の基準時刻を、ホストと共有できる時計（壁時計）に直す。
        val wallClock = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - flow.atElapsedMs)
        try {
            LyricsDocument.remoteViews(LyricsDocument.create(flow, content.title.orEmpty(), content.artist, style, wallClock))
        } catch (e: RuntimeException) {
            Log.w("LyricsWidget", "document failed: ${e.javaClass.simpleName}")
            onFailed()
            null
        }
    }
}

@Composable
private fun StaticBody(content: WidgetContent, settings: AppSettings) {
    val context = LocalContext.current
    val height = LocalSize.current.height.value
    val fontScale = context.resources.configuration.fontScale
    val modifier = GlanceModifier
        .fillMaxSize()
        .appWidgetBackground()
        .background(GlanceTheme.colors.widgetBackground)
        .cornerRadius(android.R.dimen.system_app_widget_background_radius)
        .padding(horizontal = 16.dp, vertical = WidgetLayout.verticalPadding(height).dp)
    Column(
        // 車に接続中は操作の入り口を設けない。
        modifier = if (content.inCar) modifier else modifier.clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val message = content.notice?.let { context.getString(it.widgetText(content.inCar)) }
        val lines = content.lines
        if (lines == null) {
            val layout = if (content.title == null) {
                WidgetLayout.lyrics(height, 1f, fontScale, contextLines = 0)
            } else {
                WidgetLayout.track(height, fontScale, message != null)
            }
            TrackOnly(content, message, layout)
        } else {
            val layout = WidgetLayout.lyrics(height, settings.textScale, fontScale, settings.contextLines)
            Lyrics(content, lines, settings.textScale, layout)
        }
    }
}

@Composable
private fun TrackOnly(content: WidgetContent, message: String?, layout: WidgetLayout) {
    val title = content.title
    if (title == null) {
        message?.let { Primary(it, 14f.coerceAtMost(layout.mainSp), layout.mainLines) }
        return
    }
    Primary(title, layout.mainSp, layout.mainLines)
    if (layout.showSub) content.artist?.let { Secondary(it, WidgetLayout.ARTIST_SP) }
    if (layout.showMessage && message != null) {
        Gap(WidgetLayout.MESSAGE_GAP)
        Secondary(message, WidgetLayout.MESSAGE_SP)
    }
}

@Composable
private fun Lyrics(content: WidgetContent, lines: WidgetContent.Lines, textScale: Float, layout: WidgetLayout) {
    val title = content.title.orEmpty()
    // 最初の行より前は曲名、間奏は音符を現在行の位置に出す。
    val current = lines.current?.ifEmpty { INTERLUDE } ?: title
    if (layout.showSub && lines.current != null) {
        Secondary(listOfNotNull(title, content.artist).joinToString(" — "), WidgetLayout.HEADER_SP)
        Gap(WidgetLayout.HEADER_GAP)
    }
    lines.previous?.takeIf { layout.showPrevious && it.isNotEmpty() }?.let {
        Secondary(it, WidgetLayout.CONTEXT_SP * textScale)
        Gap(WidgetLayout.CONTEXT_GAP)
    }
    Primary(current, layout.mainSp, layout.mainLines)
    lines.next?.takeIf { layout.showNext && it.isNotEmpty() }?.let {
        Gap(WidgetLayout.CONTEXT_GAP)
        Secondary(it, WidgetLayout.CONTEXT_SP * textScale)
    }
}

@Composable
private fun Primary(text: String, size: Float, maxLines: Int) = Text(
    text = text,
    style = TextStyle(GlanceTheme.colors.onSurface, size.sp, FontWeight.Bold),
    maxLines = maxLines,
    modifier = GlanceModifier.fillMaxWidth(),
)

@Composable
private fun Secondary(text: String, size: Float) = Text(
    text = text,
    style = TextStyle(GlanceTheme.colors.onSurfaceVariant, size.sp),
    maxLines = 1,
    modifier = GlanceModifier.fillMaxWidth(),
)

@Composable
private fun Gap(heightDp: Float) = Spacer(GlanceModifier.height(heightDp.dp))

const val INTERLUDE = "♪"

@StringRes
internal fun Notice.widgetText(inCar: Boolean): Int = when (this) {
    Notice.NO_PERMISSION -> if (inCar) R.string.widget_no_permission else R.string.widget_no_permission_phone
    Notice.NO_PLAYER -> R.string.widget_no_player
    Notice.ADVERTISEMENT -> R.string.widget_ad
    Notice.SEARCHING -> R.string.widget_searching
    Notice.PLAIN_ONLY -> R.string.widget_plain
    Notice.INSTRUMENTAL -> R.string.widget_instrumental
    Notice.NOT_FOUND -> R.string.widget_not_found
    Notice.NEEDS_SELECTION -> R.string.widget_needs_selection
    Notice.OFFLINE -> R.string.widget_offline
    Notice.RATE_LIMITED, Notice.SERVER_ERROR -> R.string.widget_retrying
    Notice.POSITION_UNKNOWN -> R.string.widget_position_unknown
}
