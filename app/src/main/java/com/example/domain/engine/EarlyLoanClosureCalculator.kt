package com.example.domain.engine

import com.example.core.rates.BpsMath
import com.example.core.rates.RateConversionMath
import com.example.core.rates.TaxParameters
import com.example.core.result.DomainValidationException
import com.example.domain.model.BankDataSourceType
import com.example.domain.model.DataPrecision
import com.example.domain.model.DayCountConvention
import com.example.domain.model.Loan
import com.example.domain.model.LoanPrincipalStatus
import com.example.domain.model.LoanStatus
import com.example.domain.model.MonthlyToDailyRateMethod

enum class AnalysisScenarioMode {
    STRICT_FACTUAL,
    HYPOTHETICAL_SCENARIO,
}

enum class ClosureAmountProvenance {
    VERIFIED_BANK_QUOTE,
    PARAMETRIC_CONTRACT_ESTIMATE,
    HYPOTHETICAL_PARAMETRIC_SCENARIO,
    UNAVAILABLE,
}

enum class EarlyClosureCalculationStatus {
    VERIFIED_BANK_QUOTE_AVAILABLE,
    PARAMETRIC_ESTIMATE_AVAILABLE,
    ALREADY_CLOSED_OR_PAID_OFF,
    BLOCKED_CONTRACT_NOT_VERIFIED,
    BLOCKED_MISSING_PARAMETERS,
}

data class HypotheticalEarlyClosureAssumptions(
    val assumeContractAllowsEarlyClosure: Boolean = false,
    val overrideRemainingPrincipalKurus: Long? = null,
    val overrideMonthlyInterestRateBps: Int? = null,
    val overrideKkdfRateBps: Int? = null,
    val overrideBsmvRateBps: Int? = null,
    val overrideDayCountConvention: DayCountConvention? = null,
    val overrideMonthlyToDailyRateMethod: MonthlyToDailyRateMethod? = null,
    val overrideEarlyClosureFeeOrDiscountBps: Int? = null,
    val overrideLastInterestAccrualEpochDay: Long? = null,
) {
    init {
        overrideRemainingPrincipalKurus?.let {
            if (it < 0L) throw DomainValidationException("Varsayimsal anapara negatif olamaz: $it")
        }
        overrideMonthlyInterestRateBps?.let {
            if (it < 0) throw DomainValidationException("Varsayimsal faiz orani negatif olamaz: $it")
        }
        overrideKkdfRateBps?.let {
            if (it < 0) throw DomainValidationException("Varsayimsal KKDF orani negatif olamaz: $it")
        }
        overrideBsmvRateBps?.let {
            if (it < 0) throw DomainValidationException("Varsayimsal BSMV orani negatif olamaz: $it")
        }
    }

    fun hasAnyParameterOverride(): Boolean =
        overrideRemainingPrincipalKurus != null ||
            overrideMonthlyInterestRateBps != null ||
            overrideKkdfRateBps != null ||
            overrideBsmvRateBps != null ||
            overrideDayCountConvention != null ||
            overrideMonthlyToDailyRateMethod != null ||
            overrideEarlyClosureFeeOrDiscountBps != null ||
            overrideLastInterestAccrualEpochDay != null

    fun hasAnyOverrideOrContractAssumption(): Boolean =
        assumeContractAllowsEarlyClosure || hasAnyParameterOverride()
}

data class EarlyLoanClosureResult(
    val loanId: Long,
    val targetDateEpochDay: Long,
    val scenarioMode: AnalysisScenarioMode,
    val status: EarlyClosureCalculationStatus,
    val precision: DataPrecision,
    val provenance: ClosureAmountProvenance,
    val closureAmountKurus: Long?,
    val principalComponentKurus: Long?,
    val accruedInterestKurus: Long?,
    val accruedKkdfKurus: Long?,
    val accruedBsmvKurus: Long?,
    val accruedFinancingCostKurus: Long?,
    val earlyClosureFeeOrDiscountKurus: Long?,
    val accrualDayCount: Long?,
    val grossRemainingScheduleKurus: Long,
    val savingsVsRemainingScheduleKurus: Long?,
    val staleOrUnverifiedBankQuoteKurus: Long?,
    val quoteSource: BankDataSourceType?,
    val missingParameters: List<String>,
    val warnings: List<String>,
    val isHypothetical: Boolean,
)

/**
 * Deterministic early loan closure calculation engine.
 * - Priority 1: Same-day verified bank closure quote (exclusively tagged VERIFIED_EXACT).
 * - Priority 2: Contractual parametric estimation (always tagged ESTIMATED, never VERIFIED_EXACT).
 * - Mandatory enforcement of earlyClosureContractVerified.
 * - Uses Long kurus and BigDecimal only; Double/Float are never used.
 */
object EarlyLoanClosureCalculator {

    private val OFFICIAL_BANK_QUOTE_SOURCES: Set<BankDataSourceType> = setOf(
        BankDataSourceType.BANK_PORTAL_OR_BRANCH_QUOTE,
        BankDataSourceType.SIGNED_CONTRACT_DOCUMENT,
        BankDataSourceType.BANK_PAYMENT_SCHEDULE,
        BankDataSourceType.OFFICIAL_BANK_STATEMENT,
    )

    fun calculate(
        loan: Loan,
        targetDateEpochDay: Long,
        lastInterestAccrualEpochDay: Long? = null,
        scenarioMode: AnalysisScenarioMode = AnalysisScenarioMode.STRICT_FACTUAL,
        hypotheticalAssumptions: HypotheticalEarlyClosureAssumptions? = null,
    ): EarlyLoanClosureResult {
        if (loan.isArchived) {
            throw DomainValidationException("Arsivlenmis kredi icin erken kapama hesaplanamaz (loanId=${loan.id}).")
        }

        val warnings = mutableListOf<String>()
        if (scenarioMode == AnalysisScenarioMode.STRICT_FACTUAL &&
            hypotheticalAssumptions?.hasAnyOverrideOrContractAssumption() == true
        ) {
            warnings += "HYPOTHETICAL_OVERRIDES_IGNORED_IN_STRICT_FACTUAL_MODE"
        }

        if (loan.status == LoanStatus.CLOSED_EARLY || loan.status == LoanStatus.PAID_OFF) {
            return EarlyLoanClosureResult(
                loanId = loan.id,
                targetDateEpochDay = targetDateEpochDay,
                scenarioMode = scenarioMode,
                status = EarlyClosureCalculationStatus.ALREADY_CLOSED_OR_PAID_OFF,
                precision = DataPrecision.NONE,
                provenance = ClosureAmountProvenance.UNAVAILABLE,
                closureAmountKurus = null,
                principalComponentKurus = null,
                accruedInterestKurus = null,
                accruedKkdfKurus = null,
                accruedBsmvKurus = null,
                accruedFinancingCostKurus = null,
                earlyClosureFeeOrDiscountKurus = null,
                accrualDayCount = null,
                grossRemainingScheduleKurus = loan.totalScheduledRemainingKurus,
                savingsVsRemainingScheduleKurus = null,
                staleOrUnverifiedBankQuoteKurus = null,
                quoteSource = loan.closureQuoteSource,
                missingParameters = emptyList(),
                warnings = warnings + "LOAN_ALREADY_CLOSED_OR_PAID_OFF",
                isHypothetical = false,
            )
        }

        val effectiveHypothetical = if (scenarioMode == AnalysisScenarioMode.HYPOTHETICAL_SCENARIO) {
            hypotheticalAssumptions
        } else {
            null
        }

        val contractVerifiedOrHypotheticallyAssumed =
            loan.earlyClosureContractVerified || (effectiveHypothetical?.assumeContractAllowsEarlyClosure == true)

        if (!contractVerifiedOrHypotheticallyAssumed) {
            if (loan.reportedClosureAmountKurus != null) {
                warnings += "BANK_QUOTE_PRESENT_WITHOUT_CONTRACT_VERIFICATION"
            }
            return EarlyLoanClosureResult(
                loanId = loan.id,
                targetDateEpochDay = targetDateEpochDay,
                scenarioMode = scenarioMode,
                status = EarlyClosureCalculationStatus.BLOCKED_CONTRACT_NOT_VERIFIED,
                precision = DataPrecision.NONE,
                provenance = ClosureAmountProvenance.UNAVAILABLE,
                closureAmountKurus = null,
                principalComponentKurus = null,
                accruedInterestKurus = null,
                accruedKkdfKurus = null,
                accruedBsmvKurus = null,
                accruedFinancingCostKurus = null,
                earlyClosureFeeOrDiscountKurus = null,
                accrualDayCount = null,
                grossRemainingScheduleKurus = loan.totalScheduledRemainingKurus,
                savingsVsRemainingScheduleKurus = null,
                staleOrUnverifiedBankQuoteKurus = loan.reportedClosureAmountKurus,
                quoteSource = loan.closureQuoteSource,
                missingParameters = listOf("EARLY_CLOSURE_CONTRACT_VERIFIED"),
                warnings = warnings + "CONTRACT_EARLY_CLOSURE_NOT_VERIFIED",
                isHypothetical = false,
            )
        }

        if (!loan.earlyClosureContractVerified && effectiveHypothetical?.assumeContractAllowsEarlyClosure == true) {
            warnings += "CONTRACT_ASSUMED_FOR_HYPOTHETICAL_ONLY"
        }

        val hasVerifiedSameDayQuote = isVerifiedSameDayBankQuote(loan, targetDateEpochDay)
        val hypotheticalBypassingQuote =
            scenarioMode == AnalysisScenarioMode.HYPOTHETICAL_SCENARIO &&
                (effectiveHypothetical?.hasAnyParameterOverride() == true || !loan.earlyClosureContractVerified)

        // Priority 1: Same-day verified bank quote -> exclusively VERIFIED_EXACT.
        if (hasVerifiedSameDayQuote && !hypotheticalBypassingQuote) {
            val quoteAmount = requireNotNull(loan.reportedClosureAmountKurus)
            if (quoteAmount < 0L) {
                throw DomainValidationException("Banka kapama teklifi negatif olamaz: $quoteAmount")
            }
            val savings = Math.subtractExact(loan.totalScheduledRemainingKurus, quoteAmount)
            return EarlyLoanClosureResult(
                loanId = loan.id,
                targetDateEpochDay = targetDateEpochDay,
                scenarioMode = scenarioMode,
                status = EarlyClosureCalculationStatus.VERIFIED_BANK_QUOTE_AVAILABLE,
                precision = DataPrecision.VERIFIED_EXACT,
                provenance = ClosureAmountProvenance.VERIFIED_BANK_QUOTE,
                closureAmountKurus = quoteAmount,
                principalComponentKurus = if (loan.principalBalanceStatus == LoanPrincipalStatus.VERIFIED_UP_TO_DATE) {
                    loan.verifiedRemainingPrincipalKurus
                } else {
                    null
                },
                accruedInterestKurus = loan.accruedDailyInterestKurus,
                accruedKkdfKurus = null,
                accruedBsmvKurus = null,
                accruedFinancingCostKurus = null,
                earlyClosureFeeOrDiscountKurus = null,
                accrualDayCount = null,
                grossRemainingScheduleKurus = loan.totalScheduledRemainingKurus,
                savingsVsRemainingScheduleKurus = savings,
                staleOrUnverifiedBankQuoteKurus = null,
                quoteSource = loan.closureQuoteSource,
                missingParameters = emptyList(),
                warnings = warnings,
                isHypothetical = false,
            )
        }

        if (hasVerifiedSameDayQuote && hypotheticalBypassingQuote) {
            warnings += "VERIFIED_BANK_QUOTE_OVERRIDDEN_BY_HYPOTHETICAL_SCENARIO"
        } else if (loan.reportedClosureAmountKurus != null) {
            if (!loan.isClosureQuoteVerified) {
                warnings += "UNVERIFIED_BANK_QUOTE_IGNORED"
            } else if (loan.closureQuoteSource !in OFFICIAL_BANK_QUOTE_SOURCES) {
                warnings += "UNOFFICIAL_QUOTE_SOURCE_IGNORED"
            } else if (loan.closureQuoteDateEpochDay != targetDateEpochDay) {
                warnings += "STALE_BANK_QUOTE_IGNORED"
            }
        }

        // Priority 2: Parametric calculation (always ESTIMATED, never VERIFIED_EXACT).
        val staleOrUnverifiedQuote = if (!hasVerifiedSameDayQuote) loan.reportedClosureAmountKurus else null
        return computeParametricEstimate(
            loan = loan,
            targetDateEpochDay = targetDateEpochDay,
            lastInterestAccrualEpochDay = lastInterestAccrualEpochDay,
            scenarioMode = scenarioMode,
            hypothetical = effectiveHypothetical,
            staleOrUnverifiedQuote = staleOrUnverifiedQuote,
            warnings = warnings,
        )
    }

    private fun isVerifiedSameDayBankQuote(loan: Loan, targetDateEpochDay: Long): Boolean {
        return loan.earlyClosureContractVerified &&
            loan.isClosureQuoteVerified &&
            loan.reportedClosureAmountKurus != null &&
            loan.closureQuoteDateEpochDay == targetDateEpochDay &&
            loan.closureQuoteSource in OFFICIAL_BANK_QUOTE_SOURCES
    }

    private fun computeParametricEstimate(
        loan: Loan,
        targetDateEpochDay: Long,
        lastInterestAccrualEpochDay: Long?,
        scenarioMode: AnalysisScenarioMode,
        hypothetical: HypotheticalEarlyClosureAssumptions?,
        staleOrUnverifiedQuote: Long?,
        warnings: MutableList<String>,
    ): EarlyLoanClosureResult {
        val missing = mutableListOf<String>()
        var usedHypotheticalData = !loan.earlyClosureContractVerified &&
            (hypothetical?.assumeContractAllowsEarlyClosure == true)

        val principalKurus: Long? = when (scenarioMode) {
            AnalysisScenarioMode.STRICT_FACTUAL -> {
                if (loan.principalBalanceStatus == LoanPrincipalStatus.VERIFIED_UP_TO_DATE &&
                    loan.verifiedRemainingPrincipalKurus != null
                ) {
                    loan.verifiedRemainingPrincipalKurus
                } else {
                    if (loan.principalBalanceStatus == LoanPrincipalStatus.STALE_UNVERIFIED_PAYMENT) {
                        warnings += "STALE_UNVERIFIED_LOAN_PAYMENT_PRESENT"
                    }
                    missing += "VERIFIED_REMAINING_PRINCIPAL"
                    null
                }
            }
            AnalysisScenarioMode.HYPOTHETICAL_SCENARIO -> {
                when {
                    hypothetical?.overrideRemainingPrincipalKurus != null -> {
                        usedHypotheticalData = true
                        hypothetical.overrideRemainingPrincipalKurus
                    }
                    loan.principalBalanceStatus == LoanPrincipalStatus.VERIFIED_UP_TO_DATE &&
                        loan.verifiedRemainingPrincipalKurus != null -> {
                        loan.verifiedRemainingPrincipalKurus
                    }
                    loan.estimatedRemainingPrincipalKurus != null -> {
                        usedHypotheticalData = true
                        warnings += "ESTIMATED_REMAINING_PRINCIPAL_USED_IN_HYPOTHETICAL"
                        loan.estimatedRemainingPrincipalKurus
                    }
                    else -> {
                        missing += "REMAINING_PRINCIPAL"
                        null
                    }
                }
            }
        }

        val monthlyRateBps: Int? = if (hypothetical?.overrideMonthlyInterestRateBps != null) {
            usedHypotheticalData = true
            hypothetical.overrideMonthlyInterestRateBps
        } else {
            loan.monthlyInterestRateBps
        }
        if (monthlyRateBps == null) {
            missing += "MONTHLY_INTEREST_RATE_BPS"
        }

        val kkdfRateBps: Int? = if (hypothetical?.overrideKkdfRateBps != null) {
            usedHypotheticalData = true
            hypothetical.overrideKkdfRateBps
        } else {
            loan.taxParameters.kkdfRateBps
        }
        if (kkdfRateBps == null) {
            missing += "KKDF_RATE_BPS"
        }

        val bsmvRateBps: Int? = if (hypothetical?.overrideBsmvRateBps != null) {
            usedHypotheticalData = true
            hypothetical.overrideBsmvRateBps
        } else {
            loan.taxParameters.bsmvRateBps
        }
        if (bsmvRateBps == null) {
            missing += "BSMV_RATE_BPS"
        }

        val dayCountConvention: DayCountConvention? = if (hypothetical?.overrideDayCountConvention != null) {
            usedHypotheticalData = true
            hypothetical.overrideDayCountConvention
        } else {
            loan.dayCountConvention
        }
        if (dayCountConvention == null) {
            missing += "DAY_COUNT_CONVENTION"
        }

        val monthlyToDailyRateMethod: MonthlyToDailyRateMethod? =
            if (hypothetical?.overrideMonthlyToDailyRateMethod != null) {
                usedHypotheticalData = true
                hypothetical.overrideMonthlyToDailyRateMethod
            } else {
                loan.monthlyToDailyRateMethod
            }
        if (monthlyToDailyRateMethod == null) {
            missing += "MONTHLY_TO_DAILY_RATE_METHOD"
        }

        val feeOrDiscountBps: Int? = if (hypothetical?.overrideEarlyClosureFeeOrDiscountBps != null) {
            usedHypotheticalData = true
            hypothetical.overrideEarlyClosureFeeOrDiscountBps
        } else {
            loan.earlyClosureFeeOrDiscountBps
        }
        if (feeOrDiscountBps == null) {
            missing += "EARLY_CLOSURE_FEE_OR_DISCOUNT_BPS"
        }

        val effectiveAccrualStart: Long? = if (hypothetical?.overrideLastInterestAccrualEpochDay != null) {
            usedHypotheticalData = true
            hypothetical.overrideLastInterestAccrualEpochDay
        } else {
            lastInterestAccrualEpochDay
        }
        if (effectiveAccrualStart == null) {
            missing += "LAST_INTEREST_ACCRUAL_DATE"
        }

        if (missing.isNotEmpty()) {
            return EarlyLoanClosureResult(
                loanId = loan.id,
                targetDateEpochDay = targetDateEpochDay,
                scenarioMode = scenarioMode,
                status = EarlyClosureCalculationStatus.BLOCKED_MISSING_PARAMETERS,
                precision = DataPrecision.NONE,
                provenance = ClosureAmountProvenance.UNAVAILABLE,
                closureAmountKurus = null,
                principalComponentKurus = principalKurus,
                accruedInterestKurus = null,
                accruedKkdfKurus = null,
                accruedBsmvKurus = null,
                accruedFinancingCostKurus = null,
                earlyClosureFeeOrDiscountKurus = null,
                accrualDayCount = null,
                grossRemainingScheduleKurus = loan.totalScheduledRemainingKurus,
                savingsVsRemainingScheduleKurus = null,
                staleOrUnverifiedBankQuoteKurus = staleOrUnverifiedQuote,
                quoteSource = loan.closureQuoteSource,
                missingParameters = missing,
                warnings = warnings,
                isHypothetical = usedHypotheticalData,
            )
        }

        val resolvedPrincipal = requireNotNull(principalKurus)
        val resolvedRateBps = requireNotNull(monthlyRateBps)
        val resolvedTax = TaxParameters(
            kkdfRateBps = requireNotNull(kkdfRateBps),
            bsmvRateBps = requireNotNull(bsmvRateBps),
        )
        val resolvedConvention = requireNotNull(dayCountConvention)
        val resolvedMethod = requireNotNull(monthlyToDailyRateMethod)
        val resolvedFeeBps = requireNotNull(feeOrDiscountBps)
        val resolvedStartDay = requireNotNull(effectiveAccrualStart)

        if (loan.rateConventionSource == null ||
            loan.rateConventionSource == BankDataSourceType.SPREADSHEET_IMPORT_UNVERIFIED
        ) {
            warnings += "RATE_CONVENTION_SOURCE_UNVERIFIED"
        }

        val accrued = RateConversionMath.calculateAccruedInterestWithTaxOrNull(
            principalKurus = resolvedPrincipal,
            monthlyRateBps = resolvedRateBps,
            taxParameters = resolvedTax,
            startEpochDay = resolvedStartDay,
            endEpochDay = targetDateEpochDay,
            dayCountConvention = resolvedConvention,
            monthlyToDailyRateMethod = resolvedMethod,
        ) ?: throw DomainValidationException("Parametrik gunluk faiz hesaplamasi beklenmedik sekilde bos dondu.")

        val taxSplit = requireNotNull(accrued.taxSplit)
        val feeOrDiscountKurus = BpsMath.applyBps(resolvedPrincipal, resolvedFeeBps)

        val totalBeforeFee = Math.addExact(resolvedPrincipal, taxSplit.totalFinancingCostKurus)
        val closureAmountKurus = Math.addExact(totalBeforeFee, feeOrDiscountKurus)
        if (closureAmountKurus < 0L) {
            throw DomainValidationException(
                "Hesaplanan erken kapama tutari negatif olamaz: $closureAmountKurus"
            )
        }
        val savings = Math.subtractExact(loan.totalScheduledRemainingKurus, closureAmountKurus)

        val provenance = if (usedHypotheticalData) {
            ClosureAmountProvenance.HYPOTHETICAL_PARAMETRIC_SCENARIO
        } else {
            ClosureAmountProvenance.PARAMETRIC_CONTRACT_ESTIMATE
        }

        return EarlyLoanClosureResult(
            loanId = loan.id,
            targetDateEpochDay = targetDateEpochDay,
            scenarioMode = scenarioMode,
            status = EarlyClosureCalculationStatus.PARAMETRIC_ESTIMATE_AVAILABLE,
            precision = DataPrecision.ESTIMATED,
            provenance = provenance,
            closureAmountKurus = closureAmountKurus,
            principalComponentKurus = resolvedPrincipal,
            accruedInterestKurus = accrued.baseInterestKurus,
            accruedKkdfKurus = taxSplit.kkdfKurus,
            accruedBsmvKurus = taxSplit.bsmvKurus,
            accruedFinancingCostKurus = taxSplit.totalFinancingCostKurus,
            earlyClosureFeeOrDiscountKurus = feeOrDiscountKurus,
            accrualDayCount = accrued.dayCount,
            grossRemainingScheduleKurus = loan.totalScheduledRemainingKurus,
            savingsVsRemainingScheduleKurus = savings,
            staleOrUnverifiedBankQuoteKurus = staleOrUnverifiedQuote,
            quoteSource = loan.closureQuoteSource,
            missingParameters = emptyList(),
            warnings = warnings,
            isHypothetical = usedHypotheticalData,
        )
    }
}
