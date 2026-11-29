package com.example.data.local.mapper

import com.example.core.rates.TaxParameters
import com.example.data.local.entity.AccountEntity
import com.example.data.local.entity.CardInstallmentEntity
import com.example.data.local.entity.CardPaymentAllocationEntity
import com.example.data.local.entity.CreditCardEntity
import com.example.data.local.entity.CreditCardStatementEntity
import com.example.data.local.entity.FinancialAuditLogEntity
import com.example.data.local.entity.ImportBatchEntity
import com.example.data.local.entity.LoanEntity
import com.example.data.local.entity.LoanInstallmentEntity
import com.example.data.local.entity.RecurringRuleEntity
import com.example.data.local.entity.TransactionEntity
import com.example.domain.model.Account
import com.example.domain.model.AuditLogEntry
import com.example.domain.model.CardInstallment
import com.example.domain.model.CardPaymentAllocation
import com.example.domain.model.CreditCard
import com.example.domain.model.CreditCardStatement
import com.example.domain.model.DataPrecision
import com.example.domain.model.EstimatedPaymentBreakdown
import com.example.domain.model.ExactPaymentBreakdown
import com.example.domain.model.ImportBatch
import com.example.domain.model.Loan
import com.example.domain.model.LoanInstallment
import com.example.domain.model.RecurringRule
import com.example.domain.model.Transaction

fun AccountEntity.toDomain(): Account = Account(
    id = id,
    syncId = syncId,
    name = name,
    accountType = accountType,
    openingBalanceKurus = openingBalanceKurus,
    openingBalanceDateEpochDay = openingBalanceDateEpochDay,
    currentBalanceKurus = currentBalanceKurus,
    isPrimary = isPrimary,
    createdAtMillis = createdAtMillis,
    updatedAtMillis = updatedAtMillis,
    isArchived = isArchived,
    archivedAtMillis = archivedAtMillis,
    archiveReason = archiveReason,
)

fun LoanEntity.toDomain(): Loan = Loan(
    id = id,
    syncId = syncId,
    name = name,
    loanCategory = loanCategory,
    status = status,
    originalPrincipalKurus = originalPrincipalKurus,
    openingVerifiedPrincipalKurus = openingVerifiedPrincipalKurus,
    openingPrincipalDateEpochDay = openingPrincipalDateEpochDay,
    verifiedRemainingPrincipalKurus = verifiedRemainingPrincipalKurus,
    principalBalanceStatus = principalBalanceStatus,
    estimatedRemainingPrincipalKurus = estimatedRemainingPrincipalKurus,
    monthlyInstallmentKurus = monthlyInstallmentKurus,
    totalScheduledRemainingKurus = totalScheduledRemainingKurus,
    reportedClosureAmountKurus = reportedClosureAmountKurus,
    closureQuoteDateEpochDay = closureQuoteDateEpochDay,
    accruedDailyInterestKurus = accruedDailyInterestKurus,
    monthlyInterestRateBps = monthlyInterestRateBps,
    taxParameters = TaxParameters(kkdfRateBps = kkdfRateBps, bsmvRateBps = bsmvRateBps),
    earlyClosureFeeOrDiscountBps = earlyClosureFeeOrDiscountBps,
    remainingMonths = remainingMonths,
    paymentDayOfMonth = paymentDayOfMonth,
    importBatchId = importBatchId,
    createdAtMillis = createdAtMillis,
    updatedAtMillis = updatedAtMillis,
    isArchived = isArchived,
    archivedAtMillis = archivedAtMillis,
    archiveReason = archiveReason,
    allowsPartialPrepayment = allowsPartialPrepayment,
    earlyClosureContractVerified = earlyClosureContractVerified,
    isClosureQuoteVerified = isClosureQuoteVerified,
    closureQuoteVerifiedAtMillis = closureQuoteVerifiedAtMillis,
    closureQuoteSource = closureQuoteSource,
    dayCountConvention = dayCountConvention,
    monthlyToDailyRateMethod = monthlyToDailyRateMethod,
    rateConventionSource = rateConventionSource,
)

fun LoanInstallmentEntity.toDomain(): LoanInstallment {
    val exact = if (
        breakdownPrecision == DataPrecision.VERIFIED_EXACT &&
        exactPrincipalKurus != null &&
        exactInterestKurus != null &&
        exactKkdfKurus != null &&
        exactBsmvKurus != null
    ) {
        ExactPaymentBreakdown(
            principalKurus = exactPrincipalKurus,
            interestKurus = exactInterestKurus,
            kkdfKurus = exactKkdfKurus,
            bsmvKurus = exactBsmvKurus,
        )
    } else {
        null
    }

    val estimated = if (
        breakdownPrecision == DataPrecision.ESTIMATED &&
        (estimatedPrincipalKurus != null ||
            estimatedInterestKurus != null ||
            estimatedKkdfKurus != null ||
            estimatedBsmvKurus != null)
    ) {
        EstimatedPaymentBreakdown(
            principalKurus = estimatedPrincipalKurus,
            interestKurus = estimatedInterestKurus,
            kkdfKurus = estimatedKkdfKurus,
            bsmvKurus = estimatedBsmvKurus,
        )
    } else {
        null
    }

    return LoanInstallment(
        id = id,
        loanId = loanId,
        yearMonth = yearMonth,
        installmentAmountKurus = installmentAmountKurus,
        breakdownPrecision = breakdownPrecision,
        exactBreakdown = exact,
        estimatedBreakdown = estimated,
        status = status,
        paidTransactionId = paidTransactionId,
        importBatchId = importBatchId,
        updatedAtMillis = updatedAtMillis,
        isArchived = isArchived,
        archivedAtMillis = archivedAtMillis,
        dueDateEpochDay = dueDateEpochDay,
    )
}

fun CreditCardEntity.toDomain(): CreditCard = CreditCard(
    id = id,
    syncId = syncId,
    bankName = bankName,
    cardLimitKurus = cardLimitKurus,
    openingDebtKurus = openingDebtKurus,
    openingDebtDateEpochDay = openingDebtDateEpochDay,
    totalDebtKurus = totalDebtKurus,
    availableLimitKurus = availableLimitKurus,
    estimatedLimitGapKurus = estimatedLimitGapKurus,
    verifiedPendingAuthorizationKurus = verifiedPendingAuthorizationKurus,
    pendingAuthorizationPrecision = pendingAuthorizationPrecision,
    pendingAuthorizationNote = pendingAuthorizationNote,
    minPaymentRateBps = minPaymentRateBps,
    contractualInterestRateBps = contractualInterestRateBps,
    defaultInterestRateBps = defaultInterestRateBps,
    taxParameters = TaxParameters(kkdfRateBps = kkdfRateBps, bsmvRateBps = bsmvRateBps),
    statementDay = statementDay,
    dueDay = dueDay,
    importBatchId = importBatchId,
    createdAtMillis = createdAtMillis,
    updatedAtMillis = updatedAtMillis,
    isArchived = isArchived,
    archivedAtMillis = archivedAtMillis,
    archiveReason = archiveReason,
    totalDebtIncludesUnbilledInstallments = totalDebtIncludesUnbilledInstallments,
    unbilledInstallmentDebtKurus = unbilledInstallmentDebtKurus,
    dayCountConvention = dayCountConvention,
    monthlyToDailyRateMethod = monthlyToDailyRateMethod,
    rateConventionSource = rateConventionSource,
)

fun CreditCardStatementEntity.toDomain(): CreditCardStatement = CreditCardStatement(
    id = id,
    syncId = syncId,
    cardId = cardId,
    statementPeriodLabel = statementPeriodLabel,
    statementDateEpochDay = statementDateEpochDay,
    dueDateEpochDay = dueDateEpochDay,
    statementTotalKurus = statementTotalKurus,
    minimumPaymentKurus = minimumPaymentKurus,
    openingRemainingDebtKurus = openingRemainingDebtKurus,
    verifiedRemainingDebtKurus = verifiedRemainingDebtKurus,
    estimatedRemainingDebtKurus = estimatedRemainingDebtKurus,
    reconciliationStatus = reconciliationStatus,
    importBatchId = importBatchId,
    createdAtMillis = createdAtMillis,
    updatedAtMillis = updatedAtMillis,
    isArchived = isArchived,
    archivedAtMillis = archivedAtMillis,
)

fun CardPaymentAllocationEntity.toDomain(): CardPaymentAllocation = CardPaymentAllocation(
    id = id,
    paymentTransactionId = paymentTransactionId,
    cardId = cardId,
    statementId = statementId,
    allocatedAmountKurus = allocatedAmountKurus,
    allocationPrecision = allocationPrecision,
    createdAtMillis = createdAtMillis,
    updatedAtMillis = updatedAtMillis,
    isArchived = isArchived,
    archivedAtMillis = archivedAtMillis,
)

fun CardInstallmentEntity.toDomain(): CardInstallment = CardInstallment(
    id = id,
    syncId = syncId,
    cardId = cardId,
    description = description,
    totalAmountKurus = totalAmountKurus,
    monthlyAmountKurus = monthlyAmountKurus,
    totalInstallments = totalInstallments,
    remainingInstallments = remainingInstallments,
    startYearMonth = startYearMonth,
    isArchived = isArchived,
    archivedAtMillis = archivedAtMillis,
)

fun TransactionEntity.toDomain(): Transaction {
    val exact = if (
        breakdownPrecision == DataPrecision.VERIFIED_EXACT &&
        exactPrincipalKurus != null &&
        exactInterestKurus != null &&
        exactKkdfKurus != null &&
        exactBsmvKurus != null
    ) {
        ExactPaymentBreakdown(
            principalKurus = exactPrincipalKurus,
            interestKurus = exactInterestKurus,
            kkdfKurus = exactKkdfKurus,
            bsmvKurus = exactBsmvKurus,
        )
    } else {
        null
    }

    val estimated = if (
        breakdownPrecision == DataPrecision.ESTIMATED &&
        (estimatedPrincipalKurus != null ||
            estimatedInterestKurus != null ||
            estimatedKkdfKurus != null ||
            estimatedBsmvKurus != null)
    ) {
        EstimatedPaymentBreakdown(
            principalKurus = estimatedPrincipalKurus,
            interestKurus = estimatedInterestKurus,
            kkdfKurus = estimatedKkdfKurus,
            bsmvKurus = estimatedBsmvKurus,
        )
    } else {
        null
    }

    return Transaction(
        id = id,
        syncId = syncId,
        accountId = accountId,
        cardId = cardId,
        loanId = loanId,
        recurringRuleId = recurringRuleId,
        importBatchId = importBatchId,
        type = type,
        category = category,
        title = title,
        amountKurus = amountKurus,
        breakdownPrecision = breakdownPrecision,
        exactBreakdown = exact,
        estimatedBreakdown = estimated,
        effectiveDateEpochDay = effectiveDateEpochDay,
        recordedAtMillis = recordedAtMillis,
        accountBalanceAfterKurus = accountBalanceAfterKurus,
        liabilityBalanceAfterKurus = liabilityBalanceAfterKurus,
        source = source,
        rowSignature = rowSignature,
        note = note,
        isArchived = isArchived,
        archivedAtMillis = archivedAtMillis,
        archiveReason = archiveReason,
    )
}

fun RecurringRuleEntity.toDomain(): RecurringRule = RecurringRule(
    id = id,
    syncId = syncId,
    accountId = accountId,
    cardId = cardId,
    title = title,
    type = type,
    category = category,
    amountKurus = amountKurus,
    dayOfMonth = dayOfMonth,
    isActive = isActive,
    lastGeneratedYearMonth = lastGeneratedYearMonth,
    isArchived = isArchived,
    archivedAtMillis = archivedAtMillis,
    frequency = frequency,
    startYearMonth = startYearMonth,
    endYearMonth = endYearMonth,
)

fun ImportBatchEntity.toDomain(): ImportBatch = ImportBatch(
    id = id,
    previewId = previewId,
    fileName = fileName,
    fileFormat = fileFormat,
    delimiter = delimiter,
    payloadDigestSha256 = payloadDigestSha256,
    canonicalPreviewJson = canonicalPreviewJson,
    templateLayoutJson = templateLayoutJson,
    status = status,
    createdAtMillis = createdAtMillis,
    expiresAtMillis = expiresAtMillis,
    committedAtMillis = committedAtMillis,
    committedDigestSha256 = committedDigestSha256,
    insertedCount = insertedCount,
    updatedCount = updatedCount,
    skippedCount = skippedCount,
)

fun FinancialAuditLogEntity.toDomain(): AuditLogEntry = AuditLogEntry(
    id = id,
    entityType = entityType,
    entityId = entityId,
    actionType = actionType,
    summary = summary,
    beforeSnapshotJson = beforeSnapshotJson,
    afterSnapshotJson = afterSnapshotJson,
    approvalDigestSha256 = approvalDigestSha256,
    previousEntrySha256 = previousEntrySha256,
    entrySha256 = entrySha256,
    createdAtMillis = createdAtMillis,
)
