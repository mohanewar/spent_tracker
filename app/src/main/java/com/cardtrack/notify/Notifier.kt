package com.cardtrack.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.cardtrack.MainActivity
import com.cardtrack.R
import com.cardtrack.data.CardEntity
import com.cardtrack.data.TransactionEntity
import com.cardtrack.data.TxnType
import com.cardtrack.data.displayName
import com.cardtrack.domain.Fmt
import com.cardtrack.domain.Money
import java.time.LocalDate

class Notifier(private val context: Context) {

    companion object {
        const val CH_TXN = "transactions"
        const val CH_BUDGET = "budget_alerts"
        const val CH_BILL = "bill_reminders"
        private const val ACCENT = 0xFF5B5BF7.toInt()
    }

    fun createChannels() {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CH_TXN, "Card transactions", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "A short summary every time your card is used"
                },
                NotificationChannel(CH_BUDGET, "Spending limit alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "When you get close to or cross a spending limit"
                },
                NotificationChannel(CH_BILL, "Bills & statements", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Statement generated and bill due reminders"
                },
            ),
        )
    }

    fun transaction(t: TransactionEntity, card: CardEntity?, monthSpent: Long, monthlyLimit: Long?) {
        val cardName = card?.displayName() ?: "Card"
        val avl = when {
            card?.isAccount == true -> if (t.channel == com.cardtrack.data.Channel.UPI) " · UPI" else ""
            else -> card?.availableLimit?.let { " · Avl limit ${Money.format(it)}" } ?: ""
        }
        val title: String
        val text: String
        when (t.type) {
            TxnType.SPEND -> {
                val via = if (card?.isAccount == true) "to" else "at"
                title = "${Money.format(t.amount, true)} $via ${t.merchant}"
                text = buildString {
                    append(cardName).append(avl)
                    append("\nThis month: ").append(Money.format(monthSpent))
                    if (monthlyLimit != null && monthlyLimit > 0) {
                        append(" of ").append(Money.format(monthlyLimit))
                        append(" (").append(monthSpent * 100 / monthlyLimit).append("%)")
                    }
                }
            }
            TxnType.REFUND -> {
                title = "Refund ${Money.format(t.amount, true)} · ${t.merchant}"
                text = "$cardName$avl"
            }
            TxnType.PAYMENT -> {
                title = "Card bill payment of ${Money.format(t.amount, true)}"
                text = "$cardName · not counted in spending"
            }
        }
        post(1_000_000 + (t.id % 1_000_000).toInt(), CH_TXN, title, text)
    }

    fun budget(key: String, name: String, spent: Long, limit: Long, threshold: Int, daysLeft: Int, monthName: String) {
        val title: String
        val text: String
        if (threshold >= 100) {
            title = "$name crossed"
            text = "You've spent ${Money.format(spent)} in $monthName — ${Money.format(spent - limit)} over your ${Money.format(limit)} limit."
        } else {
            val left = limit - spent
            title = "You've used ${spent * 100 / limit}% of your ${name.lowercase()}"
            text = "${Money.format(spent)} of ${Money.format(limit)} spent in $monthName. " +
                "${Money.format(left)} left for ${Money.days(daysLeft)} " +
                "(about ${Money.format(left / daysLeft.coerceAtLeast(1))}/day)."
        }
        post(key.hashCode(), CH_BUDGET, title, text)
    }

    fun level(
        key: String,
        number: Int,
        count: Int,
        level: Long,
        spent: Long,
        next: Long?,
        daysLeft: Int,
        monthName: String,
    ) {
        val title = "Spending alert $number of $count: you've passed ${Money.format(level)}"
        val text = buildString {
            append("You've spent ").append(Money.format(spent)).append(" in ").append(monthName).append(". ")
            if (next != null) append("Next alert at ").append(Money.format(next)).append(". ")
            else append("That's your highest alert level. ")
            append(Money.days(daysLeft)).append(" left this month.")
        }
        // Amber, orange, then red as the levels go up.
        val color = when (count - number) {
            0 -> 0xFFEF4444.toInt()
            1 -> 0xFFF97316.toInt()
            else -> 0xFFF59E0B.toInt()
        }
        post(key.hashCode(), CH_BUDGET, title, text, color)
    }

    fun utilization(card: CardEntity, percent: Int, key: String) {
        post(
            key.hashCode(),
            CH_BUDGET,
            "${card.displayName()} is at $percent% of its limit",
            "Keeping usage below 30% of your credit limit is better for your credit score.",
        )
    }

    fun statement(card: CardEntity) {
        val due = card.dueDate?.let { LocalDate.ofEpochDay(it).format(Fmt.dayMonth) }
        val text = buildString {
            card.statementTotalDue?.let { append("Total due ").append(Money.format(it, true)) }
            card.statementMinDue?.let { append(" · Min due ").append(Money.format(it, true)) }
            if (due != null) append(" · Pay by ").append(due)
        }
        post("stmt:${card.id}:${card.lastStatementAt}".hashCode(), CH_BILL, "${card.displayName()} statement is ready", text)
    }

    fun bill(card: CardEntity, due: LocalDate, daysLeft: Int, key: String) {
        val title = when (daysLeft) {
            0 -> "${card.displayName()} bill is due today"
            1 -> "${card.displayName()} bill is due tomorrow"
            else -> "${card.displayName()} bill due in $daysLeft days"
        }
        val text = buildString {
            card.statementTotalDue?.let { append("Total ").append(Money.format(it, true)) }
            card.statementMinDue?.let { append(" · Min ").append(Money.format(it, true)) }
            if (isNotEmpty()) append(" · ")
            append("Due ").append(due.format(Fmt.weekdayDayMonth)).append(". Pay on time to avoid late fees and interest.")
        }
        post(key.hashCode(), CH_BILL, title, text)
    }

    private fun canPost(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun post(id: Int, channel: String, title: String, text: String, color: Int = ACCENT) {
        if (!canPost()) return
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_card)
            .setColor(color)
            .setContentTitle(title)
            .setContentText(text.substringBefore('\n'))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(id, n)
    }
}
