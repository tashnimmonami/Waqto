package com.tashnimmonami.waqto.service

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.graphics.ColorUtils
import com.tashnimmonami.waqto.R
import com.tashnimmonami.waqto.core.AccentColors
import com.tashnimmonami.waqto.databinding.OverlayTimerBinding
import com.tashnimmonami.waqto.data.Options
import com.tashnimmonami.waqto.data.TimerFormat
import com.tashnimmonami.waqto.data.TimerMode
import com.tashnimmonami.waqto.domain.TrackingState
import com.tashnimmonami.waqto.ui.MainActivity
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The small on-screen timer, which can be dragged anywhere. Positions are thousandths of the area clear of system
 * bars and gestures, so a value below 0 or above 1000 places the timer over them.
 */
class FloatingTimer(
    private val context: Context,
    private val savePosition: (Int, Int) -> Unit,
    private val report: (String) -> Unit,
) {
    private val windowContext: Context by lazy {
        if (Build.VERSION.SDK_INT < 30) context else {
            val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
                ?: throw WindowManager.InvalidDisplayException("The primary display is unavailable.")
            context.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        }
    }
    private val manager by lazy { windowContext.getSystemService(WindowManager::class.java) }
    private var binding: OverlayTimerBinding? = null
    private var options = Options()
    private var model: TimerPresentation? = null
    private var dragging = false
    private var positionX = 1000
    private var positionY = 1000
    private var style: TimerStyle? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
            setFitInsetsTypes(0)
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            // Android 10 otherwise keeps the window above the navigation bar.
            flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        title = "Waqto timer"
    }

    val visible get() = binding != null

    fun show(value: TimerPresentation, preferences: Options) {
        model = value
        val positionChanged = !dragging &&
            (options.positionX != preferences.positionX || options.positionY != preferences.positionY)
        if (positionChanged) {
            positionX = preferences.positionX
            positionY = preferences.positionY
        }
        options = preferences
        val views = binding ?: attach() ?: return
        draw(views)
        if (positionChanged) relayout()
    }

    fun tick() {
        binding?.let(::draw)
    }

    fun relayout() {
        val views = binding ?: return
        if (dragging) return
        val clear = travel(views.root)
        val screen = wholeScreen(views.root)
        move((clear.left + clear.width() * positionX / 1000).coerceIn(screen.left, screen.right),
            (clear.top + clear.height() * positionY / 1000).coerceIn(screen.top, screen.bottom))
    }

    fun remove() {
        val views = binding ?: return
        binding = null
        model = null
        style = null
        dragging = false
        try {
            manager.removeViewImmediate(views.root)
        } catch (_: IllegalArgumentException) {
            // The system may already have removed the view after overlay access changes.
        }
    }

    private fun attach(): OverlayTimerBinding? {
        val visualContext = try {
            windowContext
        } catch (_: RuntimeException) {
            report("The floating timer display is unavailable.")
            return null
        }
        val views = OverlayTimerBinding.inflate(LayoutInflater.from(visualContext))
        binding = views
        views.root.setOnLongClickListener {
            try {
                context.startActivity(
                    Intent(context, MainActivity::class.java).setAction(MainActivity.TIMER_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            } catch (_: SecurityException) {
                report("Android declined to open timer controls.")
            }
            true
        }
        views.root.setOnTouchListener(Drag(views.root))
        views.root.addOnLayoutChangeListener { view, l, t, r, b, oldL, oldT, oldR, oldB ->
            // Lets a drag start at a screen edge without triggering Android's Back gesture.
            view.systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t))
            if (r - l != oldR - oldL || b - t != oldB - oldT) relayout()
        }
        views.root.setOnApplyWindowInsetsListener { _, insets ->
            relayout()
            insets
        }
        style = null
        draw(views)
        relayout()
        try {
            manager.addView(views.root, params)
        } catch (_: WindowManager.BadTokenException) {
            binding = null
            report("Android could not show the floating timer.")
        } catch (_: SecurityException) {
            binding = null
            report("Overlay access is unavailable.")
        } catch (_: WindowManager.InvalidDisplayException) {
            binding = null
            report("The floating timer display is unavailable.")
        }
        return binding
    }

    private fun draw(views: OverlayTimerBinding) {
        val data = model ?: return
        val elapsed = SystemClock.elapsedRealtime()
        val session = data.state.currentMillis(elapsed)
        val activeToday = data.state.activeMillisSince(data.dayStart, elapsed)
        val today = data.state.persistedAppToday + activeToday
        val goal = data.goalMinutes * 60_000L
        val warning = options.warning && goal > 0 && today >= goal * options.warningThreshold / 100
        applyStyle(views, warning)
        val value = if (options.timerMode == TimerMode.Session) session else today
        val formatted = timerText(value, options.timerFormat)
        if (views.timerValue.text != formatted) views.timerValue.text = formatted
        val description = context.getString(R.string.timer_description, data.appLabel, formatted)
        if (views.root.contentDescription != description) views.root.contentDescription = description
    }

    private data class TimerStyle(
        val text: Int, val background: Int, val accent: Int, val size: Int, val textSize: Int,
        val radius: Int, val opacity: Int, val icon: Boolean,
    )

    private fun applyStyle(views: OverlayTimerBinding, warning: Boolean) {
        val styleNow = TimerStyle(
            if (warning) 0xFFFFB26D.toInt() else options.textColor, options.backgroundColor, options.accentColor,
            options.timerSize, options.textSize, options.radius, options.opacity, options.icon,
        )
        if (styleNow == style) return
        style = styleNow
        val bg = ColorUtils.setAlphaComponent(styleNow.background or Color.BLACK, styleNow.opacity * 255 / 100)
        views.root.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(styleNow.radius).toFloat()
            setColor(bg)
        }
        val (sides, ends) = when (styleNow.size) {
            0 -> dp(5) to 0
            1 -> dp(6) to dp(1)
            else -> dp(12) to dp(6)
        }
        views.root.setPadding(sides, ends, sides, ends)
        val text = AccentColors.readableOn(styleNow.text, styleNow.background)
        val accent = AccentColors.readableOn(styleNow.accent, styleNow.background)
        views.timerValue.setTextColor(text)
        views.timerValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, styleNow.textSize.toFloat())
        views.timerIcon.setColorFilter(accent)
        views.timerIcon.visibility = if (styleNow.icon) View.VISIBLE else View.GONE
    }

    /** Android 10 reports insets relative to this small window, so they cannot give the full bar height. */
    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun legacyBarHeight(): Int {
        val id = windowContext.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id != 0) windowContext.resources.getDimensionPixelSize(id) else dp(24)
    }

    /** Top-left positions that keep the timer clear of system bars, gesture areas, and the keyboard. */
    private fun travel(view: View): Rect {
        val area = if (Build.VERSION.SDK_INT >= 30) {
            val metrics = manager.currentWindowMetrics
            val bars = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            val gestures = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemGestures() or WindowInsets.Type.mandatorySystemGestures(),
            )
            val keyboard = view.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
            val bottom = maxOf(bars.bottom, gestures.bottom)
            // Some devices begin intercepting swipes just above their reported gesture inset.
            val gestureClearance = if (gestures.bottom > bars.bottom ||
                gestures.left > bars.left || gestures.right > bars.right
            ) dp(24) else 0
            Rect(
                maxOf(bars.left, gestures.left),
                maxOf(bars.top, gestures.top),
                metrics.bounds.width() - maxOf(bars.right, gestures.right),
                metrics.bounds.height() - maxOf(bottom + gestureClearance, keyboard),
            )
        } else {
            @Suppress("DEPRECATION")
            val display = manager.defaultDisplay
            @Suppress("DEPRECATION")
            val metrics = android.util.DisplayMetrics().also(display::getRealMetrics)
            val insets = view.rootWindowInsets
            val cutout = display.cutout
            @Suppress("DEPRECATION")
            val stableBottom = insets?.let { maxOf(it.stableInsetBottom, it.systemWindowInsetBottom) } ?: dp(32)
            @Suppress("DEPRECATION")
            val gestures = insets?.systemGestureInsets
            @Suppress("DEPRECATION")
            val mandatory = insets?.mandatorySystemGestureInsets
            @Suppress("DEPRECATION")
            val left = maxOf(insets?.stableInsetLeft ?: 0, cutout?.safeInsetLeft ?: 0, gestures?.left ?: 0)
            @Suppress("DEPRECATION")
            val right = maxOf(insets?.stableInsetRight ?: 0, cutout?.safeInsetRight ?: 0, gestures?.right ?: 0)
            val top = maxOf(legacyBarHeight(), cutout?.safeInsetTop ?: 0, mandatory?.top ?: 0)
            val bottom = maxOf(stableBottom, cutout?.safeInsetBottom ?: 0, mandatory?.bottom ?: 0)
            Rect(left, top, metrics.widthPixels - right, metrics.heightPixels - bottom)
        }
        if (view.width == 0 || view.height == 0) {
            view.measure(View.MeasureSpec.makeMeasureSpec(area.width().coerceAtLeast(0), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(area.height().coerceAtLeast(0), View.MeasureSpec.AT_MOST))
        }
        val margin = dp(8)
        val left = area.left + margin
        val top = area.top + margin
        return Rect(left, top,
            (area.right - maxOf(view.width, view.measuredWidth) - margin).coerceAtLeast(left),
            (area.bottom - maxOf(view.height, view.measuredHeight) - margin).coerceAtLeast(top))
    }

    /** Every top-left position that keeps the whole timer on the screen. Call it after [travel] measures the view. */
    private fun wholeScreen(view: View): Rect {
        val size = if (Build.VERSION.SDK_INT >= 30) {
            manager.currentWindowMetrics.bounds.let { Point(it.width(), it.height()) }
        } else {
            @Suppress("DEPRECATION")
            Point().also(manager.defaultDisplay::getRealSize)
        }
        return Rect(0, 0, (size.x - maxOf(view.width, view.measuredWidth)).coerceAtLeast(0),
            (size.y - maxOf(view.height, view.measuredHeight)).coerceAtLeast(0))
    }

    private fun move(x: Int, y: Int) {
        val root = binding?.root ?: return
        if (params.x == x && params.y == y) return
        params.x = x
        params.y = y
        if (root.isAttachedToWindow) {
            try {
                manager.updateViewLayout(root, params)
            } catch (_: IllegalArgumentException) {
                remove()
            } catch (_: SecurityException) {
                remove()
                report("Overlay access is unavailable.")
            }
        }
    }

    private fun dp(n: Int) = (windowContext.resources.displayMetrics.density * n).roundToInt()

    private inner class Drag(private val root: View) : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var fromX = 0
        private var fromY = 0
        private var longPressed = false
        private var dragBounds = Rect()
        private val longPress = Runnable {
            if (!dragging && root.isAttachedToWindow) longPressed = root.performLongClick()
        }

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    fromX = params.x
                    fromY = params.y
                    dragBounds = wholeScreen(root)
                    longPressed = false
                    root.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).roundToInt()
                    val dy = (event.rawY - downY).roundToInt()
                    if (!longPressed && (dragging || abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        root.removeCallbacks(longPress)
                        move((fromX + dx).coerceIn(dragBounds.left, dragBounds.right),
                            (fromY + dy).coerceIn(dragBounds.top, dragBounds.bottom))
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    root.removeCallbacks(longPress)
                    if (dragging) {
                        dragging = false
                        if (event.actionMasked == MotionEvent.ACTION_UP) snapAndSave() else relayout()
                    }
                }
            }
            return true
        }

        private fun snapAndSave() {
            val bounds = travel(root)
            var x = params.x
            var y = params.y
            if (options.snap) {
                x = x.coerceIn(bounds.left, bounds.right)
                y = y.coerceIn(bounds.top, bounds.bottom)
                val distances = listOf(x - bounds.left, bounds.right - x, y - bounds.top, bounds.bottom - y)
                when (distances.indexOf(distances.min())) {
                    0 -> x = bounds.left
                    1 -> x = bounds.right
                    2 -> y = bounds.top
                    3 -> y = bounds.bottom
                }
            }
            positionX = if (bounds.width() == 0) positionX else (x - bounds.left) * 1000 / bounds.width()
            positionY = if (bounds.height() == 0) positionY else (y - bounds.top) * 1000 / bounds.height()
            move(x, y)
            savePosition(positionX, positionY)
        }
    }
}

data class TimerPresentation(val state: TrackingState, val appLabel: String, val dayStart: Long, val goalMinutes: Int)

internal fun timerText(ms: Long, format: TimerFormat): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    val hours = seconds / 3600
    return if (format == TimerFormat.Hours || (format == TimerFormat.Automatic && hours > 0)) {
        String.format(Locale.ROOT, "%02d:%02d:%02d", hours, seconds / 60 % 60, seconds % 60)
    } else String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
}
