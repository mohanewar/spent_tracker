package com.cardtrack.data

import com.cardtrack.domain.Category
import com.cardtrack.domain.Period
import com.cardtrack.domain.PeriodType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class CsvExportTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(day: Int, hour: Int, min: Int) =
        LocalDate.of(2026, 12, day).atTime(hour, min).atZone(zone).toInstant().toEpochMilli()

    private val credit = CardEntity(id = 1, bank = "HDFC Bank", last4 = "1234", isCredit = true)
    private val account = CardEntity(id = 2, bank = "HDFC Bank", last4 = "9999", isCredit = false, isAccount = true)
    private val cards = mapOf(1L to credit, 2L to account)

    private fun txn(
        amount: Long, type: TxnType, cardId: Long?, merchant: String, excluded: Boolean = false,
        note: String? = null, category: Category = Category.SHOPPING, time: Long = at(1, 13, 5),
    ) = TransactionEntity(
        amount = amount, type = type, timestamp = time, cardId = cardId, merchant = merchant, category = category,
        channel = Channel.CARD, excluded = excluded, note = note, rawSms = "Avl Bal Rs 99,999 A/c 9999",
    )

    private val txns = listOf(
        txn(184_950, TxnType.SPEND, 1, "Amazon"),
        txn(1_450_000, TxnType.SPEND, 2, "Ramesh Kumar", excluded = true, note = "Rent, Dec", category = Category.RENT),
        txn(10_005, TxnType.REFUND, 1, "Myntra"),
        txn(4_250_000, TxnType.PAYMENT, 1, "HDFC Bank", excluded = true, category = Category.BILLS),
        txn(32_000, TxnType.SPEND, null, "=HYPERLINK(\"http://x\")", note = "-2+3"),
    )

    private val lines = CsvExport.build(txns, cards, zone).removePrefix("\uFEFF").split("\r\n").dropLast(1)

    @Test fun headerAndRows() {
        assertEquals(CsvExport.HEADER.joinToString(","), lines[0])
        assertEquals(6, lines.size)
        assertEquals("2026-12-01,13:05,Spend,Amazon,1849.50,1849.50,No,Shopping,HDFC Bank ••1234,Credit card,", lines[1])
        assertEquals(
            "2026-12-01,13:05,Spend,Ramesh Kumar,14500.00,0.00,Yes,Rent,HDFC Bank A/c ••9999,UPI & bank,\"Rent, Dec\"",
            lines[2],
        )
        assertEquals("2026-12-01,13:05,Refund,Myntra,100.05,-100.05,No,Shopping,HDFC Bank ••1234,Credit card,", lines[3])
        assertEquals("2026-12-01,13:05,Card bill payment,HDFC Bank,42500.00,0.00,Yes,,HDFC Bank ••1234,Credit card,", lines[4])
    }

    @Test fun excelFormulasAreNeutralised() {
        // Starts with ' so Excel shows it as text; the quotes inside are doubled.
        assertEquals("2026-12-01,13:05,Spend,\"'=HYPERLINK(\"\"http://x\"\")\",320.00,320.00,No,Shopping,,,'-2+3", lines[5])
    }

    @Test fun countedAmountMatchesTheApp() {
        val counted = lines.drop(1).sumOf { it.split(",")[5].toBigDecimal() }
        assertEquals("2069.45".toBigDecimal(), counted) // 1849.50 − 100.05 + 320; rent and the bill left out
        assertEquals(txns.sumOf { it.net() }, 206_945L)
    }

    @Test fun smsTextIsNotExported() {
        val csv = CsvExport.build(txns, cards, zone)
        assertTrue(!csv.contains("Avl Bal") && !csv.contains("99,999"))
        assertTrue(csv.startsWith("\uFEFF"))
    }

    @Test fun fileNames() {
        val d = LocalDate.of(2026, 12, 1)
        assertEquals("SpentTracker-all.csv", CsvExport.fileName(null))
        assertEquals("SpentTracker-2026-12-01.csv", CsvExport.fileName(Period.of(PeriodType.DAY, d)))
        assertEquals("SpentTracker-2026-11-30-to-2026-12-06.csv", CsvExport.fileName(Period.of(PeriodType.WEEK, d)))
        assertEquals("SpentTracker-2026-12.csv", CsvExport.fileName(Period.of(PeriodType.MONTH, d)))
        assertEquals("SpentTracker-2026.csv", CsvExport.fileName(Period.of(PeriodType.YEAR, d)))
    }
}
