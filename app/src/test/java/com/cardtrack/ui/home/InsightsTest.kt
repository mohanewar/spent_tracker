package com.cardtrack.ui.home

import com.cardtrack.data.BudgetEntity
import com.cardtrack.data.BudgetKeys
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
        note: String? = null,
        merchant: String = "M$nextId",
    ) = TransactionEntity(
        id = nextId++, amount = rs(amount), type = type, timestamp = at(day), cardId = card?.id, merchant = merchant,
        category = category, channel = Channel.CARD, excluded = excluded, note = note,
    )

    private val txns = listOf(
        txn(TxnType.SPEND, 1000, 5, credit),
        txn(TxnType.SPEND, 300, 6, account, category = Category.FOOD),
        txn(TxnType.SPEND, 25000, 2, account, excluded = true, category = Category.TRANSFERS, note = "Rent"), // not counted
        txn(TxnType.PAYMENT, 54321, 3, credit, excluded = true), // card bill
        txn(TxnType.REFUND, 100, 7, credit),
    )

    private fun home(
        method: PayMethod? = null,
        extra: List<TransactionEntity> = emptyList(),
        showAll: Boolean = false,
        budgets: List<BudgetEntity> = emptyList(),
    ) = Insights.home(
        HomeFilter(Period.of(PeriodType.MONTH, today), method = method, includeNotCounted = showAll),
        periodTx = txns + extra, recentTx = txns + extra, cards = listOf(credit, account), budgets = budgets, today = today, zone = zone,
    )

    @Test fun billPaymentsAndExcludedNeverCount() {
        val h = home()
        assertEquals(rs(1000 + 300 - 100), h.total)
        assertEquals(2, h.count)
        assertEquals(rs(54321), h.billPayments)
    }

    @Test fun notCountedListedByNoteWithTotal() {
        val h = home(
            extra = listOf(
                txn(TxnType.SPEND, 4000, 20, account, excluded = true, note = "rent "), // same note, other spelling
                txn(TxnType.SPEND, 2000, 21, credit, excluded = true, merchant = "Gym"), // no note: merchant
                txn(TxnType.SPEND, 700, 22, credit), // counted, so not listed
            ),
        )
        assertEquals(
            listOf(NotCountedLine("Rent", rs(25000 + 4000), 2), NotCountedLine("Gym", rs(2000), 1)),
            h.notCounted,
        )
        assertEquals(rs(54321 + 25000 + 4000 + 2000), h.notCountedTotal) // bill payment + "Don't count" spends
        assertEquals(rs(1000 + 300 - 100 + 700), h.total)
    }

    @Test fun showAllSpendingAddsDontCountButNeverBillPayments() {
        val h = home(showAll = true, budgets = listOf(BudgetEntity(BudgetKeys.OVERALL, rs(10000))))
        assertEquals(rs(1000 + 300 - 100 + 25000), h.total) // rent included, ₹54,321 bill payment not
        assertEquals(3, h.count)
        assertEquals(emptyList<NotCountedLine>(), h.notCounted) // counted now, so not listed in red
        assertEquals(rs(54321), h.notCountedTotal) // only the bill payment is left out
        assertEquals(rs(25000), h.notCountedSpends) // the switch still shows how much it adds
        assertEquals(rs(25000), h.categories.first { it.category == Category.TRANSFERS }.amount)
        assertEquals(rs(1000 + 300 - 100), h.budget!!.spent) // limits never count "Don't count"
        // Off again: back to counted spending.
        assertEquals(rs(1000 + 300 - 100), home(showAll = false).total)
        assertEquals(rs(25000), home(showAll = false).notCountedSpends)
    }

    @Test fun notCountedFollowsTheFilter() {
        assertEquals(emptyList<NotCountedLine>(), home(PayMethod.CREDIT).notCounted) // rent went from the account
        assertEquals(rs(25000), home(PayMethod.BANK).notCountedTotal)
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
