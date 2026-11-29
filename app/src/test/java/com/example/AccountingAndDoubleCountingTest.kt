package com.example

import com.example.data.local.entity.TransactionEntity
import com.example.domain.model.DataPrecision
import com.example.domain.model.EstimatedPaymentBreakdown
import com.example.domain.model.ExactPaymentBreakdown
import com.example.domain.model.LoanPaymentAccountingBreakdown
import com.example.domain.model.Transaction
import com.example.domain.model.TransactionAccountingEffect
import com.example.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountingAndDoubleCountingTest {

    @Test
    fun `transactions schema has no persisted countsAsExpense column`() {
        val fieldNames = TransactionEntity::class.java.declaredFields.map { it.name }
        assertFalse(fieldNames.contains("countsAsExpense"))
    }

    @Test
    fun `card purchase counts as expense once while card payment is an intra-balance transfer`() {
        assertTrue(TransactionType.CASH_EXPENSE.countsAsDirectExpense)
        assertTrue(TransactionType.CARD_PURCHASE.countsAsDirectExpense)
        assertFalse(TransactionType.INCOME.countsAsDirectExpense)
        assertFalse(TransactionType.CARD_PAYMENT.countsAsDirectExpense)
        assertFalse(TransactionType.LOAN_PAYMENT.countsAsDirectExpense)

        val purchase = Transaction(
            id = 1L,
            syncId = "s1",
            cardId = 10L,
            type = TransactionType.CARD_PURCHASE,
            category = "Market",
            title = "Market Harcamasi",
            amountKurus = 100_000L,
            effectiveDateEpochDay = 20_000L,
            recordedAtMillis = 1_000L,
        )
        val payment = Transaction(
            id = 2L,
            syncId = "s2",
            accountId = 1L,
            cardId = 10L,
            type = TransactionType.CARD_PAYMENT,
            category = "Kart Odemesi",
            title = "TEB Kart Odeme",
            amountKurus = 100_000L,
            effectiveDateEpochDay = 20_005L,
            recordedAtMillis = 2_000L,
        )

        val effects = listOf(purchase.accountingEffect, payment.accountingEffect)
        val totalConfirmedExpenses = effects.sumOf { it.confirmedExpenseKurus }
        assertEquals(100_000L, totalConfirmedExpenses)
        assertEquals(-100_000L, payment.accountingEffect.cashDeltaKurus)
        assertEquals(-100_000L, payment.accountingEffect.cardDebtDeltaKurus)
    }

    @Test
    fun `loan payment effect exposes financing expense only when verified exact`() {
        val exactLoanPayment = Transaction(
            id = 3L,
            syncId = "s3",
            accountId = 1L,
            loanId = 5L,
            type = TransactionType.LOAN_PAYMENT,
            category = "Kredi",
            title = "Akbank Taksit",
            amountKurus = 257_064L,
            breakdownPrecision = DataPrecision.VERIFIED_EXACT,
            exactBreakdown = ExactPaymentBreakdown(
                principalKurus = 180_000L,
                interestKurus = 59_280L,
                kkdfKurus = 8_892L,
                bsmvKurus = 8_892L,
            ),
            effectiveDateEpochDay = 20_010L,
            recordedAtMillis = 3_000L,
        )
        val estimatedLoanPayment = Transaction(
            id = 4L,
            syncId = "s4",
            accountId = 1L,
            loanId = 5L,
            type = TransactionType.LOAN_PAYMENT,
            category = "Kredi",
            title = "Tahmini Taksit",
            amountKurus = 257_064L,
            breakdownPrecision = DataPrecision.ESTIMATED,
            estimatedBreakdown = EstimatedPaymentBreakdown(
                principalKurus = 180_000L,
                interestKurus = 59_280L,
                kkdfKurus = 8_892L,
                bsmvKurus = 8_892L,
            ),
            effectiveDateEpochDay = 20_040L,
            recordedAtMillis = 4_000L,
        )

        val exactEffect = exactLoanPayment.accountingEffect as TransactionAccountingEffect.LoanPayment
        assertTrue(exactEffect.breakdown is LoanPaymentAccountingBreakdown.Verified)
        assertEquals(77_064L, exactEffect.confirmedExpenseKurus)

        val estEffect = estimatedLoanPayment.accountingEffect as TransactionAccountingEffect.LoanPayment
        assertTrue(estEffect.breakdown is LoanPaymentAccountingBreakdown.UnclassifiedPendingBreakdown)
        assertEquals(0L, estEffect.confirmedExpenseKurus)
    }
}
