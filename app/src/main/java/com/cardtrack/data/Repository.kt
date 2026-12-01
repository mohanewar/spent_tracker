package com.cardtrack.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Telephony
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.room.withTransaction
import com.cardtrack.domain.Alerts
import com.cardtrack.domain.CardMath
import com.cardtrack.domain.Categorizer
import com.cardtrack.domain.Category
import com.cardtrack.domain.Fmt
import com.cardtrack.notify.Notifier
import com.cardtrack.sms.ParsedSms
import com.cardtrack.sms.SmsKind
import com.cardtrack.sms.SmsParser
import com.cardtrack.sms.Verdict
import com.cardtrack.domain.Money
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * @param added card transactions found. After a re-check this is the new total.
 * @param previous set after a re-check: how many there were before.
 */
/** What "do the same for all of this merchant" applies to when saving an edit. */
data class MerchantScope(val category: Boolean = false, val exclude: Boolean = false)

data class ImportResult(val scanned: Int, val added: Int, val error: String? = null, val previous: Int? = null)

/** Written by the crash handler in CardTrackApp, read on the next start. */
const val CRASH_FILE = "last_crash.txt"

private val GENERIC_MERCHANTS = setOf("Card spend", "Refund", "Card bill payment")

class Repository(
    private val context: Context,
    private val db: AppDatabase,
    val settings: SettingsStore,
    private val notifier: Notifier,
) {
    private val txDao = db.transactions()
    private val cardDao = db.cards()
    private val budgetDao = db.budgets()
    private val ruleDao = db.rules()
    private val alertDao = db.alerts()
    private val ignoredDao = db.ignoredSms()
    private val eventDao = db.events()
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** Serialises SMS ingestion so the live receiver and an inbox import can't double-insert. */
    private val ingestLock = Mutex()

    val cards: Flow<List<CardEntity>> = cardDao.observeAll()
    val budgets: Flow<List<BudgetEntity>> = budgetDao.observeAll()
    val allTransactions: Flow<List<TransactionEntity>> = txDao.observeAll()
    fun transactionsBetween(from: Long, to: Long): Flow<List<TransactionEntity>> = txDao.observeBetween(from, to)
    val events: Flow<List<AppEventEntity>> = eventDao.observeAll()
    val unreadEvents: Flow<Int> = eventDao.observeUnread()

    // ------------------------------------------------------------------ SMS ingestion

    /** Parses one SMS and stores it. Returns true if it produced a new record. */
    suspend fun ingestSms(
        sender: String,
        body: String,
        timestamp: Long,
        live: Boolean,
        trusted: Boolean = false,
    ): Boolean = ingestLock.withLock {
        val hash = body.trim().hashCode()
        val verdict = SmsParser.explain(sender, body, trusted)
        val parsed = verdict.parsed
        if (parsed == null) {
            // A bank SMS about a card and an amount that the rules can't place: list it so the user can report it.
            if (verdict.unsure && !trusted && SmsParser.bankFromSender(sender.replace(Regex("""[\s-]"""), "")) != null) {
                addEvent(
                    AppEventEntity(
                        timestamp = timestamp,
                        kind = EventKind.UNREADABLE_SMS,
                        title = "Couldn't understand an SMS",
                        message = verdict.reason ?: "Not recognised.",
                        sms = body,
                        sender = sender,
                        dedupeKey = "sms:$hash",
                    ),
                )
            }
            return@withLock false
        }
        if (ignoredDao.exists(hash)) return@withLock false
        val window = 10 * 60_000L
        if (parsed.kind != SmsKind.STATEMENT &&
            txDao.countDuplicates(hash, timestamp - window, timestamp + window) > 0
        ) return@withLock false

        // A card bill paid from a bank account belongs to that credit card when the SMS names it.
        val card = parsed.paidCardLast4
            ?.let { l4 -> cardDao.findByLast4(l4).firstOrNull { it.isCredit && !it.isAccount } }
            ?: resolveCard(parsed)

        if (parsed.kind == SmsKind.STATEMENT) {
            if (card == null) {
                addEvent(
                    AppEventEntity(
                        timestamp = timestamp,
                        kind = EventKind.WARNING,
                        title = "Statement not linked to a card",
                        message = "This statement (total due ${Money.format(parsed.amountPaise, true)}) has no card number " +
                            "Spent Tracker could match, so bill reminders can't use it.",
                        sms = body,
                        sender = sender,
                        dedupeKey = "stmt:$hash",
                    ),
                )
                return@withLock false
            }
            applyStatement(card, parsed, timestamp, live)
            return@withLock true
        }

        val type = when (parsed.kind) {
            SmsKind.REFUND -> TxnType.REFUND
            SmsKind.PAYMENT -> TxnType.PAYMENT
            else -> TxnType.SPEND
        }

        var latestCard = card
        val avail = parsed.availableLimitPaise
        if (card != null && avail != null && timestamp >= (card.availableUpdatedAt ?: 0L)) {
            latestCard = card.copy(availableLimit = avail, availableUpdatedAt = timestamp)
            cardDao.update(latestCard)
        }

        // One purchase often arrives twice: the bank's alert plus the shop's or app's own SMS.
        sameTransaction(type, parsed.amountPaise, card, sender, timestamp)?.let { existing ->
            val betterMerchant = parsed.merchant?.takeIf { existing.merchant in GENERIC_MERCHANTS }
            // "Sent Rs.X To CRED" from the bank and "Payment of Rs.X received" from the card are one payment:
            // keep it on the credit card, so bill reminders see it.
            val existingIsCredit = existing.cardId?.let { cardDao.get(it) }?.let { it.isCredit && !it.isAccount } == true
            val moveToCard = type == TxnType.PAYMENT && card != null && card.isCredit && !card.isAccount && !existingIsCredit
            val merged = existing.copy(
                cardId = if (moveToCard) card!!.id else existing.cardId ?: card?.id,
                merchant = betterMerchant ?: existing.merchant,
                category = if (betterMerchant != null && !existing.userEdited && type != TxnType.PAYMENT) {
                    categoryFor(betterMerchant, parsed.isBankAccount)
                } else {
                    existing.category
                },
            )
            if (merged != existing) txDao.update(merged)
            return@withLock false
        }

        val merchant = parsed.merchant ?: when {
            type == TxnType.PAYMENT -> "Card bill payment"
            type == TxnType.REFUND -> "Refund"
            parsed.isBankAccount -> if (parsed.isUpi) "UPI payment" else "Bank payment"
            else -> "Card spend"
        }
        val rule = ruleDao.get(merchantKey(merchant))
        val txn = TransactionEntity(
            amount = parsed.amountPaise,
            type = type,
            timestamp = timestamp,
            cardId = card?.id,
            merchant = merchant,
            category = when {
                type == TxnType.PAYMENT -> Category.OTHERS
                rule != null -> rule.category
                else -> categoryFor(merchant, parsed.isBankAccount)
            },
            channel = if (parsed.isUpi || parsed.isBankAccount) Channel.UPI else Channel.CARD,
            // Card bill payments are never spending (the purchases they pay for already are);
            // rules cover e.g. rent the user chose never to count.
            excluded = type == TxnType.PAYMENT || rule?.exclude == true,
            fromSms = true,
            rawSms = body,
            bodyHash = hash,
            sender = sender,
        )
        val id = txDao.insert(txn)
        if (card == null) {
            val what = when (type) {
                TxnType.SPEND -> "Spend"
                TxnType.REFUND -> "Refund"
                TxnType.PAYMENT -> "Bill payment"
            }
            addEvent(
                AppEventEntity(
                    timestamp = timestamp,
                    kind = EventKind.WARNING,
                    title = "$what saved without a card",
                    message = "Spent Tracker couldn't tell which card this ${Money.format(parsed.amountPaise, true)} is for. " +
                        "Open it in Activity and pick the card.",
                    sms = body,
                    sender = sender,
                    dedupeKey = "nocard:$hash",
                ),
            )
        }
        if (live) onNewTransaction(txn.copy(id = id), latestCard)
        true
    }

    /**
     * An existing record for the same money movement reported by a different sender
     * (bank alert vs. shop SMS, or the same bank through two routes). Two alerts from the
     * same sender are two purchases, e.g. two ₹30 metro rides.
     */
    private suspend fun sameTransaction(type: TxnType, amount: Long, card: CardEntity?, sender: String, ts: Long): TransactionEntity? {
        // A bill paid from the bank can be confirmed by the card a day or two later.
        val window = if (type == TxnType.PAYMENT) 3 * 24 * 3_600_000L else 10 * 60_000L
        val from = senderKey(sender)
        val cardId = card?.id
        return txDao.similar(type, amount, ts - window, ts + window).firstOrNull { t ->
            val accountSide = type == TxnType.PAYMENT &&
                (card?.isAccount == true || t.cardId?.let { cardDao.get(it) }?.isAccount == true)
            val sameCard = t.cardId == null || cardId == null || t.cardId == cardId || accountSide
            // Banks often confirm one bill payment with two differently worded SMS from the same sender.
            val otherSender = type == TxnType.PAYMENT || t.sender == null || senderKey(t.sender) != from
            sameCard && otherSender
        }
    }

    /** "AX-HDFCBK-S" and "VM-HDFCBK" are both "HDFCBK". */
    private fun senderKey(sender: String): String =
        sender.uppercase().split('-').maxByOrNull { it.length } ?: sender.uppercase()

    private suspend fun resolveCard(p: ParsedSms): CardEntity? {
        if (p.isBankAccount) {
            val acct = p.cardLast4 ?: return null
            cardDao.find(p.bank, acct)?.let { return it }
            val created = CardEntity(
                bank = p.bank,
                last4 = acct,
                isCredit = false,
                isAccount = true,
                colorIndex = cardDao.count() % CARD_COLOR_COUNT,
            )
            val id = cardDao.insert(created)
            return if (id > 0) created.copy(id = id) else cardDao.find(p.bank, acct)
        }
        val last4 = p.cardLast4
            ?: return cardDao.getAll().filter { it.bank == p.bank && !it.hidden }.singleOrNull()

        cardDao.find(p.bank, last4)?.let { return it }
        // Same last 4 digits but the bank name was read differently: reuse it.
        cardDao.findByLast4(last4).singleOrNull()?.let { existing ->
            if (existing.bank == SmsParser.UNKNOWN_BANK && p.bank != SmsParser.UNKNOWN_BANK) {
                val fixed = existing.copy(bank = p.bank)
                cardDao.update(fixed)
                return fixed
            }
            return existing
        }
        val newCard = CardEntity(
            bank = p.bank,
            last4 = last4,
            isCredit = !p.isDebitCard,
            colorIndex = cardDao.count() % CARD_COLOR_COUNT,
        )
        val id = cardDao.insert(newCard)
        return if (id > 0) newCard.copy(id = id) else cardDao.find(p.bank, last4)
    }

    private suspend fun applyStatement(card: CardEntity, p: ParsedSms, ts: Long, live: Boolean) {
        if (ts < (card.lastStatementAt ?: 0L)) return
        val smsDate = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
        val updated = card.copy(
            lastStatementAt = ts,
            statementTotalDue = p.amountPaise,
            statementMinDue = p.minDuePaise,
            dueDate = p.dueDate?.toEpochDay() ?: card.dueDate,
            statementDay = card.statementDay ?: smsDate.dayOfMonth,
            dueDay = card.dueDay ?: p.dueDate?.dayOfMonth,
        )
        cardDao.update(updated)
        if (live && !updated.hidden) notifier.statement(updated)
    }

    private suspend fun categoryFor(merchant: String, isBankAccount: Boolean = false): Category =
        ruleDao.get(merchantKey(merchant))?.category
            ?: if (isBankAccount) Categorizer.categorizePayee(merchant) else Categorizer.categorize(merchant)

    // ------------------------------------------------------------------ Alerts

    private suspend fun onNewTransaction(txn: TransactionEntity, card: CardEntity?) {
        if (card?.hidden == true) return
        val s = settings.current()
        if (s.notifyEveryTxn) {
            val monthSpent = monthSpend()
            val overall = budgetDao.getAll().firstOrNull { it.id == BudgetKeys.OVERALL }?.amount
            notifier.transaction(txn, card, monthSpent, overall)
        }
        checkBudgets(s)
        if (card != null) checkUtilization(card.id, s)
    }

    private suspend fun visibleMonthTransactions(today: LocalDate = LocalDate.now()): List<TransactionEntity> {
        val ym = YearMonth.from(today)
        val from = ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val to = ym.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val hidden = cardDao.getAll().filter { it.hidden }.map { it.id }.toSet()
        return txDao.between(from, to).filter { t -> t.cardId?.let { it !in hidden } ?: true }
    }

    private suspend fun monthSpend(): Long = visibleMonthTransactions().sumOf { it.net() }

    /** Sends "80% used" / "limit crossed" alerts for every monthly limit, once each per month. */
    suspend fun checkBudgets(s: AppSettings? = null, notify: Boolean = true) {
        val st = s ?: settings.current()
        val today = LocalDate.now()
        val ym = YearMonth.from(today)
        val tx = visibleMonthTransactions(today)
        val cards = cardDao.getAll()
        val thresholds = listOf(st.alertThreshold, 100).distinct().sorted()
        val daysLeft = today.lengthOfMonth() - today.dayOfMonth + 1

        for (b in budgetDao.getAll()) {
            val cardId = BudgetKeys.cardIdOf(b.id)
            val category = BudgetKeys.categoryOf(b.id)
            val (name, spent) = when {
                b.id == BudgetKeys.OVERALL -> "Monthly limit" to tx.sumOf { it.net() }
                cardId != null -> {
                    val card = cards.firstOrNull { it.id == cardId } ?: continue
                    "${card.displayName()} limit" to tx.filter { it.cardId == cardId }.sumOf { it.net() }
                }
                category != null -> "${category.label} limit" to tx.filter { it.category == category }.sumOf { it.net() }
                else -> continue
            }
            val prefix = "budget:${b.id}:$ym"
            val fired = thresholds.filter { alertDao.exists("$prefix:$it") }.toSet()
            val t = Alerts.thresholdToFire(spent, b.amount, thresholds, fired) ?: continue
            val now = System.currentTimeMillis()
            thresholds.filter { it <= t }.forEach { alertDao.insert(AlertLogEntity("$prefix:$it", now)) }
            if (notify) notifier.budget(
                key = "$prefix:$t",
                name = name,
                spent = spent,
                limit = b.amount,
                threshold = t,
                daysLeft = daysLeft,
                monthName = today.format(Fmt.monthName),
            )
        }
        checkLevels(st, tx.sumOf { it.net() }, notify)
    }

    /**
     * Spending alert levels (e.g. ₹20,000 / ₹30,000 / ₹50,000): one notification per level per month.
     * If several are passed at once only the highest is announced. Keys include the amount,
     * so changing a level re-arms it.
     */
    private suspend fun checkLevels(s: AppSettings, monthSpent: Long, notify: Boolean) {
        val levels = Alerts.normalizeLevels(s.alertLevels)
        if (levels.isEmpty()) return
        val today = LocalDate.now()
        val prefix = "level:${YearMonth.from(today)}"
        val fired = levels.filter { alertDao.exists("$prefix:$it") }.toSet()
        val hit = Alerts.levelToFire(monthSpent, levels, fired) ?: return
        val now = System.currentTimeMillis()
        levels.filter { it <= hit }.forEach { alertDao.insert(AlertLogEntity("$prefix:$it", now)) }
        if (notify) {
            notifier.level(
                key = "$prefix:$hit",
                number = levels.indexOf(hit) + 1,
                count = levels.size,
                level = hit,
                spent = monthSpent,
                next = levels.firstOrNull { it > hit },
                daysLeft = today.lengthOfMonth() - today.dayOfMonth + 1,
                monthName = today.format(Fmt.monthName),
            )
        }
    }

    /**
     * Saves the alert levels. Levels this month's spending has already passed are marked as done
     * without a notification (otherwise setting three levels could fire three alerts in a row).
     */
    suspend fun setAlertLevels(levels: List<Long>) {
        settings.update { it.copy(alertLevels = Alerts.normalizeLevels(levels)) }
        checkLevels(settings.current(), visibleMonthTransactions().sumOf { it.net() }, notify = false)
    }

    /** Warns when a credit card's used limit crosses 30 / 50 / 75 / 90 %. */
    private suspend fun checkUtilization(cardId: Long, s: AppSettings, notify: Boolean = true) {
        if (!s.utilizationAlerts) return
        val card = cardDao.get(cardId) ?: return
        val limit = card.creditLimit ?: return
        val avail = card.estimatedAvailable(txDao.between((card.availableUpdatedAt ?: 0L) + 1, Long.MAX_VALUE)) ?: return
        if (!card.isCredit || card.hidden || limit <= 0) return
        val used = (limit - avail).coerceAtLeast(0)
        val thresholds = listOf(30, 50, 75, 90)
        val prefix = "util:${card.id}:${YearMonth.now()}"
        val fired = thresholds.filter { alertDao.exists("$prefix:$it") }.toSet()
        val t = Alerts.thresholdToFire(used, limit, thresholds, fired) ?: return
        val now = System.currentTimeMillis()
        thresholds.filter { it <= t }.forEach { alertDao.insert(AlertLogEntity("$prefix:$it", now)) }
        if (notify) notifier.utilization(card, (used * 100 / limit).toInt(), "$prefix:$t")
    }

    /** Runs twice a day from WorkManager: bill due reminders + budget check. */
    suspend fun runDailyChecks() {
        val s = settings.current()
        val today = LocalDate.now()
        for (card in cardDao.getAll().filter { it.isCredit && !it.hidden }) {
            val due = CardMath.upcomingDue(card.dueDate?.let(LocalDate::ofEpochDay), card.dueDay, today) ?: continue
            val daysLeft = ChronoUnit.DAYS.between(today, due).toInt()
            if (daysLeft !in setOf(s.billReminderDays, 1, 0)) continue

            val paid = paymentsSince(card, due)
            val total = card.statementTotalDue
            if (total != null && paid >= total) continue
            if (total == null && paid > 0) continue

            val key = "bill:${card.id}:${due.toEpochDay()}:$daysLeft"
            if (alertDao.exists(key)) continue
            alertDao.insert(AlertLogEntity(key, System.currentTimeMillis()))
            notifier.bill(card, due, daysLeft, key)
        }
        checkBudgets(s)
    }

    suspend fun paymentsSince(card: CardEntity, due: LocalDate): Long {
        val since = card.lastStatementAt
            ?: due.minusDays(30).atStartOfDay(zone).toInstant().toEpochMilli()
        return txDao.between(since, Long.MAX_VALUE)
            // Bill payments are always "not counted" in spending, but they still pay the bill.
            .filter { it.cardId == card.id && it.type == TxnType.PAYMENT }
            .sumOf { it.amount }
    }

    // ------------------------------------------------------------------ Notifications screen

    private suspend fun addEvent(e: AppEventEntity) {
        eventDao.insert(e)
        eventDao.trim(300)
    }

    /** Never throws: reporting an error must not cause another one. */
    suspend fun recordError(where: String, e: Throwable, sms: String? = null, sender: String? = null) {
        runCatching {
            val now = System.currentTimeMillis()
            addEvent(
                AppEventEntity(
                    timestamp = now,
                    kind = EventKind.ERROR,
                    title = "Error while $where",
                    message = e.toString().take(500),
                    sms = sms,
                    sender = sender,
                    details = e.stackTraceToString().take(6000),
                    dedupeKey = "err:$now:${System.identityHashCode(e)}",
                ),
            )
        }
    }

    /** A crash from the previous run (written by the app's crash handler) becomes an entry. */
    suspend fun importCrashReport() = withContext(Dispatchers.IO) {
        val file = java.io.File(context.filesDir, CRASH_FILE)
        if (!file.exists()) return@withContext
        runCatching {
            val lines = file.readLines()
            val ts = lines.firstOrNull()?.toLongOrNull() ?: file.lastModified()
            val trace = lines.drop(2).joinToString("\n")
            addEvent(
                AppEventEntity(
                    timestamp = ts,
                    kind = EventKind.ERROR,
                    title = "The app crashed",
                    message = trace.lineSequence().firstOrNull()?.take(500) ?: "Unknown error",
                    details = "Thread: ${lines.getOrNull(1)}\n$trace".take(6000),
                    dedupeKey = "crash:$ts",
                ),
            )
        }
        file.delete()
    }

    suspend fun markEventsRead() = eventDao.markAllRead()
    suspend fun dismissEvent(id: Long) = eventDao.delete(id)
    suspend fun clearEvents() = eventDao.deleteAll()

    // ------------------------------------------------------------------ Inbox import

    suspend fun importInbox(months: Int): ImportResult {
        val since = LocalDate.now().minusMonths(months.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        return importSince(since, notify = true)
    }

    private suspend fun importSince(since: Long, notify: Boolean): ImportResult = withContext(Dispatchers.IO) {
        val scanStartedAt = System.currentTimeMillis()
        var scanned = 0
        var added = 0
        try {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf("address", "body", "date"),
                "date >= ?",
                arrayOf(since.toString()),
                "date ASC",
            )?.use { c ->
                val ai = c.getColumnIndexOrThrow("address")
                val bi = c.getColumnIndexOrThrow("body")
                val di = c.getColumnIndexOrThrow("date")
                while (c.moveToNext()) {
                    val address = c.getString(ai) ?: continue
                    val body = c.getString(bi) ?: continue
                    scanned++
                    try {
                        if (ingestSms(address, body, c.getLong(di), live = false)) added++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // One odd message must not stop the whole import.
                        recordError("reading an SMS during import", e, body, address)
                    }
                }
            }
        } catch (e: SecurityException) {
            return@withContext ImportResult(scanned, added, "SMS permission is not granted")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            recordError("importing SMS", e)
            return@withContext ImportResult(scanned, added, "Import stopped by an error. Details are in Notifications.")
        }
        settings.update {
            it.copy(
                importDone = true,
                importSince = minOf(it.importSince ?: since, since),
                lastScanAt = maxOf(it.lastScanAt ?: 0L, scanStartedAt),
                parserVersion = if (it.importDone) it.parserVersion else SmsParser.VERSION,
            )
        }
        val s = settings.current()
        checkBudgets(s, notify)
        cardDao.getAll().forEach { checkUtilization(it.id, s, notify) }
        ImportResult(scanned, added)
    }

    // ------------------------------------------------------------------ Refresh

    private val refreshLock = Mutex()
    private val _refreshing = MutableStateFlow(false)
    /** True while a refresh is reading the inbox (drives the pull-to-refresh spinner). */
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /**
     * Reads SMS that arrived since the last scan. New messages normally arrive through the SMS
     * receiver; this catches any it missed (e.g. when the phone stopped the app in the background).
     * Returns how many new transactions were found. Refreshes run one at a time.
     */
    suspend fun refresh(): Int = refreshLock.withLock {
        _refreshing.value = true
        try {
            val s = settings.current()
            if (!s.importDone || !hasSmsPermission()) return@withLock 0
            val now = System.currentTimeMillis()
            val day = 24 * 3_600_000L
            // A little overlap with the last scan; duplicates are skipped.
            val since = maxOf((s.lastScanAt ?: (now - 3 * day)) - 6 * 3_600_000L, now - 60 * day)
            importSince(since, notify = true).added
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            recordError("refreshing", e)
            0
        } finally {
            _refreshing.value = false
        }
    }

    /** True when stored transactions were read with older SMS rules. */
    suspend fun needsRecheck(): Boolean {
        val s = settings.current()
        return s.importDone && s.parserVersion < SmsParser.VERSION && hasSmsPermission()
    }

    /**
     * Reads the stored period's SMS again with the current rules. Transactions the user
     * edited or added by hand stay as they are; deleted ones stay deleted.
     */
    suspend fun recheckMessages(): ImportResult = withContext(Dispatchers.IO) {
        if (!hasSmsPermission()) return@withContext ImportResult(0, 0, "SMS permission is not granted")
        val s = settings.current()
        val (before, since) = ingestLock.withLock {
            val count = txDao.countFromSms()
            val oldest = txDao.oldestFromSms()?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
            val imported = s.importSince?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
            val from = (listOfNotNull(oldest, imported).minOrNull() ?: LocalDate.now().minusMonths(6))
                .atStartOfDay(zone).toInstant().toEpochMilli()

            txDao.deleteUneditedSms()
            eventDao.deleteSmsEntries()
            // Cards that only exist because of an SMS, and that the user never set up, are rebuilt from the messages.
            val keep = txDao.cardIdsInUse().toSet() + budgetDao.getAll().mapNotNull { BudgetKeys.cardIdOf(it.id) }
            cardDao.getAll()
                .filter { it.id !in keep && it.nickname.isNullOrBlank() && it.creditLimit == null && !it.hidden }
                .forEach { cardDao.delete(it) }
            // Spending may now be under a limit again, so this month's limit alerts can fire again.
            val ym = YearMonth.now()
            alertDao.deleteLike("budget:%:$ym:%")
            alertDao.deleteLike("util:%:$ym:%")
            alertDao.deleteLike("level:$ym:%")
            count to from
        }
        val r = importSince(since, notify = false)
        if (r.error != null) return@withContext r
        txDao.excludeAllPayments()
        settings.update { it.copy(parserVersion = SmsParser.VERSION) }
        ImportResult(scanned = r.scanned, added = txDao.countFromSms(), previous = before)
    }

    private fun hasSmsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------------ Edits

    suspend fun saveTransaction(t: TransactionEntity, scope: MerchantScope = MerchantScope()) {
        if (t.id == 0L) txDao.insert(t) else txDao.update(t.copy(userEdited = true))
        if (t.cardId != null && t.bodyHash != null) eventDao.deleteKey("nocard:${t.bodyHash}")
        if ((scope.category || scope.exclude) && t.type != TxnType.PAYMENT) {
            val key = merchantKey(t.merchant)
            val old = ruleDao.get(key)
            ruleDao.upsert(
                MerchantRuleEntity(
                    merchantKey = key,
                    category = if (scope.category) t.category else old?.category ?: t.category,
                    exclude = if (scope.exclude) t.excluded else old?.exclude ?: false,
                ),
            )
            if (scope.category) txDao.recategorizeMerchant(key, t.category)
            if (scope.exclude) txDao.setMerchantExcluded(key, t.excluded)
        }
        checkBudgets()
    }

    suspend fun deleteTransaction(t: TransactionEntity) {
        if (t.fromSms) t.bodyHash?.let { ignoredDao.insert(IgnoredSmsEntity(it)) }
        txDao.delete(t)
    }

    suspend fun saveCard(card: CardEntity) {
        if (card.id == 0L) cardDao.insert(card) else cardDao.update(card)
    }

    suspend fun setBudget(id: String, amount: Long?) {
        if (amount == null || amount <= 0) budgetDao.delete(id) else budgetDao.upsert(BudgetEntity(id, amount))
    }

    /** For the "test a message" tool in Settings. */
    fun testParse(text: String): Verdict = SmsParser.explain("TEST-SMS", text, trusted = true)

    suspend fun addFromText(text: String): Boolean =
        ingestSms("MANUAL", text, System.currentTimeMillis(), live = true, trusted = true)

    // ------------------------------------------------------------------ Backup & export

    /** Saves everything to a password-protected backup file at [uri], a file the user picked. */
    suspend fun backup(uri: Uri, password: CharArray): BackupData = withContext(Dispatchers.IO) {
        val data = ingestLock.withLock {
            BackupData(
                createdAt = System.currentTimeMillis(),
                cards = cardDao.getAll(),
                transactions = txDao.getAll(),
                budgets = budgetDao.getAll(),
                rules = ruleDao.getAll(),
                alerts = alertDao.getAll(),
                ignored = ignoredDao.getAll(),
                settings = settings.current(),
            )
        }
        val bytes = withContext(Dispatchers.Default) { BackupFile.encrypt(data, password) }
        openForWrite(uri).use { it.write(bytes) }
        settings.update { it.copy(lastBackupAt = data.createdAt) }
        data
    }

    /** Checks the start of a file, so a wrong file is caught before asking for the password. */
    suspend fun isBackupFile(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val head = ByteArray(8)
                var read = 0
                while (read < head.size) {
                    val n = input.read(head, read, head.size - read)
                    if (n < 0) break
                    read += n
                }
                BackupFile.looksLikeBackup(head.copyOf(read))
            } ?: false
        } catch (e: IOException) {
            false
        } catch (e: SecurityException) {
            false
        }
    }

    /** Opens a backup with its password. Throws [BackupException] with a message for the user. */
    suspend fun openBackup(uri: Uri, password: CharArray): BackupData {
        val bytes = withContext(Dispatchers.IO) { readUpTo(uri, BackupFile.MAX_FILE_BYTES) }
        return withContext(Dispatchers.Default) { BackupFile.decrypt(bytes, password) }
    }

    /**
     * Replaces everything in the app with [data], then reads any bank SMS that arrived after the backup was made
     * (duplicates are skipped as usual).
     */
    suspend fun restore(data: BackupData) {
        // Not stopped halfway, e.g. by leaving the screen: the data and the settings that go with it change together.
        withContext(Dispatchers.IO + NonCancellable) {
            ingestLock.withLock {
                db.withTransaction {
                    txDao.deleteAll()
                    cardDao.deleteAll()
                    budgetDao.deleteAll()
                    ruleDao.deleteAll()
                    alertDao.deleteAll()
                    ignoredDao.deleteAll()
                    cardDao.insertAll(data.cards)
                    txDao.insertAll(data.transactions)
                    budgetDao.insertAll(data.budgets)
                    ruleDao.insertAll(data.rules)
                    alertDao.insertAll(data.alerts)
                    ignoredDao.insertAll(data.ignored)
                }
                // The restored history is complete: no first-time import, and no automatic re-check, which would
                // drop restored transactions whose SMS aren't on this phone.
                settings.update {
                    data.settings.copy(importDone = true, parserVersion = SmsParser.VERSION, lastBackupAt = data.createdAt)
                }
            }
        }
        if (hasSmsPermission()) {
            val since = (data.settings.lastScanAt ?: data.createdAt) - 6 * 3_600_000L
            refreshLock.withLock { importSince(since, notify = false) }
        }
    }

    /** Writes [text] to a file the user picked ("Save to phone"). */
    suspend fun writeText(uri: Uri, text: String) = withContext(Dispatchers.IO) {
        openForWrite(uri).use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }

    /**
     * Puts [text] in a private file that the share sheet can hand to one app, and returns its address.
     * Only the latest export is kept.
     */
    suspend fun shareableFile(name: String, text: String): Uri = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "exports")
        dir.deleteRecursively()
        dir.mkdirs()
        val file = File(dir, name).apply { writeText(text, Charsets.UTF_8) }
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    private fun openForWrite(uri: Uri): OutputStream {
        val resolver = context.contentResolver
        // "wt" empties an existing file first; not every storage app supports it.
        return runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: resolver.openOutputStream(uri)
            ?: throw IOException("Couldn't open the file")
    }

    private fun readUpTo(uri: Uri, max: Int): ByteArray {
        val input = context.contentResolver.openInputStream(uri) ?: throw BackupException("Couldn't open that file.")
        input.use {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > max) throw BackupException("That file is too big to be a Spent Tracker backup.")
            }
            return out.toByteArray()
        }
    }
}
