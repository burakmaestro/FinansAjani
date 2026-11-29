package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.model.AccountType
import com.example.domain.model.AllocationPrecision
import com.example.domain.model.ArchiveConfirmationReceipt
import com.example.domain.model.DataPrecision
import com.example.domain.model.ExactPaymentBreakdown
import com.example.domain.model.TransactionType
import com.example.domain.repository.StatementAllocationRequest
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
class BackdatedLedgerRecalculationTest {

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
    fun `backdated bank, card, statement, and loan entries recalculate all chronological snapshots atomically`() = runTest {
        val refDay = 20_784L // 27 Nov 2026
        val account = accountRepo.createAccount(
            name = "Ana Vadesiz",
            accountType = AccountType.BANK_CHECKING,
            openingBalanceKurus = 5_000_000L, // 50.000,00 TL
            openingBalanceDateEpochDay = refDay,
            isPrimary = true,
        )
        val teb = debtRepo.createCreditCard(
            bankName = "TEB",
            cardLimitKurus = 4_800_000L, // 48.000,00 TL
            openingDebtKurus = 2_210_634L, // 22.106,34 TL
            openingDebtDateEpochDay = refDay,
            availableLimitKurus = 2_392_355L, // 23.923,55 TL
            estimatedLimitGapKurus = 197_011L, // 1.970,11 TL
        )
        val statement = debtRepo.createCreditCardStatement(
            cardId = teb.id,
            statementPeriodLabel = "2026-11",
            statementDateEpochDay = 20_770L,
            dueDateEpochDay = 20_790L,
            statementTotalKurus = 973_682L,
            openingRemainingDebtKurus = 973_682L,
        )
        val loan = debtRepo.createLoan(
            name = "Akbank",
            openingVerifiedPrincipalKurus = 2_647_496L,
            openingPrincipalDateEpochDay = refDay,
            monthlyInstallmentKurus = 257_064L,
            plannedInstallmentYearMonths = listOf("2026-12", "2027-01"),
        )

        // 29 Nov: Card purchase 1.000,00 TL
        val nov29Purchase = txRepo.recordTransaction(
            type = TransactionType.CARD_PURCHASE,
            title = "Market",
            category = "Market",
            amountKurus = 100_000L,
            effectiveDateEpochDay = refDay + 2,
            cardId = teb.id,
        )
        // 30 Nov: Card payment 5.000,00 TL allocated to statement
        val nov30Payment = txRepo.recordTransaction(
            type = TransactionType.CARD_PAYMENT,
            title = "TEB Odeme",
            category = "Kart",
            amountKurus = 500_000L,
            effectiveDateEpochDay = refDay + 3,
            accountId = account.id,
            cardId = teb.id,
            initialStatementAllocations = listOf(
                StatementAllocationRequest(statement.id, 500_000L, AllocationPrecision.VERIFIED_EXACT)
            ),
        )

        // Now insert BACKDATED 28 Nov entries:
        // 1) Bank expense 800,00 TL
        val nov28Expense = txRepo.recordTransaction(
            type = TransactionType.CASH_EXPENSE,
            title = "Elektrik",
            category = "Fatura",
            amountKurus = 80_000L,
            effectiveDateEpochDay = refDay + 1,
            accountId = account.id,
        )
        // 2) Card purchase 1.500,00 TL
        val nov28CardPurchase = txRepo.recordTransaction(
            type = TransactionType.CARD_PURCHASE,
            title = "Akaryakit",
            category = "Ulasim",
            amountKurus = 150_000L,
            effectiveDateEpochDay = refDay + 1,
            cardId = teb.id,
        )

        val allTx = txRepo.observeAllTransactionsChronological().first()
        assertEquals(4_920_000L, allTx.first { it.id == nov28Expense.id }.accountBalanceAfterKurus)
        assertEquals(4_420_000L, allTx.first { it.id == nov30Payment.id }.accountBalanceAfterKurus)

        assertEquals(2_360_634L, allTx.first { it.id == nov28CardPurchase.id }.liabilityBalanceAfterKurus)
        assertEquals(2_460_634L, allTx.first { it.id == nov29Purchase.id }.liabilityBalanceAfterKurus)
        assertEquals(1_960_634L, allTx.first { it.id == nov30Payment.id }.liabilityBalanceAfterKurus)

        val updatedAccount = accountRepo.getAccountById(account.id)!!
        assertEquals(4_420_000L, updatedAccount.currentBalanceKurus)

        val updatedCard = debtRepo.observeActiveCreditCards().first().first { it.id == teb.id }
        assertEquals(1_960_634L, updatedCard.totalDebtKurus)
        assertEquals(2_642_355L, updatedCard.availableLimitKurus)

        val updatedStatement = debtRepo.observeStatementsForCard(teb.id).first().first()
        assertEquals(473_682L, updatedStatement.verifiedRemainingDebtKurus)

        // Pre-opening transaction does not corrupt opening balance anchor
        val preOpeningTx = txRepo.recordTransaction(
            type = TransactionType.CASH_EXPENSE,
            title = "Acilis Oncesi Gider",
            category = "Diger",
            amountKurus = 50_000L,
            effectiveDateEpochDay = refDay - 5,
            accountId = account.id,
        )
        assertNull(preOpeningTx.accountBalanceAfterKurus)
        assertEquals(4_420_000L, accountRepo.getAccountById(account.id)!!.currentBalanceKurus)

        // Verified loan payment + later backdated archive recalculation check
        val loanPay = txRepo.recordTransaction(
            type = TransactionType.LOAN_PAYMENT,
            title = "Akbank 1. Taksit",
            category = "Kredi",
            amountKurus = 257_064L,
            effectiveDateEpochDay = refDay + 4,
            accountId = account.id,
            loanId = loan.id,
            breakdownPrecision = DataPrecision.VERIFIED_EXACT,
            exactBreakdown = ExactPaymentBreakdown(180_000L, 59_280L, 8_892L, 8_892L),
        )
        assertEquals(4_420_000L - 257_064L, accountRepo.getAccountById(account.id)!!.currentBalanceKurus)
        assertEquals(2_467_496L, loanPay.liabilityBalanceAfterKurus)

        // Archive the backdated 28 Nov bank expense with user approval -> subsequent bank balances must rise back by 800,00 TL
        val challenge = txRepo.prepareArchiveChallenge(nov28Expense.id)
        txRepo.confirmArchiveTransaction(
            ArchiveConfirmationReceipt(
                challenge = challenge,
                reason = "Yanlis girilen fatura",
                confirmedAtMillis = ++now,
            )
        )
        assertEquals(4_500_000L - 257_064L, accountRepo.getAccountById(account.id)!!.currentBalanceKurus)
    }
}
