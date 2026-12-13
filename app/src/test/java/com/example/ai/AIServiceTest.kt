package com.example.ai

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiQuotaManager
import com.example.core.rates.TaxParameters
import com.example.domain.model.*
import com.example.domain.repository.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AIServiceTest {

    private lateinit var context: Context
    private lateinit var quotaManager: AiQuotaManager
    private lateinit var accountRepo: AccountRepository
    private lateinit var debtRepo: DebtRepository
    private lateinit var transactionRepo: TransactionRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        quotaManager = AiQuotaManager(context, limit = 2)

        accountRepo = object : AccountRepository {
            override fun observeActiveAccounts(): Flow<List<Account>> = flowOf(emptyList())
            override suspend fun getAccountById(accountId: Long): Account? = null
            override suspend fun createAccount(
                name: String,
                accountType: AccountType,
                openingBalanceKurus: Long,
                openingBalanceDateEpochDay: Long,
                isPrimary: Boolean
            ) = TODO()
            override suspend fun updateAccount(
                accountId: Long,
                name: String,
                accountType: AccountType,
                isPrimary: Boolean
            ) = TODO()
            override suspend fun prepareDeleteAccountChallenge(accountId: Long) = TODO()
            override suspend fun confirmDeleteAccount(receipt: DeleteConfirmationReceipt) = TODO()
            override suspend fun prepareArchiveChallenge(accountId: Long) = TODO()
            override suspend fun confirmArchiveAccount(receipt: ArchiveConfirmationReceipt) = TODO()
        }

        debtRepo = object : DebtRepository {
            override fun observeActiveLoans(): Flow<List<Loan>> = flowOf(emptyList())
            override fun observeInstallmentsForLoan(loanId: Long): Flow<List<LoanInstallment>> = flowOf(emptyList())
            override fun observeActiveCreditCards(): Flow<List<CreditCard>> = flowOf(emptyList())
            override fun observeStatementsForCard(cardId: Long): Flow<List<CreditCardStatement>> = flowOf(emptyList())
            override fun observeCardInstallments(cardId: Long): Flow<List<CardInstallment>> = flowOf(emptyList())
            override suspend fun createLoan(
                name: String,
                loanCategory: LoanCategory?,
                openingVerifiedPrincipalKurus: Long?,
                openingPrincipalDateEpochDay: Long?,
                monthlyInstallmentKurus: Long,
                reportedClosureAmountKurus: Long?,
                closureQuoteDateEpochDay: Long?,
                monthlyInterestRateBps: Int?,
                taxParameters: TaxParameters,
                earlyClosureFeeOrDiscountBps: Int?,
                paymentDayOfMonth: Int?,
                plannedInstallmentYearMonths: List<String>
            ) = TODO()
            override suspend fun setLoanInstallmentExactBreakdown(
                installmentId: Long,
                exactBreakdown: ExactPaymentBreakdown
            ) = TODO()
            override suspend fun setLoanInstallmentEstimatedBreakdown(
                installmentId: Long,
                estimatedBreakdown: EstimatedPaymentBreakdown
            ) = TODO()
            override suspend fun createCreditCard(
                bankName: String,
                cardLimitKurus: Long,
                openingDebtKurus: Long,
                openingDebtDateEpochDay: Long,
                availableLimitKurus: Long,
                estimatedLimitGapKurus: Long?,
                verifiedPendingAuthorizationKurus: Long?,
                taxParameters: TaxParameters,
                minPaymentRateBps: Int?,
                contractualInterestRateBps: Int?,
                defaultInterestRateBps: Int?,
                statementDay: Int?,
                dueDay: Int?
            ) = TODO()
            override suspend fun createCreditCardStatement(
                cardId: Long,
                statementPeriodLabel: String?,
                statementDateEpochDay: Long?,
                dueDateEpochDay: Long?,
                statementTotalKurus: Long?,
                minimumPaymentKurus: Long?,
                openingRemainingDebtKurus: Long
            ) = TODO()
            override suspend fun verifyCreditCardPendingHold(
                cardId: Long,
                verifiedPendingAuthorizationKurus: Long,
                note: String?
            ) = TODO()
            override suspend fun addCardInstallment(
                cardId: Long,
                description: String,
                totalAmountKurus: Long,
                monthlyAmountKurus: Long,
                totalInstallments: Int,
                remainingInstallments: Int,
                startYearMonth: String
            ) = TODO()
            override fun observeActiveRecurringRules(): Flow<List<RecurringRule>> = flowOf(emptyList())
            override suspend fun createRecurringRule(
                title: String,
                type: TransactionType,
                category: String,
                amountKurus: Long,
                dayOfMonth: Int,
                accountId: Long?,
                cardId: Long?
            ) = TODO()
            override fun observeLoanHasTransactions(loanId: Long): Flow<Boolean> = flowOf(false)
            override suspend fun prepareLoanDeleteChallenge(loanId: Long) = TODO()
            override suspend fun confirmDeleteLoan(receipt: DeleteConfirmationReceipt) = TODO()
            override suspend fun prepareLoanArchiveChallenge(loanId: Long) = TODO()
            override suspend fun confirmArchiveLoan(receipt: ArchiveConfirmationReceipt) = TODO()
            override suspend fun prepareCardArchiveChallenge(cardId: Long) = TODO()
            override suspend fun confirmArchiveCard(receipt: ArchiveConfirmationReceipt) = TODO()
            override suspend fun updateLoan(
                loanId: Long,
                name: String?,
                loanCategory: LoanCategory?,
                monthlyInstallmentKurus: Long?,
                remainingMonths: Int?,
                paymentDayOfMonth: Int?,
                monthlyInterestRateBps: Int?,
                taxParameters: TaxParameters?,
                earlyClosureFeeOrDiscountBps: Int?
            ) = TODO()
            override suspend fun prepareLoanPrincipalChangeChallenge(loanId: Long) = TODO()
            override suspend fun confirmLoanPrincipalChange(
                receipt: DeleteConfirmationReceipt,
                newPrincipalKurus: Long
            ) = TODO()
            override suspend fun updateCard(
                cardId: Long,
                bankName: String?,
                cardLimitKurus: Long?,
                statementDay: Int?,
                dueDay: Int?,
                contractualInterestRateBps: Int?,
                minPaymentRateBps: Int?,
                defaultInterestRateBps: Int?,
                kkdfRateBps: Int?,
                bsmvRateBps: Int?
            ) = TODO()
            override suspend fun prepareCardOpeningDebtChangeChallenge(cardId: Long) = TODO()
            override suspend fun confirmCardOpeningDebtChange(
                receipt: DeleteConfirmationReceipt,
                newOpeningDebtKurus: Long
            ) = TODO()
            override suspend fun prepareCardDeleteChallenge(cardId: Long) = TODO()
            override suspend fun confirmDeleteCard(receipt: DeleteConfirmationReceipt) = TODO()
        }

        transactionRepo = object : TransactionRepository {
            override fun observeActiveTransactions(): Flow<List<Transaction>> = flowOf(emptyList())
            override fun observeAllTransactionsChronological(): Flow<List<Transaction>> = flowOf(emptyList())
            override fun observeAllocationsForCard(cardId: Long): Flow<List<CardPaymentAllocation>> = flowOf(emptyList())
            override suspend fun recordTransaction(
                type: TransactionType,
                title: String,
                category: String,
                amountKurus: Long,
                effectiveDateEpochDay: Long,
                accountId: Long?,
                cardId: Long?,
                loanId: Long?,
                installmentIdToMarkPaid: Long?,
                breakdownPrecision: DataPrecision,
                exactBreakdown: ExactPaymentBreakdown?,
                estimatedBreakdown: EstimatedPaymentBreakdown?,
                initialStatementAllocations: List<StatementAllocationRequest>,
                source: TransactionSource,
                note: String?
            ) = TODO()
            override suspend fun allocateCardPaymentToStatement(
                paymentTransactionId: Long,
                statementId: Long,
                allocatedAmountKurus: Long,
                precision: AllocationPrecision
            ) = TODO()
            override suspend fun verifyLoanPaymentBreakdown(
                transactionId: Long,
                exactBreakdown: ExactPaymentBreakdown
            ) = TODO()
            override suspend fun prepareArchiveChallenge(transactionId: Long) = TODO()
            override suspend fun confirmArchiveTransaction(receipt: ArchiveConfirmationReceipt) = TODO()
        }
    }

    @Test
    fun `empty prompt returns error`() = runBlocking {
        val aiService = AIService(accountRepo, debtRepo, transactionRepo, quotaManager)
        val result = aiService.analyzeFinancialOverview("   ")
        assertTrue(result is AIService.AIResult.Error)
        assertEquals("Analiz isteği boş olamaz.", (result as AIService.AIResult.Error).message)
    }

    @Test
    fun `quota exceeded returns controlled QuotaExceeded result`() = runBlocking {
        val strictQuotaManager = AiQuotaManager(context, limit = 1)
        strictQuotaManager.tryAcquireRequest()
        val aiService = AIService(accountRepo, debtRepo, transactionRepo, strictQuotaManager)
        val result = aiService.analyzeFinancialOverview("Finansal durumumu analiz et")
        assertTrue(result is AIService.AIResult.QuotaExceeded)
    }
}
