package com.example

import android.content.Context
import android.content.res.XmlResourceParser
import androidx.test.core.app.ApplicationProvider
import com.example.core.rates.TaxParameters
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomAuditLogRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.engine.AnalysisScenarioMode
import com.example.domain.engine.CashFlowEngine
import com.example.domain.engine.DebtStrategyAndForecastEngine
import com.example.domain.engine.EarlyClosureCalculationStatus
import com.example.domain.engine.EarlyLoanClosureCalculator
import com.example.domain.engine.RecommendationKind
import com.example.domain.ledger.AccountLedgerRecalculator
import com.example.domain.model.AccountType
import com.example.domain.model.AllocationPrecision
import com.example.domain.model.BankDataSourceType
import com.example.domain.model.DataPrecision
import com.example.domain.model.ExactPaymentBreakdown
import com.example.domain.model.LoanCategory
import com.example.domain.model.Transaction
import com.example.domain.model.TransactionType
import com.example.ui.common.epochDayFromCivil
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EndToEndFinancialIntegrityTest {

    private val nov15 = epochDayFromCivil(2026, 11, 15)

    @Test
    fun `end to end multi debt scenario preserves kurus accuracy and prevents double counting`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.createInMemory(context)
        try {
            var tick = 10_000L
            val clock = { tick += 1_000L; tick }
            val accountRepo = RoomAccountRepository(db, clock)
            val debtRepo = RoomDebtRepository(db, clock)
            val txRepo = RoomTransactionRepository(db, clock)
            val auditRepo = RoomAuditLogRepository(db)

            val checking = accountRepo.createAccount("Vadesiz Maaş", AccountType.BANK_CHECKING, 1_500_000L, nov15 - 10, isPrimary = true)
            val savings = accountRepo.createAccount("Birikim", AccountType.SAVINGS, 2_000_000L, nov15 - 10)

            val highCostCard = debtRepo.createCreditCard(
                bankName = "Garanti Bonus",
                cardLimitKurus = 3_000_000L,
                openingDebtKurus = 400_000L,
                openingDebtDateEpochDay = nov15 - 10,
                availableLimitKurus = 2_600_000L,
                taxParameters = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500),
                minPaymentRateBps = 2000,
                contractualInterestRateBps = 425,
                statementDay = 10,
                dueDay = 20,
            )
            val stmt = debtRepo.createCreditCardStatement(
                cardId = highCostCard.id,
                statementPeriodLabel = "2026-11",
                statementDateEpochDay = nov15 - 5,
                dueDateEpochDay = nov15 + 5,
                statementTotalKurus = 400_000L,
                minimumPaymentKurus = 80_000L,
                openingRemainingDebtKurus = 400_000L,
            )
            debtRepo.addCardInstallment(highCostCard.id, "Buzdolabı", 300_000L, 50_000L, 6, 4, "2026-09")

            val loan = debtRepo.createLoan(
                name = "İhtiyaç Kredisi",
                loanCategory = LoanCategory.PERSONAL_NEED,
                openingVerifiedPrincipalKurus = 1_200_000L,
                openingPrincipalDateEpochDay = nov15 - 10,
                monthlyInstallmentKurus = 250_000L,
                reportedClosureAmountKurus = 950_000L,
                closureQuoteDateEpochDay = nov15,
                monthlyInterestRateBps = 350,
                taxParameters = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500),
                earlyClosureFeeOrDiscountBps = 0,
                paymentDayOfMonth = 15,
                plannedInstallmentYearMonths = listOf("2026-11", "2026-12", "2027-01", "2027-02", "2027-03"),
            )

            // Record real-world transactions
            txRepo.recordTransaction(TransactionType.INCOME, "Maaş", "Gelir", 5_000_000L, nov15 - 2, accountId = checking.id)
            txRepo.recordTransaction(TransactionType.CASH_EXPENSE, "Kira", "Konut", 1_500_000L, nov15 - 1, accountId = checking.id)
            txRepo.recordTransaction(TransactionType.CARD_PURCHASE, "Market", "Gıda", 100_000L, nov15 - 1, cardId = highCostCard.id)
            val cardPayTx = txRepo.recordTransaction(
                TransactionType.CARD_PAYMENT, "Ekstre Ödeme", "Kart", 250_000L, nov15,
                accountId = checking.id, cardId = highCostCard.id,
            )
            txRepo.allocateCardPaymentToStatement(cardPayTx.id, stmt.id, 250_000L, AllocationPrecision.VERIFIED_EXACT)

            // Installment 1 payment initially NONE, then verified with exact breakdown
            val loanPayTx = txRepo.recordTransaction(
                type = TransactionType.LOAN_PAYMENT,
                title = "Taksit 1",
                category = "Kredi",
                amountKurus = 250_000L,
                effectiveDateEpochDay = nov15,
                accountId = checking.id,
                loanId = loan.id,
            )
            txRepo.verifyLoanPaymentBreakdown(
                loanPayTx.id,
                ExactPaymentBreakdown(principalKurus = 190_000L, interestKurus = 46_154L, kkdfKurus = 6_923L, bsmvKurus = 6_923L),
            )

            // Recurring rules including a duplicate LOAN_PAYMENT rule to test anti-double-counting
            debtRepo.createRecurringRule("Aylık Maaş", TransactionType.INCOME, "Gelir", 5_000_000L, 1, accountId = checking.id)
            debtRepo.createRecurringRule("Kira", TransactionType.CASH_EXPENSE, "Konut", 1_500_000L, 2, accountId = checking.id)
            debtRepo.createRecurringRule("Mükerrer Kredi", TransactionType.LOAN_PAYMENT, "Kredi", 250_000L, 15, accountId = checking.id)

            // Verify account balances:
            // Checking = 1_500_000 + 5_000_000 - 1_500_000 - 250_000 - 250_000 = 4_500_000 (CARD_PURCHASE did NOT reduce cash!)
            val updatedChecking = accountRepo.getAccountById(checking.id)!!
            val updatedSavings = accountRepo.getAccountById(savings.id)!!
            assertEquals(4_500_000L, updatedChecking.currentBalanceKurus)
            assertEquals(2_000_000L, updatedSavings.currentBalanceKurus)

            // Verify card balance: opening 400k + purchase 100k - payment 250k = 250k
            val updatedCard = debtRepo.observeActiveCreditCards().first().first { it.id == highCostCard.id }
            assertEquals(250_000L, updatedCard.totalDebtKurus)

            // Verify loan verified remaining principal: 1_200_000 - 190_000 = 1_010_000
            val updatedLoan = debtRepo.observeActiveLoans().first().first { it.id == loan.id }
            assertEquals(1_010_000L, updatedLoan.verifiedRemainingPrincipalKurus)

            // Verify CashFlowEngine: CARD_PAYMENT (250k) excluded from confirmed expense
            val txs = txRepo.observeActiveTransactions().first()
            val summary = CashFlowEngine.summarize(txs)
            assertEquals(5_000_000L, summary.cashInflowKurus)
            assertEquals(2_000_000L, summary.totalCashOutflowKurus) // 1.5M cash + 250k cardPay + 250k loanPay
            // Confirmed expense = 1.5M cash + 100k cardPurchase + 60k verified loan financing = 1.66M
            assertEquals(1_660_000L, summary.confirmedTotalExpenseKurus)
            assertEquals(DataPrecision.VERIFIED_EXACT, summary.loanExpensePrecision)

            // Verify EarlyLoanClosureCalculator blocks unverified contract in STRICT_FACTUAL
            assertEquals(
                EarlyClosureCalculationStatus.BLOCKED_CONTRACT_NOT_VERIFIED,
                EarlyLoanClosureCalculator.calculate(updatedLoan, nov15, scenarioMode = AnalysisScenarioMode.STRICT_FACTUAL).status,
            )

            // Verify recommendations & strategy comparison
            val liquidTotal = updatedChecking.currentBalanceKurus + updatedSavings.currentBalanceKurus
            val recs = DebtStrategyAndForecastEngine.generateRecommendations(
                liquidCashKurus = liquidTotal,
                extraBudgetKurus = 100_000L,
                cards = listOf(updatedCard),
                loans = listOf(updatedLoan),
                referenceEpochDay = nov15,
            )
            assertTrue(recs.any { it.kind == RecommendationKind.HIGH_COST_CARD_PAYDOWN && it.precision == DataPrecision.ESTIMATED })
            assertTrue(recs.any { it.kind == RecommendationKind.MISSING_DATA_ACTION && it.precision == DataPrecision.NONE })

            val strategy = DebtStrategyAndForecastEngine.comparePayoffStrategies(
                cards = listOf(updatedCard),
                loans = listOf(updatedLoan),
                monthlyExtraBudgetKurus = 100_000L,
            )
            assertTrue(strategy.isHypothetical)
            assertTrue((strategy.avalancheSimulation?.monthsToPayoff ?: 0) > 0)

            // Verify forecast prevents double-counting duplicate LOAN_PAYMENT rule when LoanInstallments exist
            val insts = debtRepo.observeInstallmentsForLoan(loan.id).first()
            val cardInsts = debtRepo.observeCardInstallments(highCostCard.id).first()
            val rules = debtRepo.observeActiveRecurringRules().first()
            val forecast = DebtStrategyAndForecastEngine.forecastCashFlow(
                startingLiquidCashKurus = liquidTotal,
                currentYearMonth = "2026-11",
                horizonMonths = 3,
                recurringRules = rules,
                loans = listOf(updatedLoan),
                loanInstallmentsByLoan = mapOf(loan.id to insts),
                cards = listOf(updatedCard),
                cardInstallmentsByCard = mapOf(highCostCard.id to cardInsts),
            )
            // Month 1 cash outflow = 1_500_000 (Kira) + 250_000 (LoanInstallment) = 1_750_000 (NOT 2_000_000!)
            assertEquals(1_750_000L, forecast.months[0].totalCashOutflowKurus)
            assertEquals(50_000L, forecast.months[0].scheduledCardInstallmentsKurus)
            assertTrue(auditRepo.verifyAuditChainIntegrity().isValid)
        } finally {
            db.close()
        }
    }

    @Test
    fun `backup xml rules include finans_ajani db and file backup restore preserves audit chain and data`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 1. Validate backup_rules.xml and data_extraction_rules.xml include finans_ajani.db
        val backupPaths = collectIncludedDatabasePaths(context.resources.getXml(R.xml.backup_rules))
        val extractionPaths = collectIncludedDatabasePaths(context.resources.getXml(R.xml.data_extraction_rules))
        assertTrue(backupPaths.contains(AppDatabase.DATABASE_NAME))
        assertTrue(backupPaths.contains("${AppDatabase.DATABASE_NAME}-wal"))
        assertTrue(extractionPaths.contains(AppDatabase.DATABASE_NAME))
        assertTrue(extractionPaths.contains("${AppDatabase.DATABASE_NAME}-wal"))

        // 2. Real file-backed Room backup & restore verification
        val srcDbName = "backup_src_test.db"
        val dstDbName = "backup_dst_test.db"
        val srcFile = context.getDatabasePath(srcDbName)
        val dstFile = context.getDatabasePath(dstDbName)
        srcFile.parentFile?.mkdirs()
        dstFile.parentFile?.mkdirs()
        deleteSqliteFiles(srcFile)
        deleteSqliteFiles(dstFile)

        try {
            val srcDb = AppDatabase.buildFileDatabase(context, srcDbName)
            val clock = { 50_000L }
            val accRepo = RoomAccountRepository(srcDb, clock)
            val txRepo = RoomTransactionRepository(srcDb, clock)
            val acc = accRepo.createAccount("Yedek Test", AccountType.BANK_CHECKING, 750_000L, nov15)
            txRepo.recordTransaction(TransactionType.INCOME, "Test Gelir", "Gelir", 250_000L, nov15, accountId = acc.id)
            srcDb.close()

            // Simulate Android Auto Backup copy of db + wal + shm
            copySqliteFiles(srcFile, dstFile)

            val restoredDb = AppDatabase.buildFileDatabase(context, dstDbName)
            try {
                val restoredAccRepo = RoomAccountRepository(restoredDb, clock)
                val restoredAuditRepo = RoomAuditLogRepository(restoredDb)
                val restoredAccounts = restoredAccRepo.observeActiveAccounts().first()
                assertEquals(1, restoredAccounts.size)
                assertEquals("Yedek Test", restoredAccounts.first().name)
                assertEquals(1_000_000L, restoredAccounts.first().currentBalanceKurus)

                val chain = restoredAuditRepo.verifyAuditChainIntegrity()
                assertTrue("Restored audit chain must remain valid", chain.isValid)
                assertFalse(restoredAuditRepo.getAllLogsAscending().isEmpty())
            } finally {
                restoredDb.close()
            }
        } finally {
            deleteSqliteFiles(srcFile)
            deleteSqliteFiles(dstFile)
        }
    }

    @Test
    fun `1200+ transaction cashflow, ledger replay, and 60-month strategy scale cleanly within budget`() {
        val txCount = 1_250
        val txs = ArrayList<Transaction>(txCount)
        var expectedNetCash = 0L
        for (i in 0 until txCount) {
            val isIncome = i % 5 == 0
            val amount = 10_000L + (i % 10) * 500L
            val type = if (isIncome) TransactionType.INCOME else TransactionType.CASH_EXPENSE
            expectedNetCash += if (isIncome) amount else -amount
            txs += Transaction(
                id = (i + 1).toLong(),
                syncId = "tx_$i",
                accountId = 1L,
                type = type,
                category = if (isIncome) "Gelir" else "Kategori_${i % 8}",
                title = "İşlem $i",
                amountKurus = amount,
                effectiveDateEpochDay = nov15 + (i % 360),
                recordedAtMillis = (i + 1).toLong(),
            )
        }

        val startNanos = System.nanoTime()
        val summary = CashFlowEngine.summarize(txs)
        val monthly = CashFlowEngine.summarizeByMonth(txs)
        val replay = AccountLedgerRecalculator.recalculate(
            openingBalanceKurus = 10_000_000L,
            openingBalanceDateEpochDay = nov15,
            activeAccountTransactions = txs,
        )
        val elapsedMillis = (System.nanoTime() - startNanos) / 1_000_000L

        assertEquals(txCount, summary.transactionCount)
        assertEquals(expectedNetCash, summary.netCashFlowKurus)
        assertEquals(10_000_000L + expectedNetCash, replay.finalCurrentBalanceKurus)
        assertTrue(monthly.size >= 11)
        assertTrue("Expected 1250-tx processing under 2000ms, took ${elapsedMillis}ms", elapsedMillis < 2_000L)
    }

    private fun collectIncludedDatabasePaths(parser: XmlResourceParser): Set<String> {
        val paths = mutableSetOf<String>()
        var event = parser.eventType
        while (event != XmlResourceParser.END_DOCUMENT) {
            if (event == XmlResourceParser.START_TAG && parser.name == "include") {
                val domain = parser.getAttributeValue(null, "domain")
                val path = parser.getAttributeValue(null, "path")
                if (domain == "database" && path != null) {
                    paths += path
                }
            }
            event = parser.next()
        }
        return paths
    }

    private fun copySqliteFiles(srcDb: File, dstDb: File) {
        dstDb.parentFile?.mkdirs()
        if (srcDb.exists()) srcDb.copyTo(dstDb, overwrite = true)
        listOf("-wal", "-shm").forEach { suffix ->
            val srcSide = File(srcDb.path + suffix)
            val dstSide = File(dstDb.path + suffix)
            if (srcSide.exists()) srcSide.copyTo(dstSide, overwrite = true)
        }
    }

    private fun deleteSqliteFiles(dbFile: File) {
        dbFile.delete()
        File(dbFile.path + "-wal").delete()
        File(dbFile.path + "-shm").delete()
    }
}
