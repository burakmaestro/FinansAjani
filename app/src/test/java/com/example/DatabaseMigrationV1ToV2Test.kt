package com.example

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteException
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.security.Sha256Hasher
import com.example.data.local.db.AppDatabase
import com.example.data.local.db.SqliteIntegrityTriggers
import com.example.data.local.mapper.toDomain
import com.example.data.local.repository.RoomAuditLogRepository
import com.example.domain.ledger.AuditChainHasher
import com.example.domain.model.AuditActionType
import com.example.domain.model.BankDataSourceType
import com.example.domain.model.DayCountConvention
import com.example.domain.model.MonthlyToDailyRateMethod
import com.example.domain.model.RecurringFrequency
import com.example.ui.startup.DatabaseCheckUiState
import com.example.ui.startup.PhaseOneStatusViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseMigrationV1ToV2Test {

    private val openedDatabases = mutableListOf<AppDatabase>()
    private val dbFilesToDelete = mutableListOf<File>()
    private lateinit var context: Context

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        openedDatabases.forEach { db -> runCatching { db.close() } }
        openedDatabases.clear()
        dbFilesToDelete.forEach { file ->
            file.delete()
            File("${file.path}-wal").delete()
            File("${file.path}-shm").delete()
        }
        dbFilesToDelete.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `migration v1 to v2 preserves all user data, 11 tables, 8 triggers, foreign keys, and SHA-256 audit chain`() =
        runBlocking {
            val dbName = "migration_v1_v2_${System.nanoTime()}.db"
            dbFilesToDelete += context.getDatabasePath(dbName)

            val audit1Hash = AuditChainHasher.computeEntrySha256(
                entityType = "ACCOUNT",
                entityId = 1L,
                actionType = AuditActionType.CREATE.name,
                summary = "V1 hesap olusturuldu",
                beforeSnapshotJson = null,
                afterSnapshotJson = "{\"id\":1,\"currentBalanceKurus\":4200000}",
                approvalDigestSha256 = null,
                previousEntrySha256 = null,
                createdAtMillis = 1_700_000_000_000L,
            )
            val audit2Hash = AuditChainHasher.computeEntrySha256(
                entityType = "LOAN",
                entityId = 1L,
                actionType = AuditActionType.CREATE.name,
                summary = "V1 kredi olusturuldu",
                beforeSnapshotJson = null,
                afterSnapshotJson = "{\"id\":1,\"name\":\"AKBANK\"}",
                approvalDigestSha256 = Sha256Hasher.sha256Hex("batch-v1"),
                previousEntrySha256 = audit1Hash,
                createdAtMillis = 1_700_000_005_000L,
            )

            createPopulatedV1Database(
                dbName = dbName,
                audit1Hash = audit1Hash,
                audit2Hash = audit2Hash,
            )

            // Re-open the existing v1 file with Room v2 + MIGRATION_1_2 (no destructive fallback).
            val db = AppDatabase.buildFileDatabase(context, dbName).also { openedDatabases += it }

            val userVersion = db.openHelper.readableDatabase.query("PRAGMA user_version").use { c ->
                c.moveToFirst()
                c.getInt(0)
            }
            assertEquals(2, userVersion)

            // Verify 11 tables & 8 triggers & foreign_keys on both connections.
            val vm = PhaseOneStatusViewModel(db)
            val uiState = withTimeout(10_000L) {
                vm.uiState.first { it !is DatabaseCheckUiState.Checking }
            }
            assertTrue("Expected Ready state after v1->v2 migration, got $uiState", uiState is DatabaseCheckUiState.Ready)
            val ready = uiState as DatabaseCheckUiState.Ready
            assertEquals(11, ready.verifiedTableCount)
            assertEquals(8, ready.triggerCount)
            assertTrue(ready.foreignKeysEnabled)

            // Verify existing v1 rows survived untouched.
            val account = db.accountDao().getById(1L)?.toDomain()!!
            assertEquals("Ana Vadesiz", account.name)
            assertEquals(4_200_000L, account.currentBalanceKurus)

            val loan1 = db.loanDao().getById(1L)?.toDomain()!!
            assertEquals("AKBANK IHTIYAC", loan1.name)
            assertEquals(2_647_496L, loan1.reportedClosureAmountKurus)
            assertEquals(257_064L, loan1.monthlyInstallmentKurus)
            assertNull(loan1.allowsPartialPrepayment)
            assertFalse(loan1.earlyClosureContractVerified)
            assertFalse(loan1.isClosureQuoteVerified)
            assertNull(loan1.closureQuoteVerifiedAtMillis)
            assertNull(loan1.closureQuoteSource)
            assertNull(loan1.dayCountConvention)
            assertNull(loan1.monthlyToDailyRateMethod)
            assertNull(loan1.rateConventionSource)

            val installments = db.loanInstallmentDao().getActiveForLoan(1L).map { it.toDomain() }
            assertEquals(2, installments.size)
            assertNull(installments[0].dueDateEpochDay)
            assertNull(installments[1].dueDateEpochDay)

            val card = db.creditCardDao().getById(1L)?.toDomain()!!
            assertEquals("TEB KREDI KARTI", card.bankName)
            assertEquals(2_210_634L, card.totalDebtKurus)
            assertEquals(197_011L, card.estimatedLimitGapKurus)
            assertNull(card.totalDebtIncludesUnbilledInstallments)
            assertNull(card.unbilledInstallmentDebtKurus)
            assertNull(card.dayCountConvention)
            assertNull(card.monthlyToDailyRateMethod)
            assertNull(card.rateConventionSource)

            val statements = db.creditCardStatementDao().getActiveForCard(1L).map { it.toDomain() }
            assertEquals(1, statements.size)
            assertEquals(1_325_723L, statements.first().verifiedRemainingDebtKurus)

            val allocations = db.cardPaymentAllocationDao().getActiveForCard(1L).map { it.toDomain() }
            assertEquals(1, allocations.size)
            assertEquals(300_000L, allocations.first().allocatedAmountKurus)

            val cardInstallments = db.cardInstallmentDao().observeForCard(1L).first().map { it.toDomain() }
            assertEquals(1, cardInstallments.size)

            val transactions = db.transactionDao().observeAllChronological().first().map { it.toDomain() }
            assertEquals(3, transactions.size)

            val rules = db.recurringRuleDao().observeActive().first().map { it.toDomain() }
            assertEquals(1, rules.size)
            assertEquals(RecurringFrequency.MONTHLY, rules.first().frequency)
            assertNull(rules.first().startYearMonth)
            assertNull(rules.first().endYearMonth)

            // Verify pre-migration SHA-256 audit chain remains intact.
            val auditResult = RoomAuditLogRepository(db).verifyAuditChainIntegrity()
            assertTrue("Audit chain broken after migration: ${auditResult.reason}", auditResult.isValid)
        }

    @Test
    fun `migrated v2 database persists new v2 columns and retains triggers and foreign key constraints`() =
        runBlocking {
            val dbName = "migration_v2_ops_${System.nanoTime()}.db"
            dbFilesToDelete += context.getDatabasePath(dbName)

            val audit1Hash = AuditChainHasher.computeEntrySha256(
                entityType = "ACCOUNT",
                entityId = 1L,
                actionType = AuditActionType.CREATE.name,
                summary = "V1 hesap olusturuldu",
                beforeSnapshotJson = null,
                afterSnapshotJson = "{\"id\":1,\"currentBalanceKurus\":4200000}",
                approvalDigestSha256 = null,
                previousEntrySha256 = null,
                createdAtMillis = 1_700_000_000_000L,
            )
            val audit2Hash = AuditChainHasher.computeEntrySha256(
                entityType = "LOAN",
                entityId = 1L,
                actionType = AuditActionType.CREATE.name,
                summary = "V1 kredi olusturuldu",
                beforeSnapshotJson = null,
                afterSnapshotJson = "{\"id\":1,\"name\":\"AKBANK\"}",
                approvalDigestSha256 = Sha256Hasher.sha256Hex("batch-v1"),
                previousEntrySha256 = audit1Hash,
                createdAtMillis = 1_700_000_005_000L,
            )
            createPopulatedV1Database(dbName, audit1Hash, audit2Hash)

            val db = AppDatabase.buildFileDatabase(context, dbName).also { openedDatabases += it }

            // Update existing migrated rows with v2 metadata and round-trip through DAOs + mappers.
            val loanEntity = db.loanDao().getById(1L)!!
            db.loanDao().update(
                loanEntity.copy(
                    allowsPartialPrepayment = false,
                    earlyClosureContractVerified = true,
                    isClosureQuoteVerified = true,
                    closureQuoteVerifiedAtMillis = 1_700_010_000_000L,
                    closureQuoteSource = BankDataSourceType.BANK_PORTAL_OR_BRANCH_QUOTE,
                    dayCountConvention = DayCountConvention.ACTUAL_365,
                    monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X,
                    rateConventionSource = BankDataSourceType.SIGNED_CONTRACT_DOCUMENT,
                )
            )
            val updatedLoan = db.loanDao().getById(1L)!!.toDomain()
            assertEquals(false, updatedLoan.allowsPartialPrepayment)
            assertTrue(updatedLoan.earlyClosureContractVerified)
            assertTrue(updatedLoan.isClosureQuoteVerified)
            assertEquals(BankDataSourceType.BANK_PORTAL_OR_BRANCH_QUOTE, updatedLoan.closureQuoteSource)
            assertEquals(DayCountConvention.ACTUAL_365, updatedLoan.dayCountConvention)
            assertEquals(MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X, updatedLoan.monthlyToDailyRateMethod)
            assertEquals(BankDataSourceType.SIGNED_CONTRACT_DOCUMENT, updatedLoan.rateConventionSource)

            val cardEntity = db.creditCardDao().getById(1L)!!
            db.creditCardDao().update(
                cardEntity.copy(
                    totalDebtIncludesUnbilledInstallments = true,
                    unbilledInstallmentDebtKurus = 450_000L,
                    dayCountConvention = DayCountConvention.ACTUAL_360,
                    monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ACTUAL_CALENDAR_MONTH_DIVISOR,
                    rateConventionSource = BankDataSourceType.OFFICIAL_BANK_STATEMENT,
                )
            )
            val updatedCard = db.creditCardDao().getById(1L)!!.toDomain()
            assertEquals(true, updatedCard.totalDebtIncludesUnbilledInstallments)
            assertEquals(450_000L, updatedCard.unbilledInstallmentDebtKurus)
            assertEquals(DayCountConvention.ACTUAL_360, updatedCard.dayCountConvention)
            assertEquals(
                MonthlyToDailyRateMethod.ACTUAL_CALENDAR_MONTH_DIVISOR,
                updatedCard.monthlyToDailyRateMethod,
            )
            assertEquals(BankDataSourceType.OFFICIAL_BANK_STATEMENT, updatedCard.rateConventionSource)

            // Verify FK & append-only audit triggers remain active after v1 -> v2 migration.
            var fkRejected = false
            try {
                db.withTransaction {
                    db.openHelper.writableDatabase.execSQL(
                        "INSERT INTO transactions (syncId, accountId, type, category, title, amountKurus, breakdownPrecision, effectiveDateEpochDay, recordedAtMillis, source, isArchived) " +
                            "VALUES ('bad-fk-v2', 99999, 'INCOME', 'Maas', 'Bad FK', 1000, 'NONE', 20000, 1000, 'MANUAL', 0)"
                    )
                }
            } catch (_: SQLiteConstraintException) {
                fkRejected = true
            }
            assertTrue("Foreign key constraint must reject invalid accountId after v1->v2 migration", fkRejected)

            var auditTriggerRejected = false
            try {
                db.openHelper.writableDatabase.execSQL(
                    "UPDATE financial_audit_logs SET summary = 'tampered' WHERE id = 1"
                )
            } catch (_: SQLiteException) {
                auditTriggerRejected = true
            }
            assertTrue("Audit log immutability trigger must remain active after v1->v2 migration", auditTriggerRejected)
        }

    private fun createPopulatedV1Database(
        dbName: String,
        audit1Hash: String,
        audit2Hash: String,
    ) {
        context.getDatabasePath(dbName).parentFile?.mkdirs()
        val factory = FrameworkSQLiteOpenHelperFactory()
        val callback = object : SupportSQLiteOpenHelper.Callback(1) {
            override fun onConfigure(db: SupportSQLiteDatabase) {
                db.setForeignKeyConstraintsEnabled(true)
            }

            override fun onCreate(db: SupportSQLiteDatabase) {
                createExactV1Schema(db)
                SqliteIntegrityTriggers.installAll(db)
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val helper = factory.create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(callback)
                .build()
        )
        helper.use {
            val db = it.writableDatabase
            db.beginTransaction()
            try {
                val batchDigest = Sha256Hasher.sha256Hex("batch-v1")
                db.execSQL(
                    """
                    INSERT INTO import_batches (
                        id, previewId, fileName, fileFormat, delimiter, payloadDigestSha256,
                        canonicalPreviewJson, templateLayoutJson, status, createdAtMillis, expiresAtMillis,
                        committedAtMillis, committedDigestSha256, insertedCount, updatedCount, skippedCount
                    ) VALUES (
                        1, 'prev-v1', 'finans.csv', 'CSV', ';', '$batchDigest',
                        '{}', '{}', 'COMMITTED', 1700000000000, 1700001800000,
                        1700000001000, '$batchDigest', 5, 0, 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO accounts (
                        id, syncId, name, accountType, openingBalanceKurus, openingBalanceDateEpochDay,
                        currentBalanceKurus, isPrimary, createdAtMillis, updatedAtMillis, isArchived
                    ) VALUES (
                        1, 'acc-1', 'Ana Vadesiz', 'BANK_CHECKING', 5000000, 20000,
                        4200000, 1, 1700000000000, 1700000000000, 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO loans (
                        id, syncId, name, loanCategory, status, originalPrincipalKurus,
                        openingVerifiedPrincipalKurus, openingPrincipalDateEpochDay, verifiedRemainingPrincipalKurus,
                        principalBalanceStatus, estimatedRemainingPrincipalKurus, monthlyInstallmentKurus,
                        totalScheduledRemainingKurus, reportedClosureAmountKurus, closureQuoteDateEpochDay,
                        accruedDailyInterestKurus, monthlyInterestRateBps, kkdfRateBps, bsmvRateBps,
                        earlyClosureFeeOrDiscountBps, remainingMonths, paymentDayOfMonth, importBatchId,
                        createdAtMillis, updatedAtMillis, isArchived
                    ) VALUES (
                        1, 'loan-1', 'AKBANK IHTIYAC', 'PERSONAL_NEED', 'ACTIVE', NULL,
                        NULL, NULL, NULL, 'UNAVAILABLE', NULL, 257064,
                        514128, 2647496, NULL, NULL, NULL, NULL, NULL,
                        NULL, 2, 15, 1, 1700000000000, 1700000000000, 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO credit_cards (
                        id, syncId, bankName, cardLimitKurus, openingDebtKurus, openingDebtDateEpochDay,
                        totalDebtKurus, availableLimitKurus, estimatedLimitGapKurus, verifiedPendingAuthorizationKurus,
                        pendingAuthorizationPrecision, minPaymentRateBps, contractualInterestRateBps, defaultInterestRateBps,
                        kkdfRateBps, bsmvRateBps, statementDay, dueDay, importBatchId,
                        createdAtMillis, updatedAtMillis, isArchived
                    ) VALUES (
                        1, 'card-1', 'TEB KREDI KARTI', 4800000, 2510634, 20000,
                        2210634, 2392355, 197011, NULL, 'ESTIMATED', NULL, NULL, NULL,
                        NULL, NULL, NULL, NULL, 1, 1700000000000, 1700000000000, 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO credit_card_statements (
                        id, syncId, cardId, statementPeriodLabel, statementDateEpochDay, dueDateEpochDay,
                        statementTotalKurus, minimumPaymentKurus, openingRemainingDebtKurus,
                        verifiedRemainingDebtKurus, estimatedRemainingDebtKurus, reconciliationStatus,
                        importBatchId, createdAtMillis, updatedAtMillis, isArchived
                    ) VALUES (
                        1, 'stmt-1', 1, '2026-11', NULL, NULL,
                        NULL, NULL, 1625723, 1325723, NULL, 'SNAPSHOT_WITHOUT_CYCLE_DATES',
                        1, 1700000000000, 1700000000000, 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO card_installments (
                        id, syncId, cardId, description, totalAmountKurus, monthlyAmountKurus,
                        totalInstallments, remainingInstallments, startYearMonth, isArchived
                    ) VALUES (
                        1, 'cinst-1', 1, 'Telefon Taksit', 600000, 100000, 6, 4, '2026-09', 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO recurring_rules (
                        id, syncId, accountId, cardId, title, type, category,
                        amountKurus, dayOfMonth, isActive, lastGeneratedYearMonth, isArchived
                    ) VALUES (
                        1, 'rec-1', 1, NULL, 'Aylik Maas', 'INCOME', 'Maas',
                        7500000, 1, 1, '2026-11', 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO transactions (
                        id, syncId, accountId, cardId, loanId, recurringRuleId, importBatchId,
                        type, category, title, amountKurus, breakdownPrecision,
                        effectiveDateEpochDay, recordedAtMillis, accountBalanceAfterKurus, liabilityBalanceAfterKurus,
                        source, isArchived
                    ) VALUES
                    (1, 'tx-1', 1, NULL, NULL, 1, NULL, 'INCOME', 'Maas', 'Maas', 500000, 'NONE', 20001, 1700000001000, 5500000, NULL, 'MANUAL', 0),
                    (2, 'tx-2', 1, 1, NULL, NULL, NULL, 'CARD_PAYMENT', 'Kart Odeme', 'TEB Odeme', 300000, 'NONE', 20002, 1700000002000, 5200000, 2210634, 'MANUAL', 0),
                    (3, 'tx-3', 1, NULL, 1, NULL, NULL, 'LOAN_PAYMENT', 'Kredi', 'Akbank Taksit', 257064, 'NONE', 20003, 1700000003000, 4200000, NULL, 'MANUAL', 0)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO loan_installments (
                        id, loanId, yearMonth, installmentAmountKurus, breakdownPrecision,
                        status, paidTransactionId, importBatchId, updatedAtMillis, isArchived
                    ) VALUES
                    (1, 1, '2026-11', 257064, 'NONE', 'PAID', 3, 1, 1700000003000, 0),
                    (2, 1, '2026-12', 257064, 'NONE', 'PLANNED', NULL, 1, 1700000003000, 0)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO card_payment_allocations (
                        id, paymentTransactionId, cardId, statementId, allocatedAmountKurus,
                        allocationPrecision, createdAtMillis, updatedAtMillis, isArchived
                    ) VALUES (
                        1, 2, 1, 1, 300000, 'VERIFIED_EXACT', 1700000002000, 1700000002000, 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO financial_audit_logs (
                        id, entityType, entityId, actionType, summary, beforeSnapshotJson, afterSnapshotJson,
                        approvalDigestSha256, previousEntrySha256, entrySha256, createdAtMillis
                    ) VALUES
                    (1, 'ACCOUNT', 1, 'CREATE', 'V1 hesap olusturuldu', NULL, '{"id":1,"currentBalanceKurus":4200000}', NULL, NULL, '$audit1Hash', 1700000000000),
                    (2, 'LOAN', 1, 'CREATE', 'V1 kredi olusturuldu', NULL, '{"id":1,"name":"AKBANK"}', '$batchDigest', '$audit1Hash', '$audit2Hash', 1700000005000)
                    """.trimIndent()
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    private fun createExactV1Schema(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `accounts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `syncId` TEXT NOT NULL, `name` TEXT NOT NULL, `accountType` TEXT NOT NULL, `openingBalanceKurus` INTEGER NOT NULL, `openingBalanceDateEpochDay` INTEGER NOT NULL, `currentBalanceKurus` INTEGER NOT NULL, `isPrimary` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `isArchived` INTEGER NOT NULL, `archivedAtMillis` INTEGER, `archiveReason` TEXT)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_accounts_syncId` ON `accounts` (`syncId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_accounts_isArchived` ON `accounts` (`isArchived`)")

        db.execSQL("CREATE TABLE IF NOT EXISTS `loans` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `syncId` TEXT NOT NULL, `name` TEXT NOT NULL, `loanCategory` TEXT, `status` TEXT NOT NULL, `originalPrincipalKurus` INTEGER, `openingVerifiedPrincipalKurus` INTEGER, `openingPrincipalDateEpochDay` INTEGER, `verifiedRemainingPrincipalKurus` INTEGER, `principalBalanceStatus` TEXT NOT NULL, `estimatedRemainingPrincipalKurus` INTEGER, `monthlyInstallmentKurus` INTEGER NOT NULL, `totalScheduledRemainingKurus` INTEGER NOT NULL, `reportedClosureAmountKurus` INTEGER, `closureQuoteDateEpochDay` INTEGER, `accruedDailyInterestKurus` INTEGER, `monthlyInterestRateBps` INTEGER, `kkdfRateBps` INTEGER, `bsmvRateBps` INTEGER, `earlyClosureFeeOrDiscountBps` INTEGER, `remainingMonths` INTEGER NOT NULL, `paymentDayOfMonth` INTEGER, `importBatchId` INTEGER, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `isArchived` INTEGER NOT NULL, `archivedAtMillis` INTEGER, `archiveReason` TEXT, FOREIGN KEY(`importBatchId`) REFERENCES `import_batches`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_loans_syncId` ON `loans` (`syncId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_loans_importBatchId` ON `loans` (`importBatchId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_loans_isArchived` ON `loans` (`isArchived`)")

        db.execSQL("CREATE TABLE IF NOT EXISTS `loan_installments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `loanId` INTEGER NOT NULL, `yearMonth` TEXT NOT NULL, `installmentAmountKurus` INTEGER NOT NULL, `breakdownPrecision` TEXT NOT NULL, `exactPrincipalKurus` INTEGER, `exactInterestKurus` INTEGER, `exactKkdfKurus` INTEGER, `exactBsmvKurus` INTEGER, `estimatedPrincipalKurus` INTEGER, `estimatedInterestKurus` INTEGER, `estimatedKkdfKurus` INTEGER, `estimatedBsmvKurus` INTEGER, `status` TEXT NOT NULL, `paidTransactionId` INTEGER, `importBatchId` INTEGER, `updatedAtMillis` INTEGER NOT NULL, `isArchived` INTEGER NOT NULL, `archivedAtMillis` INTEGER, FOREIGN KEY(`loanId`) REFERENCES `loans`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`paidTransactionId`) REFERENCES `transactions`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`importBatchId`) REFERENCES `import_batches`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_loan_installments_loanId_yearMonth` ON `loan_installments` (`loanId`, `yearMonth`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_loan_installments_yearMonth` ON `loan_installments` (`yearMonth`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_loan_installments_paidTransactionId` ON `loan_installments` (`paidTransactionId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_loan_installments_importBatchId` ON `loan_installments` (`importBatchId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_loan_installments_isArchived` ON `loan_installments` (`isArchived`)")

        db.execSQL("CREATE TABLE IF NOT EXISTS `credit_cards` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `syncId` TEXT NOT NULL, `bankName` TEXT NOT NULL, `cardLimitKurus` INTEGER NOT NULL, `openingDebtKurus` INTEGER NOT NULL, `openingDebtDateEpochDay` INTEGER NOT NULL, `totalDebtKurus` INTEGER NOT NULL, `availableLimitKurus` INTEGER NOT NULL, `estimatedLimitGapKurus` INTEGER, `verifiedPendingAuthorizationKurus` INTEGER, `pendingAuthorizationPrecision` TEXT NOT NULL, `pendingAuthorizationNote` TEXT, `minPaymentRateBps` INTEGER, `contractualInterestRateBps` INTEGER, `defaultInterestRateBps` INTEGER, `kkdfRateBps` INTEGER, `bsmvRateBps` INTEGER, `statementDay` INTEGER, `dueDay` INTEGER, `importBatchId` INTEGER, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `isArchived` INTEGER NOT NULL, `archivedAtMillis` INTEGER, `archiveReason` TEXT, FOREIGN KEY(`importBatchId`) REFERENCES `import_batches`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_credit_cards_syncId` ON `credit_cards` (`syncId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_credit_cards_importBatchId` ON `credit_cards` (`importBatchId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_credit_cards_isArchived` ON `credit_cards` (`isArchived`)")

        db.execSQL("CREATE TABLE IF NOT EXISTS `credit_card_statements` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `syncId` TEXT NOT NULL, `cardId` INTEGER NOT NULL, `statementPeriodLabel` TEXT, `statementDateEpochDay` INTEGER, `dueDateEpochDay` INTEGER, `statementTotalKurus` INTEGER, `minimumPaymentKurus` INTEGER, `openingRemainingDebtKurus` INTEGER NOT NULL, `verifiedRemainingDebtKurus` INTEGER, `estimatedRemainingDebtKurus` INTEGER, `reconciliationStatus` TEXT NOT NULL, `importBatchId` INTEGER, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `isArchived` INTEGER NOT NULL, `archivedAtMillis` INTEGER, FOREIGN KEY(`cardId`) REFERENCES `credit_cards`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`importBatchId`) REFERENCES `import_batches`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_credit_card_statements_syncId` ON `credit_card_statements` (`syncId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_credit_card_statements_cardId` ON `credit_card_statements` (`cardId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_credit_card_statements_importBatchId` ON `credit_card_statements` (`importBatchId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_credit_card_statements_isArchived` ON `credit_card_statements` (`isArchived`)")

        db.execSQL("CREATE TABLE IF NOT EXISTS `card_payment_allocations` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `paymentTransactionId` INTEGER NOT NULL, `cardId` INTEGER NOT NULL, `statementId` INTEGER, `allocatedAmountKurus` INTEGER NOT NULL, `allocationPrecision` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `isArchived` INTEGER NOT NULL, `archivedAtMillis` INTEGER, FOREIGN KEY(`paymentTransactionId`) REFERENCES `transactions`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`cardId`) REFERENCES `credit_cards`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`statementId`) REFERENCES `credit_card_statements`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_card_payment_allocations_paymentTransactionId` ON `card_payment_allocations` (`paymentTransactionId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_card_payment_allocations_cardId` ON `card_payment_allocations` (`cardId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_card_payment_allocations_statementId` ON `card_payment_allocations` (`statementId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_card_payment_allocations_isArchived` ON `card_payment_allocations` (`isArchived`)")

        db.execSQL("CREATE TABLE IF NOT EXISTS `card_installments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `syncId` TEXT NOT NULL, `cardId` INTEGER NOT NULL, `description` TEXT NOT NULL, `totalAmountKurus` INTEGER NOT NULL, `monthlyAmountKurus` INTEGER NOT NULL, `totalInstallments` INTEGER NOT NULL, `remainingInstallments` INTEGER NOT NULL, `startYearMonth` TEXT NOT NULL, `isArchived` INTEGER NOT NULL, `archivedAtMillis` INTEGER, FOREIGN KEY(`cardId`) REFERENCES `credit_cards`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_card_installments_syncId` ON `card_installments` (`syncId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_card_installments_cardId` ON `card_installments` (`cardId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_card_installments_isArchived` ON `card_installments` (`isArchived`)")

        db.execSQL("CREATE TABLE IF NOT EXISTS `transactions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `syncId` TEXT NOT NULL, `accountId` INTEGER, `cardId` INTEGER, `loanId` INTEGER, `recurringRuleId` INTEGER, `importBatchId` INTEGER, `type` TEXT NOT NULL, `category` TEXT NOT NULL, `title` TEXT NOT NULL, `amountKurus` INTEGER NOT NULL, `breakdownPrecision` TEXT NOT NULL, `exactPrincipalKurus` INTEGER, `exactInterestKurus` INTEGER, `exactKkdfKurus` INTEGER, `exactBsmvKurus` INTEGER, `estimatedPrincipalKurus` INTEGER, `estimatedInterestKurus` INTEGER, `estimatedKkdfKurus` INTEGER, `estimatedBsmvKurus` INTEGER, `effectiveDateEpochDay` INTEGER NOT NULL, `recordedAtMillis` INTEGER NOT NULL, `accountBalanceAfterKurus` INTEGER, `liabilityBalanceAfterKurus` INTEGER, `source` TEXT NOT NULL, `rowSignature` TEXT, `note` TEXT, `isArchived` INTEGER NOT NULL, `archivedAtMillis` INTEGER, `archiveReason` TEXT, FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`cardId`) REFERENCES `credit_cards`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`loanId`) REFERENCES `loans`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`recurringRuleId`) REFERENCES `recurring_rules`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`importBatchId`) REFERENCES `import_batches`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_transactions_syncId` ON `transactions` (`syncId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_accountId` ON `transactions` (`accountId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_cardId` ON `transactions` (`cardId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_loanId` ON `transactions` (`loanId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_recurringRuleId` ON `transactions` (`recurringRuleId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_importBatchId` ON `transactions` (`importBatchId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_effectiveDateEpochDay_recordedAtMillis_id` ON `transactions` (`effectiveDateEpochDay`, `recordedAtMillis`, `id`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_isArchived` ON `transactions` (`isArchived`)")

        db.execSQL("CREATE TABLE IF NOT EXISTS `recurring_rules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `syncId` TEXT NOT NULL, `accountId` INTEGER, `cardId` INTEGER, `title` TEXT NOT NULL, `type` TEXT NOT NULL, `category` TEXT NOT NULL, `amountKurus` INTEGER NOT NULL, `dayOfMonth` INTEGER NOT NULL, `isActive` INTEGER NOT NULL, `lastGeneratedYearMonth` TEXT, `isArchived` INTEGER NOT NULL, `archivedAtMillis` INTEGER, FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`cardId`) REFERENCES `credit_cards`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_recurring_rules_syncId` ON `recurring_rules` (`syncId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rules_accountId` ON `recurring_rules` (`accountId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rules_cardId` ON `recurring_rules` (`cardId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rules_isArchived` ON `recurring_rules` (`isArchived`)")

        db.execSQL("CREATE TABLE IF NOT EXISTS `import_batches` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `previewId` TEXT NOT NULL, `fileName` TEXT NOT NULL, `fileFormat` TEXT NOT NULL, `delimiter` TEXT, `payloadDigestSha256` TEXT NOT NULL, `canonicalPreviewJson` TEXT NOT NULL, `templateLayoutJson` TEXT NOT NULL, `status` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `expiresAtMillis` INTEGER NOT NULL, `committedAtMillis` INTEGER, `committedDigestSha256` TEXT, `insertedCount` INTEGER NOT NULL, `updatedCount` INTEGER NOT NULL, `skippedCount` INTEGER NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_import_batches_previewId` ON `import_batches` (`previewId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_import_batches_status` ON `import_batches` (`status`)")

        db.execSQL("CREATE TABLE IF NOT EXISTS `financial_audit_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `entityType` TEXT NOT NULL, `entityId` INTEGER NOT NULL, `actionType` TEXT NOT NULL, `summary` TEXT NOT NULL, `beforeSnapshotJson` TEXT, `afterSnapshotJson` TEXT, `approvalDigestSha256` TEXT, `previousEntrySha256` TEXT, `entrySha256` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_audit_logs_entityType_entityId` ON `financial_audit_logs` (`entityType`, `entityId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_audit_logs_createdAtMillis` ON `financial_audit_logs` (`createdAtMillis`)")

        db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
        db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '29fa2686e2420ee8b00f10622708875e')")
    }
}
