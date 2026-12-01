package com.cardtrack.domain

import java.time.LocalDate
import java.time.YearMonth

object CardMath {

    /** Day [day] of the month, clamped (e.g. 31 -> 28 Feb). */
    fun dayInMonth(ym: YearMonth, day: Int): LocalDate = ym.atDay(day.coerceIn(1, ym.lengthOfMonth()))

    fun nextDueFromDay(dueDay: Int, today: LocalDate): LocalDate {
        val ym = YearMonth.from(today)
        val thisMonth = dayInMonth(ym, dueDay)
        return if (!thisMonth.isBefore(today)) thisMonth else dayInMonth(ym.plusMonths(1), dueDay)
    }

    /** Next bill due date: from the last statement SMS if still ahead, else from the due day. */
    fun upcomingDue(statementDue: LocalDate?, dueDay: Int?, today: LocalDate): LocalDate? = when {
        statementDue != null && !statementDue.isBefore(today) -> statementDue
        dueDay != null -> nextDueFromDay(dueDay, today)
        else -> null
    }

    /** First day of the current billing cycle (the day after the last statement date). */
    fun cycleStart(statementDay: Int, today: LocalDate): LocalDate {
        val ym = YearMonth.from(today)
        val thisStatement = dayInMonth(ym, statementDay)
        val last = if (thisStatement.isBefore(today)) thisStatement else dayInMonth(ym.minusMonths(1), statementDay)
        return last.plusDays(1)
    }
}

object Alerts {
    /**
     * The highest threshold (in %) that [spent] has reached and that hasn't alerted yet.
     * Returns null when nothing new should fire.
     */
    fun thresholdToFire(spent: Long, limit: Long, thresholds: List<Int>, alreadyFired: Set<Int>): Int? {
        if (limit <= 0) return null
        val reached = thresholds.filter { spent * 100 >= limit * it }.maxOrNull() ?: return null
        return reached.takeIf { it !in alreadyFired }
    }

    const val MAX_LEVELS = 3

    /** Spending alert levels as stored: positive, no duplicates, lowest first, at most [MAX_LEVELS]. */
    fun normalizeLevels(levels: List<Long>): List<Long> = levels.filter { it > 0 }.distinct().sorted().take(MAX_LEVELS)

    /**
     * The highest alert level (an amount in paise) that [spent] has reached and that hasn't alerted yet.
     * Returns null when nothing new should fire.
     */
    fun levelToFire(spent: Long, levels: List<Long>, alreadyFired: Set<Long>): Long? {
        val reached = levels.filter { it in 1..spent }.maxOrNull() ?: return null
        return reached.takeIf { it !in alreadyFired }
    }
}
