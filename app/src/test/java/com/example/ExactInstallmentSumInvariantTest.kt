package com.example

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import com.example.core.result.InvalidInstallmentBreakdownException
import com.example.data.local.db.AppDatabase
import com.example.data.local.entity.LoanInstallmentEntity
import com.example.data.local.entity.TransactionEntity
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.model.AccountType
import com.example.domain.model.DataPrecision
import com.example.domain.model.ExactPaymentBreakdown
import com.example.domain.model.TransactionType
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
class ExactInstallmentSumInvariantTest {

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
    fun `VERIFIED_EXACT breakdown sum mismatch is rejected by both repository and SQLite triggers`() = runTest {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 1_000_000L, 20_750L, true)
        val loan = debtRepo.createLoan(
            name = "Akbank",
            monthlyInstallmentKurus = 257_064L,
            plannedInstallmentYearMonths = listOf("2026-12"),
        )
        val inst = debtRepo.observeInstallmentsForLoan(loan.id).first().first()

        // Repository rejects 1 kurus mismatch on installment
        var repoInstRejected = false
        try {
            debtRepo.setLoanInstallmentExactBreakdown(
                installmentId = inst.id,
                exactBreakdown = ExactPaymentBreakdown(180_000L, 59_280L, 8_892L, 8_891L), // off by 1
            )
        } catch (_: InvalidInstallmentBreakdownException) {
            repoInstRejected = true
        }
        assertTrue(repoInstRejected)

        // SQLite trigger rejects mismatch directly on loan_installments
        var sqliteInstRejected = false
        try {
            db.loanInstallmentDao().insertAll(
                listOf(
                    LoanInstallmentEntity(
                        loanId = loan.id,
                        yearMonth = "2027-01",
                        installmentAmountKurus = 257_064L,
                        breakdownPrecision = DataPrecision.VERIFIED_EXACT,
                        exactPrincipalKurus = 180_000L,
                        exactInterestKurus = 59_280L,
                        exactKkdfKurus = 8_892L,
                        exactBsmvKurus = 8_891L,
                        updatedAtMillis = 1_000L,
                    )
                )
            )
        } catch (_: SQLiteException) {
            sqliteInstRejected = true
        }
        assertTrue(sqliteInstRejected)

        // SQLite trigger rejects mismatch directly on LOAN_PAYMENT transaction
        var sqliteTxRejected = false
        try {
            db.transactionDao().insert(
                TransactionEntity(
                    syncId = "bad-sum-tx",
                    accountId = account.id,
                    loanId = loan.id,
                    type = TransactionType.LOAN_PAYMENT,
                    category = "Kredi",
                    title = "Bozuk Kirilim",
                    amountKurus = 257_064L,
                    breakdownPrecision = DataPrecision.VERIFIED_EXACT,
                    exactPrincipalKurus = 180_000L,
                    exactInterestKurus = 50_000L,
                    exactKkdfKurus = 8_892L,
                    exactBsmvKurus = 8_892L,
                    effectiveDateEpochDay = 20_751L,
                    recordedAtMillis = 1_000L,
                )
            )
        } catch (_: SQLiteException) {
            sqliteTxRejected = true
        }
        assertTrue(sqliteTxRejected)

        // Exact sum succeeds
        val validInst = debtRepo.setLoanInstallmentExactBreakdown(
            installmentId = inst.id,
            exactBreakdown = ExactPaymentBreakdown(180_000L, 59_280L, 8_892L, 8_892L),
        )
        assertEquals(257_064L, validInst.exactBreakdown?.totalKurus)

        val validTx = txRepo.recordTransaction(
            type = TransactionType.LOAN_PAYMENT,
            title = "Tam Kirilimli Odeme",
            category = "Kredi",
            amountKurus = 257_064L,
            effectiveDateEpochDay = 20_751L,
            accountId = account.id,
            loanId = loan.id,
            breakdownPrecision = DataPrecision.VERIFIED_EXACT,
            exactBreakdown = ExactPaymentBreakdown(180_000L, 59_280L, 8_892L, 8_892L),
        )
        assertEquals(257_064L, validTx.exactBreakdown?.totalKurus)
    }
}
