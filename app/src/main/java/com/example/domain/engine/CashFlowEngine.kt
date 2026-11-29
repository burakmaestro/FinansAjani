package com.example.domain.engine

import com.example.core.rates.RateConversionMath
import com.example.core.result.DomainValidationException
import com.example.domain.model.DataPrecision
import com.example.domain.model.LoanPaymentAccountingBreakdown
import com.example.domain.model.Transaction
import com.example.domain.model.TransactionAccountingEffect
import java.util.Locale

data class InternalAccountTransfer(
    val fromAccountId: Long,
    val toAccountId: Long,
    val amountKurus: Long,
    val effectiveDateEpochDay: Long,
) {
    init {
        if (amountKurus <= 0L) {
            throw DomainValidationException("Hesaplar arasi transfer tutari pozitif olmalidir: $amountKurus")
        }
        if (fromAccountId == toAccountId) {
            throw DomainValidationException("Kaynak ve hedef hesap ayni olamaz: $fromAccountId")
        }
    }
}

data class CashFlowSummary(
    val startEpochDay: Long?,
    val endEpochDayInclusive: Long?,
    val transactionCount: Int,
    val internalTransferCount: Int,
    val cashInflowKurus: Long,
    val cashExpenseOutflowKurus: Long,
    val cardPaymentTransferOutflowKurus: Long,
    val loanPaymentCashOutflowKurus: Long,
    val totalCashOutflowKurus: Long,
    val netCashFlowKurus: Long,
    val internalAccountTransferVolumeKurus: Long,
    val accountCashDeltasKurus: Map<Long, Long>,
    val confirmedIncomeKurus: Long,
    val confirmedDirectExpenseKurus: Long,
    val verifiedLoanPrincipalReductionKurus: Long,
    val verifiedLoanFinancingExpenseKurus: Long,
    val verifiedLoanInterestKurus: Long,
    val verifiedLoanKkdfKurus: Long,
    val verifiedLoanBsmvKurus: Long,
    val confirmedTotalExpenseKurus: Long,
    val confirmedNetOperatingSurplusKurus: Long,
    val unclassifiedLoanPaymentOutflowKurus: Long,
    val estimatedLoanPrincipalReductionKurus: Long?,
    val estimatedLoanFinancingExpenseKurus: Long?,
    val cardPurchaseExpenseKurus: Long,
    val netCardDebtDeltaKurus: Long,
    val loanExpensePrecision: DataPrecision,
) {
    val hasUnclassifiedLoanPayments: Boolean
        get() = unclassifiedLoanPaymentOutflowKurus > 0L
}

data class MonthlyCashFlowBucket(
    val yearMonth: String,
    val summary: CashFlowSummary,
)

/**
 * Deterministic cash-flow and true-accounting-expense engine over realized transactions.
 * All monetary amounts use Long kurus; Double/Float are never used.
 */
object CashFlowEngine {

    fun summarize(
        transactions: List<Transaction>,
        internalTransfers: List<InternalAccountTransfer> = emptyList(),
        startEpochDay: Long? = null,
        endEpochDayInclusive: Long? = null,
    ): CashFlowSummary {
        if (startEpochDay != null && endEpochDayInclusive != null && endEpochDayInclusive < startEpochDay) {
            throw DomainValidationException(
                "Bitis tarihi ($endEpochDayInclusive) baslangic tarihinden ($startEpochDay) kucuk olamaz."
            )
        }

        val activeTxs = transactions.filter { tx ->
            !tx.isArchived && isWithinDateBounds(tx.effectiveDateEpochDay, startEpochDay, endEpochDayInclusive)
        }
        val activeTransfers = internalTransfers.filter { tr ->
            isWithinDateBounds(tr.effectiveDateEpochDay, startEpochDay, endEpochDayInclusive)
        }

        var cashInflowKurus = 0L
        var cashExpenseOutflowKurus = 0L
        var cardPaymentTransferOutflowKurus = 0L
        var loanPaymentCashOutflowKurus = 0L
        var cardPurchaseExpenseKurus = 0L

        var verifiedLoanPrincipalReductionKurus = 0L
        var verifiedLoanFinancingExpenseKurus = 0L
        var verifiedLoanInterestKurus = 0L
        var verifiedLoanKkdfKurus = 0L
        var verifiedLoanBsmvKurus = 0L
        var unclassifiedLoanPaymentOutflowKurus = 0L

        var estimatedPrincipalAccumulator = 0L
        var hasEstimatedPrincipal = false
        var estimatedFinancingAccumulator = 0L
        var hasEstimatedFinancing = false
        var hasNonePrecisionLoanPayment = false

        val accountDeltas = LinkedHashMap<Long, Long>()

        for (tx in activeTxs) {
            val effect = tx.accountingEffect
            if (tx.accountId != null && effect.cashDeltaKurus != 0L) {
                val prev = accountDeltas[tx.accountId] ?: 0L
                accountDeltas[tx.accountId] = Math.addExact(prev, effect.cashDeltaKurus)
            }

            when (effect) {
                is TransactionAccountingEffect.Income -> {
                    cashInflowKurus = Math.addExact(cashInflowKurus, effect.confirmedIncomeKurus)
                }
                is TransactionAccountingEffect.CashExpense -> {
                    cashExpenseOutflowKurus = Math.addExact(cashExpenseOutflowKurus, effect.amountKurus)
                }
                is TransactionAccountingEffect.CardPurchase -> {
                    // CARD_PURCHASE creates accounting expense and increases card debt; never deducts cash.
                    cardPurchaseExpenseKurus = Math.addExact(cardPurchaseExpenseKurus, effect.amountKurus)
                }
                is TransactionAccountingEffect.CardPaymentTransfer -> {
                    // CARD_PAYMENT is a cash-to-liability transfer; deducts bank/cash and card debt, never counts as expense.
                    cardPaymentTransferOutflowKurus = Math.addExact(
                        cardPaymentTransferOutflowKurus,
                        effect.amountKurus,
                    )
                }
                is TransactionAccountingEffect.LoanPayment -> {
                    loanPaymentCashOutflowKurus = Math.addExact(
                        loanPaymentCashOutflowKurus,
                        effect.breakdown.totalCashOutflowKurus,
                    )
                    when (val breakdown = effect.breakdown) {
                        is LoanPaymentAccountingBreakdown.Verified -> {
                            verifiedLoanPrincipalReductionKurus = Math.addExact(
                                verifiedLoanPrincipalReductionKurus,
                                breakdown.principalReductionKurus,
                            )
                            verifiedLoanFinancingExpenseKurus = Math.addExact(
                                verifiedLoanFinancingExpenseKurus,
                                breakdown.financingExpenseKurus,
                            )
                            verifiedLoanInterestKurus = Math.addExact(
                                verifiedLoanInterestKurus,
                                breakdown.interestKurus,
                            )
                            verifiedLoanKkdfKurus = Math.addExact(
                                verifiedLoanKkdfKurus,
                                breakdown.kkdfKurus,
                            )
                            verifiedLoanBsmvKurus = Math.addExact(
                                verifiedLoanBsmvKurus,
                                breakdown.bsmvKurus,
                            )
                        }
                        is LoanPaymentAccountingBreakdown.UnclassifiedPendingBreakdown -> {
                            // Never guess unknown principal vs interest splits as confirmed expense or principal reduction.
                            unclassifiedLoanPaymentOutflowKurus = Math.addExact(
                                unclassifiedLoanPaymentOutflowKurus,
                                breakdown.totalCashOutflowKurus,
                            )
                            if (breakdown.precision == DataPrecision.ESTIMATED) {
                                breakdown.estimatedPrincipalKurus?.let { estP ->
                                    estimatedPrincipalAccumulator = Math.addExact(estimatedPrincipalAccumulator, estP)
                                    hasEstimatedPrincipal = true
                                }
                                breakdown.estimatedFinancingExpenseKurus?.let { estF ->
                                    estimatedFinancingAccumulator = Math.addExact(estimatedFinancingAccumulator, estF)
                                    hasEstimatedFinancing = true
                                }
                            } else {
                                hasNonePrecisionLoanPayment = true
                            }
                        }
                    }
                }
            }
        }

        var internalTransferVolumeKurus = 0L
        for (transfer in activeTransfers) {
            internalTransferVolumeKurus = Math.addExact(internalTransferVolumeKurus, transfer.amountKurus)
            val prevFrom = accountDeltas[transfer.fromAccountId] ?: 0L
            accountDeltas[transfer.fromAccountId] = Math.subtractExact(prevFrom, transfer.amountKurus)
            val prevTo = accountDeltas[transfer.toAccountId] ?: 0L
            accountDeltas[transfer.toAccountId] = Math.addExact(prevTo, transfer.amountKurus)
        }

        val totalCashOutflowKurus = Math.addExact(
            cashExpenseOutflowKurus,
            Math.addExact(cardPaymentTransferOutflowKurus, loanPaymentCashOutflowKurus),
        )
        val netCashFlowKurus = Math.subtractExact(cashInflowKurus, totalCashOutflowKurus)
        val confirmedDirectExpenseKurus = Math.addExact(cashExpenseOutflowKurus, cardPurchaseExpenseKurus)
        val confirmedTotalExpenseKurus = Math.addExact(
            confirmedDirectExpenseKurus,
            verifiedLoanFinancingExpenseKurus,
        )
        val confirmedNetOperatingSurplusKurus = Math.subtractExact(
            cashInflowKurus,
            confirmedTotalExpenseKurus,
        )
        val netCardDebtDeltaKurus = Math.subtractExact(
            cardPurchaseExpenseKurus,
            cardPaymentTransferOutflowKurus,
        )

        val loanExpensePrecision = when {
            unclassifiedLoanPaymentOutflowKurus == 0L -> DataPrecision.VERIFIED_EXACT
            hasNonePrecisionLoanPayment && !hasEstimatedPrincipal && !hasEstimatedFinancing -> DataPrecision.NONE
            hasEstimatedPrincipal || hasEstimatedFinancing -> DataPrecision.ESTIMATED
            else -> DataPrecision.NONE
        }

        return CashFlowSummary(
            startEpochDay = startEpochDay,
            endEpochDayInclusive = endEpochDayInclusive,
            transactionCount = activeTxs.size,
            internalTransferCount = activeTransfers.size,
            cashInflowKurus = cashInflowKurus,
            cashExpenseOutflowKurus = cashExpenseOutflowKurus,
            cardPaymentTransferOutflowKurus = cardPaymentTransferOutflowKurus,
            loanPaymentCashOutflowKurus = loanPaymentCashOutflowKurus,
            totalCashOutflowKurus = totalCashOutflowKurus,
            netCashFlowKurus = netCashFlowKurus,
            internalAccountTransferVolumeKurus = internalTransferVolumeKurus,
            accountCashDeltasKurus = accountDeltas,
            confirmedIncomeKurus = cashInflowKurus,
            confirmedDirectExpenseKurus = confirmedDirectExpenseKurus,
            verifiedLoanPrincipalReductionKurus = verifiedLoanPrincipalReductionKurus,
            verifiedLoanFinancingExpenseKurus = verifiedLoanFinancingExpenseKurus,
            verifiedLoanInterestKurus = verifiedLoanInterestKurus,
            verifiedLoanKkdfKurus = verifiedLoanKkdfKurus,
            verifiedLoanBsmvKurus = verifiedLoanBsmvKurus,
            confirmedTotalExpenseKurus = confirmedTotalExpenseKurus,
            confirmedNetOperatingSurplusKurus = confirmedNetOperatingSurplusKurus,
            unclassifiedLoanPaymentOutflowKurus = unclassifiedLoanPaymentOutflowKurus,
            estimatedLoanPrincipalReductionKurus = if (hasEstimatedPrincipal) estimatedPrincipalAccumulator else null,
            estimatedLoanFinancingExpenseKurus = if (hasEstimatedFinancing) estimatedFinancingAccumulator else null,
            cardPurchaseExpenseKurus = cardPurchaseExpenseKurus,
            netCardDebtDeltaKurus = netCardDebtDeltaKurus,
            loanExpensePrecision = loanExpensePrecision,
        )
    }

    fun summarizeByMonth(
        transactions: List<Transaction>,
        internalTransfers: List<InternalAccountTransfer> = emptyList(),
    ): List<MonthlyCashFlowBucket> {
        val txByMonth = transactions
            .filter { !it.isArchived }
            .groupBy { yearMonthFromEpochDay(it.effectiveDateEpochDay) }
        val transferByMonth = internalTransfers
            .groupBy { yearMonthFromEpochDay(it.effectiveDateEpochDay) }

        val allMonths = (txByMonth.keys + transferByMonth.keys).toSortedSet()
        return allMonths.map { ym ->
            MonthlyCashFlowBucket(
                yearMonth = ym,
                summary = summarize(
                    transactions = txByMonth[ym].orEmpty(),
                    internalTransfers = transferByMonth[ym].orEmpty(),
                ),
            )
        }
    }

    private fun yearMonthFromEpochDay(epochDay: Long): String {
        val civil = RateConversionMath.civilFromEpochDay(epochDay)
        return String.format(Locale.US, "%04d-%02d", civil.year, civil.month)
    }

    private fun isWithinDateBounds(
        epochDay: Long,
        startEpochDay: Long?,
        endEpochDayInclusive: Long?,
    ): Boolean {
        if (startEpochDay != null && epochDay < startEpochDay) return false
        if (endEpochDayInclusive != null && epochDay > endEpochDayInclusive) return false
        return true
    }
}
