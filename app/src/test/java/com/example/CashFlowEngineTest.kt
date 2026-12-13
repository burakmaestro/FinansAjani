package com.example

import com.example.core.result.DomainValidationException
import com.example.domain.engine.CashFlowEngine
import com.example.domain.engine.InternalAccountTransfer
import com.example.domain.model.DataPrecision
import com.example.domain.model.EstimatedPaymentBreakdown
import com.example.domain.model.ExactPaymentBreakdown
import com.example.domain.model.Transaction
import com.example.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CashFlowEngineTest {

    @Test
    fun `CARD_PURCHASE creates expense and card debt without deducting cash while CARD_PAYMENT transfers cash without double expense`() {
        val txs = listOf(
            tx(id = 1L, type = TransactionType.INCOME, accountId = 1L, amount = 5_000_000L, day = 20_513L),
            tx(id = 2L, type = TransactionType.CASH_EXPENSE, accountId = 1L, amount = 400_000L, day = 20_514L),
            tx(id = 3L, type = TransactionType.CARD_PURCHASE, cardId = 10L, amount = 1_200_000L, day = 20_515L),
            tx(id = 4L, type = TransactionType.CARD_PAYMENT, accountId = 1L, cardId = 10L, amount = 700_000L, day = 20_520L),
        )

        val summary = CashFlowEngine.summarize(txs)

        // Cash flow: +5_000_000 income, -400_000 cash expense, -700_000 card payment = +3_900_000 net cash
        // CARD_PURCHASE (1_200_000) does NOT reduce cash.
        assertEquals(5_000_000L, summary.cashInflowKurus)
        assertEquals(400_000L, summary.cashExpenseOutflowKurus)
        assertEquals(700_000L, summary.cardPaymentTransferOutflowKurus)
        assertEquals(1_100_000L, summary.totalCashOutflowKurus)
        assertEquals(3_900_000L, summary.netCashFlowKurus)
        assertEquals(3_900_000L, summary.accountCashDeltasKurus[1L])

        // Accounting expense: 400_000 CASH_EXPENSE + 1_200_000 CARD_PURCHASE = 1_600_000 (CARD_PAYMENT never counted twice)
        assertEquals(1_600_000L, summary.confirmedDirectExpenseKurus)
        assertEquals(1_600_000L, summary.confirmedTotalExpenseKurus)
        assertEquals(3_400_000L, summary.confirmedNetOperatingSurplusKurus)

        // Card debt delta: +1_200_000 purchase - 700_000 payment = +500_000
        assertEquals(1_200_000L, summary.cardPurchaseExpenseKurus)
        assertEquals(500_000L, summary.netCardDebtDeltaKurus)
        assertEquals(DataPrecision.VERIFIED_EXACT, summary.loanExpensePrecision)
    }
    @Test
    fun `verifying user financial scenario with income expense loan and card payment without double counting`() {
        val txs = listOf(
            tx(id = 1L, type = TransactionType.INCOME, accountId = 1L, amount = 3_000_000L, day = 20_513L), // 30,000 TL
            tx(id = 2L, type = TransactionType.CASH_EXPENSE, accountId = 1L, amount = 1_500_000L, day = 20_514L), // 15,000 TL
            tx(id = 3L, type = TransactionType.LOAN_PAYMENT, accountId = 1L, amount = 500_000L, day = 20_515L), // 5,000 TL loan
            tx(id = 4L, type = TransactionType.CARD_PAYMENT, accountId = 1L, cardId = 10L, amount = 200_000L, day = 20_520L), // 2,000 TL min payment (20% of 10,000 TL)
        )

        val summary = CashFlowEngine.summarize(txs)

        // Net cash flow: 30,000 - 15,000 - 5,000 (loan cash out) - 2,000 (card payment) = 8,000 TL (800,000 kurus)
        // Before card payment (or if card payment was 0): 30,000 - 15,000 - 5,000 = 10,000 TL (1,000,000 kurus)
        // If card payment was full (10,000 TL): 30,000 - 15,000 - 5,000 - 10,000 = 0 TL
        assertEquals(3_000_000L, summary.cashInflowKurus)
        assertEquals(1_500_000L, summary.cashExpenseOutflowKurus)
        assertEquals(200_000L, summary.cardPaymentTransferOutflowKurus)
        assertEquals(2_200_000L, summary.totalCashOutflowKurus)
        assertEquals(800_000L, summary.netCashFlowKurus)

        // Verify card payment does not double count as expense (CARD_PAYMENT is transfer)
        assertEquals(1_500_000L, summary.confirmedDirectExpenseKurus)
    }


    @Test
    fun `internal account transfers move account balances without creating income or expense`() {
        val txs = listOf(
            tx(id = 1L, type = TransactionType.INCOME, accountId = 1L, amount = 3_000_000L, day = 20_513L),
        )
        val transfers = listOf(
            InternalAccountTransfer(fromAccountId = 1L, toAccountId = 2L, amountKurus = 1_000_000L, effectiveDateEpochDay = 20_514L)
        )

        val summary = CashFlowEngine.summarize(txs, internalTransfers = transfers)

        assertEquals(3_000_000L, summary.confirmedIncomeKurus)
        assertEquals(0L, summary.confirmedTotalExpenseKurus)
        assertEquals(3_000_000L, summary.netCashFlowKurus)
        assertEquals(1_000_000L, summary.internalAccountTransferVolumeKurus)
        assertEquals(2_000_000L, summary.accountCashDeltasKurus[1L])
        assertEquals(1_000_000L, summary.accountCashDeltasKurus[2L])
    }

    @Test
    fun `loan payments preserve unknown breakdown ambiguity while counting verified financing cost only`() {
        val txs = listOf(
            // Verified loan payment: 200_000 principal + 30_000 interest + 4_500 KKDF + 4_500 BSMV = 239_000 total
            tx(
                id = 1L,
                type = TransactionType.LOAN_PAYMENT,
                accountId = 1L,
                loanId = 100L,
                amount = 239_000L,
                day = 20_513L,
                precision = DataPrecision.VERIFIED_EXACT,
                exact = ExactPaymentBreakdown(200_000L, 30_000L, 4_500L, 4_500L),
            ),
            // Unknown (NONE) loan payment: 257_064 total, must NOT fabricate principal or financing expense
            tx(
                id = 2L,
                type = TransactionType.LOAN_PAYMENT,
                accountId = 1L,
                loanId = 101L,
                amount = 257_064L,
                day = 20_514L,
                precision = DataPrecision.NONE,
            ),
            // Estimated loan payment: tracked strictly in estimated fields, NOT in confirmed expense or verified principal
            tx(
                id = 3L,
                type = TransactionType.LOAN_PAYMENT,
                accountId = 1L,
                loanId = 102L,
                amount = 150_000L,
                day = 20_515L,
                precision = DataPrecision.ESTIMATED,
                estimated = EstimatedPaymentBreakdown(120_000L, 23_077L, 3_462L, 3_461L),
            ),
        )

        val summary = CashFlowEngine.summarize(txs)

        assertEquals(646_064L, summary.loanPaymentCashOutflowKurus)
        assertEquals(646_064L, summary.totalCashOutflowKurus)
        assertEquals(-646_064L, summary.netCashFlowKurus)

        // Only VERIFIED_EXACT loan payment enters confirmed principal reduction & financing expense
        assertEquals(200_000L, summary.verifiedLoanPrincipalReductionKurus)
        assertEquals(39_000L, summary.verifiedLoanFinancingExpenseKurus)
        assertEquals(30_000L, summary.verifiedLoanInterestKurus)
        assertEquals(4_500L, summary.verifiedLoanKkdfKurus)
        assertEquals(4_500L, summary.verifiedLoanBsmvKurus)
        assertEquals(39_000L, summary.confirmedTotalExpenseKurus)

        // NONE (257_064) + ESTIMATED (150_000) = 407_064 unclassified outflow
        assertTrue(summary.hasUnclassifiedLoanPayments)
        assertEquals(407_064L, summary.unclassifiedLoanPaymentOutflowKurus)
        assertEquals(120_000L, summary.estimatedLoanPrincipalReductionKurus)
        assertEquals(30_000L, summary.estimatedLoanFinancingExpenseKurus)
        assertEquals(DataPrecision.ESTIMATED, summary.loanExpensePrecision)
    }

    @Test
    fun `archived transactions are excluded and summarizeByMonth buckets chronologically`() {
        val txs = listOf(
            tx(id = 1L, type = TransactionType.INCOME, accountId = 1L, amount = 1_000_000L, day = 20_485L), // 2026-02-01
            tx(id = 2L, type = TransactionType.CASH_EXPENSE, accountId = 1L, amount = 250_000L, day = 20_513L), // 2026-03-01
            tx(id = 3L, type = TransactionType.CASH_EXPENSE, accountId = 1L, amount = 999_999L, day = 20_513L, isArchived = true),
            tx(id = 4L, type = TransactionType.LOAN_PAYMENT, accountId = 1L, loanId = 1L, amount = 100_000L, day = 20_515L, precision = DataPrecision.NONE),
        )

        val buckets = CashFlowEngine.summarizeByMonth(txs)
        assertEquals(2, buckets.size)

        assertEquals("2026-02", buckets[0].yearMonth)
        assertEquals(1_000_000L, buckets[0].summary.cashInflowKurus)
        assertEquals(DataPrecision.VERIFIED_EXACT, buckets[0].summary.loanExpensePrecision)
        assertFalse(buckets[0].summary.hasUnclassifiedLoanPayments)

        assertEquals("2026-03", buckets[1].yearMonth)
        assertEquals(250_000L, buckets[1].summary.cashExpenseOutflowKurus)
        assertEquals(100_000L, buckets[1].summary.unclassifiedLoanPaymentOutflowKurus)
        assertNull(buckets[1].summary.estimatedLoanPrincipalReductionKurus)
        assertEquals(DataPrecision.NONE, buckets[1].summary.loanExpensePrecision)
    }

    @Test(expected = DomainValidationException::class)
    fun `invalid date range throws DomainValidationException`() {
        CashFlowEngine.summarize(emptyList(), startEpochDay = 20_520L, endEpochDayInclusive = 20_510L)
    }

    private fun tx(
        id: Long,
        type: TransactionType,
        amount: Long,
        day: Long,
        accountId: Long? = null,
        cardId: Long? = null,
        loanId: Long? = null,
        precision: DataPrecision = DataPrecision.NONE,
        exact: ExactPaymentBreakdown? = null,
        estimated: EstimatedPaymentBreakdown? = null,
        isArchived: Boolean = false,
    ): Transaction = Transaction(
        id = id,
        syncId = "tx-$id",
        accountId = accountId,
        cardId = cardId,
        loanId = loanId,
        type = type,
        category = "Test",
        title = "Tx $id",
        amountKurus = amount,
        breakdownPrecision = precision,
        exactBreakdown = exact,
        estimatedBreakdown = estimated,
        effectiveDateEpochDay = day,
        recordedAtMillis = id * 1_000L,
        isArchived = isArchived,
    )
}
