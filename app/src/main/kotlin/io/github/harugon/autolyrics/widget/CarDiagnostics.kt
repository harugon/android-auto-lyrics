package io.github.harugon.autolyrics.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.SizeF
import android.view.Display
import android.widget.RemoteViews

/** P0の実機検証で記録する、ホストから通知されたウィジェットの配置情報。 */
data class WidgetInstance(
    val id: Int,
    /** Android 17で追加された表示先ディスプレイID。ホストが通知しなければnull。 */
    val displayId: Int?,
    val widthDp: IntRange,
    val heightDp: IntRange,
    val sizes: List<SizeF>,
) {
    val onPhone: Boolean? get() = displayId?.let { it == Display.DEFAULT_DISPLAY }
}

data class CarDiagnostics(
    val android: String,
    val hostVersion: String?,
    val drawInstructionsVersion: Long,
    val instances: List<WidgetInstance>,
) {
    companion object {
        private const val ANDROID_AUTO = "com.google.android.projection.gearhead"

        fun collect(context: Context): CarDiagnostics {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, LyricsWidgetReceiver::class.java))
            return CarDiagnostics(
                android = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                hostVersion = try {
                    context.packageManager.getPackageInfo(ANDROID_AUTO, 0).versionName
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                },
                drawInstructionsVersion = RemoteViews.DrawInstructions.getSupportedVersion(),
                instances = ids.map { id ->
                    val options = manager.getAppWidgetOptions(id)
                    fun int(key: String) = options.getInt(key, 0)
                    WidgetInstance(
                        id = id,
                        displayId = AppWidgetManager.OPTION_APPWIDGET_DISPLAY_ID
                            .takeIf(options::containsKey)?.let(options::getInt),
                        widthDp = int(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)..
                            int(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH),
                        heightDp = int(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)..
                            int(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
                        sizes = options.getParcelableArrayList(
                            AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java,
                        ).orEmpty(),
                    )
                },
            )
        }
    }
}
