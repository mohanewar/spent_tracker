package com.cardtrack.data

import com.cardtrack.domain.Category
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupTest {
    // Few iterations so the tests run fast; real backups use BackupFile.ITERATIONS.
    private val fast = 1_000
    private val password = "correct horse".toCharArray()

    private val data = BackupData(
        createdAt = 1_764_600_000_000L,
        cards = listOf(
            CardEntity(
                id = 3, bank = "HDFC Bank", last4 = "1234", nickname = "Millennia", isCredit = true,
                creditLimit = 30_000_000, availableLimit = 18_750_050, availableUpdatedAt = 1_764_500_000_000L,
                statementDay = 12, dueDay = 2, lastStatementAt = 1_764_000_000_000L, statementTotalDue = 4_250_000,
                statementMinDue = 212_500, dueDate = 20_424, colorIndex = 4, hidden = false, isAccount = false,
            ),
            CardEntity(id = 7, bank = "HDFC Bank", last4 = "9999", isCredit = false, isAccount = true, hidden = true),
        ),
        transactions = listOf(
            TransactionEntity(
                id = 11, amount = 1_450_000, type = TxnType.SPEND, timestamp = 1_764_550_000_000L, cardId = 7,
                merchant = "Ramesh Kumar", category = Category.RENT, channel = Channel.UPI, note = "Rent, Nov ₹ \"flat 2B\"",
                excluded = true, fromSms = true, rawSms = "Sent Rs.14500.00\nFrom HDFC Bank A/C *9999", bodyHash = -123456,
                sender = "AX-HDFCBK-S", userEdited = true,
            ),
            TransactionEntity(
                id = 12, amount = 32_000, type = TxnType.REFUND, timestamp = 1_764_560_000_000L, cardId = null,
                merchant = "Swiggy", category = Category.FOOD, channel = Channel.MANUAL,
            ),
        ),
        budgets = listOf(BudgetEntity("overall", 5_000_000), BudgetEntity("card:3", 2_000_000)),
        rules = listOf(MerchantRuleEntity("ramesh kumar", Category.RENT, exclude = true)),
        alerts = listOf(AlertLogEntity("level:2026-12:1", 1_764_570_000_000L)),
        ignored = listOf(IgnoredSmsEntity(42), IgnoredSmsEntity(-7)),
        settings = AppSettings(
            alertThreshold = 70, notifyEveryTxn = false, utilizationAlerts = false, billReminderDays = 5,
            importDone = true, importSince = 1_750_000_000_000L, parserVersion = 5,
            alertLevels = listOf(2_000_000, 3_000_000, 5_000_000), lastScanAt = 1_764_580_000_000L,
            secureScreen = false, includeNotCounted = true, lastBackupAt = 1_764_000_000_000L,
        ),
    )

    @Test fun everythingComesBackExactly() {
        val file = BackupFile.encrypt(data, password, iterations = fast)
        assertEquals(data, BackupFile.decrypt(file, password))
    }

    @Test fun fileIsNotReadableWithoutThePassword() {
        val file = String(BackupFile.encrypt(data, password, iterations = fast), Charsets.ISO_8859_1)
        assertTrue(file.startsWith("SPENTBAK"))
        for (secret in listOf("Ramesh", "HDFC", "9999", "Rent", "AX-HDFCBK")) assertFalse(secret, file.contains(secret))
    }

    @Test fun wrongPassword() {
        val file = BackupFile.encrypt(data, password, iterations = fast)
        val e = expectFailure { BackupFile.decrypt(file, "correct horsE".toCharArray()) }
        assertTrue(e.wrongPassword)
    }

    @Test fun changedFileIsRejected() {
        val file = BackupFile.encrypt(data, password, iterations = fast)
        // Any changed byte, in the data or the header (e.g. fewer iterations), stops it opening.
        for (i in listOf(file.size - 1, file.size / 2, 12, 20)) {
            val bad = file.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            expectFailure { BackupFile.decrypt(bad, password) }
        }
    }

    @Test fun otherFilesAreNotBackups() {
        assertFalse(BackupFile.looksLikeBackup("Date,Time,Type".toByteArray()))
        assertFalse(BackupFile.looksLikeBackup(ByteArray(3)))
        val e = expectFailure { BackupFile.decrypt("PK\u0003\u0004 a zip file".toByteArray(), password) }
        assertFalse(e.wrongPassword)
        expectFailure { BackupFile.decrypt("SPENTBAK".toByteArray(), password) } // header only
    }

    @Test fun newerBackupFormatAsksForAnUpdate() {
        val file = BackupFile.encrypt(data, password, iterations = fast)
        file[8] = 9 // format byte
        val e = expectFailure { BackupFile.decrypt(file, password) }
        assertTrue(e.message!!, e.message!!.contains("newer version"))
    }

    @Test fun eachBackupIsEncryptedDifferently() {
        val a = BackupFile.encrypt(data, password, iterations = fast)
        val b = BackupFile.encrypt(data, password, iterations = fast)
        assertFalse(a.contentEquals(b)) // fresh salt and IV each time
        assertArrayEquals(a.copyOf(8), b.copyOf(8))
    }

    @Test fun emptyAppBacksUp() {
        val empty = BackupData(1L, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), AppSettings())
        assertEquals(empty, BackupFile.decrypt(BackupFile.encrypt(empty, password, iterations = fast), password))
    }

    private fun expectFailure(block: () -> Unit): BackupException {
        try {
            block()
        } catch (e: BackupException) {
            return e
        }
        fail("expected the backup to be rejected")
        throw AssertionError()
    }
}
