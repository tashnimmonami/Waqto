package com.tashnimmonami.waqto.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.createBitmap
import kotlin.math.cos
import kotlin.math.sin

/** One recorded hour. [minuteOfDay] is its local start time, which places it on the dial. */
internal data class WidgetHour(val minuteOfDay: Int, val duration: Long)

/** Launchers draw widgets from RemoteViews, which cannot host custom views, so charts are drawn as bitmaps. */
internal object WidgetArt {
    const val WARNING = 0xFFFFB26D.toInt()
    private const val MAX_SIDE = 1_200

    /** Midnight is at the top and the day runs clockwise. */
    fun dialAngle(minuteOfDay: Int): Float = minuteOfDay * 360f / 1_440f - 90f

    /** Diameter left for text inside the dial, as a share of its full size. */
    const val DIAL_TEXT_SHARE = 0.45f

    fun dial(side: Int, hours: List<WidgetHour>, goalShare: Float?, accent: Int, track: Int): Bitmap {
        val size = side.coerceIn(1, MAX_SIDE)
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val center = size / 2f
        val tick = size * 0.026f
        val length = size * 0.1f
        val base = center - length - tick
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = tick
        }
        fun ray(minute: Int, share: Float) {
            val angle = Math.toRadians(dialAngle(minute).toDouble())
            val x = cos(angle).toFloat()
            val y = sin(angle).toFloat()
            val end = base + length * share
            canvas.drawLine(center + x * base, center + y * base, center + x * end, center + y * end, paint)
        }
        val used = hours.filter { it.duration > 0 }
        val peak = used.maxOfOrNull(WidgetHour::duration) ?: 1L
        paint.color = track
        val usedSlots = used.mapTo(mutableSetOf()) { it.minuteOfDay / 60 }
        for (hour in 0..23) if (hour !in usedSlots) ray(hour * 60, 0.12f)
        paint.color = accent
        for (hour in used) ray(hour.minuteOfDay, 0.3f + 0.7f * hour.duration / peak)

        if (goalShare != null) {
            val radius = base - size * 0.065f
            paint.strokeWidth = size * 0.03f
            paint.color = track
            canvas.drawCircle(center, center, radius, paint)
            paint.color = if (goalShare >= 1f) WARNING else accent
            if (goalShare > 0f) {
                canvas.drawArc(center - radius, center - radius, center + radius, center + radius,
                    -90f, 360f * goalShare.coerceAtMost(1f), false, paint)
            }
        }
        return bitmap
    }

    fun bars(
        width: Int, height: Int, textSize: Float, hours: List<WidgetHour>, accent: Int, track: Int, label: Int,
    ): Bitmap {
        val w = width.coerceIn(1, MAX_SIDE)
        val h = height.coerceIn(1, MAX_SIDE)
        val bitmap = createBitmap(w, h)
        if (hours.isEmpty()) return bitmap
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.textSize = textSize
        val bottom = (h - textSize * 1.45f).coerceAtLeast(1f)
        val slot = w.toFloat() / hours.size
        val bar = slot * 0.62f
        val radius = bar / 2
        val peak = hours.maxOf(WidgetHour::duration).coerceAtLeast(1L)
        for ((index, hour) in hours.withIndex()) {
            val left = index * slot + (slot - bar) / 2
            paint.color = if (hour.duration > 0) accent else track
            val size = if (hour.duration > 0) maxOf(bar, bottom * hour.duration / peak) else minOf(bar, bottom)
            canvas.drawRoundRect(left, bottom - size, left + bar, bottom, radius, radius, paint)
        }
        paint.color = label
        for (index in hours.indices step 6) {
            val text = "%02d".format(java.util.Locale.ROOT, hours[index].minuteOfDay / 60)
            canvas.drawText(text, index * slot + (slot - bar) / 2, h - textSize * 0.2f, paint)
        }
        return bitmap
    }

    fun meter(width: Int, height: Int, share: Float, accent: Int, track: Int): Bitmap {
        val w = width.coerceIn(1, MAX_SIDE)
        val h = height.coerceIn(1, MAX_SIDE)
        val bitmap = createBitmap(w, h)
        val canvas = Canvas(bitmap)
        val radius = h / 2f
        canvas.clipPath(Path().apply { addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), radius, radius, Path.Direction.CW) })
        canvas.drawColor(track)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        canvas.drawRoundRect(0f, 0f, maxOf(h.toFloat(), w * share.coerceIn(0f, 1f)), h.toFloat(), radius, radius, paint)
        return bitmap
    }
}
