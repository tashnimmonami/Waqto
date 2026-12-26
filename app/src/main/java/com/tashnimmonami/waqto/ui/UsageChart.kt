package com.tashnimmonami.waqto.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.tashnimmonami.waqto.R
import com.tashnimmonami.waqto.domain.durationText

class UsageChart(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var values = longArrayOf()
    private var labels = emptyList<String>()
    private var unit = "usage"
    private var format: (Long) -> String = ::durationText
    private val density = resources.displayMetrics.density
    private val line = ContextCompat.getColor(context, R.color.line)
    private val muted = ContextCompat.getColor(context, R.color.muted)
    private var accent = ContextCompat.getColor(context, R.color.accent)

    fun submit(
        values: LongArray, labels: List<String>, unit: String = "usage", duration: Boolean = true, accent: Int,
    ) {
        this.accent = accent
        format = if (duration) ::durationText else { value -> value.toString() }
        this.values = values
        this.labels = labels
        this.unit = unit
        contentDescription = if (values.all { it == 0L }) "No recorded $unit" else {
            val peak = values.indices.maxByOrNull { values[it] } ?: 0
            "$unit chart. Total ${format(values.sum())}. Peak ${labels.getOrNull(peak).orEmpty()}, ${format(values[peak])}."
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.textSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics,
        )
        val font = paint.fontMetrics
        val labelBaseline = height - font.descent - 3 * density
        val chartBottom = labelBaseline + font.ascent - 7 * density
        if (chartBottom <= 0 || width <= 0) return
        paint.color = line
        paint.strokeWidth = density
        val peak = values.maxOrNull() ?: 0L
        if (peak == 0L) {
            paint.color = muted
            canvas.drawText("No recorded $unit", 0f, chartBottom * 0.62f, paint)
            paint.color = line
            canvas.drawLine(0f, chartBottom, width.toFloat(), chartBottom, paint)
            return
        }
        for (guide in 0..2) {
            val y = chartBottom * (1f - guide * 0.45f)
            canvas.drawLine(0f, y, width.toFloat(), y, paint)
        }
        val slot = width.toFloat() / values.size
        val inset = minOf(slot * 0.2f, 5 * density)
        paint.color = accent
        for ((index, value) in values.withIndex()) {
            if (value <= 0L) continue
            val h = maxOf(2 * density, (chartBottom - 7 * density) * value / peak)
            val left = index * slot + inset
            val right = (index + 1) * slot - inset
            canvas.drawRoundRect(left, chartBottom - h, right, chartBottom, 2 * density, 2 * density, paint)
        }
        paint.color = muted
        val stride = maxOf(1, (values.size + 4) / 5)
        var rightEdge = -6 * density
        for (index in values.indices step stride) {
            val label = labels.getOrNull(index).orEmpty()
            val labelWidth = paint.measureText(label)
            val x = (index * slot).coerceAtMost(width - labelWidth)
            if (x >= rightEdge + 6 * density) {
                canvas.drawText(label, x, labelBaseline, paint)
                rightEdge = x + labelWidth
            }
        }
    }
}
