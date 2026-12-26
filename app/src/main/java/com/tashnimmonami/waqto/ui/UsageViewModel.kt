package com.tashnimmonami.waqto.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tashnimmonami.waqto.domain.ReportingTime
import com.tashnimmonami.waqto.waqto
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class CalendarState(val reporting: ReportingTime, val today: LocalDate) {
    val epochDay = today.toEpochDay()
    val start = reporting.startOf(today)
}

class UsageViewModel(app: Application) : AndroidViewModel(app) {
    val graph = app.waqto
    private val now = MutableStateFlow(System.currentTimeMillis())
    private val settings = graph.settings.state

    val calendar = combine(settings, now) { options, wall ->
        val reporting = options.reporting()
        CalendarState(reporting, reporting.dayAt(wall))
    }.stateIn(viewModelScope, SharingStarted.Eagerly,
        settings.value.reporting().let { CalendarState(it, it.dayAt(now.value)) })

    fun updateCalendar() {
        now.value = System.currentTimeMillis()
    }
}

data class DateRange(val label: String, val first: LocalDate, val last: LocalDate) {
    val from = first.toEpochDay()
    val to = last.toEpochDay()

    companion object {
        fun presets(today: LocalDate): List<DateRange> = listOf(
            DateRange("Today", today, today),
            DateRange("Yesterday", today.minusDays(1), today.minusDays(1)),
            DateRange("Last 7 days", today.minusDays(6), today),
            DateRange("This week", today.minusDays(today.dayOfWeek.value.toLong() - 1), today),
            DateRange("Last 30 days", today.minusDays(29), today),
            DateRange("This month", today.withDayOfMonth(1), today),
        )
    }
}
