package com.tashnimmonami.waqto.core

import java.util.Locale
import kotlin.math.pow

internal object AccentColors {
    const val LIME = 0xFFC6FF00.toInt()
    const val SOFT_GREEN = 0xFFAFCEBB.toInt()
    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    fun onAppSurface(seed: Int, background: Int, lightTheme: Boolean): Int {
        val tone = when {
            lightTheme && seed == LIME -> 0xFF476500.toInt()
            lightTheme && seed == SOFT_GREEN -> 0xFF4C5F53.toInt()
            else -> seed
        }
        return readableOn(tone, background)
    }

    fun readableOn(color: Int, background: Int, minimum: Double = 4.5): Int {
        val original = color or BLACK
        val backgroundLuminance = luminance(background)
        if (contrast(luminance(original), backgroundLuminance) >= minimum) return original

        // Blend toward the higher-contrast endpoint only as far as legibility requires.
        val target = if (contrast(0.0, backgroundLuminance) >= contrast(1.0, backgroundLuminance)) BLACK else WHITE
        var lower = 0
        var upper = 256
        while (upper - lower > 1) {
            val middle = (lower + upper) / 2
            val candidate = blend(original, target, middle)
            if (contrast(luminance(candidate), backgroundLuminance) >= minimum) upper = middle else lower = middle
        }
        return blend(original, target, upper)
    }

    fun contrastRatio(first: Int, second: Int): Double = contrast(luminance(first), luminance(second))

    fun parseHex(text: String): Int? {
        val rgb = text.trim().removePrefix("#")
        if (rgb.length != 6 || rgb.any { it !in "0123456789abcdefABCDEF" }) return null
        return rgb.toInt(16) or BLACK
    }

    fun hex(color: Int): String = String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)

    private fun luminance(color: Int): Double =
        linearChannel(color ushr 16 and 0xFF) * 0.2126 +
            linearChannel(color ushr 8 and 0xFF) * 0.7152 +
            linearChannel(color and 0xFF) * 0.0722

    private fun linearChannel(channel: Int): Double {
        val sRgb = channel / 255.0
        return if (sRgb <= 0.04045) sRgb / 12.92 else ((sRgb + 0.055) / 1.055).pow(2.4)
    }

    private fun contrast(first: Double, second: Double): Double =
        (maxOf(first, second) + 0.05) / (minOf(first, second) + 0.05)

    private fun blend(color: Int, target: Int, amount: Int): Int {
        fun channel(shift: Int): Int {
            val from = color ushr shift and 0xFF
            val to = target ushr shift and 0xFF
            return (from * (256 - amount) + to * amount + 128) / 256
        }
        return BLACK or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
}
