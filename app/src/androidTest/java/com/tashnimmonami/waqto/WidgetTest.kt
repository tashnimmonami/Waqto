package com.tashnimmonami.waqto

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tashnimmonami.waqto.domain.TrackingStatus
import com.tashnimmonami.waqto.widget.DayDialWidget
import com.tashnimmonami.waqto.widget.OverviewWidget
import com.tashnimmonami.waqto.widget.TopAppsWidget
import com.tashnimmonami.waqto.widget.WaqtoWidget
import com.tashnimmonami.waqto.widget.WidgetApp
import com.tashnimmonami.waqto.widget.WidgetHour
import com.tashnimmonami.waqto.widget.WidgetSize
import com.tashnimmonami.waqto.widget.WidgetSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WidgetTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val minute = 60_000L
    private val sample = WidgetSnapshot(
        total = 161 * minute, yesterday = 181 * minute, openings = 38, unlocks = 21, goal = 180 * minute,
        hours = List(24) { WidgetHour(it * 60, if (it in 8..20) it * minute else 0) },
        apps = List(5) { WidgetApp("App $it", (60 - it * 10) * minute, null) },
        status = TrackingStatus.Active, accent = 0xFFC6FF00.toInt(),
    )
    private val empty = sample.copy(total = 0, yesterday = null, openings = 0, unlocks = 0, goal = 0,
        hours = emptyList(), apps = emptyList(), status = TrackingStatus.Paused)

    @Test
    fun widgetsInflateWithUsageAndWithoutIt() {
        for (size in listOf(WidgetSize(110, 70), WidgetSize(330, 160), WidgetSize(500, 420))) {
            for (data in listOf(sample, empty)) {
                for (widget in listOf(DayDialWidget(), OverviewWidget(), TopAppsWidget())) inflate(widget, data, size)
            }
        }
    }

    @Test
    fun textDescribesGoalComparisonAndPausedTracking() {
        val size = WidgetSize(330, 160)
        val dial = inflate(DayDialWidget(), sample, size)
        assertEquals("2h 41m", dial.text(R.id.widget_total))
        assertEquals("of 3h 0m", dial.text(R.id.widget_caption))
        assertEquals("Paused", inflate(DayDialWidget(), empty, size).text(R.id.widget_caption))
        assertEquals("20m less than yesterday", inflate(OverviewWidget(), sample, size).text(R.id.widget_caption))
    }

    @Test
    fun tallerAppWidgetShowsMoreRows() {
        fun rows(height: Int) = inflate(TopAppsWidget(), sample, WidgetSize(330, height))
            .findViewById<LinearLayout>(R.id.widget_rows).childCount
        assertEquals(2, rows(120))
        assertEquals(5, rows(300))
        assertEquals(View.VISIBLE, inflate(TopAppsWidget(), empty, WidgetSize(330, 160))
            .findViewById<View>(R.id.widget_empty).visibility)
    }

    private fun View.text(id: Int) = findViewById<TextView>(id).text.toString()

    private fun inflate(widget: WaqtoWidget, data: WidgetSnapshot, size: WidgetSize): View {
        lateinit var view: View
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            view = widget.render(context, data, size).apply(context, FrameLayout(context))
        }
        return view
    }
}
