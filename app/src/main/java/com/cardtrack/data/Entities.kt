package com.cardtrack.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import com.cardtrack.domain.Category

enum class TxnType { SPEND, REFUND, PAYMENT }
enum class Channel { CARD, UPI, MANUAL }

/** What shows up in the in-app Notifications screen. */
enum class EventKind { UNREADABLE_SMS, WARNING, ERROR }

const val CARD_COLOR_COUNT = 6

@Entity(tableName = "cards", indices = [Index(value = ["bank", "last4"], unique = true)])
data class CardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bank: String,
    val last4: String,
    val nickname: String? = null,
    val isCredit: Boolean = true,
    /** Total credit limit (user-entered), paise. */
    val creditLimit: Long? = null,
    /** Latest "Avl Limit" read from SMS, paise. */
    val availableLimit: Long? = null,
    val availableUpdatedAt: Long? = null,
    /** Day of month the statement is generated (1-31). */
    val statementDay: Int? = null,
    /** Day of month the bill is due (1-31). */
    val dueDay: Int? = null,
    val lastStatementAt: Long? = null,
    val statementTotalDue: Long? = null,
    val statementMinDue: Long? = null,
    /** Exact due date from the last statement SMS (epoch day). */
    val dueDate: Long? = null,
    val colorIndex: Int = 0,
    val hidden: Boolean = false,
    /** A bank account (UPI / net banking payments) rather than a card. [last4] is then the account's last digits. */
    @ColumnInfo(defaultValue = "0")
    val isAccount: Boolean = false,
)

@Entity(
    tableName = "transactions",
    indices = [Index("timestamp"), Index("cardId"), Index("bodyHash")],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Always positive, paise. [type] decides whether it adds to or reduces spending. */
    val amount: Long,
    val type: TxnType,
    val timestamp: Long,
    val cardId: Long?,
    val merchant: String,
    val category: Category,
    val channel: Channel,
    val note: String? = null,
    /** Excluded transactions are kept but not counted in spending (e.g. wallet top-ups). */
    val excluded: Boolean = false,
    val fromSms: Boolean = false,
    val rawSms: String? = null,
    val bodyHash: Int? = null,
    /** SMS sender ID, e.g. "AX-HDFCBK-S". */
    val sender: String? = null,
    /** The user changed or confirmed this one, so a re-check of the SMS must leave it alone. */
    @ColumnInfo(defaultValue = "0")
    val userEdited: Boolean = false,
)

/**
 * A message for the in-app Notifications screen: an SMS the app couldn't understand,
 * a transaction saved with a problem, or an error. [dedupeKey] stops the same thing being listed twice.
 */
@Entity(tableName = "app_events", indices = [Index(value = ["dedupeKey"], unique = true)])
data class AppEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val kind: EventKind,
    val title: String,
    val message: String,
    val sms: String? = null,
    val sender: String? = null,
    /** Technical details, e.g. a stack trace. */
    val details: String? = null,
    val dedupeKey: String,
    val isRead: Boolean = false,
)

/** SMS the user deleted. Re-checking messages must not bring them back. */
@Entity(tableName = "ignored_sms")
data class IgnoredSmsEntity(
    @PrimaryKey val bodyHash: Int,
)

/** Monthly spending limit. id = "overall", "card:<id>" or "cat:<CATEGORY>". */
@Entity(tableName = "budgets")
data class BudgetEntity(
    @PrimaryKey val id: String,
    val amount: Long,
)

/** Remembers the category the user picked for a merchant. */
@Entity(tableName = "merchant_rules")
data class MerchantRuleEntity(
    @PrimaryKey val merchantKey: String,
    val category: Category,
    /** Never count payments to this merchant / person (e.g. rent, family transfers). */
    @ColumnInfo(defaultValue = "0")
    val exclude: Boolean = false,
)

/** Alerts already sent, so each one fires only once. */
@Entity(tableName = "alert_log")
data class AlertLogEntity(
    @PrimaryKey val key: String,
    val firedAt: Long,
)

class Converters {
    @TypeConverter fun categoryToString(c: Category): String = c.name
    @TypeConverter fun stringToCategory(s: String): Category =
        Category.entries.firstOrNull { it.name == s } ?: Category.OTHERS

    @TypeConverter fun typeToString(t: TxnType): String = t.name
    @TypeConverter fun stringToType(s: String): TxnType = TxnType.valueOf(s)

    @TypeConverter fun eventKindToString(k: EventKind): String = k.name
    @TypeConverter fun stringToEventKind(s: String): EventKind =
        EventKind.entries.firstOrNull { it.name == s } ?: EventKind.WARNING

    @TypeConverter fun channelToString(c: Channel): String = c.name
    @TypeConverter fun stringToChannel(s: String): Channel = Channel.valueOf(s)
}

// ---- Helpers ----

/**
 * Effect on spending: spends add, refunds subtract, bill payments don't count.
 * "Don't count" ones count only with [includeNotCounted] (the "Show all spending" switch); bill payments never do,
 * because the purchases they pay for are already counted.
 */
fun TransactionEntity.net(includeNotCounted: Boolean = false): Long = when {
    excluded && !includeNotCounted -> 0L
    type == TxnType.SPEND -> amount
    type == TxnType.REFUND -> -amount
    else -> 0L
}

/** How a payment was made, for filtering: credit cards, or the bank account (UPI and debit cards). */
enum class PayMethod(val label: String) { CREDIT("Credit cards"), BANK("UPI & bank") }

fun PayMethod.matches(card: CardEntity?): Boolean = when (this) {
    PayMethod.CREDIT -> card != null && card.isCredit && !card.isAccount
    PayMethod.BANK -> card != null && (!card.isCredit || card.isAccount)
}

/**
 * Available credit now: the last figure the bank sent, adjusted for card activity since then.
 * Every spend uses the limit, including ones the user chose not to count in their budget.
 */
fun CardEntity.estimatedAvailable(txns: List<TransactionEntity>): Long? {
    val base = availableLimit ?: return null
    val since = availableUpdatedAt ?: return base
    val change = txns.filter { it.cardId == id && it.timestamp > since }.sumOf { t ->
        when (t.type) {
            TxnType.SPEND -> -t.amount
            TxnType.REFUND, TxnType.PAYMENT -> t.amount
        }
    }
    val estimate = base + change
    return creditLimit?.let { minOf(estimate, it) } ?: estimate
}

fun CardEntity.displayName(): String =
    nickname?.takeIf { it.isNotBlank() } ?: if (isAccount) "$bank A/c ••$last4" else "$bank ••$last4"

fun CardEntity.shortName(): String =
    nickname?.takeIf { it.isNotBlank() }
        ?: if (isAccount) "${bank.substringBefore(' ')} A/c ••$last4" else "${bank.substringBefore(' ')} ••$last4"

fun merchantKey(merchant: String): String = merchant.trim().lowercase()

object BudgetKeys {
    const val OVERALL = "overall"
    private const val CARD = "card:"
    private const val CAT = "cat:"

    fun card(id: Long) = "$CARD$id"
    fun category(c: Category) = "$CAT${c.name}"

    fun cardIdOf(key: String): Long? = if (key.startsWith(CARD)) key.removePrefix(CARD).toLongOrNull() else null
    fun categoryOf(key: String): Category? =
        if (key.startsWith(CAT)) Category.entries.firstOrNull { it.name == key.removePrefix(CAT) } else null
}
