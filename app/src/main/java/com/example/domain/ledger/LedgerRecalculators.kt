package com.example.domain.ledger

import com.example.core.security.CanonicalSerializer
import com.example.core.security.Sha256Hasher
import com.example.domain.model.AuditLogEntry
import com.example.domain.model.AllocationPrecision
import com.example.domain.model.CardPaymentAllocation
import com.example.domain.model.CreditCard
import com.example.domain.model.CreditCardStatement
import com.example.domain.model.DataPrecision
import com.example.domain.model.InstallmentStatus
import com.example.domain.model.Loan
import com.example.domain.model.LoanInstallment
import com.example.domain.model.LoanPrincipalStatus
import com.example.domain.model.StatementReconciliationStatus
import com.example.domain.model.Transaction
import com.example.domain.model.TransactionType

data class AccountLedgerReplayResult(
    val updatedTransactionBalances: Map<Long, Long?>,
    val finalCurrentBalanceKurus: Long,
)

data class CardLedgerReplayResult(
    val updatedTransactionLiabilityBalances: Map<Long, Long?>,
    val finalTotalDebtKurus: Long,
    val finalAvailableLimitKurus: Long,
)

data class CardStatementReplayResult(
    val statementId: Long,
    val verifiedRemainingDebtKurus: Long?,
    val estimatedRemainingDebtKurus: Long?,
    val reconciliationStatus: StatementReconciliationStatus,
)

data class LoanLedgerReplayResult(
    val updatedTransactionLiabilityBalances: Map<Long, Long?>,
    val verifiedRemainingPrincipalKurus: Long?,
    val estimatedRemainingPrincipalKurus: Long?,
    val principalBalanceStatus: LoanPrincipalStatus,
    val totalScheduledRemainingKurus: Long,
    val remainingMonths: Int,
)

data class AuditChainVerificationResult(
    val isValid: Boolean,
    val brokenAtLogId: Long? = null,
    val reason: String? = null,
)

object ChronologicalTransactionComparator : Comparator<Transaction> {
    override fun compare(a: Transaction, b: Transaction): Int {
        val byDate = a.effectiveDateEpochDay.compareTo(b.effectiveDateEpochDay)
        if (byDate != 0) return byDate
        val byRecorded = a.recordedAtMillis.compareTo(b.recordedAtMillis)
        if (byRecorded != 0) return byRecorded
        return a.id.compareTo(b.id)
    }
}

object AccountLedgerRecalculator {
    fun recalculate(
        openingBalanceKurus: Long,
        openingBalanceDateEpochDay: Long,
        activeAccountTransactions: List<Transaction>,
    ): AccountLedgerReplayResult {
        var runningBalance = openingBalanceKurus
        val updatedBalances = LinkedHashMap<Long, Long?>(activeAccountTransactions.size)

        val sorted = activeAccountTransactions
            .filter { !it.isArchived }
            .sortedWith(ChronologicalTransactionComparator)

        for (tx in sorted) {
            if (tx.effectiveDateEpochDay < openingBalanceDateEpochDay) {
                updatedBalances[tx.id] = null
                continue
            }
            val delta = when (tx.type) {
                TransactionType.INCOME -> tx.amountKurus
                TransactionType.CASH_EXPENSE,
                TransactionType.CARD_PAYMENT,
                TransactionType.LOAN_PAYMENT -> -tx.amountKurus
                TransactionType.CARD_PURCHASE -> 0L
            }
            runningBalance += delta
            updatedBalances[tx.id] = runningBalance
        }

        return AccountLedgerReplayResult(
            updatedTransactionBalances = updatedBalances,
            finalCurrentBalanceKurus = runningBalance,
        )
    }
}

object CardLedgerRecalculator {
    fun recalculate(
        card: CreditCard,
        activeCardTransactions: List<Transaction>,
    ): CardLedgerReplayResult {
        var runningDebt = card.openingDebtKurus
        val updatedBalances = LinkedHashMap<Long, Long?>(activeCardTransactions.size)

        val sorted = activeCardTransactions
            .filter { !it.isArchived }
            .sortedWith(ChronologicalTransactionComparator)

        for (tx in sorted) {
            if (tx.effectiveDateEpochDay < card.openingDebtDateEpochDay) {
                updatedBalances[tx.id] = null
                continue
            }
            when (tx.type) {
                TransactionType.CARD_PURCHASE -> {
                    runningDebt += tx.amountKurus
                    updatedBalances[tx.id] = runningDebt
                }
                TransactionType.CARD_PAYMENT -> {
                    runningDebt -= tx.amountKurus
                    updatedBalances[tx.id] = runningDebt
                }
                else -> Unit
            }
        }

        val holdToDeduct = when {
            card.pendingAuthorizationPrecision == DataPrecision.VERIFIED_EXACT &&
                card.verifiedPendingAuthorizationKurus != null -> card.verifiedPendingAuthorizationKurus
            card.estimatedLimitGapKurus != null -> card.estimatedLimitGapKurus
            else -> 0L
        }
        val availableLimit = card.cardLimitKurus - runningDebt - holdToDeduct

        return CardLedgerReplayResult(
            updatedTransactionLiabilityBalances = updatedBalances,
            finalTotalDebtKurus = runningDebt,
            finalAvailableLimitKurus = availableLimit,
        )
    }
}

object CardStatementLedgerRecalculator {
    fun recalculate(
        statement: CreditCardStatement,
        activeCardAllocations: List<CardPaymentAllocation>,
        activeCardPayments: List<Transaction>,
    ): CardStatementReplayResult {
        val activeAllocations = activeCardAllocations.filter { !it.isArchived && it.cardId == statement.cardId }
        val verifiedToThisStatement = activeAllocations
            .filter { it.statementId == statement.id && it.allocationPrecision == AllocationPrecision.VERIFIED_EXACT }
            .sumOf { it.allocatedAmountKurus }

        val estimatedToThisStatement = activeAllocations
            .filter { it.statementId == statement.id && it.allocationPrecision == AllocationPrecision.ESTIMATED }
            .sumOf { it.allocatedAmountKurus }

        val allocatedByTxId = activeAllocations
            .filter { it.allocationPrecision != AllocationPrecision.UNALLOCATED && it.statementId != null }
            .groupBy { it.paymentTransactionId }
            .mapValues { (_, list) -> list.sumOf { it.allocatedAmountKurus } }

        val hasUnallocatedPaymentsOnCard = activeCardPayments
            .filter { !it.isArchived && it.cardId == statement.cardId && it.type == TransactionType.CARD_PAYMENT }
            .any { tx ->
                val allocated = allocatedByTxId[tx.id] ?: 0L
                allocated < tx.amountKurus
            } || activeAllocations.any { it.allocationPrecision == AllocationPrecision.UNALLOCATED }

        val hasEstimatedOnCard = activeAllocations.any { it.allocationPrecision == AllocationPrecision.ESTIMATED }

        val verifiedRemaining = (statement.openingRemainingDebtKurus - verifiedToThisStatement)
            .coerceAtLeast(0L)

        val estimatedRemaining = if (estimatedToThisStatement > 0L) {
            (verifiedRemaining - estimatedToThisStatement).coerceAtLeast(0L)
        } else {
            null
        }

        val hasCycleDatesAndTotal =
            statement.statementDateEpochDay != null &&
                statement.dueDateEpochDay != null &&
                statement.statementTotalKurus != null

        val status = when {
            hasUnallocatedPaymentsOnCard || hasEstimatedOnCard ->
                StatementReconciliationStatus.UNALLOCATED_PAYMENT_PENDING
            !hasCycleDatesAndTotal ->
                StatementReconciliationStatus.SNAPSHOT_WITHOUT_CYCLE_DATES
            else ->
                StatementReconciliationStatus.VERIFIED_EXACT
        }

        return CardStatementReplayResult(
            statementId = statement.id,
            verifiedRemainingDebtKurus = verifiedRemaining,
            estimatedRemainingDebtKurus = estimatedRemaining,
            reconciliationStatus = status,
        )
    }
}

object LoanLedgerRecalculator {
    fun recalculate(
        loan: Loan,
        activeLoanPayments: List<Transaction>,
        activeInstallments: List<LoanInstallment>,
    ): LoanLedgerReplayResult {
        val plannedInstallments = activeInstallments.filter {
            !it.isArchived && it.status == InstallmentStatus.PLANNED
        }
        val totalScheduledRemaining = plannedInstallments.sumOf { it.installmentAmountKurus }
        val remainingMonths = plannedInstallments.size

        val sortedPayments = activeLoanPayments
            .filter { !it.isArchived && it.type == TransactionType.LOAN_PAYMENT }
            .sortedWith(ChronologicalTransactionComparator)

        val openingPrincipal = loan.openingVerifiedPrincipalKurus
        val openingDate = loan.openingPrincipalDateEpochDay ?: Long.MIN_VALUE
        val updatedBalances = LinkedHashMap<Long, Long?>(sortedPayments.size)

        if (openingPrincipal == null) {
            for (tx in sortedPayments) {
                updatedBalances[tx.id] = null
            }
            return LoanLedgerReplayResult(
                updatedTransactionLiabilityBalances = updatedBalances,
                verifiedRemainingPrincipalKurus = null,
                estimatedRemainingPrincipalKurus = null,
                principalBalanceStatus = LoanPrincipalStatus.UNAVAILABLE,
                totalScheduledRemainingKurus = totalScheduledRemaining,
                remainingMonths = remainingMonths,
            )
        }

        var runningVerified = openingPrincipal
        var runningEstimated: Long? = openingPrincipal
        var chainBroken = false
        var hasEstimatedContribution = false

        for (tx in sortedPayments) {
            if (tx.effectiveDateEpochDay < openingDate) {
                updatedBalances[tx.id] = null
                continue
            }

            if (!chainBroken &&
                tx.breakdownPrecision == DataPrecision.VERIFIED_EXACT &&
                tx.exactBreakdown != null
            ) {
                runningVerified -= tx.exactBreakdown.principalKurus
                runningEstimated = runningEstimated?.minus(tx.exactBreakdown.principalKurus)
                updatedBalances[tx.id] = runningVerified
            } else {
                // Critical invariant: once an earlier payment lacks VERIFIED_EXACT breakdown,
                // later VERIFIED_EXACT payments MUST NOT silently validate or advance verified principal.
                chainBroken = true
                updatedBalances[tx.id] = null

                val estPrincipal = tx.estimatedBreakdown?.principalKurus
                if (tx.breakdownPrecision == DataPrecision.ESTIMATED && estPrincipal != null) {
                    hasEstimatedContribution = true
                    runningEstimated = runningEstimated?.minus(estPrincipal)
                } else {
                    runningEstimated = null
                }
            }
        }

        val status = if (chainBroken) {
            LoanPrincipalStatus.STALE_UNVERIFIED_PAYMENT
        } else {
            LoanPrincipalStatus.VERIFIED_UP_TO_DATE
        }

        val exposedEstimated = if (chainBroken && hasEstimatedContribution) runningEstimated else null

        return LoanLedgerReplayResult(
            updatedTransactionLiabilityBalances = updatedBalances,
            verifiedRemainingPrincipalKurus = runningVerified,
            estimatedRemainingPrincipalKurus = exposedEstimated,
            principalBalanceStatus = status,
            totalScheduledRemainingKurus = totalScheduledRemaining,
            remainingMonths = remainingMonths,
        )
    }
}

object AuditChainHasher {
    fun computeEntrySha256(
        entityType: String,
        entityId: Long,
        actionType: String,
        summary: String,
        beforeSnapshotJson: String?,
        afterSnapshotJson: String?,
        approvalDigestSha256: String?,
        previousEntrySha256: String?,
        createdAtMillis: Long,
    ): String {
        val canonical = CanonicalSerializer.canonicalRecord(
            "entityType" to entityType,
            "entityId" to entityId,
            "actionType" to actionType,
            "summary" to summary,
            "beforeSnapshotJson" to beforeSnapshotJson,
            "afterSnapshotJson" to afterSnapshotJson,
            "approvalDigestSha256" to approvalDigestSha256,
            "previousEntrySha256" to previousEntrySha256,
            "createdAtMillis" to createdAtMillis,
        )
        return Sha256Hasher.sha256Hex(canonical)
    }

    fun verifyChain(entriesOrderedAsc: List<AuditLogEntry>): AuditChainVerificationResult {
        var expectedPrev: String? = null
        for (entry in entriesOrderedAsc) {
            if (entry.previousEntrySha256 != expectedPrev) {
                return AuditChainVerificationResult(
                    isValid = false,
                    brokenAtLogId = entry.id,
                    reason = "Onceki denetim kaydi ozeti uyusmuyor (id=${entry.id}).",
                )
            }
            val recomputed = computeEntrySha256(
                entityType = entry.entityType,
                entityId = entry.entityId,
                actionType = entry.actionType.name,
                summary = entry.summary,
                beforeSnapshotJson = entry.beforeSnapshotJson,
                afterSnapshotJson = entry.afterSnapshotJson,
                approvalDigestSha256 = entry.approvalDigestSha256,
                previousEntrySha256 = entry.previousEntrySha256,
                createdAtMillis = entry.createdAtMillis,
            )
            if (recomputed != entry.entrySha256) {
                return AuditChainVerificationResult(
                    isValid = false,
                    brokenAtLogId = entry.id,
                    reason = "Denetim kaydi icerik ozeti bozulmus (id=${entry.id}).",
                )
            }
            expectedPrev = entry.entrySha256
        }
        return AuditChainVerificationResult(isValid = true)
    }
}
