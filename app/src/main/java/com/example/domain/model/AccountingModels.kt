package com.example.domain.model

import com.example.core.result.InvalidInstallmentBreakdownException

data class ExactPaymentBreakdown(
    val principalKurus: Long,
    val interestKurus: Long,
    val kkdfKurus: Long,
    val bsmvKurus: Long,
) {
    init {
        if (principalKurus < 0 || interestKurus < 0 || kkdfKurus < 0 || bsmvKurus < 0) {
            throw InvalidInstallmentBreakdownException("Kesin taksit bilesenleri negatif olamaz.")
        }
    }

    val totalKurus: Long
        get() = principalKurus + interestKurus + kkdfKurus + bsmvKurus

    val financingCostKurus: Long
        get() = interestKurus + kkdfKurus + bsmvKurus

    fun validateTotalEquals(expectedTotalKurus: Long) {
        if (totalKurus != expectedTotalKurus) {
            throw InvalidInstallmentBreakdownException(
                "VERIFIED_EXACT bilesen toplami ($totalKurus) islem/taksit tutari ($expectedTotalKurus) ile eslesmiyor."
            )
        }
    }
}

data class EstimatedPaymentBreakdown(
    val principalKurus: Long?,
    val interestKurus: Long?,
    val kkdfKurus: Long?,
    val bsmvKurus: Long?,
) {
    val financingCostKurus: Long?
        get() = if (interestKurus != null && kkdfKurus != null && bsmvKurus != null) {
            interestKurus + kkdfKurus + bsmvKurus
        } else {
            null
        }
}

sealed interface LoanPaymentAccountingBreakdown {
    val totalCashOutflowKurus: Long

    data class Verified(
        override val totalCashOutflowKurus: Long,
        val principalReductionKurus: Long,
        val financingExpenseKurus: Long,
        val interestKurus: Long,
        val kkdfKurus: Long,
        val bsmvKurus: Long,
    ) : LoanPaymentAccountingBreakdown

    data class UnclassifiedPendingBreakdown(
        override val totalCashOutflowKurus: Long,
        val precision: DataPrecision,
        val estimatedPrincipalKurus: Long?,
        val estimatedFinancingExpenseKurus: Long?,
    ) : LoanPaymentAccountingBreakdown
}

sealed interface TransactionAccountingEffect {
    val cashDeltaKurus: Long
    val cardDebtDeltaKurus: Long
    val confirmedExpenseKurus: Long
    val confirmedIncomeKurus: Long

    data class Income(override val confirmedIncomeKurus: Long) : TransactionAccountingEffect {
        override val cashDeltaKurus: Long get() = confirmedIncomeKurus
        override val cardDebtDeltaKurus: Long get() = 0L
        override val confirmedExpenseKurus: Long get() = 0L
    }

    data class CashExpense(val amountKurus: Long) : TransactionAccountingEffect {
        override val cashDeltaKurus: Long get() = -amountKurus
        override val cardDebtDeltaKurus: Long get() = 0L
        override val confirmedExpenseKurus: Long get() = amountKurus
        override val confirmedIncomeKurus: Long get() = 0L
    }

    data class CardPurchase(val amountKurus: Long) : TransactionAccountingEffect {
        override val cashDeltaKurus: Long get() = 0L
        override val cardDebtDeltaKurus: Long get() = amountKurus
        override val confirmedExpenseKurus: Long get() = amountKurus
        override val confirmedIncomeKurus: Long get() = 0L
    }

    data class CardPaymentTransfer(val amountKurus: Long) : TransactionAccountingEffect {
        override val cashDeltaKurus: Long get() = -amountKurus
        override val cardDebtDeltaKurus: Long get() = -amountKurus
        override val confirmedExpenseKurus: Long get() = 0L
        override val confirmedIncomeKurus: Long get() = 0L
    }

    data class LoanPayment(val breakdown: LoanPaymentAccountingBreakdown) : TransactionAccountingEffect {
        override val cashDeltaKurus: Long get() = -breakdown.totalCashOutflowKurus
        override val cardDebtDeltaKurus: Long get() = 0L
        override val confirmedExpenseKurus: Long
            get() = when (breakdown) {
                is LoanPaymentAccountingBreakdown.Verified -> breakdown.financingExpenseKurus
                is LoanPaymentAccountingBreakdown.UnclassifiedPendingBreakdown -> 0L
            }
        override val confirmedIncomeKurus: Long get() = 0L
    }
}
