package jp.weatherflow.japan

import android.content.Context
import android.content.res.Configuration
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class WeatherWidgetLayoutTest {
    @Test fun portraitWidgetContentFits() = checkWidget(R.layout.wf_widget_compact, 110, 105, false)
    @Test fun wideWidgetContentFits() = checkWidget(R.layout.wf_widget_wide, 250, 105, true)

    private fun checkWidget(layout: Int, widthDp: Int, heightDp: Int, wide: Boolean) {
        val instrument = InstrumentationRegistry.getInstrumentation()
        instrument.runOnMainSync {
            val target = instrument.targetContext
            val configuration = Configuration(target.resources.configuration)
            configuration.fontScale = 1f
            val ctx = target.createConfigurationContext(configuration)
            val rv = RemoteViews(target.packageName, layout)
            rv.setTextViewText(R.id.wf_widget_area, "長野県北部")
            rv.setTextViewText(R.id.wf_widget_temp, "−10°C")
            rv.setTextViewText(R.id.wf_widget_pop, "降水 100%")
            rv.setTextViewText(R.id.wf_widget_time, "更新 12/17 08:00")
            if (wide) {
                rv.setTextViewText(R.id.wf_widget_weather, "くもり ときどき 雪")
                rv.setTextViewText(R.id.wf_widget_badge, "大雪特別警報")
            }
            val w = toPx(ctx, widthDp)
            val h = toPx(ctx, heightDp)
            val v = rv.apply(ctx, FrameLayout(ctx))
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, w, h)
            val ids = mutableListOf(R.id.wf_widget_area, R.id.wf_widget_temp, R.id.wf_widget_pop, R.id.wf_widget_time)
            if (wide) { ids.add(R.id.wf_widget_weather); ids.add(R.id.wf_widget_badge) }
            for (id in ids) {
                val text = v.findViewById<TextView>(id)
                assertTrue(text.text.toString(), text.width > 0 && text.height > 0)
                val laidOut = text.layout
                assertNotNull(text.text.toString(), laidOut)
                assertTrue(text.text.toString(), laidOut.lineCount > 0)
                assertTrue(text.text.toString(), laidOut.height <= text.height - text.totalPaddingTop - text.totalPaddingBottom)
                for (n in 0 until laidOut.lineCount) assertEquals(text.text.toString(), 0, laidOut.getEllipsisCount(n))
            }
        }
    }

    private fun toPx(context: Context, dp: Int) = (dp * context.resources.displayMetrics.density).roundToInt()
}
