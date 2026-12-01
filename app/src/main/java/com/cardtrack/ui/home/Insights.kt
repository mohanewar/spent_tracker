package com.cardtrack.ui.home

import com.cardtrack.data.BudgetEntity
import com.cardtrack.data.BudgetKeys
import com.cardtrack.data.CardEntity
import com.cardtrack.data.estimatedAvailable
import com.cardtrack.data.matches
import com.cardtrack.data.PayMethod
import com.cardtrack.data.TransactionEntity
import com.cardtrack.data.TxnType
import com.cardtrack.data.net
import com.cardtrack.domain.CardMath
import com.cardtrack.domain.Category
import com.cardtrack.domain.Fmt
import com.cardtrack.domain.Period
import com.cardtrack.domain.PeriodType
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class HomeFilter(
    val period: Period = Period.of(PeriodType.MONTH, LocalDate.now()),
    val cardId: Long? = null,
    /** Only credit cards, or only UPI & bank (debit cards and accounts). Null = everything. */
    val method: PayMethod? = null,
    /** "Show all spending": count "Don't count" spends too. Limits still use counted spending only. */
    val includeNotCounted: Boolean = false,
)

data class CategorySlice(val category: Category, val amount: Long, val fraction: Float)
data class MerchantStat(val name: String, val amount: Long, val count: Int, val category: Category)

/** Spends marked "Don't count" with the same note (or merchant, if there's no note): e.g. "Rent", 2 times, ₹29,000. */
data class NotCountedLine(val label: String, val amount: Long, val count: Int)

/** What the dashboard calls a "Don't count" spend: the user's note, or the merchant when there's no note. */
fun TransactionEntity.notCountedLabel(): String =
    note?.trim()?.takeIf { it.isNotEmpty() } ?: merchant.trim().ifEmpty { "Not counted" }

data class BudgetProgress(
    val label: String,
    val spent: Long,
    val limit: Long,
    /** Days left in the month including today; null for past months. */
    val daysLeft: Int?,
) {
    val fraction: Float get() = if (limit <= 0) 0f else spent.toFloat() / limit
    val remaining: Long get() = limit - spent
    val perDay: Long? get() = daysLeft?.takeIf { it > 0 && remaining > 0 }?.let { remaining / it }
}

data class CardSummary(
    val card: CardEntity,
    /** 0..1 share of the credit limit in use; null if limit or available is unknown. */
    val utilization: Float?,
    /** Credit available now, estimated from the bank's last figure and card activity since. */
    val available: Long?,
    val cycleStart: LocalDate,
    val cycleSpend: Long,
    val monthSpend: Long,
    val dueDate: LocalDate?,
    val daysToDue: Long?,
    val paidSinceStatement: Long,
    val isPaid: Boolean,
)

data class HomeState(
    val loading: Boolean = true,
    val filter: HomeFilter = HomeFilter(),
    val cards: List<CardEntity> = emptyList(),
    val total: Long = 0,
    val previousTotal: Long = 0,
    val count: Int = 0,
    val dailyAverage: Long = 0,
    val refunds: Long = 0,
    val biggest: TransactionEntity? = null,
    val buckets: List<Long> = emptyList(),
    val categories: List<CategorySlice> = emptyList(),
    val merchants: List<MerchantStat> = emptyList(),
    val recent: List<TransactionEntity> = emptyList(),
    /** Nothing at all in the selected period (e.g. a week that started this morning). */
    val periodEmpty: Boolean = false,
    /** The most recent transactions overall, shown when the selected period is empty. */
    val latest: List<TransactionEntity> = emptyList(),
    val budget: BudgetProgress? = null,
    val cardSummaries: List<CardSummary> = emptyList(),
    val hasAnyData: Boolean = false,
    /** Card bill payments in the period. Shown separately; never counted as spending. */
    val billPayments: Long = 0,
    /** Spends the user marked "Don't count" in the period, grouped by note, largest first. Empty when they're included. */
    val notCounted: List<NotCountedLine> = emptyList(),
    /** All "Don't count" spends in the period, whether or not the switch includes them. */
    val notCountedSpends: Long = 0,
) {
    /** Everything left out of [total]: card bill payments plus "Don't count" spends. */
    val notCountedTotal: Long get() = billPayments + notCounted.sumOf { it.amount }
}

object Insights {

    private fun millis(d: LocalDate, zone: ZoneId) = d.atStartOfDay(zone).toInstant().toEpochMilli()

    fun visibleTo(cards: List<CardEntity>): (TransactionEntity) -> Boolean {
        val hidden = cards.filter { it.hidden }.map { it.id }.toSet()
        return { t -> t.cardId?.let { it !in hidden } ?: true }
    }

    fun home(
        filter: HomeFilter,
        periodTx: List<TransactionEntity>,
        recentTx: List<TransactionEntity>,
        cards: List<CardEntity>,
        budgets: List<BudgetEntity>,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): HomeState {
        val visible = visibleTo(cards)
        val cardsById = cards.associateBy { it.id }
        val keep: (TransactionEntity) -> Boolean = { t ->
            visible(t) && (filter.cardId == null || t.cardId == filter.cardId) &&
                (filter.method == null || filter.method.matches(t.cardId?.let(cardsById::get)))
        }
        val period = filter.period
        val curStart = period.startMillis(zone)
        val curEnd = period.endMillis(zone)
        val prevStart = period.previous().startMillis(zone)

        val current = periodTx.filter { keep(it) && it.timestamp in curStart until curEnd }
        val previous = periodTx.filter { keep(it) && it.timestamp in prevStart until curStart }
        val include = filter.includeNotCounted
        val counted: (TransactionEntity) -> Long = { it.net(include) }
        val spends = current.filter { it.type == TxnType.SPEND && (include || !it.excluded) }
        val excludedSpends = current.filter { it.type == TxnType.SPEND && it.excluded }

        val total = current.sumOf(counted)
        val elapsed = period.elapsedDays(today).coerceAtLeast(1)

        val buckets = LongArray(period.bucketCount())
        current.forEach { t -> buckets[period.bucketIndex(t.timestamp, zone)] += counted(t) }

        val byCategory = current.filter { it.type != TxnType.PAYMENT }
            .groupBy { it.category }
            .mapValues { (_, list) -> list.sumOf(counted) }
            .filterValues { it > 0 }
        val catTotal = byCategory.values.sum().coerceAtLeast(1)
        val categories = byCategory.entries
            .sortedByDescending { it.value }
            .map { CategorySlice(it.key, it.value, it.value.toFloat() / catTotal) }

        val merchants = spends.groupBy { it.merchant.trim().lowercase() }
            .map { (_, list) -> MerchantStat(list.first().merchant, list.sumOf { it.amount }, list.size, list.first().category) }
            .sortedByDescending { it.amount }
            .take(5)

        // Monthly limit progress: the selected month, or the current month for other views.
        val budgetMonth = if (period.type == PeriodType.MONTH) YearMonth.from(period.start) else YearMonth.from(today)
        val budgetId = filter.cardId?.let { BudgetKeys.card(it) } ?: BudgetKeys.OVERALL
        // The overall limit covers everything, so it isn't shown against a credit-only or UPI-only view.
        val limit = if (filter.method != null && filter.cardId == null) null else budgets.firstOrNull { it.id == budgetId }?.amount
        val budget = limit?.let {
            val monthStart = millis(budgetMonth.atDay(1), zone)
            val monthEnd = millis(budgetMonth.plusMonths(1).atDay(1), zone)
            val source = if (period.type == PeriodType.MONTH) current else recentTx
            // Counted spending only, whatever the switch says: limits and their alerts leave out "Don't count".
            val spent = source.filter { t -> keep(t) && t.timestamp in monthStart until monthEnd }.sumOf { t -> t.net() }
            val isCurrent = budgetMonth == YearMonth.from(today)
            BudgetProgress(
                label = budgetMonth.atDay(1).format(Fmt.monthName),
                spent = spent,
                limit = it,
                daysLeft = if (isCurrent) today.lengthOfMonth() - today.dayOfMonth + 1 else null,
            )
        }

        val summaries = cards
            .filter { !it.hidden && (filter.cardId == null || it.id == filter.cardId) }
            .filter { filter.method == null || filter.method.matches(it) }
            .map { cardSummary(it, recentTx, today, zone) }

        return HomeState(
            loading = false,
            filter = filter,
            cards = cards,
            total = total,
            previousTotal = previous.sumOf(counted),
            count = spends.size,
            dailyAverage = total / elapsed,
            refunds = current.filter { it.type == TxnType.REFUND && (include || !it.excluded) }.sumOf { it.amount },
            biggest = spends.maxByOrNull { it.amount },
            buckets = buckets.map { it.coerceAtLeast(0) },
            categories = categories,
            merchants = merchants,
            recent = current.take(6),
            periodEmpty = current.isEmpty(),
            latest = recentTx.filter(keep).sortedByDescending { it.timestamp }.take(6),
            budget = budget,
            cardSummaries = summaries,
            hasAnyData = cards.isNotEmpty() || recentTx.isNotEmpty() || periodTx.isNotEmpty(),
            billPayments = current.filter { it.type == TxnType.PAYMENT }.sumOf { it.amount },
            notCounted = if (include) emptyList() else excludedSpends
                .groupBy { it.notCountedLabel().lowercase() }
                .map { (_, list) -> NotCountedLine(list.first().notCountedLabel(), list.sumOf { it.amount }, list.size) }
                .sortedByDescending { it.amount },
            notCountedSpends = excludedSpends.sumOf { it.amount },
        )
    }

    /** [recentTx] should cover at least the last ~62 days. */
    fun cardSummary(
        card: CardEntity,
        recentTx: List<TransactionEntity>,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): CardSummary {
        val mine = recentTx.filter { it.cardId == card.id }
        val cycleStart = card.statementDay?.let { CardMath.cycleStart(it, today) } ?: today.withDayOfMonth(1)
        val cycleFrom = millis(cycleStart, zone)
        val monthFrom = millis(today.withDayOfMonth(1), zone)
        val due = CardMath.upcomingDue(card.dueDate?.let(LocalDate::ofEpochDay), card.dueDay, today)
        val paidFrom = card.lastStatementAt ?: due?.minusDays(30)?.let { millis(it, zone) } ?: cycleFrom
        // Bill payments are always "not counted" in spending, but they still pay the bill.
        val paid = mine.filter { it.type == TxnType.PAYMENT && it.timestamp >= paidFrom }.sumOf { it.amount }
        val limit = card.creditLimit
        val avail = card.estimatedAvailable(recentTx)
        val utilization = if (limit != null && avail != null && limit > 0) {
            ((limit - avail).toFloat() / limit).coerceIn(0f, 1f)
        } else {
            null
        }
        val totalDue = card.statementTotalDue
        return CardSummary(
            card = card,
            utilization = utilization,
            available = avail,
            cycleStart = cycleStart,
            cycleSpend = mine.filter { it.timestamp >= cycleFrom }.sumOf { it.net() },
            monthSpend = mine.filter { it.timestamp >= monthFrom }.sumOf { it.net() },
            dueDate = due,
            daysToDue = due?.let { ChronoUnit.DAYS.between(today, it) },
            paidSinceStatement = paid,
            isPaid = totalDue != null && totalDue > 0 && paid >= totalDue,
        )
    }
}
