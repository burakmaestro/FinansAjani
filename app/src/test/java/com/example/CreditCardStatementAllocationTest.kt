package com.example

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import com.example.core.result.InvalidAllocationException
import com.example.data.local.db.AppDatabase
import com.example.data.local.entity.CardPaymentAllocationEntity
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.model.AccountType
import com.example.domain.model.AllocationPrecision
import com.example.domain.model.StatementReconciliationStatus
import com.example.domain.model.TransactionType
import com.example.domain.repository.StatementAllocationRequest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CreditCardStatementAllocationTest {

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
    fun `unallocated CARD_PAYMENT reduces totalDebtKurus without falsely reducing statement debt`() = runTest {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 5_000_000L, 20_750L, true)
        val teb = debtRepo.createCreditCard(
            bankName = "TEB",
            cardLimitKurus = 4_800_000L,
            openingDebtKurus = 2_210_634L,
            openingDebtDateEpochDay = 20_750L,
            availableLimitKurus = 2_392_355L,
            estimatedLimitGapKurus = 197_011L,
        )
        val statement = debtRepo.createCreditCardStatement(
            cardId = teb.id,
            statementPeriodLabel = "2026-11",
            statementDateEpochDay = 20_740L,
            dueDateEpochDay = 20_755L,
            statementTotalKurus = 973_682L,
            openingRemainingDebtKurus = 973_682L,
        )

        // Unallocated payment of 300_000 kurus (3.000 TL)
        val payment = txRepo.recordTransaction(
            type = TransactionType.CARD_PAYMENT,
            title = "TEB Kart Odeme",
            category = "Kart",
            amountKurus = 300_000L,
            effectiveDateEpochDay = 20_752L,
            accountId = account.id,
            cardId = teb.id,
        )

        val updatedCard = debtRepo.observeActiveCreditCards().first().first { it.id == teb.id }
        assertEquals(2_210_634L - 300_000L, updatedCard.totalDebtKurus)

        // Statement remaining debt MUST NOT be reduced by unallocated payment
        val statementBeforeAlloc = debtRepo.observeStatementsForCard(teb.id).first().first()
        assertEquals(973_682L, statementBeforeAlloc.verifiedRemainingDebtKurus)
        assertEquals(StatementReconciliationStatus.UNALLOCATED_PAYMENT_PENDING, statementBeforeAlloc.reconciliationStatus)

        // Partial allocation of 200_000 kurus leaves 100_000 kurus unallocated
        txRepo.allocateCardPaymentToStatement(
            paymentTransactionId = payment.id,
            statementId = statement.id,
            allocatedAmountKurus = 200_000L,
            precision = AllocationPrecision.VERIFIED_EXACT,
        )
        val statementPartial = debtRepo.observeStatementsForCard(teb.id).first().first()
        assertEquals(973_682L - 200_000L, statementPartial.verifiedRemainingDebtKurus)
        assertEquals(StatementReconciliationStatus.UNALLOCATED_PAYMENT_PENDING, statementPartial.reconciliationStatus)

        // Allocate remaining 100_000 kurus -> fully reconciled!
        txRepo.allocateCardPaymentToStatement(
            paymentTransactionId = payment.id,
            statementId = statement.id,
            allocatedAmountKurus = 100_000L,
            precision = AllocationPrecision.VERIFIED_EXACT,
        )
        val statementFull = debtRepo.observeStatementsForCard(teb.id).first().first()
        assertEquals(973_682L - 300_000L, statementFull.verifiedRemainingDebtKurus)
        assertEquals(StatementReconciliationStatus.VERIFIED_EXACT, statementFull.reconciliationStatus)
    }

    @Test
    fun `rejects cross-card allocation, over-payment allocation, and over-statement allocation at repo and sqlite levels`() = runTest {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 5_000_000L, 20_750L, true)
        val teb = debtRepo.createCreditCard("TEB", 4_800_000L, 2_210_634L, 20_750L, 2_392_355L)
        val akbankCard = debtRepo.createCreditCard("Akbank", 1_500_000L, 1_435_744L, 20_750L, 64_256L)

        val tebStatement = debtRepo.createCreditCardStatement(
            cardId = teb.id,
            statementPeriodLabel = "2026-11",
            statementDateEpochDay = 20_740L,
            dueDateEpochDay = 20_755L,
            statementTotalKurus = 500_000L,
            openingRemainingDebtKurus = 500_000L,
        )
        val akbankStatement = debtRepo.createCreditCardStatement(
            cardId = akbankCard.id,
            statementPeriodLabel = "2026-11",
            statementDateEpochDay = 20_740L,
            dueDateEpochDay = 20_755L,
            statementTotalKurus = 400_000L,
            openingRemainingDebtKurus = 400_000L,
        )

        val tebPayment = txRepo.recordTransaction(
            type = TransactionType.CARD_PAYMENT,
            title = "TEB Odeme",
            category = "Kart",
            amountKurus = 700_000L,
            effectiveDateEpochDay = 20_752L,
            accountId = account.id,
            cardId = teb.id,
        )

        // 1. Cross-card allocation rejected by Repository
        var crossCardRepoRejected = false
        try {
            txRepo.allocateCardPaymentToStatement(
                paymentTransactionId = tebPayment.id,
                statementId = akbankStatement.id,
                allocatedAmountKurus = 100_000L,
                precision = AllocationPrecision.VERIFIED_EXACT,
            )
        } catch (_: InvalidAllocationException) {
            crossCardRepoRejected = true
        }
        assertTrue(crossCardRepoRejected)

        // 2. Cross-card allocation rejected directly by SQLite trigger
        var crossCardSqliteRejected = false
        try {
            db.cardPaymentAllocationDao().insert(
                CardPaymentAllocationEntity(
                    paymentTransactionId = tebPayment.id,
                    cardId = teb.id,
                    statementId = akbankStatement.id,
                    allocatedAmountKurus = 100_000L,
                    allocationPrecision = AllocationPrecision.VERIFIED_EXACT,
                    createdAtMillis = 1_000L,
                    updatedAtMillis = 1_000L,
                )
            )
        } catch (_: SQLiteException) {
            crossCardSqliteRejected = true
        }
        assertTrue(crossCardSqliteRejected)

        // 3. Exceeding statement remaining debt (600_000 > 500_000) rejected
        var overStatementRejected = false
        try {
            txRepo.allocateCardPaymentToStatement(
                paymentTransactionId = tebPayment.id,
                statementId = tebStatement.id,
                allocatedAmountKurus = 600_000L,
                precision = AllocationPrecision.VERIFIED_EXACT,
            )
        } catch (_: InvalidAllocationException) {
            overStatementRejected = true
        }
        assertTrue(overStatementRejected)

        // 4. Exceeding payment amount on initial allocation rejected
        var overPaymentRejected = false
        try {
            txRepo.recordTransaction(
                type = TransactionType.CARD_PAYMENT,
                title = "TEB Odeme 2",
                category = "Kart",
                amountKurus = 200_000L,
                effectiveDateEpochDay = 20_753L,
                accountId = account.id,
                cardId = teb.id,
                initialStatementAllocations = listOf(
                    StatementAllocationRequest(
                        statementId = tebStatement.id,
                        allocatedAmountKurus = 250_000L,
                        precision = AllocationPrecision.VERIFIED_EXACT,
                    )
                ),
            )
        } catch (_: InvalidAllocationException) {
            overPaymentRejected = true
        }
        assertTrue(overPaymentRejected)

        // 5. SQLite trigger rejects VERIFIED_EXACT allocation with null statementId
        var nullStatementSqliteRejected = false
        try {
            db.cardPaymentAllocationDao().insert(
                CardPaymentAllocationEntity(
                    paymentTransactionId = tebPayment.id,
                    cardId = teb.id,
                    statementId = null,
                    allocatedAmountKurus = 50_000L,
                    allocationPrecision = AllocationPrecision.VERIFIED_EXACT,
                    createdAtMillis = 1_000L,
                    updatedAtMillis = 1_000L,
                )
            )
        } catch (_: SQLiteException) {
            nullStatementSqliteRejected = true
        }
        assertTrue(nullStatementSqliteRejected)
    }
}
