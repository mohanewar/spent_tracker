package com.cardtrack.ui.home

import com.cardtrack.data.CardEntity
import com.cardtrack.data.Channel
import com.cardtrack.data.PayMethod
import com.cardtrack.data.TransactionEntity
import com.cardtrack.data.TxnType
import com.cardtrack.data.estimatedAvailable
import com.cardtrack.domain.Category
import com.cardtrack.domain.Period
import com.cardtrack.domain.PeriodType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class InsightsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 11, 30)
    private fun at(day: Int, hour: Int = 12) = LocalDate.of(2026, 11, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private fun rs(r: Long) = r * 100

    private val credit = CardEntity(id = 1, bank = "HDFC Bank", last4 = "1234", isCredit = true)
    private val account = CardEntity(id = 2, bank = "HDFC Bank", last4 = "9999", isCredit = false, isAccount = true)
    private var nextId = 1L
    private fun txn(
        type: TxnType,
        amount: Long,
        day: Int,
        card: CardEntity?,
        excluded: Boolean = false,
        category: Category = Category.SHOPPING,
    ) = TransactionEntity(
        id = nextId++, amount = rs(amount), type = type, timestamp = at(day), cardId = card?.id, merchant = "M$nextId",
        category = category, channel = Channel.CARD, excluded = excluded,
    )

    private val txns = listOf(
        txn(TxnType.SPEND, 1000, 5, credit),
        txn(TxnType.SPEND, 300, 6, account, category = Category.FOOD),
        txn(TxnType.SPEND, 25000, 2, account, excluded = true, category = Category.TRANSFERS), // rent, not counted
        txn(TxnType.PAYMENT, 54321, 3, credit, excluded = true), // card bill
        txn(TxnType.REFUND, 100, 7, credit),
    )

    private fun home(method: PayMethod? = null) = Insights.home(
        HomeFilter(Period.of(PeriodType.MONTH, today), method = method),
        periodTx = txns, recentTx = txns, cards = listOf(credit, account), budgets = emptyList(), today = today, zone = zone,
    )

    @Test fun billPaymentsAndExcludedNeverCount() {
        val h = home()
        assertEquals(rs(1000 + 300 - 100), h.total)
        assertEquals(2, h.count)
        assertEquals(rs(54321), h.billPayments)
    }

    @Test fun creditAndUpiSeparately() {
        assertEquals(rs(1000 - 100), home(PayMethod.CREDIT).total)
        assertEquals(rs(300), home(PayMethod.BANK).total)
    }

    @Test fun availableLimitFollowsSpendsSinceTheBankFigure() {
        // The bank said ₹1,87,500.50 available on the 3rd (with the payment); spends and refunds after that move it.
        val card = credit.copy(availableLimit = 18750050L, availableUpdatedAt = at(3), creditLimit = rs(300000))
        val after = txns + txn(TxnType.SPEND, 500, 8, credit, excluded = true)
        // 1,87,500.50 − 1,000 − 500 (a "don't count" spend still uses the limit) + 100 refund
        assertEquals(18750050L - rs(1000) - rs(500) + rs(100), card.estimatedAvailable(after))
    }
}
