package com.example.domain.repository

import com.example.core.rates.TaxParameters
import com.example.domain.ledger.AuditChainVerificationResult
import com.example.domain.model.Account
import com.example.domain.model.AccountType
import com.example.domain.model.AllocationPrecision
import com.example.domain.model.ApprovalChallenge
import com.example.domain.model.ArchiveConfirmationReceipt
import com.example.domain.model.AuditLogEntry
import com.example.domain.model.CardInstallment
import com.example.domain.model.CardPaymentAllocation
import com.example.domain.model.CreditCard
import com.example.domain.model.CreditCardStatement
import com.example.domain.model.DataPrecision
import com.example.domain.model.DeleteConfirmationReceipt
import com.example.domain.model.EstimatedPaymentBreakdown
import com.example.domain.model.ExactPaymentBreakdown
import com.example.domain.model.ImportBatch
import com.example.domain.model.ImportConfirmationReceipt
import com.example.domain.model.ImportPreview
import com.example.domain.model.Loan
import com.example.domain.model.LoanCategory
import com.example.domain.model.LoanInstallment
import com.example.domain.model.RecurringRule
import com.example.domain.model.Transaction
import com.example.domain.model.TransactionSource
import com.example.domain.model.TransactionType
import kotlinx.coroutines.flow.Flow

interface AccountRepository {
    fun observeActiveAccounts(): Flow<List<Account>>
    suspend fun getAccountById(accountId: Long): Account?
    suspend fun createAccount(
        name: String,
        accountType: AccountType,
        openingBalanceKurus: Long,
        openingBalanceDateEpochDay: Long,
        isPrimary: Boolean = false,
    ): Account

    suspend fun updateAccount(
        accountId: Long,
        name: String,
        accountType: AccountType,
        isPrimary: Boolean,
    ): Account

    suspend fun prepareDeleteAccountChallenge(accountId: Long): ApprovalChallenge
    suspend fun confirmDeleteAccount(receipt: DeleteConfirmationReceipt)

    suspend fun prepareArchiveChallenge(accountId: Long): ApprovalChallenge
    suspend fun confirmArchiveAccount(receipt: ArchiveConfirmationReceipt)

    suspend fun updateAccount(
        accountId: Long,
        name: String,
        accountType: AccountType,
        isPrimary: Boolean,
    ): Account

    suspend fun prepareDeleteAccountChallenge(accountId: Long): ApprovalChallenge
    suspend fun confirmDeleteAccount(receipt: DeleteConfirmationReceipt)
}

interface TransactionRepository {
    fun observeActiveTransactions(): Flow<List<Transaction>>
    fun observeAllTransactionsChronological(): Flow<List<Transaction>>
    fun observeAllocationsForCard(cardId: Long): Flow<List<CardPaymentAllocation>>

    suspend fun recordTransaction(
        type: TransactionType,
        title: String,
        category: String,
        amountKurus: Long,
        effectiveDateEpochDay: Long,
        accountId: Long? = null,
        cardId: Long? = null,
        loanId: Long? = null,
        installmentIdToMarkPaid: Long? = null,
        breakdownPrecision: DataPrecision = DataPrecision.NONE,
        exactBreakdown: ExactPaymentBreakdown? = null,
        estimatedBreakdown: EstimatedPaymentBreakdown? = null,
        initialStatementAllocations: List<StatementAllocationRequest> = emptyList(),
        source: TransactionSource = TransactionSource.MANUAL,
        note: String? = null,
    ): Transaction

    suspend fun allocateCardPaymentToStatement(
        paymentTransactionId: Long,
        statementId: Long,
        allocatedAmountKurus: Long,
        precision: AllocationPrecision = AllocationPrecision.VERIFIED_EXACT,
    ): CardPaymentAllocation

    suspend fun verifyLoanPaymentBreakdown(
        transactionId: Long,
        exactBreakdown: ExactPaymentBreakdown,
    ): Transaction

    suspend fun prepareArchiveChallenge(transactionId: Long): ApprovalChallenge
    suspend fun confirmArchiveTransaction(receipt: ArchiveConfirmationReceipt)
}

data class StatementAllocationRequest(
    val statementId: Long?,
    val allocatedAmountKurus: Long,
    val precision: AllocationPrecision,
)

interface DebtRepository {
    fun observeActiveLoans(): Flow<List<Loan>>
    fun observeInstallmentsForLoan(loanId: Long): Flow<List<LoanInstallment>>
    fun observeActiveCreditCards(): Flow<List<CreditCard>>
    fun observeStatementsForCard(cardId: Long): Flow<List<CreditCardStatement>>
    fun observeCardInstallments(cardId: Long): Flow<List<CardInstallment>>

    suspend fun createLoan(
        name: String,
        loanCategory: LoanCategory? = null,
        openingVerifiedPrincipalKurus: Long? = null,
        openingPrincipalDateEpochDay: Long? = null,
        monthlyInstallmentKurus: Long,
        reportedClosureAmountKurus: Long? = null,
        closureQuoteDateEpochDay: Long? = null,
        monthlyInterestRateBps: Int? = null,
        taxParameters: TaxParameters = TaxParameters(),
        earlyClosureFeeOrDiscountBps: Int? = null,
        paymentDayOfMonth: Int? = null,
        plannedInstallmentYearMonths: List<String>,
    ): Loan

    suspend fun setLoanInstallmentExactBreakdown(
        installmentId: Long,
        exactBreakdown: ExactPaymentBreakdown,
    ): LoanInstallment

    suspend fun setLoanInstallmentEstimatedBreakdown(
        installmentId: Long,
        estimatedBreakdown: EstimatedPaymentBreakdown,
    ): LoanInstallment

    suspend fun createCreditCard(
        bankName: String,
        cardLimitKurus: Long,
        openingDebtKurus: Long,
        openingDebtDateEpochDay: Long,
        availableLimitKurus: Long,
        estimatedLimitGapKurus: Long? = null,
        verifiedPendingAuthorizationKurus: Long? = null,
        taxParameters: TaxParameters = TaxParameters(),
        minPaymentRateBps: Int? = null,
        contractualInterestRateBps: Int? = null,
        defaultInterestRateBps: Int? = null,
        statementDay: Int? = null,
        dueDay: Int? = null,
    ): CreditCard

    suspend fun createCreditCardStatement(
        cardId: Long,
        statementPeriodLabel: String? = null,
        statementDateEpochDay: Long? = null,
        dueDateEpochDay: Long? = null,
        statementTotalKurus: Long? = null,
        minimumPaymentKurus: Long? = null,
        openingRemainingDebtKurus: Long,
    ): CreditCardStatement

    suspend fun verifyCreditCardPendingHold(
        cardId: Long,
        verifiedPendingAuthorizationKurus: Long,
        note: String? = null,
    ): CreditCard

    suspend fun addCardInstallment(
        cardId: Long,
        description: String,
        totalAmountKurus: Long,
        monthlyAmountKurus: Long,
        totalInstallments: Int,
        remainingInstallments: Int,
        startYearMonth: String,
    ): CardInstallment

    fun observeActiveRecurringRules(): Flow<List<RecurringRule>>

    suspend fun createRecurringRule(
        title: String,
        type: TransactionType,
        category: String,
        amountKurus: Long,
        dayOfMonth: Int,
        accountId: Long? = null,
        cardId: Long? = null,
    ): RecurringRule

    fun observeLoanHasTransactions(loanId: Long): Flow<Boolean>
    suspend fun prepareLoanDeleteChallenge(loanId: Long): ApprovalChallenge
    suspend fun confirmDeleteLoan(receipt: DeleteConfirmationReceipt)

    suspend fun prepareLoanArchiveChallenge(loanId: Long): ApprovalChallenge
    suspend fun confirmArchiveLoan(receipt: ArchiveConfirmationReceipt)
    suspend fun prepareCardArchiveChallenge(cardId: Long): ApprovalChallenge
    suspend fun confirmArchiveCard(receipt: ArchiveConfirmationReceipt)

    suspend fun updateLoan(
        loanId: Long,
        name: String?,
        loanCategory: LoanCategory?,
        monthlyInstallmentKurus: Long?,
        remainingMonths: Int?,
        paymentDayOfMonth: Int?,
        monthlyInterestRateBps: Int?,
        taxParameters: TaxParameters?,
        earlyClosureFeeOrDiscountBps: Int?,
    ): Loan

    suspend fun prepareLoanPrincipalChangeChallenge(loanId: Long): ApprovalChallenge
    suspend fun confirmLoanPrincipalChange(
        receipt: DeleteConfirmationReceipt,
        newPrincipalKurus: Long,
    ): Loan

    suspend fun updateCard(
        cardId: Long,
        bankName: String?,
        cardLimitKurus: Long?,
        statementDay: Int?,
        dueDay: Int?,
        contractualInterestRateBps: Int?,
        minPaymentRateBps: Int?,
        defaultInterestRateBps: Int?,
        kkdfRateBps: Int? = null,
        bsmvRateBps: Int? = null,
    ): CreditCard

    suspend fun prepareCardOpeningDebtChangeChallenge(cardId: Long): ApprovalChallenge
    suspend fun confirmCardOpeningDebtChange(
        receipt: DeleteConfirmationReceipt,
        newOpeningDebtKurus: Long,
    ): CreditCard

    suspend fun prepareCardDeleteChallenge(cardId: Long): ApprovalChallenge
    suspend fun confirmDeleteCard(receipt: DeleteConfirmationReceipt)
}

interface SpreadsheetImportRepository {
    suspend fun prepareCsvImportPreview(
        fileName: String,
        csvContent: String,
        referenceDateEpochDay: Long,
    ): ImportPreview

    suspend fun commitImportPreview(
        preview: ImportPreview,
        receipt: ImportConfirmationReceipt,
    ): ImportBatch
}

interface AuditLogRepository {
    fun observeAuditLogs(): Flow<List<AuditLogEntry>>
    suspend fun getAllLogsAscending(): List<AuditLogEntry>
    suspend fun verifyAuditChainIntegrity(): AuditChainVerificationResult
}
