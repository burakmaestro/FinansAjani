package com.example.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.example.data.local.dao.AccountDao
import com.example.data.local.dao.CardInstallmentDao
import com.example.data.local.dao.CardPaymentAllocationDao
import com.example.data.local.dao.CreditCardDao
import com.example.data.local.dao.CreditCardStatementDao
import com.example.data.local.dao.FinancialAuditLogDao
import com.example.data.local.dao.ImportBatchDao
import com.example.data.local.dao.LoanDao
import com.example.data.local.dao.LoanInstallmentDao
import com.example.data.local.dao.RecurringRuleDao
import com.example.data.local.dao.TransactionDao
import com.example.data.local.entity.AccountEntity
import com.example.data.local.entity.CardInstallmentEntity
import com.example.data.local.entity.CardPaymentAllocationEntity
import com.example.data.local.entity.CreditCardEntity
import com.example.data.local.entity.CreditCardStatementEntity
import com.example.data.local.entity.FinancialAuditLogEntity
import com.example.data.local.entity.ImportBatchEntity
import com.example.data.local.entity.LoanEntity
import com.example.data.local.entity.LoanInstallmentEntity
import com.example.data.local.entity.RecurringRuleEntity
import com.example.data.local.entity.TransactionEntity

@Database(
    entities = [
        AccountEntity::class,
        LoanEntity::class,
        LoanInstallmentEntity::class,
        CreditCardEntity::class,
        CreditCardStatementEntity::class,
        CardPaymentAllocationEntity::class,
        CardInstallmentEntity::class,
        TransactionEntity::class,
        RecurringRuleEntity::class,
        ImportBatchEntity::class,
        FinancialAuditLogEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
@TypeConverters(RoomTypeConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun transactionDao(): TransactionDao
    abstract fun loanDao(): LoanDao
    abstract fun loanInstallmentDao(): LoanInstallmentDao
    abstract fun creditCardDao(): CreditCardDao
    abstract fun creditCardStatementDao(): CreditCardStatementDao
    abstract fun cardPaymentAllocationDao(): CardPaymentAllocationDao
    abstract fun cardInstallmentDao(): CardInstallmentDao
    abstract fun recurringRuleDao(): RecurringRuleDao
    abstract fun importBatchDao(): ImportBatchDao
    abstract fun financialAuditLogDao(): FinancialAuditLogDao

    companion object {
        const val DATABASE_NAME = "finans_ajani.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `loans` ADD COLUMN `allowsPartialPrepayment` INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE `loans` ADD COLUMN `earlyClosureContractVerified` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `loans` ADD COLUMN `isClosureQuoteVerified` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `loans` ADD COLUMN `closureQuoteVerifiedAtMillis` INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE `loans` ADD COLUMN `closureQuoteSource` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `loans` ADD COLUMN `dayCountConvention` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `loans` ADD COLUMN `monthlyToDailyRateMethod` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `loans` ADD COLUMN `rateConventionSource` TEXT DEFAULT NULL")

                db.execSQL("ALTER TABLE `loan_installments` ADD COLUMN `dueDateEpochDay` INTEGER DEFAULT NULL")

                db.execSQL("ALTER TABLE `credit_cards` ADD COLUMN `totalDebtIncludesUnbilledInstallments` INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE `credit_cards` ADD COLUMN `unbilledInstallmentDebtKurus` INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE `credit_cards` ADD COLUMN `dayCountConvention` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `credit_cards` ADD COLUMN `monthlyToDailyRateMethod` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `credit_cards` ADD COLUMN `rateConventionSource` TEXT DEFAULT NULL")

                db.execSQL("ALTER TABLE `recurring_rules` ADD COLUMN `frequency` TEXT NOT NULL DEFAULT 'MONTHLY'")
                db.execSQL("ALTER TABLE `recurring_rules` ADD COLUMN `startYearMonth` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `recurring_rules` ADD COLUMN `endYearMonth` TEXT DEFAULT NULL")
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun create(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: buildFileDatabase(context.applicationContext, DATABASE_NAME)
                    .also { instance = it }
            }

        fun buildFileDatabase(context: Context, name: String): AppDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                name,
            )
                .addMigrations(MIGRATION_1_2)
                .openHelperFactory(foreignKeyOpenHelperFactory())
                .addCallback(integrityCallback())
                .build()

        fun createInMemory(context: Context): AppDatabase =
            Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
            )
                .allowMainThreadQueries()
                .addMigrations(MIGRATION_1_2)
                .openHelperFactory(foreignKeyOpenHelperFactory())
                .addCallback(integrityCallback())
                .build()

        private fun foreignKeyOpenHelperFactory(): SupportSQLiteOpenHelper.Factory {
            val delegate = FrameworkSQLiteOpenHelperFactory()
            return SupportSQLiteOpenHelper.Factory { configuration ->
                val originalCallback = configuration.callback
                val wrappedCallback = object : SupportSQLiteOpenHelper.Callback(originalCallback.version) {
                    override fun onConfigure(db: SupportSQLiteDatabase) {
                        // Enables SQLite foreign_keys across the entire SQLiteConnectionPool (WAL + read/write)
                        // before any transaction or query executes.
                        db.setForeignKeyConstraintsEnabled(true)
                        originalCallback.onConfigure(db)
                    }

                    override fun onCreate(db: SupportSQLiteDatabase) {
                        originalCallback.onCreate(db)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        originalCallback.onUpgrade(db, oldVersion, newVersion)
                    }

                    override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        originalCallback.onDowngrade(db, oldVersion, newVersion)
                    }

                    override fun onOpen(db: SupportSQLiteDatabase) {
                        if (!db.inTransaction()) {
                            db.setForeignKeyConstraintsEnabled(true)
                        }
                        originalCallback.onOpen(db)
                    }

                    override fun onCorruption(db: SupportSQLiteDatabase) {
                        originalCallback.onCorruption(db)
                    }
                }
                delegate.create(
                    SupportSQLiteOpenHelper.Configuration.builder(configuration.context)
                        .name(configuration.name)
                        .callback(wrappedCallback)
                        .noBackupDirectory(configuration.useNoBackupDirectory)
                        .allowDataLossOnRecovery(configuration.allowDataLossOnRecovery)
                        .build()
                )
            }
        }

        private fun integrityCallback(): Callback = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                SqliteIntegrityTriggers.installAll(db)
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                if (!db.inTransaction()) {
                    db.setForeignKeyConstraintsEnabled(true)
                }
                SqliteIntegrityTriggers.installAll(db)
            }
        }
    }
}
