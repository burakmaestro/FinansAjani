package com.example.domain.engine

import com.example.core.rates.BpsMath
import com.example.core.rates.TaxParameters
import com.example.core.result.DomainValidationException
import com.example.domain.model.CardInstallment
import com.example.domain.model.CreditCard
import com.example.domain.model.DataPrecision
import com.example.domain.model.InstallmentStatus
import com.example.domain.model.Loan
import com.example.domain.model.LoanInstallment
import com.example.domain.model.LoanPrincipalStatus
import com.example.domain.model.LoanStatus
import com.example.domain.model.RecurringFrequency
import com.example.domain.model.RecurringRule
import com.example.domain.model.TransactionType
import java.util.Locale

enum class DebtPayoffStrategy {
    AVALANCHE,
    SNOWBALL,
}

enum class DebtItemKind {
    CREDIT_CARD,
    LOAN,
}

enum class RecommendationKind {
    VERIFIED_EARLY_CLOSURE,
    HIGH_COST_CARD_PAYDOWN,
    PARAMETRIC_EARLY_CLOSURE,
    MISSING_DATA_ACTION,
}

data class DebtStrategyCandidate(
    val id: String,
    val entityId: Long,
    val name: String,
    val kind: DebtItemKind,
    val balanceKurus: Long?,
    val balancePrecision: DataPrecision,
    val baseMonthlyRateBps: Int?,
    val effectiveMonthlyRateBps: Int?,
    val taxParameters: TaxParameters,
    val estimatedMonthlyCostKurus: Long?,
    val fixedMonthlyPaymentKurus: Long?,
    val minPaymentRateBps: Int?,
    val missingParameters: List<String>,
    val canSimulate: Boolean,
)

data class StrategyMonthlyDetail(
    val monthIndex: Int,
    val yearMonth: String,
    val debtId: String,
    val principalPaidKurus: Long,
    val interestPaidKurus: Long,
    val kkdfPaidKurus: Long,
    val bsmvPaidKurus: Long,
    val totalPaymentKurus: Long,
    val extraPaymentKurus: Long = 0L,
    val remainingBalanceKurus: Long,
)

data class StrategySimulationOutcome(
    val strategy: DebtPayoffStrategy,
    val monthsToPayoff: Int,
    val reachedHorizonCap: Boolean,
    val totalPaidKurus: Long,
    val totalFinancingCostKurus: Long,
    val payoffOrderNames: List<String>,
    val monthlyDetails: List<StrategyMonthlyDetail> = emptyList(),
)

data class DebtStrategyComparisonResult(
    val scenarioMode: AnalysisScenarioMode,
    val isHypothetical: Boolean,
    val precision: DataPrecision,
    val extraMonthlyBudgetKurus: Long,
    val avalancheOrder: List<DebtStrategyCandidate>,
    val snowballOrder: List<DebtStrategyCandidate>,
    val excludedIncompleteDebts: List<DebtStrategyCandidate>,
    val avalancheSimulation: StrategySimulationOutcome?,
    val snowballSimulation: StrategySimulationOutcome?,
    val financingCostSavedAvalancheVsSnowballKurus: Long?,
    val monthsSavedAvalancheVsSnowball: Int?,
    val warnings: List<String>,
)

data class PaymentRecommendation(
    val id: String,
    val kind: RecommendationKind,
    val title: String,
    val detail: String,
    val suggestedPaymentKurus: Long?,
    val estimatedSavingsOrMonthlyBenefitKurus: Long?,
    val scenarioMode: AnalysisScenarioMode,
    val precision: DataPrecision,
    val missingParameters: List<String>,
    val isHypothetical: Boolean,
)

data class MonthlyCashForecastRow(
    val yearMonth: String,
    val recurringIncomeKurus: Long,
    val recurringCashExpenseKurus: Long,
    val loanInstallmentOutflowKurus: Long, // Sum of all loan installments for the month
    val recurringCardPaymentOutflowKurus: Long, // Sum of all recurring card payments for the month
    val totalCashOutflowKurus: Long,
    val netCashDeltaKurus: Long,
    val endingProjectedCashKurus: Long,
    val projectedCardSpendKurus: Long,
    val scheduledCardInstallmentsKurus: Long,
    val loanPaymentsByLoanId: Map<Long, Long> = emptyMap(), // Per-loan installments
    val cardPaymentsByCardId: Map<Long, Long> = emptyMap(), // Per-card recurring payments
)

data class CashFlowForecastResult(
    val scenarioMode: AnalysisScenarioMode,
    val isHypothetical: Boolean,
    val precision: DataPrecision,
    val startingLiquidCashKurus: Long,
    val endingLiquidCashKurus: Long,
    val totalProjectedIncomeKurus: Long,
    val totalProjectedCashOutflowKurus: Long,
    val months: List<MonthlyCashForecastRow>,
    val warnings: List<String>,
)

/**
 * Deterministic debt strategy (Avalanche vs Snowball), advantageous payment advisor,
 * and double-counting-free cash flow forecast engine.
 * - Uses Long kurus, Int bps, and BigDecimal (via BpsMath); Double/Float are never used.
 * - Never fabricates missing rates, taxes, or principal balances.
 * - Preserves strict separation between STRICT_FACTUAL and HYPOTHETICAL_SCENARIO.
 */
object DebtStrategyAndForecastEngine {

    fun comparePayoffStrategies(
        cards: List<CreditCard>,
        loans: List<Loan>,
        monthlyExtraBudgetKurus: Long,
        maxSimulationMonths: Int = 60,
        startYearMonth: String = "2026-11",
    ): DebtStrategyComparisonResult {
        if (monthlyExtraBudgetKurus < 0L) {
            throw DomainValidationException("Ek aylik odeme butcesi negatif olamaz: $monthlyExtraBudgetKurus")
        }
        if (maxSimulationMonths !in 1..360) {
            throw DomainValidationException("Simulasyon ufku 1-360 ay arasinda olmalidir.")
        }
        if (parseYm(startYearMonth) == null) {
            throw DomainValidationException("Simulasyon baslangic ayi YYYY-MM formatinda olmalidir: $startYearMonth")
        }

        val candidates = buildCandidates(cards = cards, loans = loans)
        val simulatable = candidates.filter { it.canSimulate }
        val incomplete = candidates.filter { !it.canSimulate }

        val avalancheOrder = simulatable.sortedWith(
            compareByDescending<DebtStrategyCandidate> { it.effectiveMonthlyRateBps ?: Int.MIN_VALUE }
                .thenBy { it.balanceKurus ?: Long.MAX_VALUE }
        )
        val snowballOrder = simulatable.sortedWith(
            compareBy<DebtStrategyCandidate> { it.balanceKurus ?: Long.MAX_VALUE }
                .thenByDescending { it.effectiveMonthlyRateBps ?: Int.MIN_VALUE }
        )

        val avalancheSim = if (avalancheOrder.isNotEmpty()) {
            simulateStrategy(
                strategy = DebtPayoffStrategy.AVALANCHE,
                orderedCandidates = avalancheOrder,
                monthlyExtraBudgetKurus = monthlyExtraBudgetKurus,
                maxMonths = maxSimulationMonths,
                startYearMonth = startYearMonth,
            )
        } else {
            null
        }

        val snowballSim = if (snowballOrder.isNotEmpty()) {
            simulateStrategy(
                strategy = DebtPayoffStrategy.SNOWBALL,
                orderedCandidates = snowballOrder,
                monthlyExtraBudgetKurus = monthlyExtraBudgetKurus,
                maxMonths = maxSimulationMonths,
                startYearMonth = startYearMonth,
            )
        } else {
            null
        }

        val warnings = mutableListOf<String>()
        if (incomplete.isNotEmpty()) {
            warnings += "${incomplete.size} borç kaleminde faiz, vergi, asgari oran veya anapara eksik olduğu için simülasyona alınmadı (varsayım yapılmadı)."
        }
        if (avalancheSim?.reachedHorizonCap == true || snowballSim?.reachedHorizonCap == true) {
            warnings += "Bazı borçlar $maxSimulationMonths aylık simülasyon ufkunda tamamen kapanmadı."
        }

        val costSaved = if (avalancheSim != null && snowballSim != null) {
            Math.subtractExact(snowballSim.totalFinancingCostKurus, avalancheSim.totalFinancingCostKurus)
        } else {
            null
        }
        val monthsSaved = if (avalancheSim != null && snowballSim != null) {
            snowballSim.monthsToPayoff - avalancheSim.monthsToPayoff
        } else {
            null
        }

        val precision = when {
            simulatable.isEmpty() -> DataPrecision.NONE
            else -> DataPrecision.ESTIMATED
        }

        return DebtStrategyComparisonResult(
            scenarioMode = AnalysisScenarioMode.HYPOTHETICAL_SCENARIO,
            isHypothetical = true,
            precision = precision,
            extraMonthlyBudgetKurus = monthlyExtraBudgetKurus,
            avalancheOrder = avalancheOrder,
            snowballOrder = snowballOrder,
            excludedIncompleteDebts = incomplete,
            avalancheSimulation = avalancheSim,
            snowballSimulation = snowballSim,
            financingCostSavedAvalancheVsSnowballKurus = costSaved,
            monthsSavedAvalancheVsSnowball = monthsSaved,
            warnings = warnings,
        )
    }

    fun generateRecommendations(
        liquidCashKurus: Long,
        extraBudgetKurus: Long,
        cards: List<CreditCard>,
        loans: List<Loan>,
        referenceEpochDay: Long,
    ): List<PaymentRecommendation> {
        val recs = mutableListOf<PaymentRecommendation>()
        val availableForExtra = (liquidCashKurus.coerceAtLeast(0L) + extraBudgetKurus.coerceAtLeast(0L))

        // 1. Evaluate loans via EarlyLoanClosureCalculator in STRICT_FACTUAL mode first
        for (loan in loans) {
            if (loan.isArchived || loan.status != LoanStatus.ACTIVE) continue
            val closure = EarlyLoanClosureCalculator.calculate(
                loan = loan,
                targetDateEpochDay = referenceEpochDay,
                lastInterestAccrualEpochDay = null,
                scenarioMode = AnalysisScenarioMode.STRICT_FACTUAL,
            )
            when (closure.status) {
                EarlyClosureCalculationStatus.VERIFIED_BANK_QUOTE_AVAILABLE -> {
                    val amount = closure.closureAmountKurus
                    val savings = closure.savingsVsRemainingScheduleKurus
                    if (amount != null && savings != null && savings > 0L) {
                        val affordableNote = if (amount <= availableForExtra) {
                            "Mevcut likidite/ek bütçe ile karşılanabilir."
                        } else {
                            "Mevcut likiditeyi aşıyor (${amount - availableForExtra} kuruş ek kaynak gerekir)."
                        }
                        recs += PaymentRecommendation(
                            id = "loan_verified_${loan.id}",
                            kind = RecommendationKind.VERIFIED_EARLY_CLOSURE,
                            title = "${loan.name}: Doğrulanmış Erken Kapama Teklifi",
                            detail = "Aynı gün banka kapama teklifi ile kalan taksit toplamına göre net tasarruf sağlanıyor. $affordableNote",
                            suggestedPaymentKurus = amount,
                            estimatedSavingsOrMonthlyBenefitKurus = savings,
                            scenarioMode = AnalysisScenarioMode.STRICT_FACTUAL,
                            precision = DataPrecision.VERIFIED_EXACT,
                            missingParameters = emptyList(),
                            isHypothetical = false,
                        )
                    }
                }
                EarlyClosureCalculationStatus.PARAMETRIC_ESTIMATE_AVAILABLE -> {
                    val amount = closure.closureAmountKurus
                    val savings = closure.savingsVsRemainingScheduleKurus
                    if (amount != null && savings != null && savings > 0L) {
                        recs += PaymentRecommendation(
                            id = "loan_param_${loan.id}",
                            kind = RecommendationKind.PARAMETRIC_EARLY_CLOSURE,
                            title = "${loan.name}: Sözleşme Parametreli Erken Kapama",
                            detail = "Doğrulanmış sözleşme oranlarıyla tahmini kapama tasarrufu hesaplandı; kesin rakam için bankadan aynı gün teklif alınmalıdır.",
                            suggestedPaymentKurus = amount,
                            estimatedSavingsOrMonthlyBenefitKurus = savings,
                            scenarioMode = AnalysisScenarioMode.STRICT_FACTUAL,
                            precision = DataPrecision.ESTIMATED,
                            missingParameters = closure.missingParameters,
                            isHypothetical = false,
                        )
                    }
                }
                EarlyClosureCalculationStatus.BLOCKED_CONTRACT_NOT_VERIFIED,
                EarlyClosureCalculationStatus.BLOCKED_MISSING_PARAMETERS -> {
                    recs += PaymentRecommendation(
                        id = "loan_missing_${loan.id}",
                        kind = RecommendationKind.MISSING_DATA_ACTION,
                        title = "${loan.name}: Erken Kapama Analizi Eksik Verili",
                        detail = "Eksik sözleşme veya faiz/vergi/tahakkuk bilgisi nedeniyle varsayım yapılmadı.",
                        suggestedPaymentKurus = null,
                        estimatedSavingsOrMonthlyBenefitKurus = null,
                        scenarioMode = AnalysisScenarioMode.STRICT_FACTUAL,
                        precision = DataPrecision.NONE,
                        missingParameters = closure.missingParameters.ifEmpty {
                            listOf("earlyClosureContractVerified / banka teklifi")
                        },
                        isHypothetical = false,
                    )
                }
                EarlyClosureCalculationStatus.ALREADY_CLOSED_OR_PAID_OFF -> Unit
            }
        }

        // 2. Evaluate active credit cards using actual contractual rate + KKDF + BSMV
        val activeCardsWithDebt = cards.filter { !it.isArchived && it.totalDebtKurus > 0L }
        val cardCandidates = activeCardsWithDebt.map { card -> buildCardCandidate(card) }

        cardCandidates
            .filter { it.baseMonthlyRateBps != null && it.effectiveMonthlyRateBps != null }
            .sortedByDescending { it.effectiveMonthlyRateBps ?: Int.MIN_VALUE }
            .forEach { card ->
                val balance = card.balanceKurus ?: return@forEach
                val baseRate = card.baseMonthlyRateBps ?: return@forEach
                val effectiveRate = card.effectiveMonthlyRateBps ?: return@forEach
                val targetPay = minOf(balance, availableForExtra.coerceAtLeast(0L)).takeIf { it > 0L } ?: balance
                val baseSaved = BpsMath.applyNonNegativeBps(targetPay, baseRate)
                val taxSplit = BpsMath.calculateTaxSplitOrNull(baseSaved, card.taxParameters)
                val monthlyCostAvoided = taxSplit?.totalFinancingCostKurus

                recs += PaymentRecommendation(
                    id = "card_pay_${card.entityId}",
                    kind = RecommendationKind.HIGH_COST_CARD_PAYDOWN,
                    title = "${card.name}: Yüksek Efektif Maliyetli Kart Ödemesi",
                    detail = "Vergiler dahil aylık efektif maliyet %${formatBpsPlain(effectiveRate)}. Ek ödeme yapıldığında sonraki ay finansman yükü azalır.",
                    suggestedPaymentKurus = targetPay,
                    estimatedSavingsOrMonthlyBenefitKurus = monthlyCostAvoided,
                    scenarioMode = AnalysisScenarioMode.HYPOTHETICAL_SCENARIO,
                    precision = DataPrecision.ESTIMATED,
                    missingParameters = emptyList(),
                    isHypothetical = true,
                )
            }

        cardCandidates
            .filter { it.baseMonthlyRateBps == null || it.effectiveMonthlyRateBps == null }
            .forEach { card ->
                recs += PaymentRecommendation(
                    id = "card_missing_${card.entityId}",
                    kind = RecommendationKind.MISSING_DATA_ACTION,
                    title = "${card.name}: Kart Faiz/Vergi Parametreleri Eksik",
                    detail = "Akdi faiz, KKDF veya BSMV oranı girilmediği için maliyet sıralamasına dahil edilmedi.",
                    suggestedPaymentKurus = null,
                    estimatedSavingsOrMonthlyBenefitKurus = null,
                    scenarioMode = AnalysisScenarioMode.STRICT_FACTUAL,
                    precision = DataPrecision.NONE,
                    missingParameters = card.missingParameters,
                    isHypothetical = false,
                )
            }

        return recs.sortedWith(
            compareBy<PaymentRecommendation> {
                when (it.kind) {
                    RecommendationKind.VERIFIED_EARLY_CLOSURE -> 0
                    RecommendationKind.HIGH_COST_CARD_PAYDOWN -> 1
                    RecommendationKind.PARAMETRIC_EARLY_CLOSURE -> 2
                    RecommendationKind.MISSING_DATA_ACTION -> 3
                }
            }.thenByDescending { it.estimatedSavingsOrMonthlyBenefitKurus ?: Long.MIN_VALUE }
        )
    }

    /**
     * Deterministic multi-month cash flow forecast combining active RecurringRules,
     * planned LoanInstallments, and CardInstallments without double-counting debt.
     */
    fun forecastCashFlow(
        startingLiquidCashKurus: Long,
        currentYearMonth: String,
        horizonMonths: Int,
        recurringRules: List<RecurringRule>,
        loans: List<Loan>,
        loanInstallmentsByLoan: Map<Long, List<LoanInstallment>>,
        cards: List<CreditCard>,
        cardInstallmentsByCard: Map<Long, List<CardInstallment>>,
    ): CashFlowForecastResult {
        if (horizonMonths !in 1..36) {
            throw DomainValidationException("Nakit tahmini ufku 1-36 ay arasinda olmalidir.")
        }

        val activeLoans = loans.filter { !it.isArchived && it.status == LoanStatus.ACTIVE }
        val activeLoanIds = activeLoans.map { it.id }.toSet()
        val plannedLoanInstallments = loanInstallmentsByLoan
            .filterKeys { it in activeLoanIds }
            .values
            .flatten()
            .filter { !it.isArchived && it.status == InstallmentStatus.PLANNED }

        val activeCardIds = cards.filter { !it.isArchived }.map { it.id }.toSet()
        val cardInstallmentsByMonth = mutableMapOf<String, Long>()
        for ((cardId, list) in cardInstallmentsByCard) {
            if (cardId !in activeCardIds) continue
            for (inst in list) {
                if (inst.isArchived || inst.remainingInstallments <= 0) continue
                val paidCount = (inst.totalInstallments - inst.remainingInstallments).coerceAtLeast(0)
                for (offset in 0 until inst.remainingInstallments) {
                    val ym = addMonths(inst.startYearMonth, paidCount + offset) ?: continue
                    cardInstallmentsByMonth[ym] = Math.addExact(
                        cardInstallmentsByMonth[ym] ?: 0L,
                        inst.monthlyAmountKurus,
                    )
                }
            }
        }

        val activeRules = recurringRules.filter { !it.isArchived && it.isActive }
        val warnings = mutableListOf<String>()
        var hasSkippedLoanRule = false
        var hasCardInstallmentAndPaymentOverlapNote = false

        var runningCash = startingLiquidCashKurus
        var totalIncome = 0L
        var totalOutflow = 0L
        val rows = mutableListOf<MonthlyCashForecastRow>()

        if (activeRules.any { it.frequency == RecurringFrequency.WEEKLY || it.frequency == RecurringFrequency.BIWEEKLY }) {
            warnings += "Haftalık (4x) ve iki haftalık (2x) düzenli kurallar aylık tahmin için sabit çarpanla modellenir."
        }

        for (offset in 0 until horizonMonths) {
            val ym = addMonths(currentYearMonth, offset)
                ?: throw DomainValidationException("Gecersiz baslangic ayi: $currentYearMonth")

            var incomeKurus = 0L
            var cashExpenseKurus = 0L
            var cardPurchaseKurus = 0L
            var cardPaymentKurus = 0L

            val loanInstallmentsThisMonth = plannedLoanInstallments
                .filter { it.yearMonth == ym }
                .sumOf { it.installmentAmountKurus }

            for (rule in activeRules) {
                val occurrences = ruleOccurrencesInMonth(rule, ym, currentYearMonth)
                if (occurrences <= 0) continue
                val ruleTotal = Math.multiplyExact(rule.amountKurus, occurrences.toLong())

                when (rule.type) {
                    TransactionType.INCOME -> {
                        incomeKurus = Math.addExact(incomeKurus, ruleTotal)
                    }
                    TransactionType.CASH_EXPENSE -> {
                        cashExpenseKurus = Math.addExact(cashExpenseKurus, ruleTotal)
                    }
                    TransactionType.CARD_PURCHASE -> {
                        // Tracked as projected card spending only; never deducted directly from cash.
                        cardPurchaseKurus = Math.addExact(cardPurchaseKurus, ruleTotal)
                    }
                    TransactionType.CARD_PAYMENT -> {
                        cardPaymentKurus = Math.addExact(cardPaymentKurus, ruleTotal)
                    }
                    TransactionType.LOAN_PAYMENT -> {
                        // Anti-double-counting: never add recurring LOAN_PAYMENT if scheduled LoanInstallments already cover this month.
                        if (loanInstallmentsThisMonth > 0L) {
                            hasSkippedLoanRule = true
                        } else {
                            cashExpenseKurus = Math.addExact(cashExpenseKurus, ruleTotal)
                        }
                    }
                }
            }

            val scheduledCardInst = cardInstallmentsByMonth[ym] ?: 0L
            if (scheduledCardInst > 0L && cardPaymentKurus > 0L) {
                hasCardInstallmentAndPaymentOverlapNote = true
            }

            // Card installments are billed onto statements and are NOT added on top of recurringCardPaymentOutflowKurus.
            val monthCashOutflow = Math.addExact(
                cashExpenseKurus,
                Math.addExact(loanInstallmentsThisMonth, cardPaymentKurus),
            )
            val netDelta = Math.subtractExact(incomeKurus, monthCashOutflow)
            runningCash = Math.addExact(runningCash, netDelta)
            totalIncome = Math.addExact(totalIncome, incomeKurus)
            totalOutflow = Math.addExact(totalOutflow, monthCashOutflow)

            rows += MonthlyCashForecastRow(
                yearMonth = ym,
                recurringIncomeKurus = incomeKurus,
                recurringCashExpenseKurus = cashExpenseKurus,
                loanInstallmentOutflowKurus = loanInstallmentsThisMonth,
                recurringCardPaymentOutflowKurus = cardPaymentKurus,
                totalCashOutflowKurus = monthCashOutflow,
                netCashDeltaKurus = netDelta,
                endingProjectedCashKurus = runningCash,
                projectedCardSpendKurus = cardPurchaseKurus,
                scheduledCardInstallmentsKurus = scheduledCardInst,
            )
        }

        if (hasSkippedLoanRule) {
            warnings += "Çift sayımı önlemek için planlı kredi taksitlerinin bulunduğu aylarda tekrarlayan LOAN_PAYMENT kuralı nakit çıkışına ikinci kez eklenmedi."
        }
        if (hasCardInstallmentAndPaymentOverlapNote) {
            warnings += "Kart taksitleri yalnızca kart yükü olarak izlenir; nakit çıkışında yalnız tanımlı kart ödemesi kuralı düşülerek çift sayım engellendi."
        }

        val hasMissingLoanSchedules = activeLoans.any { loan ->
            loan.remainingMonths > 0 && plannedLoanInstallments.none { it.loanId == loan.id }
        }
        if (hasMissingLoanSchedules) {
            warnings += "Taksit takvimi olmayan aktif krediler nakit tahminine varsayımsal olarak eklenmedi."
        }

        return CashFlowForecastResult(
            scenarioMode = AnalysisScenarioMode.HYPOTHETICAL_SCENARIO,
            isHypothetical = true,
            precision = DataPrecision.ESTIMATED,
            startingLiquidCashKurus = startingLiquidCashKurus,
            endingLiquidCashKurus = runningCash,
            totalProjectedIncomeKurus = totalIncome,
            totalProjectedCashOutflowKurus = totalOutflow,
            months = rows,
            warnings = warnings,
        )
    }

    private fun buildCandidates(
        cards: List<CreditCard>,
        loans: List<Loan>,
    ): List<DebtStrategyCandidate> {
        val list = mutableListOf<DebtStrategyCandidate>()
        for (card in cards) {
            if (card.isArchived || card.totalDebtKurus <= 0L) continue
            list += buildCardCandidate(card)
        }
        for (loan in loans) {
            if (loan.isArchived || loan.status != LoanStatus.ACTIVE) continue
            list += buildLoanCandidate(loan)
        }
        return list
    }

    private fun buildCardCandidate(card: CreditCard): DebtStrategyCandidate {
        val missing = mutableListOf<String>()
        if (card.contractualInterestRateBps == null) missing += "contractualInterestRateBps"
        if (card.taxParameters.kkdfRateBps == null) missing += "kkdfRateBps"
        if (card.taxParameters.bsmvRateBps == null) missing += "bsmvRateBps"
        if (card.minPaymentRateBps == null) missing += "minPaymentRateBps"

        val effectiveRate = BpsMath.effectiveMonthlyRateBpsOrNull(card.contractualInterestRateBps, card.taxParameters)
        val estimatedMonthlyCost = if (card.contractualInterestRateBps != null && effectiveRate != null) {
            val baseInt = BpsMath.applyNonNegativeBps(card.totalDebtKurus, card.contractualInterestRateBps)
            BpsMath.calculateTaxSplitOrNull(baseInt, card.taxParameters)?.totalFinancingCostKurus
        } else {
            null
        }

        return DebtStrategyCandidate(
            id = "card_${card.id}",
            entityId = card.id,
            name = card.bankName,
            kind = DebtItemKind.CREDIT_CARD,
            balanceKurus = card.totalDebtKurus,
            balancePrecision = DataPrecision.VERIFIED_EXACT,
            baseMonthlyRateBps = card.contractualInterestRateBps,
            effectiveMonthlyRateBps = effectiveRate,
            taxParameters = card.taxParameters,
            estimatedMonthlyCostKurus = estimatedMonthlyCost,
            fixedMonthlyPaymentKurus = null,
            minPaymentRateBps = card.minPaymentRateBps,
            missingParameters = missing,
            canSimulate = card.totalDebtKurus > 0L &&
                card.contractualInterestRateBps != null &&
                effectiveRate != null &&
                card.minPaymentRateBps != null,
        )
    }

    private fun buildLoanCandidate(loan: Loan): DebtStrategyCandidate {
        val missing = mutableListOf<String>()
        val (principal, precision) = when {
            loan.principalBalanceStatus == LoanPrincipalStatus.VERIFIED_UP_TO_DATE &&
                loan.verifiedRemainingPrincipalKurus != null ->
                loan.verifiedRemainingPrincipalKurus to DataPrecision.VERIFIED_EXACT
            loan.estimatedRemainingPrincipalKurus != null ->
                loan.estimatedRemainingPrincipalKurus to DataPrecision.ESTIMATED
            else -> {
                missing += "verifiedRemainingPrincipalKurus"
                null to DataPrecision.NONE
            }
        }
        if (loan.monthlyInterestRateBps == null) missing += "monthlyInterestRateBps"
        if (loan.taxParameters.kkdfRateBps == null) missing += "kkdfRateBps"
        if (loan.taxParameters.bsmvRateBps == null) missing += "bsmvRateBps"

        val effectiveRate = BpsMath.effectiveMonthlyRateBpsOrNull(loan.monthlyInterestRateBps, loan.taxParameters)
        val estimatedMonthlyCost = if (principal != null && loan.monthlyInterestRateBps != null && effectiveRate != null) {
            val baseInt = BpsMath.applyNonNegativeBps(principal, loan.monthlyInterestRateBps)
            BpsMath.calculateTaxSplitOrNull(baseInt, loan.taxParameters)?.totalFinancingCostKurus
        } else {
            null
        }

        return DebtStrategyCandidate(
            id = "loan_${loan.id}",
            entityId = loan.id,
            name = loan.name,
            kind = DebtItemKind.LOAN,
            balanceKurus = principal,
            balancePrecision = precision,
            baseMonthlyRateBps = loan.monthlyInterestRateBps,
            effectiveMonthlyRateBps = effectiveRate,
            taxParameters = loan.taxParameters,
            estimatedMonthlyCostKurus = estimatedMonthlyCost,
            fixedMonthlyPaymentKurus = loan.monthlyInstallmentKurus,
            minPaymentRateBps = null,
            missingParameters = missing,
            canSimulate = principal != null &&
                principal > 0L &&
                loan.monthlyInterestRateBps != null &&
                effectiveRate != null &&
                loan.monthlyInstallmentKurus > 0L,
        )
    }

    private data class MutableSimDebt(
        val id: String,
        val name: String,
        val kind: DebtItemKind,
        var balanceKurus: Long,
        val baseMonthlyRateBps: Int,
        val taxParameters: TaxParameters,
        val fixedMonthlyPaymentKurus: Long?,
        val minPaymentRateBps: Int?,
        var paidOff: Boolean = false,
    )

    private fun simulateStrategy(
        strategy: DebtPayoffStrategy,
        orderedCandidates: List<DebtStrategyCandidate>,
        monthlyExtraBudgetKurus: Long,
        maxMonths: Int,
        startYearMonth: String,
    ): StrategySimulationOutcome {
        val debts = orderedCandidates.map {
            MutableSimDebt(
                id = it.id,
                name = it.name,
                kind = it.kind,
                balanceKurus = it.balanceKurus ?: 0L,
                baseMonthlyRateBps = it.baseMonthlyRateBps ?: 0,
                taxParameters = it.taxParameters,
                fixedMonthlyPaymentKurus = it.fixedMonthlyPaymentKurus,
                minPaymentRateBps = it.minPaymentRateBps,
            )
        }

        // Fixed monthly payment pool = initial minimums + extra budget (rollover when debts close)
        val initialMinimumPool = debts.sumOf { d ->
            when (d.kind) {
                DebtItemKind.LOAN -> minOf(d.balanceKurus, d.fixedMonthlyPaymentKurus ?: 0L)
                DebtItemKind.CREDIT_CARD -> minOf(
                    d.balanceKurus,
                    BpsMath.applyNonNegativeBps(d.balanceKurus, d.minPaymentRateBps ?: 0),
                )
            }
        }
        val monthlyBudgetPool = Math.addExact(initialMinimumPool, monthlyExtraBudgetKurus)

        var totalPaid = 0L
        var totalFinancingCost = 0L
        var monthsElapsed = 0
        val payoffOrder = mutableListOf<String>()
        val monthlyDetails = mutableListOf<StrategyMonthlyDetail>()

        while (monthsElapsed < maxMonths && debts.any { it.balanceKurus > 0L }) {
            monthsElapsed++
            val currentYm = addMonths(startYearMonth, monthsElapsed - 1) ?: "2026-11"

            // 1. Accrue monthly interest + KKDF + BSMV
            // Accrue financing cost independently for each debt.
            val interestByDebt = mutableMapOf<String, Long>()
            val kkdfByDebt = mutableMapOf<String, Long>()
            val bsmvByDebt = mutableMapOf<String, Long>()
            val costByDebt = mutableMapOf<String, Long>()
            for (d in debts) {
                if (d.balanceKurus <= 0L) continue
                val baseInterest = BpsMath.applyNonNegativeBps(d.balanceKurus, d.baseMonthlyRateBps)
                val taxSplit = BpsMath.calculateTaxSplitOrNull(baseInterest, d.taxParameters)
                    ?: throw DomainValidationException("Simulasyon sirasinda vergi parametreleri eksik: ${d.name}")
                interestByDebt[d.id] = taxSplit.interestKurus
                kkdfByDebt[d.id] = taxSplit.kkdfKurus
                bsmvByDebt[d.id] = taxSplit.bsmvKurus
                costByDebt[d.id] = taxSplit.totalFinancingCostKurus
                totalFinancingCost = Math.addExact(totalFinancingCost, taxSplit.totalFinancingCostKurus)
                d.balanceKurus = Math.addExact(d.balanceKurus, taxSplit.totalFinancingCostKurus)
            }

            // Contractual/minimum payments are applied before extra principal payments.
            val paymentByDebt = mutableMapOf<String, Long>()
            val extraByDebt = mutableMapOf<String, Long>()
            val balanceBeforePaymentByDebt = debts.associate { it.id to it.balanceKurus }
            var paidThisMonth = 0L
            for (d in debts) {
                if (d.balanceKurus <= 0L) continue
                val minPay = when (d.kind) {
                    DebtItemKind.LOAN -> d.fixedMonthlyPaymentKurus ?: 0L
                    DebtItemKind.CREDIT_CARD -> BpsMath.applyNonNegativeBps(d.balanceKurus, d.minPaymentRateBps ?: 0)
                }
                val actualPay = minOf(d.balanceKurus, minPay)
                d.balanceKurus -= actualPay
                paymentByDebt[d.id] = actualPay
                paidThisMonth = Math.addExact(paidThisMonth, actualPay)
                totalPaid = Math.addExact(totalPaid, actualPay)
            }

            // The fixed pool rolls unused minimums forward after an account is paid off.
            var extraAvailable = (monthlyBudgetPool - paidThisMonth).coerceAtLeast(0L)
            for (d in debts) {
                if (extraAvailable <= 0L) break
                if (d.balanceKurus <= 0L) continue
                val extraPay = minOf(d.balanceKurus, extraAvailable)
                d.balanceKurus -= extraPay
                extraAvailable -= extraPay
                extraByDebt[d.id] = extraPay
                paymentByDebt[d.id] = Math.addExact(paymentByDebt[d.id] ?: 0L, extraPay)
                totalPaid = Math.addExact(totalPaid, extraPay)
            }

            for (d in debts) {
                val totalPayment = paymentByDebt[d.id] ?: 0L
                val accruedCost = costByDebt[d.id] ?: 0L
                val balanceBeforePayment = balanceBeforePaymentByDebt[d.id] ?: d.balanceKurus
                // Payments first settle accrued interest/taxes; only the remainder reduces principal.
                val principalPaid = (totalPayment - minOf(totalPayment, accruedCost))
                    .coerceAtMost(balanceBeforePayment - accruedCost)
                    .coerceAtLeast(0L)
                monthlyDetails.add(
                    StrategyMonthlyDetail(
                        monthIndex = monthsElapsed,
                        yearMonth = currentYm,
                        debtId = d.id,
                        principalPaidKurus = principalPaid,
                        interestPaidKurus = interestByDebt[d.id] ?: 0L,
                        kkdfPaidKurus = kkdfByDebt[d.id] ?: 0L,
                        bsmvPaidKurus = bsmvByDebt[d.id] ?: 0L,
                        totalPaymentKurus = totalPayment,
                        extraPaymentKurus = extraByDebt[d.id] ?: 0L,
                        remainingBalanceKurus = d.balanceKurus,
                    )
                )
            }

            for (d in debts) {
                if (!d.paidOff && d.balanceKurus == 0L) {
                    d.paidOff = true
                    payoffOrder += d.name
                }
            }
        }

        val reachedCap = debts.any { it.balanceKurus > 0L }
        return StrategySimulationOutcome(
            strategy = strategy,
            monthsToPayoff = monthsElapsed,
            reachedHorizonCap = reachedCap,
            totalPaidKurus = totalPaid,
            totalFinancingCostKurus = totalFinancingCost,
            payoffOrderNames = payoffOrder,
            monthlyDetails = monthlyDetails
        )
    }

    private fun ruleOccurrencesInMonth(
        rule: RecurringRule,
        targetYearMonth: String,
        fallbackStartYearMonth: String,
    ): Int {
        val anchorYm = rule.startYearMonth ?: fallbackStartYearMonth
        if (targetYearMonth < anchorYm) return 0
        if (rule.endYearMonth != null && targetYearMonth > rule.endYearMonth) return 0

        val diffMonths = monthsBetween(anchorYm, targetYearMonth) ?: return 0
        if (diffMonths < 0) return 0

        return when (rule.frequency) {
            RecurringFrequency.MONTHLY -> 1
            RecurringFrequency.BIWEEKLY -> 2
            RecurringFrequency.WEEKLY -> 4
            RecurringFrequency.QUARTERLY -> if (diffMonths % 3 == 0) 1 else 0
            RecurringFrequency.YEARLY -> if (diffMonths % 12 == 0) 1 else 0
        }
    }

    private fun parseYm(ym: String): Pair<Int, Int>? {
        val parts = ym.trim().split('-')
        if (parts.size != 2) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (m !in 1..12 || y < 1970) return null
        return y to m
    }

    private fun addMonths(ym: String, offset: Int): String? {
        val (y0, m0) = parseYm(ym) ?: return null
        val total = y0 * 12 + (m0 - 1) + offset
        if (total < 0) return null
        return String.format(Locale.US, "%04d-%02d", total / 12, (total % 12) + 1)
    }

    private fun monthsBetween(fromYm: String, toYm: String): Int? {
        val (y1, m1) = parseYm(fromYm) ?: return null
        val (y2, m2) = parseYm(toYm) ?: return null
        return (y2 * 12 + (m2 - 1)) - (y1 * 12 + (m1 - 1))
    }

    private fun formatBpsPlain(bps: Int): String {
        val whole = bps / 100
        val frac = kotlin.math.abs(bps % 100)
        return String.format(Locale.US, "%d,%02d", whole, frac)
    }
}
