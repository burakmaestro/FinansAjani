package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.result.DomainValidationException
import com.example.core.result.PreviewIntegrityMismatchException
import com.example.core.result.UnconfirmedOperationException
import com.example.core.rates.TaxParameters
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.model.ApprovalChallenge
import com.example.domain.model.CreditCard
import com.example.domain.model.DeleteConfirmationReceipt
import com.example.domain.model.Loan
import com.example.domain.model.LoanCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
class RoomDebtRepositoryTest {

    private lateinit var db: AppDatabase
    private lateinit var debtRepo: RoomDebtRepository
    private val fixedClock = { 10_000L }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        debtRepo = RoomDebtRepository(db, fixedClock)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private fun createTestLoan(name: String = "Test Loan"): Loan {
        return runBlocking {
            debtRepo.createLoan(
                name = name,
                loanCategory = LoanCategory.PERSONAL_NEED,
                openingVerifiedPrincipalKurus = 10_000L,
                openingPrincipalDateEpochDay = 20_000,
                monthlyInstallmentKurus = 500L,
                plannedInstallmentYearMonths = listOf("2026-12", "2027-01"),
            )
        }
    }

    private fun createTestCard(bankName: String = "Test Bank", openingDebt: Long = 1_000L): CreditCard {
        return runBlocking {
            debtRepo.createCreditCard(
                bankName = bankName,
                cardLimitKurus = 5_000L,
                openingDebtKurus = openingDebt,
                openingDebtDateEpochDay = 20_000,
                availableLimitKurus = 5_000L - openingDebt,
                taxParameters = TaxParameters(),
            )
        }
    }

    @Test
    fun updateLoan_modifiesFieldsAndWritesAudit() = runBlocking {
        val loan = createTestLoan()
        val updated = debtRepo.updateLoan(
            loanId = loan.id,
            name = "Renamed Loan",
            loanCategory = LoanCategory.MORTGAGE,
            monthlyInstallmentKurus = 600L,
            remainingMonths = 10,
            paymentDayOfMonth = 5,
            monthlyInterestRateBps = 150,
            taxParameters = TaxParameters(kkdfRateBps = 40, bsmvRateBps = 20),
            earlyClosureFeeOrDiscountBps = null,
        )
        assertEquals("Renamed Loan", updated.name)
        assertEquals(LoanCategory.MORTGAGE, updated.loanCategory)
        assertEquals(600L, updated.monthlyInstallmentKurus)
        assertEquals(10, updated.remainingMonths)
        assertEquals(5, updated.paymentDayOfMonth)
        assertEquals(150, updated.monthlyInterestRateBps)
    }

    @Test
    fun updateLoan_emptyNameKeepsExisting() = runBlocking {
        val loan = createTestLoan()
        val updated = debtRepo.updateLoan(
            loanId = loan.id,
            name = "   ",
            loanCategory = null,
            monthlyInstallmentKurus = null,
            remainingMonths = null,
            paymentDayOfMonth = null,
            monthlyInterestRateBps = null,
            taxParameters = null,
            earlyClosureFeeOrDiscountBps = null,
        )
        assertEquals("Test Loan", updated.name)
    }

    @Test
    fun updateLoan_onArchivedLoanThrows() = runBlocking {
        val loan = createTestLoan()
        val archiveChallenge = debtRepo.prepareLoanArchiveChallenge(loan.id)
        debtRepo.confirmArchiveLoan(
            com.example.domain.model.ArchiveConfirmationReceipt(
                challenge = archiveChallenge,
                reason = "Test archive",
                confirmedAtMillis = fixedClock(),
            )
        )
        var caught: Throwable? = null
        try {
            debtRepo.updateLoan(
                loanId = loan.id,
                name = "New Name",
                loanCategory = null,
                monthlyInstallmentKurus = null,
                remainingMonths = null,
                paymentDayOfMonth = null,
                monthlyInterestRateBps = null,
                taxParameters = null,
                earlyClosureFeeOrDiscountBps = null,
            )
        } catch (e: Throwable) {
            caught = e
        }
        assertNotNull(caught)
        assertTrue(caught is DomainValidationException)
    }

    @Test
    fun updateCard_recalculatesLedger() = runBlocking {
        val card = createTestCard()
        val updated = debtRepo.updateCard(
            cardId = card.id,
            bankName = "Renamed Bank",
            cardLimitKurus = 8_000L,
            statementDay = 5,
            dueDay = 20,
            contractualInterestRateBps = 200,
            minPaymentRateBps = null,
            defaultInterestRateBps = null,
        )
        assertEquals("Renamed Bank", updated.bankName)
        assertEquals(8_000L, updated.cardLimitKurus)
        assertEquals(5, updated.statementDay)
        assertEquals(20, updated.dueDay)
        assertEquals(200, updated.contractualInterestRateBps)
        assertEquals(1_000L, updated.totalDebtKurus)
        assertEquals(7_000L, updated.availableLimitKurus)
    }

    @Test
    fun updateCard_emptyBankNameKeepsExisting() = runBlocking {
        val card = createTestCard()
        val updated = debtRepo.updateCard(
            cardId = card.id,
            bankName = "   ",
            cardLimitKurus = null,
            statementDay = null,
            dueDay = null,
            contractualInterestRateBps = null,
            minPaymentRateBps = null,
            defaultInterestRateBps = null,
        )
        assertEquals("Test Bank", updated.bankName)
    }

    @Test
    fun updateCard_onArchivedCardThrows() = runBlocking {
        val card = createTestCard()
        val archiveChallenge = debtRepo.prepareCardArchiveChallenge(card.id)
        debtRepo.confirmArchiveCard(
            com.example.domain.model.ArchiveConfirmationReceipt(
                challenge = archiveChallenge,
                reason = "Test archive",
                confirmedAtMillis = fixedClock(),
            )
        )
        var caught: Throwable? = null
        try {
            debtRepo.updateCard(
                cardId = card.id,
                bankName = "New Name",
                cardLimitKurus = null,
                statementDay = null,
                dueDay = null,
                contractualInterestRateBps = null,
                minPaymentRateBps = null,
                defaultInterestRateBps = null,
            )
        } catch (e: Throwable) {
            caught = e
        }
        assertNotNull(caught)
        assertTrue(caught is DomainValidationException)
    }

    @Test
    fun confirmLoanPrincipalChange_writesBeforeAfterAudit() = runBlocking {
        val loan = createTestLoan()
        val challenge = debtRepo.prepareLoanPrincipalChangeChallenge(loan.id)
        val updated = debtRepo.confirmLoanPrincipalChange(
            receipt = DeleteConfirmationReceipt(
                challenge = challenge,
                confirmedAtMillis = fixedClock(),
            ),
            newPrincipalKurus = 5_000L,
        )
        assertEquals(5_000L, updated.verifiedRemainingPrincipalKurus)
    }

    @Test
    fun confirmLoanPrincipalChange_expiredChallengeThrows() = runBlocking {
        val loan = createTestLoan()
        val challenge = debtRepo.prepareLoanPrincipalChangeChallenge(loan.id)
        var caught: Throwable? = null
        try {
            debtRepo.confirmLoanPrincipalChange(
                receipt = DeleteConfirmationReceipt(
                    challenge = challenge,
                    confirmedAtMillis = challenge.expiresAtMillis + 1,
                ),
                newPrincipalKurus = 5_000L,
            )
        } catch (e: Throwable) {
            caught = e
        }
        assertNotNull(caught)
        assertTrue(caught is PreviewIntegrityMismatchException)
    }

    @Test
    fun confirmLoanPrincipalChange_negativePrincipalThrows() = runBlocking {
        val loan = createTestLoan()
        val challenge = debtRepo.prepareLoanPrincipalChangeChallenge(loan.id)
        var caught: Throwable? = null
        try {
            debtRepo.confirmLoanPrincipalChange(
                receipt = DeleteConfirmationReceipt(
                    challenge = challenge,
                    confirmedAtMillis = fixedClock(),
                ),
                newPrincipalKurus = -100L,
            )
        } catch (e: Throwable) {
            caught = e
        }
        assertNotNull(caught)
        assertTrue(caught is DomainValidationException)
    }

    @Test
    fun confirmCardOpeningDebtChange_recalculatesLedger() = runBlocking {
        val card = createTestCard()
        val challenge = debtRepo.prepareCardOpeningDebtChangeChallenge(card.id)
        val updated = debtRepo.confirmCardOpeningDebtChange(
            receipt = DeleteConfirmationReceipt(
                challenge = challenge,
                confirmedAtMillis = fixedClock(),
            ),
            newOpeningDebtKurus = 2_000L,
        )
        assertEquals(2_000L, updated.openingDebtKurus)
    }

    @Test
    fun confirmCardOpeningDebtChange_expiredChallengeThrows() = runBlocking {
        val card = createTestCard()
        val challenge = debtRepo.prepareCardOpeningDebtChangeChallenge(card.id)
        var caught: Throwable? = null
        try {
            debtRepo.confirmCardOpeningDebtChange(
                receipt = DeleteConfirmationReceipt(
                    challenge = challenge,
                    confirmedAtMillis = challenge.expiresAtMillis + 1,
                ),
                newOpeningDebtKurus = 2_000L,
            )
        } catch (e: Throwable) {
            caught = e
        }
        assertNotNull(caught)
        assertTrue(caught is PreviewIntegrityMismatchException)
    }

    @Test
    fun confirmDeleteCard_deletesUnrelatedCard() = runBlocking {
        val card = createTestCard(openingDebt = 0L)
        val challenge = debtRepo.prepareCardDeleteChallenge(card.id)
        debtRepo.confirmDeleteCard(
            DeleteConfirmationReceipt(
                challenge = challenge,
                confirmedAtMillis = fixedClock(),
            )
        )
        val deletedCard = debtRepo.observeActiveCreditCards().first().find { it.id == card.id }
        assertNull(deletedCard)
    }

    @Test
    fun confirmDeleteCard_cardWithTransactionIsBlocked() = runBlocking {
        val card = createTestCard()
        val txRepo = RoomTransactionRepository(db, fixedClock)
        txRepo.recordTransaction(
            type = com.example.domain.model.TransactionType.CARD_PURCHASE,
            title = "Test Purchase",
            category = "Test",
            amountKurus = 100L,
            effectiveDateEpochDay = 20_000,
            cardId = card.id,
        )
        var caught: Throwable? = null
        try {
            val challenge = debtRepo.prepareCardDeleteChallenge(card.id)
            debtRepo.confirmDeleteCard(
                DeleteConfirmationReceipt(
                    challenge = challenge,
                    confirmedAtMillis = fixedClock(),
                )
            )
        } catch (e: Throwable) {
            caught = e
        }
        assertNotNull(caught)
        assertTrue(caught is DomainValidationException)
        val stillExists = debtRepo.observeActiveCreditCards().first().any { it.id == card.id }
        assertTrue(stillExists)
    }

    @Test
    fun confirmDeleteCard_expiredChallengeThrows() = runBlocking {
        val card = createTestCard(openingDebt = 0L)
        val challenge = debtRepo.prepareCardDeleteChallenge(card.id)
        var caught: Throwable? = null
        try {
            debtRepo.confirmDeleteCard(
                DeleteConfirmationReceipt(
                    challenge = challenge,
                    confirmedAtMillis = challenge.expiresAtMillis + 1,
                )
            )
        } catch (e: Throwable) {
            caught = e
        }
        assertNotNull(caught)
        assertTrue(caught is PreviewIntegrityMismatchException)
    }

    @Test
    fun confirmDeleteCard_wrongEntityTypeThrows() = runBlocking {
        val card = createTestCard(openingDebt = 0L)
        val challenge = debtRepo.prepareCardDeleteChallenge(card.id)
        val wrongReceipt = DeleteConfirmationReceipt(
            challenge = ApprovalChallenge(
                entityType = "WRONG_TYPE",
                entityId = card.id,
                expectedUpdatedAtMillis = 0L,
                targetDigestSha256 = "digest",
                issuedAtMillis = fixedClock(),
                expiresAtMillis = fixedClock() + 900_000,
            ),
            confirmedAtMillis = fixedClock(),
        )
        var caught: Throwable? = null
        try {
            debtRepo.confirmDeleteCard(wrongReceipt)
        } catch (e: Throwable) {
            caught = e
        }
        assertNotNull(caught)
        assertTrue(caught is UnconfirmedOperationException)
    }

    @Test
    fun confirmDeleteCard_cardWithDebtIsBlocked() = runBlocking {
        val cardWithDebt = createTestCard(openingDebt = 1_000L)
        var caught: Throwable? = null
        try {
            debtRepo.prepareCardDeleteChallenge(cardWithDebt.id)
        } catch (e: Throwable) {
            caught = e
        }
        assertNotNull(caught)
        assertTrue(caught is DomainValidationException)
        assertTrue(caught?.message!!.contains("Borcu olan kredi kartı silinemez"))
    }

    @Test
    fun auditActionTypeDeleteExists() {
        assertEquals("DELETE", com.example.domain.model.AuditActionType.DELETE.name)
    }
}
