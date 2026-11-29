package com.example

import com.example.core.rates.TaxParameters
import com.example.core.result.DomainValidationException
import com.example.domain.engine.AnalysisScenarioMode
import com.example.domain.engine.ClosureAmountProvenance
import com.example.domain.engine.EarlyClosureCalculationStatus
import com.example.domain.engine.EarlyLoanClosureCalculator
import com.example.domain.engine.HypotheticalEarlyClosureAssumptions
import com.example.domain.model.BankDataSourceType
import com.example.domain.model.DataPrecision
import com.example.domain.model.DayCountConvention
import com.example.domain.model.Loan
import com.example.domain.model.LoanCategory
import com.example.domain.model.LoanPrincipalStatus
import com.example.domain.model.LoanStatus
import com.example.domain.model.MonthlyToDailyRateMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EarlyLoanClosureCalculatorTest {

    private val march1 = 20_513L // 2026-03-01
    private val march13 = 20_525L // 2026-03-13 (12 days later)

    @Test
    fun `verified same-day bank quote has priority and exclusively produces VERIFIED_EXACT`() {
        val loan = baseLoan().copy(
            earlyClosureContractVerified = true,
            isClosureQuoteVerified = true,
            reportedClosureAmountKurus = 5_081_250L,
            closureQuoteDateEpochDay = march13,
            closureQuoteSource = BankDataSourceType.BANK_PORTAL_OR_BRANCH_QUOTE,
            totalScheduledRemainingKurus = 6_200_000L,
        )

        val result = EarlyLoanClosureCalculator.calculate(
            loan = loan,
            targetDateEpochDay = march13,
            lastInterestAccrualEpochDay = march1,
            scenarioMode = AnalysisScenarioMode.STRICT_FACTUAL,
        )

        assertEquals(EarlyClosureCalculationStatus.VERIFIED_BANK_QUOTE_AVAILABLE, result.status)
        assertEquals(DataPrecision.VERIFIED_EXACT, result.precision)
        assertEquals(ClosureAmountProvenance.VERIFIED_BANK_QUOTE, result.provenance)
        assertEquals(5_081_250L, result.closureAmountKurus)
        assertEquals(1_118_750L, result.savingsVsRemainingScheduleKurus)
        assertNull(result.staleOrUnverifiedBankQuoteKurus)
        assertFalse(result.isHypothetical)
    }

    @Test
    fun `stale or unverified bank quote never produces VERIFIED_EXACT and falls back to ESTIMATED parametric`() {
        val staleQuoteLoan = baseLoan().copy(
            earlyClosureContractVerified = true,
            isClosureQuoteVerified = true,
            reportedClosureAmountKurus = 5_050_000L,
            closureQuoteDateEpochDay = march1, // stale relative to march13
            closureQuoteSource = BankDataSourceType.BANK_PORTAL_OR_BRANCH_QUOTE,
        )

        val staleResult = EarlyLoanClosureCalculator.calculate(
            loan = staleQuoteLoan,
            targetDateEpochDay = march13,
            lastInterestAccrualEpochDay = march1,
        )

        assertEquals(EarlyClosureCalculationStatus.PARAMETRIC_ESTIMATE_AVAILABLE, staleResult.status)
        assertEquals(DataPrecision.ESTIMATED, staleResult.precision)
        assertEquals(ClosureAmountProvenance.PARAMETRIC_CONTRACT_ESTIMATE, staleResult.provenance)
        assertEquals(5_076_932L, staleResult.closureAmountKurus)
        assertEquals(5_050_000L, staleResult.staleOrUnverifiedBankQuoteKurus)
        assertTrue("STALE_BANK_QUOTE_IGNORED" in staleResult.warnings)

        val unverifiedSpreadsheetLoan = baseLoan().copy(
            earlyClosureContractVerified = true,
            isClosureQuoteVerified = true,
            reportedClosureAmountKurus = 5_050_000L,
            closureQuoteDateEpochDay = march13,
            closureQuoteSource = BankDataSourceType.SPREADSHEET_IMPORT_UNVERIFIED,
        )

        val unverifiedResult = EarlyLoanClosureCalculator.calculate(
            loan = unverifiedSpreadsheetLoan,
            targetDateEpochDay = march13,
            lastInterestAccrualEpochDay = march1,
        )
        assertEquals(DataPrecision.ESTIMATED, unverifiedResult.precision)
        assertEquals(ClosureAmountProvenance.PARAMETRIC_CONTRACT_ESTIMATE, unverifiedResult.provenance)
        assertTrue("UNOFFICIAL_QUOTE_SOURCE_IGNORED" in unverifiedResult.warnings)
    }

    @Test
    fun `unverified earlyClosureContractVerified blocks calculation even when quote or rates exist`() {
        val loan = baseLoan().copy(
            earlyClosureContractVerified = false,
            isClosureQuoteVerified = true,
            reportedClosureAmountKurus = 5_081_250L,
            closureQuoteDateEpochDay = march13,
            closureQuoteSource = BankDataSourceType.BANK_PORTAL_OR_BRANCH_QUOTE,
        )

        val result = EarlyLoanClosureCalculator.calculate(
            loan = loan,
            targetDateEpochDay = march13,
            lastInterestAccrualEpochDay = march1,
            scenarioMode = AnalysisScenarioMode.STRICT_FACTUAL,
        )

        assertEquals(EarlyClosureCalculationStatus.BLOCKED_CONTRACT_NOT_VERIFIED, result.status)
        assertEquals(DataPrecision.NONE, result.precision)
        assertEquals(ClosureAmountProvenance.UNAVAILABLE, result.provenance)
        assertNull(result.closureAmountKurus)
        assertTrue("EARLY_CLOSURE_CONTRACT_VERIFIED" in result.missingParameters)
        assertEquals(5_081_250L, result.staleOrUnverifiedBankQuoteKurus)
    }

    @Test
    fun `parametric calculation computes separate KKDF and BSMV rounding plus fees and marks ESTIMATED`() {
        // Worked example: 50_000 TL (5_000_000 krus), 300 bps/mo, 12 days ACTUAL_365 + ANNUALIZED_SIMPLE_12X
        // Base interest = 59_178 krus; KKDF (15%) = 8_877; BSMV (15%) = 8_877; Total = 5_076_932 krus
        val consumerLoan = baseLoan()
        val consumerResult = EarlyLoanClosureCalculator.calculate(
            loan = consumerLoan,
            targetDateEpochDay = march13,
            lastInterestAccrualEpochDay = march1,
        )

        assertEquals(EarlyClosureCalculationStatus.PARAMETRIC_ESTIMATE_AVAILABLE, consumerResult.status)
        assertEquals(DataPrecision.ESTIMATED, consumerResult.precision)
        assertEquals(ClosureAmountProvenance.PARAMETRIC_CONTRACT_ESTIMATE, consumerResult.provenance)
        assertEquals(12L, consumerResult.accrualDayCount)
        assertEquals(59_178L, consumerResult.accruedInterestKurus)
        assertEquals(8_877L, consumerResult.accruedKkdfKurus)
        assertEquals(8_877L, consumerResult.accruedBsmvKurus)
        assertEquals(76_932L, consumerResult.accruedFinancingCostKurus)
        assertEquals(0L, consumerResult.earlyClosureFeeOrDiscountKurus)
        assertEquals(5_076_932L, consumerResult.closureAmountKurus)
        assertFalse(consumerResult.isHypothetical)

        // Mortgage with 0%/0% taxes and 100 bps (1%) early closure fee on principal (50_000 krus)
        val mortgageLoan = baseLoan().copy(
            loanCategory = LoanCategory.MORTGAGE,
            taxParameters = TaxParameters(kkdfRateBps = 0, bsmvRateBps = 0),
            earlyClosureFeeOrDiscountBps = 100,
        )
        val mortgageResult = EarlyLoanClosureCalculator.calculate(
            loan = mortgageLoan,
            targetDateEpochDay = march13,
            lastInterestAccrualEpochDay = march1,
        )
        assertEquals(DataPrecision.ESTIMATED, mortgageResult.precision)
        assertEquals(59_178L, mortgageResult.accruedInterestKurus)
        assertEquals(0L, mortgageResult.accruedKkdfKurus)
        assertEquals(0L, mortgageResult.accruedBsmvKurus)
        assertEquals(50_000L, mortgageResult.earlyClosureFeeOrDiscountKurus)
        assertEquals(5_109_178L, mortgageResult.closureAmountKurus)
    }

    @Test
    fun `missing interest, tax, day-count, fee or accrual date blocks parametric calculation`() {
        val incompleteLoan = baseLoan().copy(
            monthlyInterestRateBps = null,
            taxParameters = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = null),
            dayCountConvention = null,
            monthlyToDailyRateMethod = null,
            earlyClosureFeeOrDiscountBps = null,
            principalBalanceStatus = LoanPrincipalStatus.STALE_UNVERIFIED_PAYMENT,
        )

        val result = EarlyLoanClosureCalculator.calculate(
            loan = incompleteLoan,
            targetDateEpochDay = march13,
            lastInterestAccrualEpochDay = null,
        )

        assertEquals(EarlyClosureCalculationStatus.BLOCKED_MISSING_PARAMETERS, result.status)
        assertEquals(DataPrecision.NONE, result.precision)
        assertEquals(ClosureAmountProvenance.UNAVAILABLE, result.provenance)
        assertNull(result.closureAmountKurus)
        assertTrue("VERIFIED_REMAINING_PRINCIPAL" in result.missingParameters)
        assertTrue("MONTHLY_INTEREST_RATE_BPS" in result.missingParameters)
        assertTrue("BSMV_RATE_BPS" in result.missingParameters)
        assertTrue("DAY_COUNT_CONVENTION" in result.missingParameters)
        assertTrue("MONTHLY_TO_DAILY_RATE_METHOD" in result.missingParameters)
        assertTrue("EARLY_CLOSURE_FEE_OR_DISCOUNT_BPS" in result.missingParameters)
        assertTrue("LAST_INTEREST_ACCRUAL_DATE" in result.missingParameters)
    }

    @Test
    fun `STRICT_FACTUAL ignores hypothetical overrides while HYPOTHETICAL_SCENARIO runs without mutating loan`() {
        val rawLoan = baseLoan().copy(
            earlyClosureContractVerified = false,
            monthlyInterestRateBps = null,
            taxParameters = TaxParameters(kkdfRateBps = null, bsmvRateBps = null),
            dayCountConvention = null,
            monthlyToDailyRateMethod = null,
            earlyClosureFeeOrDiscountBps = null,
        )
        val hypothetical = HypotheticalEarlyClosureAssumptions(
            assumeContractAllowsEarlyClosure = true,
            overrideMonthlyInterestRateBps = 300,
            overrideKkdfRateBps = 1500,
            overrideBsmvRateBps = 1500,
            overrideDayCountConvention = DayCountConvention.ACTUAL_360,
            overrideMonthlyToDailyRateMethod = MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X,
            overrideEarlyClosureFeeOrDiscountBps = 0,
            overrideLastInterestAccrualEpochDay = march1,
        )

        val strictResult = EarlyLoanClosureCalculator.calculate(
            loan = rawLoan,
            targetDateEpochDay = march13,
            scenarioMode = AnalysisScenarioMode.STRICT_FACTUAL,
            hypotheticalAssumptions = hypothetical,
        )
        assertEquals(EarlyClosureCalculationStatus.BLOCKED_CONTRACT_NOT_VERIFIED, strictResult.status)
        assertEquals(DataPrecision.NONE, strictResult.precision)
        assertNull(strictResult.closureAmountKurus)
        assertTrue("HYPOTHETICAL_OVERRIDES_IGNORED_IN_STRICT_FACTUAL_MODE" in strictResult.warnings)

        val hypotheticalResult = EarlyLoanClosureCalculator.calculate(
            loan = rawLoan,
            targetDateEpochDay = march13,
            scenarioMode = AnalysisScenarioMode.HYPOTHETICAL_SCENARIO,
            hypotheticalAssumptions = hypothetical,
        )
        assertEquals(EarlyClosureCalculationStatus.PARAMETRIC_ESTIMATE_AVAILABLE, hypotheticalResult.status)
        assertEquals(DataPrecision.ESTIMATED, hypotheticalResult.precision)
        assertEquals(ClosureAmountProvenance.HYPOTHETICAL_PARAMETRIC_SCENARIO, hypotheticalResult.provenance)
        assertTrue(hypotheticalResult.isHypothetical)
        // ACTUAL_360 + ANNUALIZED_SIMPLE_12X for 12 days -> 60_000 interest + 9_000 KKDF + 9_000 BSMV = 5_078_000
        assertEquals(60_000L, hypotheticalResult.accruedInterestKurus)
        assertEquals(9_000L, hypotheticalResult.accruedKkdfKurus)
        assertEquals(9_000L, hypotheticalResult.accruedBsmvKurus)
        assertEquals(5_078_000L, hypotheticalResult.closureAmountKurus)

        // Ensure original Loan object remained completely unchanged
        assertFalse(rawLoan.earlyClosureContractVerified)
        assertNull(rawLoan.monthlyInterestRateBps)
        assertNull(rawLoan.taxParameters.kkdfRateBps)
    }

    @Test(expected = DomainValidationException::class)
    fun `archived loan throws DomainValidationException and closed loan never returns VERIFIED_EXACT`() {
        val paidOffResult = EarlyLoanClosureCalculator.calculate(
            loan = baseLoan().copy(status = LoanStatus.PAID_OFF),
            targetDateEpochDay = march13,
        )
        assertEquals(EarlyClosureCalculationStatus.ALREADY_CLOSED_OR_PAID_OFF, paidOffResult.status)
        assertEquals(DataPrecision.NONE, paidOffResult.precision)
        assertNull(paidOffResult.closureAmountKurus)

        EarlyLoanClosureCalculator.calculate(
            loan = baseLoan().copy(isArchived = true),
            targetDateEpochDay = march13,
        )
    }

    private fun baseLoan(): Loan = Loan(
        id = 1L,
        syncId = "loan-1",
        name = "Ihtiyac Kredisi",
        loanCategory = LoanCategory.PERSONAL_NEED,
        status = LoanStatus.ACTIVE,
        originalPrincipalKurus = 6_000_000L,
        openingVerifiedPrincipalKurus = 5_000_000L,
        openingPrincipalDateEpochDay = march1,
        verifiedRemainingPrincipalKurus = 5_000_000L,
        principalBalanceStatus = LoanPrincipalStatus.VERIFIED_UP_TO_DATE,
        estimatedRemainingPrincipalKurus = 5_000_000L,
        monthlyInstallmentKurus = 550_000L,
        totalScheduledRemainingKurus = 6_200_000L,
        monthlyInterestRateBps = 300,
        taxParameters = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500),
        earlyClosureFeeOrDiscountBps = 0,
        remainingMonths = 12,
        paymentDayOfMonth = 1,
        createdAtMillis = 1_700_000_000_000L,
        updatedAtMillis = 1_700_000_000_000L,
        earlyClosureContractVerified = true,
        dayCountConvention = DayCountConvention.ACTUAL_365,
        monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X,
        rateConventionSource = BankDataSourceType.SIGNED_CONTRACT_DOCUMENT,
    )
}
