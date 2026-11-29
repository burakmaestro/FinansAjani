package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.rates.TaxParameters
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.model.AccountType
import com.example.domain.model.DataPrecision
import com.example.domain.model.EstimatedPaymentBreakdown
import com.example.domain.model.ExactPaymentBreakdown
import com.example.domain.model.LoanCategory
import com.example.domain.model.LoanPrincipalStatus
import com.example.domain.model.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LoanPaymentAccountingAndBalanceTest {

    private lateinit var db: AppDatabase
    private lateinit var accountRepo: RoomAccountRepository
    private lateinit var debtRepo: RoomDebtRepository
    private lateinit var txRepo: RoomTransactionRepository
    private var now = 1_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        accountRepo = RoomAccountRepository(db) { ++now }
        debtRepo = RoomDebtRepository(db) { ++now }
        txRepo = RoomTransactionRepository(db) { ++now }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `later verified payment does not falsely verify earlier unknown payment or reduce verified principal`() = runTest {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 5_000_000L, 20_750L, true)
        val loan = debtRepo.createLoan(
            name = "Akbank Ihtiyac",
            loanCategory = LoanCategory.PERSONAL_NEED,
            openingVerifiedPrincipalKurus = 3_000_000L,
            openingPrincipalDateEpochDay = 20_750L,
            monthlyInstallmentKurus = 257_064L,
            taxParameters = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500),
            plannedInstallmentYearMonths = listOf("2026-12", "2027-01"),
        )
        val installments = debtRepo.observeInstallmentsForLoan(loan.id).first()

        // Payment 1 (Dec): breakdown UNKNOWN (NONE)
        val payment1 = txRepo.recordTransaction(
            type = TransactionType.LOAN_PAYMENT,
            title = "Aralik 2026 Taksiti",
            category = "Kredi",
            amountKurus = 257_064L,
            effectiveDateEpochDay = 20_760L,
            accountId = account.id,
            loanId = loan.id,
            installmentIdToMarkPaid = installments[0].id,
            breakdownPrecision = DataPrecision.NONE,
        )
        assertNull(payment1.liabilityBalanceAfterKurus)

        // Payment 2 (Jan): user enters VERIFIED_EXACT breakdown for Jan ONLY, while Dec is still NONE
        val payment2 = txRepo.recordTransaction(
            type = TransactionType.LOAN_PAYMENT,
            title = "Ocak 2027 Taksiti",
            category = "Kredi",
            amountKurus = 257_064L,
            effectiveDateEpochDay = 20_790L,
            accountId = account.id,
            loanId = loan.id,
            installmentIdToMarkPaid = installments[1].id,
            breakdownPrecision = DataPrecision.VERIFIED_EXACT,
            exactBreakdown = ExactPaymentBreakdown(
                principalKurus = 185_000L,
                interestKurus = 55_434L,
                kkdfKurus = 8_315L,
                bsmvKurus = 8_315L,
            ),
        )

        // Critical invariant: Payment 2 MUST NOT falsely advance verifiedRemainingPrincipalKurus
        val loanAfterPayment2 = debtRepo.observeActiveLoans().first().first { it.id == loan.id }
        assertEquals(LoanPrincipalStatus.STALE_UNVERIFIED_PAYMENT, loanAfterPayment2.principalBalanceStatus)
        assertEquals(3_000_000L, loanAfterPayment2.verifiedRemainingPrincipalKurus)
        assertNull(loanAfterPayment2.estimatedRemainingPrincipalKurus)
        assertNull(payment2.liabilityBalanceAfterKurus)

        // Once Payment 1 is also verified with exact breakdown, chronological chain heals
        txRepo.verifyLoanPaymentBreakdown(
            transactionId = payment1.id,
            exactBreakdown = ExactPaymentBreakdown(
                principalKurus = 180_000L,
                interestKurus = 59_280L,
                kkdfKurus = 8_892L,
                bsmvKurus = 8_892L,
            ),
        )

        val healedLoan = debtRepo.observeActiveLoans().first().first { it.id == loan.id }
        assertEquals(LoanPrincipalStatus.VERIFIED_UP_TO_DATE, healedLoan.principalBalanceStatus)
        assertEquals(3_000_000L - 180_000L - 185_000L, healedLoan.verifiedRemainingPrincipalKurus)

        val allTx = txRepo.observeAllTransactionsChronological().first()
        val p1After = allTx.first { it.id == payment1.id }
        val p2After = allTx.first { it.id == payment2.id }
        assertEquals(2_820_000L, p1After.liabilityBalanceAfterKurus)
        assertEquals(2_635_000L, p2After.liabilityBalanceAfterKurus)
    }

    @Test
    fun `estimated loan payment tracks estimated principal separately without modifying verified balance`() = runTest {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 5_000_000L, 20_750L, true)
        val loan = debtRepo.createLoan(
            name = "Getir Finans",
            openingVerifiedPrincipalKurus = 8_415_000L,
            openingPrincipalDateEpochDay = 20_750L,
            monthlyInstallmentKurus = 764_276L,
            plannedInstallmentYearMonths = listOf("2026-12"),
        )

        txRepo.recordTransaction(
            type = TransactionType.LOAN_PAYMENT,
            title = "Tahmini Taksit",
            category = "Kredi",
            amountKurus = 764_276L,
            effectiveDateEpochDay = 20_760L,
            accountId = account.id,
            loanId = loan.id,
            breakdownPrecision = DataPrecision.ESTIMATED,
            estimatedBreakdown = EstimatedPaymentBreakdown(
                principalKurus = 500_000L,
                interestKurus = 200_000L,
                kkdfKurus = 32_138L,
                bsmvKurus = 32_138L,
            ),
        )

        val updatedLoan = debtRepo.observeActiveLoans().first().first { it.id == loan.id }
        assertEquals(LoanPrincipalStatus.STALE_UNVERIFIED_PAYMENT, updatedLoan.principalBalanceStatus)
        assertEquals(8_415_000L, updatedLoan.verifiedRemainingPrincipalKurus)
        assertEquals(7_915_000L, updatedLoan.estimatedRemainingPrincipalKurus)
    }
}
