package jp.weatherflow.japan

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.widget.RemoteViews
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

open class WeatherWidgetCompact : AppWidgetProvider() {
    override fun onEnabled(context: Context) = WeatherBackground.schedule(context, immediate = true)
    override fun onDisabled(context: Context) = WeatherBackground.schedule(context)
    override fun onDeleted(context: Context, appWidgetIds: IntArray) = WeatherBackground.schedule(context)
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { WeatherWidgets.render(context, manager, it, this is WeatherWidgetWide) }
        WeatherBackground.schedule(context)
    }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        WeatherWidgets.render(context, manager, id, this is WeatherWidgetWide)
}

class WeatherWidgetWide : WeatherWidgetCompact()

internal object WeatherWidgets {
    private val types = listOf(WeatherWidgetCompact::class.java, WeatherWidgetWide::class.java)
    private val jst = DateTimeFormatter.ofPattern("M/d HH:mm", Locale.JAPAN)
        .withZone(ZoneId.of("Asia/Tokyo"))

    fun exists(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        return types.any { manager.getAppWidgetIds(ComponentName(context, it)).isNotEmpty() }
    }

    fun redraw(context: Context) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        types.forEach { cls ->
            manager.getAppWidgetIds(ComponentName(context, cls)).forEach {
                render(context, manager, it, cls == WeatherWidgetWide::class.java)
            }
        }
    }

    fun render(context: Context, manager: AppWidgetManager, id: Int, wideProvider: Boolean) {
        val minWidth = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val wide = wideProvider && (minWidth == 0 || minWidth >= 220)
        val p = WeatherBackground.prefs(context)
        val area = p.getString("area", null)
        val t = p.getLong("loaded_at", 0)
        val expired = t <= 0 || System.currentTimeMillis() - t > 90 * 60 * 1000L
        val stale = p.getBoolean("stale", false) || expired
        val pop = p.getString("pop", null)?.let { "降水 " + it } ?: "降水 —"
        val temp = p.getString("temp", null) ?: "—°C"
        val rv = RemoteViews(context.packageName, if (wide) R.layout.wf_widget_wide else R.layout.wf_widget_compact)
        rv.setTextViewText(R.id.wf_widget_area, area ?: "WeatherFlow")
        rv.setTextViewText(R.id.wf_widget_temp, temp)
        rv.setTextViewText(R.id.wf_widget_pop, pop)
        val time = if (t > 0) jst.format(Instant.ofEpochMilli(t)) else null
        rv.setTextViewText(R.id.wf_widget_time, when {
            time == null -> "開いて設定"
            stale -> "保存 " + time
            else -> "更新 " + time
        })
        if (wide) {
            rv.setTextViewText(R.id.wf_widget_weather,
                p.getString("weather", null) ?: "アプリから現在地を設定")
            rv.setTextViewText(R.id.wf_widget_badge,
                (if (stale) null else p.getString("snow", null)) ?: "気象庁データ")
        }
        WeatherBackground.openApp(context)?.let { rv.setOnClickPendingIntent(R.id.wf_widget_root, it) }
        manager.updateAppWidget(id, rv)
    }
}
