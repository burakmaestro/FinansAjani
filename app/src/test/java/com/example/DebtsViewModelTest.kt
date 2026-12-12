package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.result.DomainValidationException
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomAuditLogRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.engine.AnalysisScenarioMode
import com.example.domain.engine.EarlyClosureCalculationStatus
import com.example.domain.model.AccountType
import com.example.domain.model.AllocationPrecision
import com.example.domain.model.DataPrecision
import com.example.domain.model.DayCountConvention
import com.example.domain.model.LoanCategory
import com.example.domain.model.MonthlyToDailyRateMethod
import com.example.domain.model.TransactionType
import com.example.ui.common.epochDayFromCivil
import com.example.ui.debts.CardDetailViewModel
import com.example.ui.debts.DebtsViewModel
import com.example.ui.debts.LoanDetailViewModel
import com.example.ui.debts.buildPlannedYearMonths
import com.example.ui.debts.parsePercentToBpsOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class DebtsViewModelTest {

    private lateinit var db: AppDatabase
    private lateinit var accountRepo: RoomAccountRepository
    private lateinit var debtRepo: RoomDebtRepository
    private lateinit var txRepo: RoomTransactionRepository
    private val fixedClock = { 10_000L }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        accountRepo = RoomAccountRepository(db, fixedClock)
        debtRepo = RoomDebtRepository(db, fixedClock)
        txRepo = RoomTransactionRepository(db, fixedClock)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `percent parser and month builder work without floating point`() {
        assertEquals(349, parsePercentToBpsOrNull("3,49"))
        assertEquals(1500, parsePercentToBpsOrNull("15%"))
        assertEquals(0, parsePercentToBpsOrNull("0"))
        assertNull(parsePercentToBpsOrNull("-1"))
        assertNull(parsePercentToBpsOrNull("abc"))

        val nov2026 = epochDayFromCivil(2026, 11, 28)
        assertEquals(listOf("2026-11", "2026-12", "2027-01"), buildPlannedYearMonths(nov2026, 3))
    }

    @Test
    fun `createCreditCard validates and persists card via DebtsViewModel`() = runBlocking {
        val vm = DebtsViewModel(debtRepo)
        vm.createCreditCard(
            bankName = "",
            cardLimitText = "50.000",
            openingDebtText = "10.000",
            availableLimitText = "40.000",
            pendingHoldText = "",
            statementDayText = "",
            dueDayText = "",
            contractualRatePercentText = "",
            kkdfPercentText = "",
            bsmvPercentText = "",
        ) {}
        assertNotNull(vm.formError.value)

        var saved = false
        vm.createCreditCard(
            bankName = "Akbank Axess",
            cardLimitText = "50.000",
            openingDebtText = "10.000",
            availableLimitText = "40.000",
            pendingHoldText = "500",
            statementDayText = "15",
            dueDayText = "25",
            contractualRatePercentText = "4,25",
            kkdfPercentText = "15",
            bsmvPercentText = "15",
        ) { saved = true }

        val cards = withTimeout(5_000) { vm.cards.first { it.isNotEmpty() } }
        assertTrue(saved)
        assertNull(vm.formError.value)
        assertEquals("Akbank Axess", cards.first().bankName)
        assertEquals(5_000_000L, cards.first().cardLimitKurus)
        assertEquals(425, cards.first().contractualInterestRateBps)
        assertEquals(DataPrecision.VERIFIED_EXACT, cards.first().pendingAuthorizationPrecision)
    }

    @Test
    fun `CardDetailViewModel manages statement, hold, installment, payment allocation, and archive`() = runBlocking {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 1_000_000L, 20_000L)
        val card = debtRepo.createCreditCard("Garanti Bonus", 2_000_000L, 500_000L, 20_000L, 1_500_000L)
        val payment = txRepo.recordTransaction(
            type = TransactionType.CARD_PAYMENT,
            title = "Ekstre ödemesi",
            category = "Kart",
            amountKurus = 200_000L,
            effectiveDateEpochDay = 20_001L,
            accountId = account.id,
            cardId = card.id,
        )

        val vm = CardDetailViewModel(card.id, debtRepo, txRepo, fixedClock)
        var holdVerified = false
        vm.verifyPendingHold("250", "Market provizyonu") { holdVerified = true }
        val afterHold = withTimeout(5_000) {
            vm.uiState.first { !it.isLoading && it.card?.verifiedPendingAuthorizationKurus == 25_000L }
        }
        assertTrue(holdVerified)
        assertEquals(25_000L, afterHold.card?.verifiedPendingAuthorizationKurus)

        var stmtAdded = false
        vm.addStatement("2026-11", "3000", "3000", "600", 20_000L, 20_010L) { stmtAdded = true }
        val afterStmt = withTimeout(5_000) { vm.uiState.first { it.statements.isNotEmpty() } }
        assertTrue(stmtAdded)

        var instAdded = false
        vm.addInstallment("Telefon", "12000", "2000", "6", "5", "2026-11") { instAdded = true }
        withTimeout(5_000) { vm.uiState.first { it.installments.isNotEmpty() } }
        assertTrue(instAdded)

        val stmtId = afterStmt.statements.first().id
        var allocated = false
        vm.allocatePaymentToStatement(payment.id, stmtId, "1500", AllocationPrecision.VERIFIED_EXACT) { allocated = true }

        val afterAlloc = withTimeout(5_000) {
            vm.uiState.first { st ->
                st.statements.firstOrNull { it.id == stmtId }?.verifiedRemainingDebtKurus == 150_000L &&
                    st.cardPayments.firstOrNull()?.allocatedKurus == 150_000L
            }
        }
        assertTrue(allocated)
        assertEquals(150_000L, afterAlloc.cardPayments.first().allocatedKurus)

        var archived = false
        vm.archiveCard("Kart kapatıldı") { archived = true }
        val remainingCards = withTimeout(5_000) {
            debtRepo.observeActiveCreditCards().first { list -> list.none { it.id == card.id } }
        }
        assertTrue(archived)
        assertTrue(remainingCards.none { it.id == card.id })
    }

    @Test
    fun `LoanDetailViewModel enforces exact installment sums and strict vs hypothetical early closure`() = runBlocking {
        val loan = debtRepo.createLoan(
            name = "İhtiyaç Kredisi",
            loanCategory = LoanCategory.PERSONAL_NEED,
            openingVerifiedPrincipalKurus = 1_000_000L,
            openingPrincipalDateEpochDay = 20_000L,
            monthlyInstallmentKurus = 100_000L,
            paymentDayOfMonth = 15,
            plannedInstallmentYearMonths = listOf("2026-11", "2026-12"),
        )

        val vm = LoanDetailViewModel(loan.id, debtRepo, fixedClock)
        val initial = withTimeout(5_000) {
            vm.uiState.first { !it.isLoading && it.loan != null && it.installments.isNotEmpty() }
        }
        assertEquals(
            EarlyClosureCalculationStatus.BLOCKED_CONTRACT_NOT_VERIFIED,
            initial.earlyClosureResult?.status,
        )

        val firstInstId = initial.installments.first().id
        var savedBreakdown = false
        // Mismatched exact sum (700 + 200 + 30 + 30 = 960 != 1000) must fail cleanly
        vm.saveInstallmentBreakdown(firstInstId, true, "700", "200", "30", "30") { savedBreakdown = true }
        val err = withTimeout(5_000) { vm.actionError.first { it != null } }
        assertTrue(!savedBreakdown)
        assertNotNull(err)

        // Exact sum (700 + 230.77 + 34.62 + 34.61 = 1000.00) must persist VERIFIED_EXACT
        vm.saveInstallmentBreakdown(firstInstId, true, "700", "230,77", "34,62", "34,61") { savedBreakdown = true }
        withTimeout(5_000) {
            vm.uiState.first { st ->
                st.installments.firstOrNull { it.id == firstInstId }?.breakdownPrecision == DataPrecision.VERIFIED_EXACT
            }
        }
        assertTrue(savedBreakdown)
        assertNull(vm.actionError.value)

        // Incompatible convention + method (ACTUAL_365 + THIRTY_DAY_DIVISOR) must surface validation error cleanly
        vm.updateClosureAnalysis(
            scenarioMode = AnalysisScenarioMode.HYPOTHETICAL_SCENARIO,
            targetDateEpochDay = 20_010L,
            lastAccrualEpochDay = 20_000L,
            assumeContractAllows = true,
            overridePrincipalText = "",
            overrideMonthlyRateText = "3,00",
            overrideKkdfText = "15",
            overrideBsmvText = "15",
            overrideFeeText = "0",
            dayCountConvention = DayCountConvention.ACTUAL_365,
            rateMethod = MonthlyToDailyRateMethod.THIRTY_DAY_DIVISOR,
        )
        assertNotNull(vm.actionError.value)

        // Compatible convention + method (ACTUAL_365 + ACTUAL_CALENDAR_MONTH_DIVISOR) computes parametric estimate
        vm.updateClosureAnalysis(
            scenarioMode = AnalysisScenarioMode.HYPOTHETICAL_SCENARIO,
            targetDateEpochDay = 20_010L,
            lastAccrualEpochDay = 20_000L,
            assumeContractAllows = true,
            overridePrincipalText = "",
            overrideMonthlyRateText = "3,00",
            overrideKkdfText = "15",
            overrideBsmvText = "15",
            overrideFeeText = "0",
            dayCountConvention = DayCountConvention.ACTUAL_365,
            rateMethod = MonthlyToDailyRateMethod.ACTUAL_CALENDAR_MONTH_DIVISOR,
        )
        assertNull(vm.actionError.value)

        val hypotheticalState = withTimeout(5_000) {
            vm.uiState.first {
                it.earlyClosureResult?.scenarioMode == AnalysisScenarioMode.HYPOTHETICAL_SCENARIO &&
                    it.earlyClosureResult.status == EarlyClosureCalculationStatus.PARAMETRIC_ESTIMATE_AVAILABLE
            }
        }
        val res = hypotheticalState.earlyClosureResult!!
        assertEquals(DataPrecision.ESTIMATED, res.precision)
        assertTrue(res.isHypothetical)
        assertNotNull(res.closureAmountKurus)

        var archived = false
        vm.archiveLoan("Erken kapatıldı") { archived = true }
        val activeLoans = withTimeout(5_000) {
            debtRepo.observeActiveLoans().first { list -> list.none { it.id == loan.id } }
        }
        assertTrue(archived)
        assertTrue(activeLoans.none { it.id == loan.id })
    }

    @Test
    fun `LoanDetailViewModel deletes unused loan atomically and keeps audit chain valid`() = runBlocking {
        val auditRepo = RoomAuditLogRepository(db)
        val loan = debtRepo.createLoan(
            name = "Hatasız Silinecek Kredi",
            loanCategory = LoanCategory.PERSONAL_NEED,
            openingVerifiedPrincipalKurus = 500_000L,
            openingPrincipalDateEpochDay = 20_000L,
            monthlyInstallmentKurus = 50_000L,
            plannedInstallmentYearMonths = listOf("2026-11", "2026-12"),
        )

        val vm = LoanDetailViewModel(loan.id, debtRepo, fixedClock)
        val readyState = withTimeout(5_000) {
            vm.uiState.first { !it.isLoading && it.loan != null }
        }
        assertTrue(readyState.canDeleteLoan)
        assertNull(readyState.deleteBlockedReason)

        val deleted = kotlinx.coroutines.CompletableDeferred<Unit>()
        vm.deleteLoan { deleted.complete(Unit) }
        withTimeout(5_000) {
            debtRepo.observeActiveLoans().first { list -> list.none { it.id == loan.id } }
        }
        // Room Flow can publish deletion before the ViewModel success callback runs.
        withTimeout(5_000) { deleted.await() }
        assertTrue(deleted.isCompleted)
        assertNull(db.loanDao().getById(loan.id))
        assertTrue(db.loanInstallmentDao().getAllForLoan(loan.id).isEmpty())

        val chain = auditRepo.verifyAuditChainIntegrity()
        assertTrue(chain.isValid)
        assertTrue(auditRepo.getAllLogsAscending().any { it.entityId == loan.id && it.summary.contains("silindi") })
    }

    @Test
    fun `LoanDetailViewModel blocks deleting loans with payments or installment breakdowns and preserves archive`() = runBlocking {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 1_000_000L, 20_000L)
        val loanWithTx = debtRepo.createLoan(
            name = "Ödemeli Kredi",
            loanCategory = LoanCategory.PERSONAL_NEED,
            openingVerifiedPrincipalKurus = 500_000L,
            openingPrincipalDateEpochDay = 20_000L,
            monthlyInstallmentKurus = 50_000L,
            plannedInstallmentYearMonths = listOf("2026-11", "2026-12"),
        )
        txRepo.recordTransaction(
            type = TransactionType.LOAN_PAYMENT,
            title = "1. Taksit",
            category = "Kredi",
            amountKurus = 50_000L,
            effectiveDateEpochDay = 20_001L,
            accountId = account.id,
            loanId = loanWithTx.id,
        )

        val vmTx = LoanDetailViewModel(loanWithTx.id, debtRepo, fixedClock)
        val txState = withTimeout(5_000) {
            vmTx.uiState.first { !it.isLoading && it.loan != null }
        }
        assertFalse(txState.canDeleteLoan)
        assertTrue(txState.hasTransactions)
        assertNotNull(txState.deleteBlockedReason)

        var deletedTxLoan = false
        vmTx.deleteLoan { deletedTxLoan = true }
        val deleteErr = withTimeout(5_000) { vmTx.actionError.first { it != null } }
        assertFalse(deletedTxLoan)
        assertNotNull(deleteErr)
        assertNotNull(db.loanDao().getById(loanWithTx.id))

        // Archive must continue working normally on loans with financial movements
        var archived = false
        vmTx.archiveLoan("Arşive taşındı") { archived = true }
        withTimeout(5_000) {
            debtRepo.observeActiveLoans().first { list -> list.none { it.id == loanWithTx.id } }
        }
        assertTrue(archived)
        assertEquals(true, db.loanDao().getById(loanWithTx.id)?.isArchived)

        // Loan without transaction but with verified installment breakdown must also be blocked from deletion
        val loanWithBreakdown = debtRepo.createLoan(
            name = "Kırılımlı Kredi",
            loanCategory = LoanCategory.VEHICLE,
            openingVerifiedPrincipalKurus = 300_000L,
            openingPrincipalDateEpochDay = 20_000L,
            monthlyInstallmentKurus = 100_000L,
            plannedInstallmentYearMonths = listOf("2026-11"),
        )
        val inst = debtRepo.observeInstallmentsForLoan(loanWithBreakdown.id).first().first()
        debtRepo.setLoanInstallmentExactBreakdown(
            inst.id,
            com.example.domain.model.ExactPaymentBreakdown(70_000L, 23_077L, 3_462L, 3_461L),
        )
        var threw = false
        try {
            debtRepo.prepareLoanDeleteChallenge(loanWithBreakdown.id)
        } catch (_: DomainValidationException) {
            threw = true
        }
        assertTrue(threw)
        assertNotNull(db.loanDao().getById(loanWithBreakdown.id))
    }
}
