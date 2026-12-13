package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomAuditLogRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomSpreadsheetImportRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.model.AccountType
import com.example.domain.model.ApprovalChallenge
import com.example.domain.model.DataPrecision
import com.example.domain.model.LoanCategory
import com.example.domain.model.TransactionType
import com.example.ui.analysis.AnalysisPeriodMode
import com.example.ui.analysis.AnalysisViewModel
import com.example.ui.analysis.formatBpsAsPercent
import com.example.ui.common.epochDayFromCivil
import com.example.ui.tools.ImportAndAuditViewModel
import com.example.ui.transactions.TransactionsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
class AnalysisAndToolsViewModelTest {

    private lateinit var db: AppDatabase
    private lateinit var accountRepo: RoomAccountRepository
    private lateinit var debtRepo: RoomDebtRepository
    private lateinit var txRepo: RoomTransactionRepository
    private lateinit var importRepo: RoomSpreadsheetImportRepository
    private lateinit var auditRepo: RoomAuditLogRepository
    private val fixedClock = { 100_000L }
    private val nov2026Day = epochDayFromCivil(2026, 11, 15)

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        accountRepo = RoomAccountRepository(db, fixedClock)
        debtRepo = RoomDebtRepository(db, fixedClock)
        txRepo = RoomTransactionRepository(db, fixedClock)
        importRepo = RoomSpreadsheetImportRepository(db, fixedClock)
        auditRepo = RoomAuditLogRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `AnalysisViewModel computes cashflow, precision warning, category share, and projections`() = runBlocking {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 1_000_000L, nov2026Day - 5)
        val loan = debtRepo.createLoan(
            name = "Konut Kredisi",
            loanCategory = LoanCategory.MORTGAGE,
            openingVerifiedPrincipalKurus = 2_000_000L,
            openingPrincipalDateEpochDay = nov2026Day - 5,
            monthlyInstallmentKurus = 300_000L,
            plannedInstallmentYearMonths = listOf("2026-11", "2026-12", "2027-01"),
        )
        val card = debtRepo.createCreditCard("Garanti", 1_000_000L, 100_000L, nov2026Day - 5, 900_000L)
        // total=4, remaining=2, start=2026-09 => remaining months are 2026-11 and 2026-12
        debtRepo.addCardInstallment(card.id, "Laptop", 200_000L, 50_000L, 4, 2, "2026-09")

        txRepo.recordTransaction(TransactionType.INCOME, "Maaş", "Maaş", 800_000L, nov2026Day, accountId = account.id)
        txRepo.recordTransaction(TransactionType.CASH_EXPENSE, "Kira", "Konut", 200_000L, nov2026Day, accountId = account.id)
        txRepo.recordTransaction(TransactionType.CARD_PURCHASE, "Market", "Gıda", 100_000L, nov2026Day, cardId = card.id)
        txRepo.recordTransaction(TransactionType.CARD_PAYMENT, "Kart Ödeme", "Transfer", 50_000L, nov2026Day, accountId = account.id, cardId = card.id)
        txRepo.recordTransaction(TransactionType.LOAN_PAYMENT, "Taksit", "Kredi", 300_000L, nov2026Day, accountId = account.id, loanId = loan.id)

        val vm = AnalysisViewModel(accountRepo, debtRepo, txRepo, todayProvider = { nov2026Day })
        val state = withTimeout(5_000) {
            vm.uiState.first {
                !it.isLoading &&
                    it.summary != null &&
                    it.projections.isNotEmpty() &&
                    it.projections.first().totalObligationKurus == 350_000L
            }
        }

        val summary = state.summary!!
        assertEquals(800_000L, summary.cashInflowKurus)
        assertEquals(550_000L, summary.totalCashOutflowKurus)
        assertEquals(300_000L, summary.confirmedDirectExpenseKurus)
        assertEquals(DataPrecision.NONE, summary.loanExpensePrecision)
        assertTrue(summary.hasUnclassifiedLoanPayments)

        // Category breakdown excludes CARD_PAYMENT transfer and includes Konut (200k) + Gida (100k)
        assertEquals(2, state.categoryBreakdown.size)
        assertEquals("Konut", state.categoryBreakdown[0].category)
        assertEquals(6667, state.categoryBreakdown[0].shareBps)
        assertEquals("%66,7", formatBpsAsPercent(state.categoryBreakdown[0].shareBps))
        assertEquals("Gıda", state.categoryBreakdown[1].category)

        // Projection: 2026-11 = 300k + 50k = 350k, 2026-12 = 350k, 2027-01 = 300k + 0 = 300k
        assertEquals(6, state.projections.size)
        assertEquals("2026-11", state.projections[0].yearMonth)
        assertEquals(350_000L, state.projections[0].totalObligationKurus)
        assertEquals(350_000L, state.projections[1].totalObligationKurus)
        assertEquals(300_000L, state.projections[2].totalObligationKurus)
        assertEquals(1_000_000L, state.totalProjectedObligationKurus)

        vm.setProjectionHorizon(3)
        val threeMonth = withTimeout(5_000) { vm.uiState.first { it.projections.size == 3 } }
        assertEquals(3, threeMonth.projections.size)

        vm.selectPeriodMode(AnalysisPeriodMode.ALL_TIME)
        val allTime = withTimeout(5_000) { vm.uiState.first { it.periodMode == AnalysisPeriodMode.ALL_TIME } }
        assertEquals(800_000L, allTime.summary?.cashInflowKurus)
    }

    @Test
    fun `TransactionsViewModel verifies exact loan breakdown and archives with challenge`() = runBlocking {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 500_000L, nov2026Day - 1)
        val loan = debtRepo.createLoan(
            name = "Taşıt",
            loanCategory = LoanCategory.VEHICLE,
            openingVerifiedPrincipalKurus = 1_000_000L,
            openingPrincipalDateEpochDay = nov2026Day - 1,
            monthlyInstallmentKurus = 100_000L,
            plannedInstallmentYearMonths = listOf("2026-11"),
        )
        val loanTx = txRepo.recordTransaction(
            type = TransactionType.LOAN_PAYMENT,
            title = "Kredi Taksit 1",
            category = "Kredi",
            amountKurus = 100_000L,
            effectiveDateEpochDay = nov2026Day,
            accountId = account.id,
            loanId = loan.id,
        )

        val vm = TransactionsViewModel(txRepo, fixedClock)
        val loaded = withTimeout(5_000) { vm.transactions.first { it.any { tx -> tx.id == loanTx.id } } }
        assertEquals(DataPrecision.NONE, loaded.first().breakdownPrecision)

        var failureCallbackCalled = false
        // Mismatched breakdown (700 + 200 + 10 + 10 = 920 != 1000) must fail
        vm.verifyLoanPaymentBreakdown(loanTx.id, 100_000L, "700", "200", "10", "10") {
            failureCallbackCalled = true
        }
        assertTrue(!failureCallbackCalled)
        assertNotNull(vm.actionError.value)

        // Exact sum (700 + 230,77 + 34,62 + 34,61 = 1000) succeeds
        val successCallback = kotlinx.coroutines.CompletableDeferred<Unit>()
        vm.verifyLoanPaymentBreakdown(loanTx.id, 100_000L, "700", "230,77", "34,62", "34,61") {
            successCallback.complete(Unit)
        }
        val updatedList = withTimeout(5_000) {
            vm.transactions.first { list ->
                list.firstOrNull { it.id == loanTx.id }?.breakdownPrecision == DataPrecision.VERIFIED_EXACT
            }
        }
        // Room Flow can publish the committed row before the ViewModel success callback runs.
        withTimeout(5_000) { successCallback.await() }
        assertNull(vm.actionError.value)
        assertEquals(70_000L, updatedList.first().exactBreakdown?.principalKurus)

        var challenge: ApprovalChallenge? = null
        vm.prepareArchiveChallenge(loanTx.id) { challenge = it }
        val readyChallenge = withTimeout(5_000) {
            while (challenge == null) kotlinx.coroutines.delay(10)
            challenge!!
        }

        var archived = false
        vm.confirmArchiveTransaction(readyChallenge, "Hatalı kayıt") { archived = true }
        val afterArchive = withTimeout(5_000) {
            vm.transactions.first { list -> list.none { it.id == loanTx.id } }
        }
        assertTrue(archived)
        assertTrue(afterArchive.isEmpty())
        assertEquals(500_000L, accountRepo.getAccountById(account.id)?.currentBalanceKurus)
    }

    @Test
    fun `ImportAndAuditViewModel enforces preview before commit and verifies audit chain`() = runBlocking {
        val csv = """
            Ay;Ev Kredisi
            Kasım 2026;12.000,00
            Aralık 2026;12.000,00
            DENİZBANK KREDİ KARTI
            KULLANILABİLİR LİMİT;25.000,00
            KART LİMİTİ;50.000,00
            KALAN EKSTRE BORCU;10.000,00
            TOPLAM KART BORCU;20.000,00
        """.trimIndent()

        val vm = ImportAndAuditViewModel(importRepo, auditRepo, fixedClock, todayProvider = { nov2026Day })
        vm.prepareCsvPreview("test_borc.csv", csv)

        val previewState = withTimeout(5_000) {
            vm.importState.first { !it.isWorking && it.preview != null }
        }
        val preview = previewState.preview!!
        assertEquals(1, preview.diffSummary.newLoansCount)
        assertEquals(1, preview.diffSummary.newCardsCount)
        assertTrue(preview.diffSummary.warnings.isNotEmpty())
        // Mandatory confirmation rule: nothing is committed before user confirms
        assertTrue(debtRepo.observeActiveLoans().first().isEmpty())
        assertTrue(debtRepo.observeActiveCreditCards().first().isEmpty())

        vm.confirmAndCommitPreview()
        val committedState = withTimeout(5_000) {
            vm.importState.first { !it.isWorking && it.committedBatch != null }
        }
        assertNotNull(committedState.committedBatch)
        assertNull(committedState.preview)

        val loans = withTimeout(5_000) { debtRepo.observeActiveLoans().first { it.isNotEmpty() } }
        val cards = withTimeout(5_000) { debtRepo.observeActiveCreditCards().first { it.isNotEmpty() } }
        assertEquals("Ev Kredisi", loans.first().name)
        assertEquals(DataPrecision.ESTIMATED, cards.first().pendingAuthorizationPrecision)

        vm.verifyAuditChain()
        val chainRes = withTimeout(5_000) { vm.chainVerification.first { it != null } }!!
        assertTrue(chainRes.isValid)
        val logs = withTimeout(5_000) { vm.auditLogs.first { it.isNotEmpty() } }
        assertTrue(logs.isNotEmpty())
    }
}
