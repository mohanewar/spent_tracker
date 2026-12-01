package com.cardtrack.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.cardtrack.domain.Category
import kotlinx.coroutines.flow.Flow

@Dao
interface CardDao {
    @Query("SELECT * FROM cards ORDER BY hidden ASC, id ASC")
    fun observeAll(): Flow<List<CardEntity>>

    @Query("SELECT * FROM cards ORDER BY id ASC")
    suspend fun getAll(): List<CardEntity>

    @Query("SELECT * FROM cards WHERE id = :id")
    suspend fun get(id: Long): CardEntity?

    @Query("SELECT * FROM cards WHERE bank = :bank AND last4 = :last4 LIMIT 1")
    suspend fun find(bank: String, last4: String): CardEntity?

    @Query("SELECT * FROM cards WHERE last4 = :last4")
    suspend fun findByLast4(last4: String): List<CardEntity>

    @Query("SELECT COUNT(*) FROM cards")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(card: CardEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(cards: List<CardEntity>)

    @Query("DELETE FROM cards")
    suspend fun deleteAll()

    @Update
    suspend fun update(card: CardEntity)

    @Delete
    suspend fun delete(card: CardEntity)
}

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE timestamp >= :from AND timestamp < :to ORDER BY timestamp DESC")
    fun observeBetween(from: Long, to: Long): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE timestamp >= :from AND timestamp < :to ORDER BY timestamp DESC")
    suspend fun between(from: Long, to: Long): List<TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions WHERE bodyHash = :hash AND timestamp BETWEEN :from AND :to")
    suspend fun countDuplicates(hash: Int, from: Long, to: Long): Int

    /** Same amount and type close together: possibly the same purchase reported by a second SMS. */
    @Query("SELECT * FROM transactions WHERE type = :type AND amount = :amount AND timestamp BETWEEN :from AND :to")
    suspend fun similar(type: TxnType, amount: Long, from: Long, to: Long): List<TransactionEntity>

    /** Card bill payments are never counted as spending. */
    @Query("UPDATE transactions SET excluded = 1 WHERE type = 'PAYMENT'")
    suspend fun excludeAllPayments()

    @Query("SELECT COUNT(*) FROM transactions WHERE fromSms = 1")
    suspend fun countFromSms(): Int

    @Query("SELECT MIN(timestamp) FROM transactions WHERE fromSms = 1")
    suspend fun oldestFromSms(): Long?

    @Query("DELETE FROM transactions WHERE fromSms = 1 AND userEdited = 0")
    suspend fun deleteUneditedSms(): Int

    @Query("SELECT DISTINCT cardId FROM transactions WHERE cardId IS NOT NULL")
    suspend fun cardIdsInUse(): List<Long>

    @Insert
    suspend fun insert(t: TransactionEntity): Long

    @Query("SELECT * FROM transactions ORDER BY id ASC")
    suspend fun getAll(): List<TransactionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<TransactionEntity>)

    @Query("DELETE FROM transactions")
    suspend fun deleteAll()

    @Update
    suspend fun update(t: TransactionEntity)

    @Delete
    suspend fun delete(t: TransactionEntity)

    @Query("UPDATE transactions SET category = :category WHERE LOWER(TRIM(merchant)) = :merchantKey AND type != 'PAYMENT'")
    suspend fun recategorizeMerchant(merchantKey: String, category: Category): Int

    @Query("UPDATE transactions SET excluded = :excluded WHERE LOWER(TRIM(merchant)) = :merchantKey AND type != 'PAYMENT'")
    suspend fun setMerchantExcluded(merchantKey: String, excluded: Boolean): Int
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets")
    fun observeAll(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets")
    suspend fun getAll(): List<BudgetEntity>

    @Upsert
    suspend fun upsert(b: BudgetEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<BudgetEntity>)

    @Query("DELETE FROM budgets")
    suspend fun deleteAll()

    @Query("DELETE FROM budgets WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface MerchantRuleDao {
    @Query("SELECT * FROM merchant_rules WHERE merchantKey = :key")
    suspend fun get(key: String): MerchantRuleEntity?

    @Upsert
    suspend fun upsert(rule: MerchantRuleEntity)

    @Query("SELECT * FROM merchant_rules")
    suspend fun getAll(): List<MerchantRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<MerchantRuleEntity>)

    @Query("DELETE FROM merchant_rules")
    suspend fun deleteAll()
}

@Dao
interface AlertLogDao {
    @Query("SELECT EXISTS(SELECT 1 FROM alert_log WHERE `key` = :key)")
    suspend fun exists(key: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entry: AlertLogEntity)

    @Query("SELECT * FROM alert_log")
    suspend fun getAll(): List<AlertLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<AlertLogEntity>)

    @Query("DELETE FROM alert_log")
    suspend fun deleteAll()

    @Query("DELETE FROM alert_log WHERE `key` LIKE :pattern")
    suspend fun deleteLike(pattern: String)
}

@Dao
interface AppEventDao {
    @Query("SELECT * FROM app_events ORDER BY timestamp DESC, id DESC")
    fun observeAll(): Flow<List<AppEventEntity>>

    @Query("SELECT COUNT(*) FROM app_events WHERE isRead = 0")
    fun observeUnread(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(e: AppEventEntity): Long

    @Query("UPDATE app_events SET isRead = 1 WHERE isRead = 0")
    suspend fun markAllRead()

    @Query("DELETE FROM app_events WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM app_events")
    suspend fun deleteAll()

    @Query("DELETE FROM app_events WHERE dedupeKey = :key")
    suspend fun deleteKey(key: String)

    /** Entries that come from reading SMS; a re-check rebuilds them. */
    @Query("DELETE FROM app_events WHERE dedupeKey LIKE 'sms:%' OR dedupeKey LIKE 'nocard:%' OR dedupeKey LIKE 'stmt:%'")
    suspend fun deleteSmsEntries()

    /** Keeps the list from growing forever. */
    @Query("DELETE FROM app_events WHERE id NOT IN (SELECT id FROM app_events ORDER BY timestamp DESC LIMIT :keep)")
    suspend fun trim(keep: Int)
}

@Dao
interface IgnoredSmsDao {
    @Query("SELECT EXISTS(SELECT 1 FROM ignored_sms WHERE bodyHash = :hash)")
    suspend fun exists(hash: Int): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entry: IgnoredSmsEntity)

    @Query("SELECT * FROM ignored_sms")
    suspend fun getAll(): List<IgnoredSmsEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<IgnoredSmsEntity>)

    @Query("DELETE FROM ignored_sms")
    suspend fun deleteAll()
}

@Database(
    entities = [
        CardEntity::class,
        TransactionEntity::class,
        BudgetEntity::class,
        MerchantRuleEntity::class,
        AlertLogEntity::class,
        IgnoredSmsEntity::class,
        AppEventEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun cards(): CardDao
    abstract fun transactions(): TransactionDao
    abstract fun budgets(): BudgetDao
    abstract fun rules(): MerchantRuleDao
    abstract fun alerts(): AlertLogDao
    abstract fun ignoredSms(): IgnoredSmsDao
    abstract fun events(): AppEventDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cards ADD COLUMN isAccount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE merchant_rules ADD COLUMN exclude INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `app_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`timestamp` INTEGER NOT NULL, `kind` TEXT NOT NULL, `title` TEXT NOT NULL, `message` TEXT NOT NULL, " +
                        "`sms` TEXT, `sender` TEXT, `details` TEXT, `dedupeKey` TEXT NOT NULL, `isRead` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_app_events_dedupeKey` ON `app_events` (`dedupeKey`)")
            }
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN userEdited INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE transactions ADD COLUMN sender TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS ignored_sms (bodyHash INTEGER NOT NULL, PRIMARY KEY(bodyHash))")
            }
        }

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "cardtrack.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
                .also { instance = it }
        }
    }
}
