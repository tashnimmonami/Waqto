package com.tashnimmonami.waqto.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetLayoutTest {
    @Test
    fun dialStartsAtMidnightAndRunsClockwise() {
        assertEquals(-90f, WidgetArt.dialAngle(0), 0f)
        assertEquals(0f, WidgetArt.dialAngle(6 * 60), 0f)
        assertEquals(90f, WidgetArt.dialAngle(12 * 60), 0f)
        assertEquals(180f, WidgetArt.dialAngle(18 * 60), 0f)
    }

    @Test
    fun appRowsFollowWidgetHeight() {
        assertEquals(1, TopAppsWidget.rowsIn(60))
        assertEquals(2, TopAppsWidget.rowsIn(120))
        assertEquals(4, TopAppsWidget.rowsIn(200))
        assertEquals(WidgetSnapshot.MAX_APPS, TopAppsWidget.rowsIn(900))
    }
}
