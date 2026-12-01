package com.cardtrack.data

import com.cardtrack.domain.Category
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Everything a backup holds: all of the user's data and settings (not the Notifications list). */
data class BackupData(
    val createdAt: Long,
    val cards: List<CardEntity>,
    val transactions: List<TransactionEntity>,
    val budgets: List<BudgetEntity>,
    val rules: List<MerchantRuleEntity>,
    val alerts: List<AlertLogEntity>,
    val ignored: List<IgnoredSmsEntity>,
    val settings: AppSettings,
)

/** A backup that can't be opened; [message] is shown to the user as is. */
class BackupException(message: String, val wrongPassword: Boolean = false) : Exception(message)

private const val DAMAGED = "This backup file is damaged and can't be restored."

/**
 * The backup file: a short header, then the data, gzipped and encrypted with AES-256-GCM using a key made from
 * the user's password (PBKDF2-HMAC-SHA256). The header is authenticated too, so a changed file won't open
 * instead of restoring wrong data. Without the password the file can't be read.
 *
 * Header: "SPENTBAK" · format (1 byte) · PBKDF2 iterations (int) · salt (16 bytes) · IV (12 bytes).
 */
object BackupFile {
    private val MAGIC = "SPENTBAK".toByteArray(Charsets.US_ASCII)
    private const val FORMAT = 1
    const val ITERATIONS = 600_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val HEADER_BYTES = 8 + 1 + 4 + SALT_BYTES + IV_BYTES

    /** Far more than years of transactions; stops a wrong, huge file from using up memory. */
    const val MAX_FILE_BYTES = 64 * 1024 * 1024
    private const val MAX_DATA_BYTES = 256 * 1024 * 1024

    const val MIN_PASSWORD = 6

    fun looksLikeBackup(head: ByteArray): Boolean =
        head.size >= MAGIC.size && head.copyOf(MAGIC.size).contentEquals(MAGIC)

    fun encrypt(
        data: BackupData,
        password: CharArray,
        iterations: Int = ITERATIONS,
        random: SecureRandom = SecureRandom(),
    ): ByteArray {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .put(MAGIC).put(FORMAT.toByte()).putInt(iterations).put(salt).put(iv)
            .array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(header)
        return header + cipher.doFinal(gzip(BackupCodec.encode(data)))
    }

    fun decrypt(file: ByteArray, password: CharArray): BackupData {
        if (!looksLikeBackup(file)) throw BackupException("This isn't a Spent Tracker backup file.")
        if (file.size < HEADER_BYTES + TAG_BITS / 8) throw BackupException(DAMAGED)
        val header = ByteBuffer.wrap(file, 0, HEADER_BYTES)
        header.position(MAGIC.size)
        val format = header.get().toInt()
        if (format > FORMAT) {
            throw BackupException("This backup was made by a newer version of Spent Tracker. Update the app, then restore.")
        }
        val iterations = header.int
        if (iterations !in 1..5_000_000) throw BackupException(DAMAGED)
        val salt = ByteArray(SALT_BYTES).also { header.get(it) }
        val iv = ByteArray(IV_BYTES).also { header.get(it) }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(file, 0, HEADER_BYTES)
        val plain = try {
            cipher.doFinal(file, HEADER_BYTES, file.size - HEADER_BYTES)
        } catch (e: AEADBadTagException) {
            throw BackupException("Wrong password, or the file is damaged.", wrongPassword = true)
        }
        return try {
            BackupCodec.decode(gunzip(plain))
        } catch (e: IOException) {
            throw BackupException(DAMAGED)
        }
    }

    private fun key(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun gzip(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

    private fun gunzip(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_DATA_BYTES) throw BackupException(DAMAGED)
            }
        }
        return out.toByteArray()
    }
}

/**
 * Turns [BackupData] into bytes and back. Every record is stored as named fields, so later versions of the app
 * can add fields and still read old backups (a missing field gets its default).
 */
internal object BackupCodec {
    private const val VERSION = 1
    private const val MAX_STRING_BYTES = 8 * 1024 * 1024

    private const val T_NULL = 0
    private const val T_LONG = 1
    private const val T_STRING = 2
    private const val T_BOOL = 3

    fun encode(d: BackupData): ByteArray {
        val sections = linkedMapOf(
            "cards" to d.cards.map(::cardFields),
            "transactions" to d.transactions.map(::txnFields),
            "budgets" to d.budgets.map { mapOf("id" to it.id, "amount" to it.amount) },
            "rules" to d.rules.map { mapOf("merchantKey" to it.merchantKey, "category" to it.category.name, "exclude" to it.exclude) },
            "alerts" to d.alerts.map { mapOf("key" to it.key, "firedAt" to it.firedAt) },
            "ignored" to d.ignored.map { mapOf("bodyHash" to it.bodyHash) },
            "settings" to listOf(settingsFields(d.settings)),
        )
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(VERSION)
            out.writeLong(d.createdAt)
            out.writeInt(sections.size)
            for ((name, records) in sections) {
                out.writeString(name)
                out.writeInt(records.size)
                records.forEach { out.writeRecord(it) }
            }
        }
        return bytes.toByteArray()
    }

    fun decode(bytes: ByteArray): BackupData {
        try {
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                if (input.readInt() > VERSION) {
                    throw BackupException("This backup was made by a newer version of Spent Tracker. Update the app, then restore.")
                }
                val createdAt = input.readLong()
                val sections = HashMap<String, List<Rec>>()
                repeat(input.readInt().checkCount()) {
                    val name = input.readString()
                    sections[name] = List(input.readInt().checkCount()) { Rec(input.readRecord()) }
                }
                fun section(name: String) = sections[name].orEmpty()
                return BackupData(
                    createdAt = createdAt,
                    cards = section("cards").map(::card),
                    transactions = section("transactions").map(::txn),
                    budgets = section("budgets").map { BudgetEntity(it.str("id"), it.long("amount")) },
                    rules = section("rules").map {
                        MerchantRuleEntity(it.str("merchantKey"), category(it.strOrNull("category")), it.bool("exclude"))
                    },
                    alerts = section("alerts").map { AlertLogEntity(it.str("key"), it.long("firedAt")) },
                    ignored = section("ignored").map { IgnoredSmsEntity(it.long("bodyHash").toInt()) },
                    settings = section("settings").firstOrNull()?.let(::settings) ?: AppSettings(),
                )
            }
        } catch (e: EOFException) {
            throw BackupException(DAMAGED)
        }
    }

    // ---- Fields of each record. New fields can be added; never rename or reuse a name.

    private fun cardFields(c: CardEntity) = mapOf(
        "id" to c.id, "bank" to c.bank, "last4" to c.last4, "nickname" to c.nickname, "isCredit" to c.isCredit,
        "creditLimit" to c.creditLimit, "availableLimit" to c.availableLimit, "availableUpdatedAt" to c.availableUpdatedAt,
        "statementDay" to c.statementDay, "dueDay" to c.dueDay, "lastStatementAt" to c.lastStatementAt,
        "statementTotalDue" to c.statementTotalDue, "statementMinDue" to c.statementMinDue, "dueDate" to c.dueDate,
        "colorIndex" to c.colorIndex, "hidden" to c.hidden, "isAccount" to c.isAccount,
    )

    private fun card(r: Rec) = CardEntity(
        id = r.long("id"), bank = r.str("bank"), last4 = r.str("last4"), nickname = r.strOrNull("nickname"),
        isCredit = r.bool("isCredit", true), creditLimit = r.longOrNull("creditLimit"),
        availableLimit = r.longOrNull("availableLimit"), availableUpdatedAt = r.longOrNull("availableUpdatedAt"),
        statementDay = r.longOrNull("statementDay")?.toInt(), dueDay = r.longOrNull("dueDay")?.toInt(),
        lastStatementAt = r.longOrNull("lastStatementAt"), statementTotalDue = r.longOrNull("statementTotalDue"),
        statementMinDue = r.longOrNull("statementMinDue"), dueDate = r.longOrNull("dueDate"),
        colorIndex = r.longOrNull("colorIndex")?.toInt() ?: 0, hidden = r.bool("hidden"), isAccount = r.bool("isAccount"),
    )

    private fun txnFields(t: TransactionEntity) = mapOf(
        "id" to t.id, "amount" to t.amount, "type" to t.type.name, "timestamp" to t.timestamp, "cardId" to t.cardId,
        "merchant" to t.merchant, "category" to t.category.name, "channel" to t.channel.name, "note" to t.note,
        "excluded" to t.excluded, "fromSms" to t.fromSms, "rawSms" to t.rawSms, "bodyHash" to t.bodyHash,
        "sender" to t.sender, "userEdited" to t.userEdited,
    )

    private fun txn(r: Rec) = TransactionEntity(
        id = r.long("id"), amount = r.long("amount"),
        type = TxnType.entries.firstOrNull { it.name == r.str("type") } ?: throw BackupException(DAMAGED),
        timestamp = r.long("timestamp"), cardId = r.longOrNull("cardId"), merchant = r.str("merchant"),
        category = category(r.strOrNull("category")),
        channel = Channel.entries.firstOrNull { it.name == r.strOrNull("channel") } ?: Channel.MANUAL,
        note = r.strOrNull("note"), excluded = r.bool("excluded"), fromSms = r.bool("fromSms"),
        rawSms = r.strOrNull("rawSms"), bodyHash = r.longOrNull("bodyHash")?.toInt(), sender = r.strOrNull("sender"),
        userEdited = r.bool("userEdited"),
    )

    private fun settingsFields(s: AppSettings) = mapOf(
        "alertThreshold" to s.alertThreshold, "notifyEveryTxn" to s.notifyEveryTxn,
        "utilizationAlerts" to s.utilizationAlerts, "billReminderDays" to s.billReminderDays,
        "importDone" to s.importDone, "importSince" to s.importSince, "parserVersion" to s.parserVersion,
        "alertLevels" to s.alertLevels.joinToString(","), "lastScanAt" to s.lastScanAt,
        "secureScreen" to s.secureScreen, "includeNotCounted" to s.includeNotCounted, "lastBackupAt" to s.lastBackupAt,
    )

    private fun settings(r: Rec): AppSettings {
        val d = AppSettings()
        return AppSettings(
            alertThreshold = r.longOrNull("alertThreshold")?.toInt() ?: d.alertThreshold,
            notifyEveryTxn = r.bool("notifyEveryTxn", d.notifyEveryTxn),
            utilizationAlerts = r.bool("utilizationAlerts", d.utilizationAlerts),
            billReminderDays = r.longOrNull("billReminderDays")?.toInt() ?: d.billReminderDays,
            importDone = r.bool("importDone", d.importDone),
            importSince = r.longOrNull("importSince"),
            parserVersion = r.longOrNull("parserVersion")?.toInt() ?: d.parserVersion,
            alertLevels = r.strOrNull("alertLevels").orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() },
            lastScanAt = r.longOrNull("lastScanAt"),
            secureScreen = r.bool("secureScreen", d.secureScreen),
            includeNotCounted = r.bool("includeNotCounted", d.includeNotCounted),
            lastBackupAt = r.longOrNull("lastBackupAt"),
        )
    }

    private fun category(name: String?) = Category.entries.firstOrNull { it.name == name } ?: Category.OTHERS

    // ---- Low-level reading and writing

    private class Rec(val fields: Map<String, Any?>) {
        fun longOrNull(k: String) = fields[k] as? Long
        fun long(k: String) = longOrNull(k) ?: throw BackupException(DAMAGED)
        fun strOrNull(k: String) = fields[k] as? String
        fun str(k: String) = strOrNull(k) ?: throw BackupException(DAMAGED)
        fun bool(k: String, default: Boolean = false) = fields[k] as? Boolean ?: default
    }

    private fun Int.checkCount(): Int = if (this in 0..10_000_000) this else throw BackupException(DAMAGED)

    private fun DataOutputStream.writeString(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        writeInt(b.size)
        write(b)
    }

    private fun DataInputStream.readString(): String {
        val n = readInt()
        if (n !in 0..MAX_STRING_BYTES) throw BackupException(DAMAGED)
        return ByteArray(n).also { readFully(it) }.toString(Charsets.UTF_8)
    }

    private fun DataOutputStream.writeRecord(fields: Map<String, Any?>) {
        writeInt(fields.size)
        for ((k, v) in fields) {
            writeString(k)
            when (v) {
                null -> writeByte(T_NULL)
                is Long -> { writeByte(T_LONG); writeLong(v) }
                is Int -> { writeByte(T_LONG); writeLong(v.toLong()) }
                is String -> { writeByte(T_STRING); writeString(v) }
                is Boolean -> { writeByte(T_BOOL); writeBoolean(v) }
                else -> error("Can't store ${v::class.simpleName} in a backup")
            }
        }
    }

    private fun DataInputStream.readRecord(): Map<String, Any?> {
        val n = readInt()
        if (n !in 0..1_000) throw BackupException(DAMAGED)
        val fields = HashMap<String, Any?>(n * 2)
        repeat(n) {
            val k = readString()
            fields[k] = when (readByte().toInt()) {
                T_NULL -> null
                T_LONG -> readLong()
                T_STRING -> readString()
                T_BOOL -> readBoolean()
                else -> throw BackupException(DAMAGED)
            }
        }
        return fields
    }
}
