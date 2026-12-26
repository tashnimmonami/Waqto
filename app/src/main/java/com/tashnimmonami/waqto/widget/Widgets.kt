package com.tashnimmonami.waqto.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.tashnimmonami.waqto.R
import com.tashnimmonami.waqto.domain.TrackingStatus
import com.tashnimmonami.waqto.domain.durationText
import com.tashnimmonami.waqto.ui.MainActivity
import com.tashnimmonami.waqto.waqto
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Widget size in dp, as reported by the launcher. */
internal data class WidgetSize(val width: Int, val height: Int)

abstract class WaqtoWidget : AppWidgetProvider() {
    internal abstract val fallbackSize: WidgetSize
    internal abstract fun render(context: Context, data: WidgetSnapshot, size: WidgetSize): RemoteViews

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        refresh(context)

    private fun refresh(context: Context) {
        val pending = goAsync()
        Widgets.refresh(context, listOf(this)) { pending?.finish() }
    }
}

object Widgets {
    internal val all: List<WaqtoWidget> = listOf(DayDialWidget(), OverviewWidget(), TopAppsWidget())

    /** Redraws placed widgets. Does no database work when none are placed. */
    fun refresh(context: Context, widgets: List<WaqtoWidget> = all, finished: () -> Unit = {}) {
        val app = context.applicationContext
        app.waqto.scope.launch {
            try {
                val manager = AppWidgetManager.getInstance(app) ?: return@launch
                val placed = widgets.flatMap { widget ->
                    manager.getAppWidgetIds(ComponentName(app, widget.javaClass)).map { widget to it }
                }
                if (placed.isEmpty()) return@launch
                val data = WidgetSnapshot.load(app)
                for ((widget, id) in placed) {
                    manager.updateAppWidget(id, widget.render(app, data, size(app, manager.getAppWidgetOptions(id), widget)))
                }
            } catch (_: RuntimeException) {
                app.waqto.problem.value = "Home screen widgets could not be updated."
            } finally {
                finished()
            }
        }
    }

    private fun size(context: Context, options: Bundle, widget: WaqtoWidget): WidgetSize {
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val width = options.getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH
            else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val height = options.getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT
            else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        return if (width > 0 && height > 0) WidgetSize(width, height) else widget.fallbackSize
    }

    internal fun open(context: Context, action: String): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    internal fun px(context: Context, dp: Float) = (dp * context.resources.displayMetrics.density).roundToInt()

    /** Null while tracking runs, so widgets only mention a state that needs attention. */
    internal fun notice(context: Context, status: TrackingStatus): String? = when (status) {
        TrackingStatus.Active, TrackingStatus.Starting -> null
        TrackingStatus.Paused -> context.getString(R.string.widget_paused)
        TrackingStatus.Stopped, TrackingStatus.Interrupted -> context.getString(R.string.widget_off)
    }
}

class DayDialWidget : WaqtoWidget() {
    override val fallbackSize = WidgetSize(150, 150)

    override fun render(context: Context, data: WidgetSnapshot, size: WidgetSize): RemoteViews {
        val padding = 10
        val side = (minOf(size.width, size.height) - 2 * padding).coerceAtLeast(60)
        val total = durationText(data.total)
        val caption = Widgets.notice(context, data.status)
            ?: if (data.goal > 0) context.getString(R.string.widget_of_goal, durationText(data.goal))
            else context.getString(R.string.widget_today)
        return RemoteViews(context.packageName, R.layout.widget_dial).apply {
            setImageViewBitmap(R.id.widget_dial, WidgetArt.dial(
                Widgets.px(context, side.toFloat()), data.hours,
                if (data.goal > 0) data.total.toFloat() / data.goal else null,
                data.accent, context.getColor(R.color.goal_track),
            ))
            // Keep text inside the ring at every size.
            val text = side * WidgetArt.DIAL_TEXT_SHARE
            val horizontal = Widgets.px(context, (size.width - 2 * padding - text) / 2)
            val vertical = Widgets.px(context, (size.height - 2 * padding - text * 0.72f) / 2)
            setViewPadding(R.id.widget_center, horizontal, vertical, horizontal, vertical)
            setTextViewText(R.id.widget_total, total)
            setTextViewText(R.id.widget_caption, caption)
            setContentDescription(R.id.widget_root, context.getString(R.string.widget_dial_description, total, caption))
            setOnClickPendingIntent(R.id.widget_root, Widgets.open(context, MainActivity.OPEN_TODAY))
        }
    }
}

class OverviewWidget : WaqtoWidget() {
    override val fallbackSize = WidgetSize(320, 150)

    override fun render(context: Context, data: WidgetSnapshot, size: WidgetSize): RemoteViews {
        val showChart = size.height >= 116
        val comparison = data.yesterday?.let {
            val delta = data.total - it
            when {
                delta == 0L -> context.getString(R.string.widget_same)
                delta > 0 -> context.getString(R.string.widget_more, durationText(delta))
                else -> context.getString(R.string.widget_less, durationText(abs(delta)))
            }
        }
        return RemoteViews(context.packageName, R.layout.widget_overview).apply {
            setTextViewText(R.id.widget_total, durationText(data.total))
            setTextViewText(R.id.widget_caption, Widgets.notice(context, data.status) ?: comparison
                ?: context.getString(R.string.widget_tracked_today))
            setTextViewText(R.id.widget_openings, data.openings.toString())
            setTextViewText(R.id.widget_unlocks, data.unlocks.toString())
            setViewVisibility(R.id.widget_chart, if (showChart) View.VISIBLE else View.GONE)
            if (showChart) {
                val labelSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, context.resources.displayMetrics)
                setImageViewBitmap(R.id.widget_chart, WidgetArt.bars(
                    Widgets.px(context, size.width - 32f), Widgets.px(context, (size.height - 92f).coerceAtLeast(24f)), labelSize,
                    data.hours, data.accent, context.getColor(R.color.goal_track), context.getColor(R.color.hero_secondary),
                ))
            }
            setOnClickPendingIntent(R.id.widget_root, Widgets.open(context, MainActivity.OPEN_TODAY))
        }
    }
}

class TopAppsWidget : WaqtoWidget() {
    override val fallbackSize = WidgetSize(320, 150)

    override fun render(context: Context, data: WidgetSnapshot, size: WidgetSize): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_apps).apply {
            setTextViewText(R.id.widget_caption, Widgets.notice(context, data.status) ?: durationText(data.total))
            removeAllViews(R.id.widget_rows)
            val peak = data.apps.maxOfOrNull(WidgetApp::duration)?.coerceAtLeast(1L) ?: 1L
            for (app in data.apps.take(rowsIn(size.height))) {
                addView(R.id.widget_rows, RemoteViews(context.packageName, R.layout.widget_app_row).apply {
                    if (app.icon != null) setImageViewBitmap(R.id.widget_icon, app.icon)
                    setTextViewText(R.id.widget_name, app.name)
                    setTextViewText(R.id.widget_time, durationText(app.duration))
                    setImageViewBitmap(R.id.widget_meter, WidgetArt.meter(
                        Widgets.px(context, size.width - 70f), Widgets.px(context, 4f), app.duration.toFloat() / peak,
                        data.accent, context.getColor(R.color.goal_track),
                    ))
                })
            }
            setViewVisibility(R.id.widget_empty, if (data.apps.isEmpty()) View.VISIBLE else View.GONE)
            setOnClickPendingIntent(R.id.widget_root, Widgets.open(context, MainActivity.OPEN_APPS))
        }

    companion object {
        /** Rows are 36dp tall below a 46dp header and padding. */
        internal fun rowsIn(height: Int) = ((height - 46) / 36).coerceIn(1, WidgetSnapshot.MAX_APPS)
    }
}
