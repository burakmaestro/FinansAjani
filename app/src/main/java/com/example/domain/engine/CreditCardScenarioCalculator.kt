package com.example.domain.engine

import com.example.core.rates.BpsMath
import com.example.domain.model.CreditCard
import com.example.domain.model.CreditCardStatement
import com.example.domain.model.DataPrecision

enum class CreditCardPaymentScenarioType {
    MINIMUM_ONLY,
    FULL_STATEMENT,
    MINIMUM_PLUS_EXTRA,
}

data class CardScenarioOutcome(
    val scenarioType: CreditCardPaymentScenarioType,
    val paymentAmountKurus: Long,
    val cashRemainingAfterPaymentKurus: Long,
    val remainingCardDebtKurus: Long,
    val estimatedNextInterestKurus: Long?,
    val estimatedNextKkdfKurus: Long?,
    val estimatedNextBsmvKurus: Long?,
    val estimatedNextFinancingCostKurus: Long?,
    val financingCostDifferenceVsFullKurus: Long?,
    val projectedNextMonthCashImpactKurus: Long,
    val scenarioMode: AnalysisScenarioMode,
    val precision: DataPrecision,
    val missingParameters: List<String>,
    val isCashShortageWarning: Boolean,
)

data class CardPaymentScenarioComparison(
    val cardId: Long,
    val cardName: String,
    val statementTotalKurus: Long?,
    val minimumPaymentKurus: Long?,
    val userExtraAmountKurus: Long,
    val scenarios: List<CardScenarioOutcome>,
    val warnings: List<String>,
)

object CreditCardScenarioCalculator {
    fun compareScenarios(
        card: CreditCard,
        latestStatement: CreditCardStatement?,
        liquidCashKurus: Long,
        userExtraKurus: Long = 0L,
    ): CardPaymentScenarioComparison {
        val warnings = mutableListOf<String>()
        val statementTotal = latestStatement?.statementTotalKurus ?: card.totalDebtKurus
        val minimumPayment = latestStatement?.minimumPaymentKurus
            ?: card.minPaymentRateBps?.let { BpsMath.applyNonNegativeBps(statementTotal, it) }

        val missing = mutableListOf<String>()
        if (card.contractualInterestRateBps == null) missing += "contractualInterestRateBps"
        if (card.taxParameters.kkdfRateBps == null) missing += "kkdfRateBps"
        if (card.taxParameters.bsmvRateBps == null) missing += "bsmvRateBps"
        if (minimumPayment == null) missing += "minimumPaymentKurus"

        val canCalculateTaxes = missing.none { it in listOf("contractualInterestRateBps", "kkdfRateBps", "bsmvRateBps") }
        val minPay = minimumPayment ?: 0L
        val fullPay = statementTotal
        val minPlusExtraPay = minPay + userExtraKurus.coerceAtLeast(0L)

        val fullOutcome = evaluate(CreditCardPaymentScenarioType.FULL_STATEMENT, fullPay, card.totalDebtKurus, liquidCashKurus, card, canCalculateTaxes, missing, 0L)
        val minOutcome = evaluate(CreditCardPaymentScenarioType.MINIMUM_ONLY, minPay, card.totalDebtKurus, liquidCashKurus, card, canCalculateTaxes, missing, fullOutcome.estimatedNextFinancingCostKurus ?: 0L)
        val minExtraOutcome = evaluate(CreditCardPaymentScenarioType.MINIMUM_PLUS_EXTRA, minPlusExtraPay, card.totalDebtKurus, liquidCashKurus, card, canCalculateTaxes, missing, fullOutcome.estimatedNextFinancingCostKurus ?: 0L)

        val scenarios = listOf(minOutcome, fullOutcome, minExtraOutcome)
        if (missing.isNotEmpty()) warnings += "Eksik parametreler (${missing.joinToString()}) nedeniyle gelecek dönem faiz ve vergi tutarları kesin hesaplanamadı."
        if (scenarios.any { it.isCashShortageWarning }) warnings += "Seçilen ödeme senaryosu mevcut nakit miktarını aşıyor."

        return CardPaymentScenarioComparison(card.id, card.bankName, latestStatement?.statementTotalKurus, minimumPayment, userExtraKurus.coerceAtLeast(0L), scenarios, warnings)
    }

    private fun evaluate(type: CreditCardPaymentScenarioType, pay: Long, debt: Long, cash: Long, card: CreditCard, calc: Boolean, missing: List<String>, fullCost: Long): CardScenarioOutcome {
        val effectivePay = pay.coerceAtLeast(0L)
        val cashRem = cash - effectivePay
        val remDebt = (debt - effectivePay).coerceAtLeast(0L)
        var intK: Long? = null; var kkdfK: Long? = null; var bsmvK: Long? = null; var totalC: Long? = null
        if (calc && card.contractualInterestRateBps != null) {
            val baseInt = BpsMath.applyNonNegativeBps(remDebt, card.contractualInterestRateBps)
            val split = BpsMath.calculateTaxSplitOrNull(baseInt, card.taxParameters)
            if (split != null) { intK = split.interestKurus; kkdfK = split.kkdfKurus; bsmvK = split.bsmvKurus; totalC = split.totalFinancingCostKurus }
        }
        val diff = if (totalC != null) totalC - fullCost else null
        val mode = if (calc) AnalysisScenarioMode.HYPOTHETICAL_SCENARIO else AnalysisScenarioMode.STRICT_FACTUAL
        val prec = if (calc) DataPrecision.ESTIMATED else DataPrecision.NONE
        return CardScenarioOutcome(type, effectivePay, cashRem, remDebt, intK, kkdfK, bsmvK, totalC, diff, cashRem, mode, prec, missing, cashRem < 0L)
    }
}
