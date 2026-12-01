package com.cardtrack.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

enum class PeriodType(val label: String, val unit: String) {
    DAY("Day", "day"),
    WEEK("Week", "week"),
    MONTH("Month", "month"),
    YEAR("Year", "year"),
}

object Fmt {
    val dayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    val weekdayDayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
    val fullDate: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)
    val dayMonthYear: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    val monthYear: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    val monthName: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)
    val hour: DateTimeFormatter = DateTimeFormatter.ofPattern("h a", Locale.ENGLISH)
    val time: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
}

/** A calendar range (day / week / month / year). [start] is always the first day of the range. */
data class Period(val type: PeriodType, val start: LocalDate) {

    companion object {
        fun of(type: PeriodType, date: LocalDate): Period = Period(type, startOf(type, date))

        fun startOf(type: PeriodType, d: LocalDate): LocalDate = when (type) {
            PeriodType.DAY -> d
            PeriodType.WEEK -> d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            PeriodType.MONTH -> d.withDayOfMonth(1)
            PeriodType.YEAR -> d.withDayOfYear(1)
        }
    }

    val endExclusive: LocalDate
        get() = when (type) {
            PeriodType.DAY -> start.plusDays(1)
            PeriodType.WEEK -> start.plusWeeks(1)
            PeriodType.MONTH -> start.plusMonths(1)
            PeriodType.YEAR -> start.plusYears(1)
        }

    fun shift(n: Long): Period = of(
        type,
        when (type) {
            PeriodType.DAY -> start.plusDays(n)
            PeriodType.WEEK -> start.plusWeeks(n)
            PeriodType.MONTH -> start.plusMonths(n)
            PeriodType.YEAR -> start.plusYears(n)
        },
    )

    fun previous() = shift(-1)
    fun next() = shift(1)

    fun contains(d: LocalDate): Boolean = !d.isBefore(start) && d.isBefore(endExclusive)

    fun startMillis(zone: ZoneId = ZoneId.systemDefault()): Long =
        start.atStartOfDay(zone).toInstant().toEpochMilli()

    fun endMillis(zone: ZoneId = ZoneId.systemDefault()): Long =
        endExclusive.atStartOfDay(zone).toInstant().toEpochMilli()

    fun totalDays(): Int = ChronoUnit.DAYS.between(start, endExclusive).toInt()

    /** Days of this period that have already happened (for averages). */
    fun elapsedDays(today: LocalDate): Int = when {
        today.isBefore(start) -> 0
        contains(today) -> ChronoUnit.DAYS.between(start, today).toInt() + 1
        else -> totalDays()
    }

    fun bucketCount(): Int = when (type) {
        PeriodType.DAY -> 24
        PeriodType.WEEK -> 7
        PeriodType.MONTH -> start.lengthOfMonth()
        PeriodType.YEAR -> 12
    }

    fun bucketIndex(millis: Long, zone: ZoneId = ZoneId.systemDefault()): Int {
        val z = Instant.ofEpochMilli(millis).atZone(zone)
        val i = when (type) {
            PeriodType.DAY -> z.hour
            PeriodType.WEEK -> z.dayOfWeek.value - 1
            PeriodType.MONTH -> z.dayOfMonth - 1
            PeriodType.YEAR -> z.monthValue - 1
        }
        return i.coerceIn(0, bucketCount() - 1)
    }

    /** Sparse labels under the chart. Null = no label for that bar. */
    fun axisLabel(i: Int): String? = when (type) {
        PeriodType.DAY -> when (i) {
            0 -> "12a"; 6 -> "6a"; 12 -> "12p"; 18 -> "6p"; else -> null
        }
        PeriodType.WEEK -> listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")[i]
        PeriodType.MONTH -> if (i == 0 || (i + 1) % 5 == 0) "${i + 1}" else null
        PeriodType.YEAR -> "JFMAMJJASOND"[i].toString()
    }

    /** Full name of one bar, shown when the user taps it. */
    fun bucketTitle(i: Int): String = when (type) {
        PeriodType.DAY -> {
            val from = LocalTime.of(i, 0)
            "${from.format(Fmt.hour)} – ${from.plusHours(1).format(Fmt.hour)}"
        }
        PeriodType.WEEK, PeriodType.MONTH -> start.plusDays(i.toLong()).format(Fmt.weekdayDayMonth)
        PeriodType.YEAR -> start.plusMonths(i.toLong()).format(Fmt.monthYear)
    }

    fun title(today: LocalDate = LocalDate.now()): String = when (type) {
        PeriodType.DAY -> when (start) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> start.format(Fmt.fullDate)
        }
        PeriodType.WEEK ->
            if (contains(today)) "This week"
            else "${start.format(Fmt.dayMonth)} – ${endExclusive.minusDays(1).format(Fmt.dayMonth)}"
        PeriodType.MONTH -> start.format(Fmt.monthYear)
        PeriodType.YEAR -> start.year.toString()
    }

    /**
     * Dates to show next to "Today" / "This week", so it's clear the period may have only just started
     * (weeks run Monday to Sunday). Null when the title already says it.
     */
    fun dateRange(today: LocalDate = LocalDate.now()): String? = when (type) {
        PeriodType.DAY -> if (start == today || start == today.minusDays(1)) start.format(Fmt.weekdayDayMonth) else null
        PeriodType.WEEK -> if (contains(today)) {
            val end = endExclusive.minusDays(1)
            if (start.month == end.month) "${start.dayOfMonth} – ${end.format(Fmt.dayMonth)}"
            else "${start.format(Fmt.dayMonth)} – ${end.format(Fmt.dayMonth)}"
        } else {
            null
        }
        else -> null
    }

    /** "today", "this week" for the current period, otherwise "this day", "this week" ... */
    fun nounPhrase(today: LocalDate = LocalDate.now()): String = when (type) {
        PeriodType.DAY -> if (start == today) "today" else "on this day"
        PeriodType.WEEK -> "this week"
        PeriodType.MONTH -> "this month"
        PeriodType.YEAR -> "this year"
    }

    /** Name of the period before this one: "Yesterday", "Last week", "October", "2025". */
    fun previousLabel(today: LocalDate = LocalDate.now()): String = when (type) {
        PeriodType.DAY -> if (start == today) "Yesterday" else "Day before"
        PeriodType.WEEK -> if (contains(today)) "Last week" else "Week before"
        PeriodType.MONTH -> previous().start.format(Fmt.monthName)
        PeriodType.YEAR -> previous().start.year.toString()
    }

    fun comparisonLabel(): String = when (type) {
        PeriodType.DAY -> "vs previous day"
        PeriodType.WEEK -> "vs last week"
        PeriodType.MONTH -> "vs last month"
        PeriodType.YEAR -> "vs last year"
    }
}
