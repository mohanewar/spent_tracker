package com.cardtrack.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs

/** All money is stored as paise (Long) to avoid floating point errors. */
object Money {

    /** "1,20,000.50" -> 12000050 paise. Returns null if not a number. */
    fun parseToPaise(raw: String): Long? {
        val cleaned = raw.replace(",", "").replace(" ", "").trim().trimEnd('.')
        if (cleaned.isEmpty()) return null
        return try {
            BigDecimal(cleaned)
                .multiply(BigDecimal(100))
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact()
        } catch (e: Exception) {
            null
        }
    }

    /** ₹1,20,000 (Indian digit grouping). Paise shown only when non-zero and [showPaise]. */
    fun format(paise: Long, showPaise: Boolean = false): String {
        val sb = StringBuilder()
        if (paise < 0) sb.append('-')
        val a = abs(paise)
        sb.append('₹').append(groupIndian(a / 100))
        val p = a % 100
        if (showPaise && p != 0L) sb.append('.').append(p.toString().padStart(2, '0'))
        return sb.toString()
    }

    /** Short form for tight spaces: ₹950, ₹12.5K, ₹1.2L, ₹2Cr. */
    fun compact(paise: Long): String {
        val rupees = paise / 100.0
        val a = abs(rupees)
        val sign = if (rupees < 0) "-" else ""
        return when {
            a >= 1_00_00_000 -> "${sign}₹${one(a / 1_00_00_000)}Cr"
            a >= 1_00_000 -> "${sign}₹${one(a / 1_00_000)}L"
            a >= 1_000 -> "${sign}₹${one(a / 1_000)}K"
            else -> "${sign}₹${a.toLong()}"
        }
    }

    /** Exact amount below ₹1 lakh, compact above (for small tiles). */
    fun short(paise: Long): String = if (abs(paise) < 1_00_000_00L) format(paise) else compact(paise)

    /** Value for an amount text field: 1250.5 -> "1250.50", 1250 -> "1250". */
    fun toInput(paise: Long): String {
        val r = paise / 100
        val p = paise % 100
        return if (p == 0L) r.toString() else "$r.${p.toString().padStart(2, '0')}"
    }

    private fun one(v: Double): String {
        val s = String.format(Locale.US, "%.1f", v)
        return if (s.endsWith(".0")) s.dropLast(2) else s
    }

    fun days(n: Int): String = if (n == 1) "1 day" else "$n days"

    /** "1 transaction", "5 transactions". */
    fun count(n: Int, one: String, many: String = "${one}s"): String = if (n == 1) "1 $one" else "$n $many"

    fun groupIndian(n: Long): String {
        val s = n.toString()
        if (s.length <= 3) return s
        val last3 = s.takeLast(3)
        var rest = s.dropLast(3)
        val parts = ArrayList<String>()
        while (rest.length > 2) {
            parts.add(0, rest.takeLast(2))
            rest = rest.dropLast(2)
        }
        if (rest.isNotEmpty()) parts.add(0, rest)
        return parts.joinToString(",") + "," + last3
    }
}
