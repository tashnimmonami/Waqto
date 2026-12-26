package com.tashnimmonami.waqto.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentColorsTest {
    @Test
    fun customColorsStayReadableOnLightDarkAndTimerSurfaces() {
        val backgrounds = listOf(0xFFEFEFEB, 0xFF1C1E1A, 0xFF151515, 0xFF797979, 0xFFFEF3B7)
        val picks = listOf(0xFF000000, 0xFFFFFFFF, 0xFF111111, 0xFFFAFAFA, 0xFF5900C1, 0xFFFF0040)
        for (background in backgrounds) {
            for (picked in picks) {
                val adjusted = AccentColors.readableOn(picked.toInt(), background.toInt())
                val pair = "${AccentColors.hex(picked.toInt())} on ${AccentColors.hex(background.toInt())}"
                assertTrue(pair, AccentColors.contrastRatio(adjusted, background.toInt()) >= 4.5)
            }
        }
    }

    @Test
    fun theExistingNeonLimeKeepsItsDarkAndLightTones() {
        assertEquals(AccentColors.LIME,
            AccentColors.onAppSurface(AccentColors.LIME, 0xFF1C1E1A.toInt(), lightTheme = false))
        assertEquals(0xFF476500.toInt(),
            AccentColors.onAppSurface(AccentColors.LIME, 0xFFEFEFEB.toInt(), lightTheme = true))
    }

    @Test
    fun hexInputKeepsAnyOpaqueRgbColorAndRejectsInvalidInput() {
        assertEquals(0xFF0A72FF.toInt(), AccentColors.parseHex(" #0a72ff "))
        assertEquals(0xFF000000.toInt(), AccentColors.parseHex("000000"))
        assertEquals("#0A72FF", AccentColors.hex(0xFF0A72FF.toInt()))
        assertNull(AccentColors.parseHex("#12"))
        assertNull(AccentColors.parseHex("#FF112233"))
        assertNull(AccentColors.parseHex("GGFF01"))
    }
}
