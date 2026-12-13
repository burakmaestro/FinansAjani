package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.rates.TaxParameters
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.model.LoanCategory
import com.example.domain.model.TransactionType
import com.example.ui.debts.DebtsViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
class DebtsViewModelEditTest {

    private lateinit var db: AppDatabase
    private lateinit var debtRepo: RoomDebtRepository
    private lateinit var txRepo: RoomTransactionRepository
    private val fixedClock = { 10_000L }
    private var loanId: Long = 0
    private var cardId: Long = 0

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        debtRepo = RoomDebtRepository(db, fixedClock)
        txRepo = RoomTransactionRepository(db, fixedClock)
        loanId = runBlocking {
            debtRepo.createLoan(
                name = "Test Loan",
                loanCategory = LoanCategory.PERSONAL_NEED,
                openingVerifiedPrincipalKurus = 10_000L,
                openingPrincipalDateEpochDay = 20_000,
                monthlyInstallmentKurus = 500L,
                plannedInstallmentYearMonths = listOf("2026-12", "2027-01"),
            ).id
        }
        cardId = runBlocking {
            debtRepo.createCreditCard(
                bankName = "Test Bank",
                cardLimitKurus = 5_000L,
                openingDebtKurus = 1_000L,
                openingDebtDateEpochDay = 20_000,
                availableLimitKurus = 4_000L,
                taxParameters = TaxParameters(),
            ).id
        }
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun editLoan_emptyNameSetsError() = runBlocking {
        val vm = DebtsViewModel(debtRepo)
        vm.editLoan(
            loanId = loanId,
            name = "   ",
            category = null,
            monthlyInstallmentText = null,
            remainingMonthsText = null,
            verifiedPrincipalText = null,
            paymentDayText = null,
            monthlyRatePercentText = null,
            kkdfPercentText = null,
            bsmvPercentText = null,
            onSuccess = {},
        )
        assertNotNull(vm.formError.value)
        assertEquals("Kredi adı boş olamaz.", vm.formError.value)
    }

    @Test
    fun editLoan_invalidInstallmentSetsError() = runBlocking {
        val vm = DebtsViewModel(debtRepo)
        vm.editLoan(
            loanId = loanId,
            name = "Test",
            category = null,
            monthlyInstallmentText = "-100",
            remainingMonthsText = null,
            verifiedPrincipalText = null,
            paymentDayText = null,
            monthlyRatePercentText = null,
            kkdfPercentText = null,
            bsmvPercentText = null,
            onSuccess = {},
        )
        assertNotNull(vm.formError.value)
        assertEquals("Aylık taksit tutarı pozitif olmalı.", vm.formError.value)
    }

    @Test
    fun editCard_throughDebtsViewModel_noValidationError() = runBlocking {
        val vm = DebtsViewModel(debtRepo)
        vm.editCard(
            cardId = cardId,
            bankName = "Renamed Bank",
            cardLimitText = "8000",
            statementDayText = "5",
            dueDayText = "20",
            contractualRatePercentText = "200",
            kkdfPercentText = null,
            bsmvPercentText = null,
            minPaymentRatePercentText = null,
            defaultRatePercentText = null,
            onSuccess = {},
        )
        assertNull(vm.formError.value)
    }

    @Test
    fun editCard_persistsKkdfAndBsmvRates() = runBlocking {
        val vm = DebtsViewModel(debtRepo)
        vm.editCard(
            cardId = cardId,
            bankName = "Test Bank",
            cardLimitText = null,
            statementDayText = null,
            dueDayText = null,
            contractualRatePercentText = null,
            kkdfPercentText = "15",
            bsmvPercentText = "5",
            minPaymentRatePercentText = null,
            defaultRatePercentText = null,
            onSuccess = {},
        )
        val updated = debtRepo.observeActiveCreditCards().first().first { it.id == cardId }
        assertEquals(1_500, updated.taxParameters.kkdfRateBps)
        assertEquals(500, updated.taxParameters.bsmvRateBps)
    }

    @Test
    fun deleteCard_throughDebtsViewModel_noValidationError() = runBlocking {
        // Deletion is permitted only for an empty card with no linked history.
        val emptyCardId = debtRepo.createCreditCard(
            bankName = "Empty Test Card",
            cardLimitKurus = 5_000L,
            openingDebtKurus = 0L,
            openingDebtDateEpochDay = 20_000,
            availableLimitKurus = 5_000L,
            taxParameters = TaxParameters(),
        ).id
        val vm = DebtsViewModel(debtRepo, fixedClock)
        val deletionCompleted = CompletableDeferred<Unit>()

        vm.deleteCard(cardId = emptyCardId) { deletionCompleted.complete(Unit) }

        // deleteCard performs repository work in viewModelScope; wait for the
        // success callback before asserting state so the test cannot race the coroutine.
        withTimeout(5_000) { deletionCompleted.await() }

        assertNull(vm.formError.value)
        assertTrue(debtRepo.observeActiveCreditCards().first().none { it.id == emptyCardId })
    }

    @Test
    fun deleteCard_blockedWhenCardHasTransaction_noSuccess() = runBlocking {
        txRepo.recordTransaction(
            type = TransactionType.CARD_PURCHASE,
            title = "Purchase",
            category = "Test",
            amountKurus = 100L,
            effectiveDateEpochDay = 20_000,
            cardId = cardId,
        )
        val vm = DebtsViewModel(debtRepo)
        var success = false
        vm.deleteCard(cardId = cardId, onSuccess = { success = true })
        assertFalse(success)
        val stillExists = debtRepo.observeActiveCreditCards().first().any { it.id == cardId }
        assertTrue(stillExists)
    }

    @Test
    fun viewModelInstanceIsNotNull() {
        assertNotNull(DebtsViewModel(debtRepo))
    }
}
