package com.example.domain.model

import java.util.UUID

import com.example.core.rates.TaxParameters

data class Account(
    val id: Long = 0L,
    val syncId: String,
    val name: String,
    val accountType: AccountType,
    val openingBalanceKurus: Long,
    val openingBalanceDateEpochDay: Long,
    val currentBalanceKurus: Long,
    val isPrimary: Boolean,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
    val archiveReason: String? = null,
)

data class Loan(
    val id: Long = 0L,
    val syncId: String,
    val name: String,
    val loanCategory: LoanCategory? = null,
    val status: LoanStatus = LoanStatus.ACTIVE,
    val originalPrincipalKurus: Long? = null,
    val openingVerifiedPrincipalKurus: Long? = null,
    val openingPrincipalDateEpochDay: Long? = null,
    val verifiedRemainingPrincipalKurus: Long? = null,
    val principalBalanceStatus: LoanPrincipalStatus = LoanPrincipalStatus.UNAVAILABLE,
    val estimatedRemainingPrincipalKurus: Long? = null,
    val monthlyInstallmentKurus: Long,
    val totalScheduledRemainingKurus: Long,
    val reportedClosureAmountKurus: Long? = null,
    val closureQuoteDateEpochDay: Long? = null,
    val accruedDailyInterestKurus: Long? = null,
    val monthlyInterestRateBps: Int? = null,
    val taxParameters: TaxParameters = TaxParameters(),
    val earlyClosureFeeOrDiscountBps: Int? = null,
    val remainingMonths: Int,
    val paymentDayOfMonth: Int? = null,
    val importBatchId: Long? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
    val archiveReason: String? = null,
    val allowsPartialPrepayment: Boolean? = null,
    val earlyClosureContractVerified: Boolean = false,
    val isClosureQuoteVerified: Boolean = false,
    val closureQuoteVerifiedAtMillis: Long? = null,
    val closureQuoteSource: BankDataSourceType? = null,
    val dayCountConvention: DayCountConvention? = null,
    val monthlyToDailyRateMethod: MonthlyToDailyRateMethod? = null,
    val rateConventionSource: BankDataSourceType? = null,
)

data class LoanInstallment(
    val id: Long = 0L,
    val loanId: Long,
    val yearMonth: String,
    val installmentAmountKurus: Long,
    val breakdownPrecision: DataPrecision = DataPrecision.NONE,
    val exactBreakdown: ExactPaymentBreakdown? = null,
    val estimatedBreakdown: EstimatedPaymentBreakdown? = null,
    val status: InstallmentStatus = InstallmentStatus.PLANNED,
    val paidTransactionId: Long? = null,
    val importBatchId: Long? = null,
    val updatedAtMillis: Long,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
    val dueDateEpochDay: Long? = null,
) {
    init {
        when (breakdownPrecision) {
            DataPrecision.VERIFIED_EXACT -> {
                val exact = requireNotNull(exactBreakdown) {
                    "VERIFIED_EXACT taksit kesin bilesen icermelidir."
                }
                exact.validateTotalEquals(installmentAmountKurus)
            }
            DataPrecision.NONE -> {
                require(exactBreakdown == null && estimatedBreakdown == null) {
                    "NONE hassasiyetindeki taksitte kesin veya tahmini bilesen olamaz."
                }
            }
            DataPrecision.ESTIMATED -> {
                require(exactBreakdown == null) {
                    "ESTIMATED taksit kesin bilesen alanlarini dolduramaz."
                }
            }
        }
    }
}

data class CreditCard(
    val id: Long = 0L,
    val syncId: String,
    val bankName: String,
    val cardLimitKurus: Long,
    val openingDebtKurus: Long,
    val openingDebtDateEpochDay: Long,
    val totalDebtKurus: Long,
    val availableLimitKurus: Long,
    val estimatedLimitGapKurus: Long? = null,
    val verifiedPendingAuthorizationKurus: Long? = null,
    val pendingAuthorizationPrecision: DataPrecision = DataPrecision.NONE,
    val pendingAuthorizationNote: String? = null,
    val minPaymentRateBps: Int? = null,
    val contractualInterestRateBps: Int? = null,
    val defaultInterestRateBps: Int? = null,
    val taxParameters: TaxParameters = TaxParameters(),
    val statementDay: Int? = null,
    val dueDay: Int? = null,
    val importBatchId: Long? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
    val archiveReason: String? = null,
    val totalDebtIncludesUnbilledInstallments: Boolean? = null,
    val unbilledInstallmentDebtKurus: Long? = null,
    val dayCountConvention: DayCountConvention? = null,
    val monthlyToDailyRateMethod: MonthlyToDailyRateMethod? = null,
    val rateConventionSource: BankDataSourceType? = null,
)

data class CreditCardStatement(
    val id: Long = 0L,
    val syncId: String,
    val cardId: Long,
    val statementPeriodLabel: String? = null,
    val statementDateEpochDay: Long? = null,
    val dueDateEpochDay: Long? = null,
    val statementTotalKurus: Long? = null,
    val minimumPaymentKurus: Long? = null,
    val openingRemainingDebtKurus: Long,
    val verifiedRemainingDebtKurus: Long?,
    val estimatedRemainingDebtKurus: Long? = null,
    val reconciliationStatus: StatementReconciliationStatus,
    val importBatchId: Long? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
)

data class CardPaymentAllocation(
    val id: Long = 0L,
    val paymentTransactionId: Long,
    val cardId: Long,
    val statementId: Long? = null,
    val allocatedAmountKurus: Long,
    val allocationPrecision: AllocationPrecision,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
) {
    init {
        require(allocatedAmountKurus > 0L) { "Tahsisat tutari sifirdan buyuk olmalidir." }
        if (allocationPrecision == AllocationPrecision.VERIFIED_EXACT) {
            require(statementId != null) { "VERIFIED_EXACT tahsisatta hedef ekstre zorunludur." }
        }
    }
}

data class CardInstallment(
    val id: Long = 0L,
    val syncId: String,
    val cardId: Long,
    val description: String,
    val totalAmountKurus: Long,
    val monthlyAmountKurus: Long,
    val totalInstallments: Int,
    val remainingInstallments: Int,
    val startYearMonth: String,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
)

data class Transaction(
    val id: Long = 0L,
    val syncId: String,
    val accountId: Long? = null,
    val cardId: Long? = null,
    val loanId: Long? = null,
    val recurringRuleId: Long? = null,
    val importBatchId: Long? = null,
    val type: TransactionType,
    val category: String,
    val title: String,
    val amountKurus: Long,
    val breakdownPrecision: DataPrecision = DataPrecision.NONE,
    val exactBreakdown: ExactPaymentBreakdown? = null,
    val estimatedBreakdown: EstimatedPaymentBreakdown? = null,
    val effectiveDateEpochDay: Long,
    val recordedAtMillis: Long,
    val accountBalanceAfterKurus: Long? = null,
    val liabilityBalanceAfterKurus: Long? = null,
    val source: TransactionSource = TransactionSource.MANUAL,
    val rowSignature: String? = null,
    val note: String? = null,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
    val archiveReason: String? = null,
) {
    val accountingEffect: TransactionAccountingEffect
        get() = when (type) {
            TransactionType.INCOME -> TransactionAccountingEffect.Income(amountKurus)
            TransactionType.CASH_EXPENSE -> TransactionAccountingEffect.CashExpense(amountKurus)
            TransactionType.CARD_PURCHASE -> TransactionAccountingEffect.CardPurchase(amountKurus)
            TransactionType.CARD_PAYMENT -> TransactionAccountingEffect.CardPaymentTransfer(amountKurus)
            TransactionType.LOAN_PAYMENT -> {
                val breakdown = if (breakdownPrecision == DataPrecision.VERIFIED_EXACT && exactBreakdown != null) {
                    LoanPaymentAccountingBreakdown.Verified(
                        totalCashOutflowKurus = amountKurus,
                        principalReductionKurus = exactBreakdown.principalKurus,
                        financingExpenseKurus = exactBreakdown.financingCostKurus,
                        interestKurus = exactBreakdown.interestKurus,
                        kkdfKurus = exactBreakdown.kkdfKurus,
                        bsmvKurus = exactBreakdown.bsmvKurus,
                    )
                } else {
                    LoanPaymentAccountingBreakdown.UnclassifiedPendingBreakdown(
                        totalCashOutflowKurus = amountKurus,
                        precision = breakdownPrecision,
                        estimatedPrincipalKurus = estimatedBreakdown?.principalKurus,
                        estimatedFinancingExpenseKurus = estimatedBreakdown?.financingCostKurus,
                    )
                }
                TransactionAccountingEffect.LoanPayment(breakdown)
            }
        }
}

data class RecurringRule(
    val id: Long = 0L,
    val syncId: String,
    val accountId: Long? = null,
    val cardId: Long? = null,
    val title: String,
    val type: TransactionType,
    val category: String,
    val amountKurus: Long,
    val dayOfMonth: Int,
    val isActive: Boolean = true,
    val lastGeneratedYearMonth: String? = null,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
    val frequency: RecurringFrequency = RecurringFrequency.MONTHLY,
    val startYearMonth: String? = null,
    val endYearMonth: String? = null,
)

data class ImportBatch(
    val id: Long = 0L,
    val previewId: String,
    val fileName: String,
    val fileFormat: SpreadsheetFormat,
    val delimiter: String? = null,
    val payloadDigestSha256: String,
    val canonicalPreviewJson: String,
    val templateLayoutJson: String,
    val status: ImportBatchStatus,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
    val committedAtMillis: Long? = null,
    val committedDigestSha256: String? = null,
    val insertedCount: Int = 0,
    val updatedCount: Int = 0,
    val skippedCount: Int = 0,
)

data class AuditLogEntry(
    val id: Long = 0L,
    val entityType: String,
    val entityId: Long,
    val actionType: AuditActionType,
    val summary: String,
    val beforeSnapshotJson: String? = null,
    val afterSnapshotJson: String? = null,
    val approvalDigestSha256: String? = null,
    val previousEntrySha256: String? = null,
    val entrySha256: String,
    val createdAtMillis: Long,
)

data class ImportPreviewInstallment(
    val yearMonth: String,
    val amountKurus: Long,
)

data class ImportPreviewLoan(
    val name: String,
    val monthlyInstallmentKurus: Long,
    val reportedClosureAmountKurus: Long?,
    val installments: List<ImportPreviewInstallment>,
)

data class ImportPreviewCreditCard(
    val bankName: String,
    val cardLimitKurus: Long,
    val availableLimitKurus: Long,
    val remainingStatementDebtKurus: Long,
    val totalDebtKurus: Long,
    val estimatedLimitGapKurus: Long?,
)

data class ImportPreviewDiffSummary(
    val newLoansCount: Int,
    val updatedLoansCount: Int,
    val newInstallmentsCount: Int,
    val newCardsCount: Int,
    val updatedCardsCount: Int,
    val newStatementsCount: Int,
    val warnings: List<String>,
)

data class ImportPreview(
    val previewId: String,
    val fileName: String,
    val fileFormat: SpreadsheetFormat,
    val delimiter: String?,
    val referenceDateEpochDay: Long,
    val loans: List<ImportPreviewLoan>,
    val creditCards: List<ImportPreviewCreditCard>,
    val emptyScheduleYearMonths: List<String>,
    val diffSummary: ImportPreviewDiffSummary,
    val canonicalPayloadJson: String,
    val payloadDigestSha256: String,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
)

data class ImportConfirmationReceipt(
    val previewId: String,
    val confirmedDigestSha256: String,
    val confirmedAtMillis: Long,
)

data class ApprovalChallenge(
    val entityType: String,
    val entityId: Long,
    val expectedUpdatedAtMillis: Long,
    val targetDigestSha256: String,
    val issuedAtMillis: Long,
    val expiresAtMillis: Long,
    val nonce: String = UUID.randomUUID().toString(),
)

data class ArchiveConfirmationReceipt(
    val challenge: ApprovalChallenge,
    val reason: String,
    val confirmedAtMillis: Long,
)

data class DeleteConfirmationReceipt(
    val challenge: ApprovalChallenge,
    val confirmedAtMillis: Long,
)
