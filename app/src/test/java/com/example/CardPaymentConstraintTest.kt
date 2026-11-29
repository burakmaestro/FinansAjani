package com.example

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import com.example.core.result.InvalidAccountingRuleException
import com.example.data.local.db.AppDatabase
import com.example.data.local.entity.TransactionEntity
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.model.AccountType
import com.example.domain.model.TransactionType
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
class CardPaymentConstraintTest {

    private lateinit var db: AppDatabase
    private lateinit var accountRepo: RoomAccountRepository
    private lateinit var debtRepo: RoomDebtRepository
    private lateinit var txRepo: RoomTransactionRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        accountRepo = RoomAccountRepository(db) { 1_000L }
        debtRepo = RoomDebtRepository(db) { 1_000L }
        txRepo = RoomTransactionRepository(db) { 1_000L }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `repository rejects CARD_PAYMENT without accountId or cardId or with loanId`() = runTest {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 1_000_000L, 20_000L, true)
        val card = debtRepo.createCreditCard("TEB", 4_800_000L, 2_210_634L, 20_000L, 2_392_355L)
        val loan = debtRepo.createLoan("Akbank", monthlyInstallmentKurus = 257_064L, plannedInstallmentYearMonths = listOf("2026-12"))

        var missingAccountFailed = false
        try {
            txRepo.recordTransaction(
                type = TransactionType.CARD_PAYMENT,
                title = "Odeme",
                category = "Kart",
                amountKurus = 50_000L,
                effectiveDateEpochDay = 20_001L,
                accountId = null,
                cardId = card.id,
            )
        } catch (_: InvalidAccountingRuleException) {
            missingAccountFailed = true
        }
        assertTrue(missingAccountFailed)

        var missingCardFailed = false
        try {
            txRepo.recordTransaction(
                type = TransactionType.CARD_PAYMENT,
                title = "Odeme",
                category = "Kart",
                amountKurus = 50_000L,
                effectiveDateEpochDay = 20_001L,
                accountId = account.id,
                cardId = null,
            )
        } catch (_: InvalidAccountingRuleException) {
            missingCardFailed = true
        }
        assertTrue(missingCardFailed)

        var withLoanFailed = false
        try {
            txRepo.recordTransaction(
                type = TransactionType.CARD_PAYMENT,
                title = "Odeme",
                category = "Kart",
                amountKurus = 50_000L,
                effectiveDateEpochDay = 20_001L,
                accountId = account.id,
                cardId = card.id,
                loanId = loan.id,
            )
        } catch (_: InvalidAccountingRuleException) {
            withLoanFailed = true
        }
        assertTrue(withLoanFailed)
    }

    @Test
    fun `sqlite trigger enforces CARD_PAYMENT constraints even on direct DAO insert`() = runTest {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 1_000_000L, 20_000L, true)
        val card = debtRepo.createCreditCard("TEB", 4_800_000L, 2_210_634L, 20_000L, 2_392_355L)

        var sqliteRejected = false
        try {
            db.transactionDao().insert(
                TransactionEntity(
                    syncId = "direct-bad-tx",
                    accountId = null,
                    cardId = card.id,
                    type = TransactionType.CARD_PAYMENT,
                    category = "Kart",
                    title = "Bozuk Odeme",
                    amountKurus = 10_000L,
                    effectiveDateEpochDay = 20_001L,
                    recordedAtMillis = 1_000L,
                )
            )
        } catch (_: SQLiteException) {
            sqliteRejected = true
        }
        assertTrue(sqliteRejected)

        val valid = txRepo.recordTransaction(
            type = TransactionType.CARD_PAYMENT,
            title = "TEB Odeme",
            category = "Kart",
            amountKurus = 200_000L,
            effectiveDateEpochDay = 20_001L,
            accountId = account.id,
            cardId = card.id,
        )
        assertEquals(800_000L, valid.accountBalanceAfterKurus)
        assertEquals(2_010_634L, valid.liabilityBalanceAfterKurus)
    }
}
