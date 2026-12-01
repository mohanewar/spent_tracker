package com.cardtrack.data

import com.cardtrack.domain.Period
import com.cardtrack.domain.PeriodType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Transactions as a CSV file for Excel or Google Sheets. Amounts are plain numbers so SUM works, and the
 * "Counted amount" column adds up to the total the app shows (refunds negative, bill payments and
 * "Don't count" spends 0). The original SMS isn't included: it holds balances and account numbers.
 */
object CsvExport {
    val HEADER = listOf(
        "Date", "Time", "Type", "Merchant", "Amount", "Counted amount", "Don't count",
        "Category", "Paid with", "Method", "Note",
    )

    private val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

    fun build(txns: List<TransactionEntity>, cardsById: Map<Long, CardEntity>, zone: ZoneId): String {
        val sb = StringBuilder("\uFEFF") // byte order mark, so Excel reads it as UTF-8
        sb.appendRow(HEADER.map { text(it) })
        for (t in txns) {
            val at = Instant.ofEpochMilli(t.timestamp).atZone(zone)
            val card = t.cardId?.let(cardsById::get)
            sb.appendRow(
                listOf(
                    at.format(dateFmt),
                    at.format(timeFmt),
                    when (t.type) {
                        TxnType.SPEND -> "Spend"
                        TxnType.REFUND -> "Refund"
                        TxnType.PAYMENT -> "Card bill payment"
                    },
                    text(t.merchant),
                    number(t.amount),
                    number(t.net()),
                    if (t.excluded || t.type == TxnType.PAYMENT) "Yes" else "No",
                    if (t.type == TxnType.PAYMENT) "" else text(t.category.label),
                    card?.let { text(it.displayName()) }.orEmpty(),
                    when {
                        card == null -> ""
                        PayMethod.CREDIT.matches(card) -> "Credit card"
                        else -> "UPI & bank"
                    },
                    text(t.note.orEmpty()),
                ),
            )
        }
        return sb.toString()
    }

    /** e.g. "SpentTracker-2026-12.csv" for December 2026, "SpentTracker-all.csv" without a period. */
    fun fileName(period: Period?): String {
        val part = when (period?.type) {
            null -> "all"
            PeriodType.DAY -> period.start.format(dateFmt)
            PeriodType.WEEK -> "${period.start.format(dateFmt)}-to-${period.endExclusive.minusDays(1).format(dateFmt)}"
            PeriodType.MONTH -> period.start.format(DateTimeFormatter.ofPattern("yyyy-MM"))
            PeriodType.YEAR -> period.start.year.toString()
        }
        return "SpentTracker-$part.csv"
    }

    /** Paise as "1234.50" (with "-" when negative). */
    private fun number(paise: Long): String {
        val abs = Math.abs(paise)
        return (if (paise < 0) "-" else "") + "${abs / 100}." + "${abs % 100}".padStart(2, '0')
    }

    /**
     * Text from SMS or the user. A leading = + - @ would make Excel run it as a formula, so it gets a ' in front.
     */
    private fun text(s: String): String = if (s.isNotEmpty() && s[0] in "=+-@\t\r") "'$s" else s

    private fun StringBuilder.appendRow(cells: List<String>) {
        cells.joinTo(this, ",") { c ->
            if (c.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + c.replace("\"", "\"\"") + "\"" else c
        }
        append("\r\n")
    }
}
