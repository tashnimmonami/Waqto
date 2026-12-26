package com.tashnimmonami.waqto.ui

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import com.tashnimmonami.waqto.R
import com.tashnimmonami.waqto.core.AccentColors
import com.tashnimmonami.waqto.databinding.DialogAccentBinding
import kotlin.math.roundToInt

internal class AccentPicker(private val host: MainActivity) {
    private val views = DialogAccentBinding.inflate(host.layoutInflater)
    private val sliders = listOf(views.hue, views.saturation, views.brightness)
    private val darkSurface = themeSurface(Configuration.UI_MODE_NIGHT_YES)
    private val lightSurface = themeSurface(Configuration.UI_MODE_NIGHT_NO)
    private val presets = listOf(
        AccentColors.LIME to R.string.accent_neon_lime,
        0xFF42B5FF.toInt() to R.string.accent_blue,
        0xFFAB8BFF.toInt() to R.string.accent_violet,
        0xFFFF79B6.toInt() to R.string.accent_pink,
        0xFFFFAE50.toInt() to R.string.accent_orange,
        AccentColors.SOFT_GREEN to R.string.accent_soft_green,
    )
    private val swatches = mutableListOf<Pair<View, View>>()

    fun show(initialColor: Int, save: (Int) -> Unit) {
        val dialog = AlertDialog.Builder(host)
            .setTitle(R.string.accent_color)
            .setView(views.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton("Reset", null)
            .setPositiveButton("Save", null)
            .create()

        val columns = if (host.resources.configuration.screenWidthDp >= 400) 6 else 3
        for (row in presets.chunked(columns)) {
            val strip = LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
            }
            views.presets.addView(strip)
            for ((color, label) in row) {
                val tile = FrameLayout(host).apply {
                    contentDescription = host.getString(label)
                    isFocusable = true
                    setOnClickListener { select(color) }
                }
                val swatch = View(host).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                tile.addView(swatch, FrameLayout.LayoutParams(host.dp(30), host.dp(30), Gravity.CENTER))
                strip.addView(tile, LinearLayout.LayoutParams(0, host.dp(48), 1f))
                swatches += tile to swatch
            }
        }

        views.darkPreview.background = rounded(darkSurface)
        views.lightPreview.background = rounded(lightSurface)
        val hexWatcher = views.hexColor.doAfterTextChanged {
            views.hexColor.error = null
            AccentColors.parseHex(it.toString())?.let(::updateSlidersAndPreview)
        }
        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val color = Color.HSVToColor(floatArrayOf(
                    views.hue.progress.toFloat(), views.saturation.progress / 100f, views.brightness.progress / 100f,
                ))
                // Keep the slider's hue when saturation or brightness reaches zero.
                views.hexColor.removeTextChangedListener(hexWatcher)
                views.hexColor.setText(AccentColors.hex(color))
                views.hexColor.addTextChangedListener(hexWatcher)
                views.hexColor.error = null
                preview(color)
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        }
        for (slider in sliders) slider.setOnSeekBarChangeListener(listener)
        select(initialColor)
        host.tintInput(views.hexColor)
        views.root.isFocusableInTouchMode = true
        views.root.requestFocus()
        dialog.show()
        host.tintActions(dialog)
        for (which in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
            dialog.getButton(which).isAllCaps = false
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            setOnClickListener {
                val color = AccentColors.parseHex(views.hexColor.text.toString())
                if (color == null) {
                    views.hexColor.error = host.getString(R.string.accent_hex_error)
                    views.hexColor.requestFocus()
                } else {
                    dialog.dismiss()
                    save(color)
                }
            }
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).apply {
            contentDescription = "Reset to neon lime"
            setOnClickListener { select(AccentColors.LIME) }
        }
        views.hexColor.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                true
            } else false
        }
    }

    private fun select(color: Int) {
        views.hexColor.setText(AccentColors.hex(color))
    }

    private fun updateSlidersAndPreview(color: Int) {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        views.hue.progress = hsv[0].roundToInt().coerceAtMost(359)
        views.saturation.progress = (hsv[1] * 100).roundToInt()
        views.brightness.progress = (hsv[2] * 100).roundToInt()
        preview(color)
    }

    private fun preview(color: Int) {
        views.darkPreview.setTextColor(AccentColors.onAppSurface(color, darkSurface, lightTheme = false))
        views.lightPreview.setTextColor(AccentColors.onAppSurface(color, lightSurface, lightTheme = true))
        val tint = ColorStateList.valueOf(AccentColors.readableOn(color, host.getColor(R.color.surface)))
        for (slider in sliders) {
            slider.thumbTintList = tint
            slider.progressTintList = tint
        }
        for ((index, pair) in swatches.withIndex()) {
            val (tile, swatch) = pair
            val seed = presets[index].first
            val selected = color == seed
            tile.isSelected = selected
            swatch.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(seed)
                setStroke(host.dp(if (selected) 3 else 1), host.getColor(if (selected) R.color.ink else R.color.line))
            }
        }
    }

    private fun themeSurface(night: Int): Int {
        val configuration = Configuration(host.resources.configuration)
        configuration.uiMode = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        return host.createConfigurationContext(configuration).getColor(R.color.surface)
    }

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = host.dp(10).toFloat()
    }
}
