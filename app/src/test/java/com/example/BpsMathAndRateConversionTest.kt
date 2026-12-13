package com.example

import com.example.core.rates.BpsMath
import com.example.core.rates.DailyAccrualMode
import com.example.core.rates.RateConversionMath
import com.example.core.rates.TaxParameters
import com.example.core.rates.TaxRoundingOrder
import com.example.core.result.DomainValidationException
import com.example.domain.model.DayCountConvention
import com.example.domain.model.MonthlyToDailyRateMethod
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BpsMathAndRateConversionTest {

    @Test
    fun `isolated credit card interest and tax unit tests according to requirements`() {
        val tax15 = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500)

        // 1. Asgari ödeme sonrası kalan borcu doğrula
        val initialBalance = 1_000_000L // 10.000,00 TL
        val minPaymentRateBps = 3000 // %30 asgari oran
        val minPaymentKurus = BpsMath.applyBps(initialBalance, minPaymentRateBps)
        assertEquals(300_000L, minPaymentKurus) // 3.000,00 TL
        val remainingAfterMinPayment = initialBalance - minPaymentKurus
        assertEquals(700_000L, remainingAfterMinPayment) // 7.000,00 TL

        // 2. Faiz, KKDF ve BSMV'yi ayrı ayrı hesapla
        // 3. Oranları test girdisi olarak açıkça ver; örnek oran uydurma
        val baseInterest = BpsMath.applyNonNegativeBps(remainingAfterMinPayment, 425) // %4,25 aylık akdi faiz (425 bps)
        assertEquals(29_750L, baseInterest) // 297,50 TL
        val taxSplit = BpsMath.calculateTaxSplitOrNull(baseInterest, tax15)
        assertNotNull(taxSplit)
        assertEquals(29_750L, taxSplit!!.interestKurus)
        assertEquals(4_463L, taxSplit.kkdfKurus) // 29750 * 0.15 = 4462.5 -> 4463 (HALF_UP)
        assertEquals(4_463L, taxSplit.bsmvKurus)
        assertEquals(29_750L + 4_463L + 4_463L, taxSplit.totalFinancingCostKurus)

        // 4. Bilinmeyen oranların tahmin edilmediğini doğrula
        val unknownTax = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = null)
        assertNull(BpsMath.calculateTaxSplitOrNull(baseInterest, unknownTax))

        // 5. Kuruş yuvarlamasını HALF_UP ile kontrol et
        val splitRounding = BpsMath.calculateTaxSplitOrNull(333L, tax15)
        assertNotNull(splitRounding)
        assertEquals(50L, splitRounding!!.kkdfKurus)
        assertEquals(50L, splitRounding.bsmvKurus)
    }


    @Test
    fun `BpsMath applies HALF_UP rounding on positive and negative bps without Double`() {
        // 10_005 * 100 / 10_000 = 100.05 -> 100; 10_050 * 100 / 10_000 = 100.5 -> 101 (HALF_UP)
        assertEquals(100L, BpsMath.applyBps(10_005L, 100))
        assertEquals(101L, BpsMath.applyBps(10_050L, 100))
        assertEquals(100L, BpsMath.applyBps(10_049L, 100))

        // Discount (negative bps): -250 bps on 1_000 krus -> -25 krus; 5_000 * (-5) / 10_000 = -2.5 -> -3
        assertEquals(-25L, BpsMath.applyBps(1_000L, -250))
        assertEquals(-3L, BpsMath.applyBps(5_000L, -5))

        assertEquals(2_000, BpsMath.applyRatioBps(200_000L, 1_000_000L))
        assertEquals(5_000, BpsMath.applyRatioBps(250_000L, 500_000L))
    }

    @Test
    fun `separate KKDF and BSMV rounding preserves 1-2 kurus divergence rules from design`() {
        val tax15 = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500)

        // Optimistic credit card example: interest = 38_958 kurus (from 38_958.333...)
        // 38_958 * 0.15 = 5_843.70 -> HALF_UP = 5_844 each (combined 30% would be 11_687.40 -> 11_687)
        val optimistic = BpsMath.calculateTaxSplitOrNull(38_958L, tax15)!!
        assertEquals(5_844L, optimistic.kkdfKurus)
        assertEquals(5_844L, optimistic.bsmvKurus)
        assertEquals(50_646L, optimistic.totalFinancingCostKurus)

        // Pessimistic credit card example: interest = 49_583 kurus (from 49_583.333...)
        // 49_583 * 0.15 = 7_437.45 -> HALF_UP = 7_437 each (combined 30% would be 14_874.90 -> 14_875)
        val pessimistic = BpsMath.calculateTaxSplitOrNull(49_583L, tax15)!!
        assertEquals(7_437L, pessimistic.kkdfKurus)
        assertEquals(7_437L, pessimistic.bsmvKurus)
        assertEquals(64_457L, pessimistic.totalFinancingCostKurus)

        // Effective monthly rate: 380 bps + 15% KKDF + 15% BSMV -> 494 bps; 0%/0% mortgage -> 380 bps
        assertEquals(494, BpsMath.effectiveMonthlyRateBpsOrNull(380, tax15))
        assertEquals(380, BpsMath.effectiveMonthlyRateBpsOrNull(380, TaxParameters(0, 0)))
    }

    @Test
    fun `missing tax or contractual day-count parameters never produce exact calculations`() {
        assertNull(BpsMath.calculateTaxSplitOrNull(100_000L, TaxParameters(kkdfRateBps = 1500, bsmvRateBps = null)))
        assertNull(BpsMath.calculateTaxSplitOrNull(100_000L, TaxParameters(kkdfRateBps = null, bsmvRateBps = 1500)))
        assertNull(BpsMath.effectiveMonthlyRateBpsOrNull(null, TaxParameters(1500, 1500)))
        assertNull(BpsMath.effectiveMonthlyRateBpsOrNull(380, TaxParameters(1500, null)))

        // Missing DayCountConvention or MonthlyToDailyRateMethod must return null (never default to 30/360)
        assertNull(
            RateConversionMath.dailyRateFactorOrNull(
                monthlyRateBps = 300,
                dayCountConvention = null,
                monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X,
            )
        )
        assertNull(
            RateConversionMath.dailyRateFactorOrNull(
                monthlyRateBps = 300,
                dayCountConvention = DayCountConvention.ACTUAL_365,
                monthlyToDailyRateMethod = null,
            )
        )
        assertNull(
            RateConversionMath.calculateAccruedInterestWithTaxOrNull(
                principalKurus = 5_000_000L,
                monthlyRateBps = 300,
                taxParameters = TaxParameters(1500, 1500),
                startEpochDay = 20_513L,
                endEpochDay = 20_525L,
                dayCountConvention = DayCountConvention.ACTUAL_365,
                monthlyToDailyRateMethod = null,
            )
        )
    }

    @Test
    fun `ACTUAL_365, ACTUAL_360, THIRTY_360 and ACTUAL_CALENDAR_MONTH_DIVISOR match worked numerical examples`() {
        val principal = 5_000_000L // 50.000,00 TL
        val rateBps = 300 // %3,00 / ay
        val tax15 = TaxParameters(1500, 1500)
        // 2026-03-01 to 2026-03-13 -> 12 days in March (31 days)
        val march1 = 20_513L
        val march13 = 20_525L
        val marchCivil = RateConversionMath.civilFromEpochDay(march1)
        assertEquals(2026, marchCivil.year)
        assertEquals(3, marchCivil.month)
        assertEquals(1, marchCivil.dayOfMonth)

        // B1: ACTUAL_365 + ANNUALIZED_SIMPLE_12X -> 59_178 krus interest, 8_877 + 8_877 tax, total fin = 76_932
        val b1 = RateConversionMath.calculateAccruedInterestWithTaxOrNull(
            principalKurus = principal,
            monthlyRateBps = rateBps,
            taxParameters = tax15,
            startEpochDay = march1,
            endEpochDay = march13,
            dayCountConvention = DayCountConvention.ACTUAL_365,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X,
        )!!
        assertEquals(12L, b1.dayCount)
        assertEquals(59_178L, b1.baseInterestKurus)
        assertEquals(8_877L, b1.taxSplit!!.kkdfKurus)
        assertEquals(8_877L, b1.taxSplit.bsmvKurus)
        assertEquals(5_076_932L, principal + b1.taxSplit.totalFinancingCostKurus)

        // B2: ACTUAL_360 + ANNUALIZED_SIMPLE_12X -> 60_000 krus interest, 9_000 + 9_000 tax
        val b2 = RateConversionMath.calculateAccruedInterestWithTaxOrNull(
            principalKurus = principal,
            monthlyRateBps = rateBps,
            taxParameters = tax15,
            startEpochDay = march1,
            endEpochDay = march13,
            dayCountConvention = DayCountConvention.ACTUAL_360,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X,
        )!!
        assertEquals(60_000L, b2.baseInterestKurus)
        assertEquals(5_078_000L, principal + b2.taxSplit!!.totalFinancingCostKurus)

        // B3: ACTUAL_365 + ACTUAL_CALENDAR_MONTH_DIVISOR in March (31 days) -> 58_065 krus interest, 8_710 + 8_710 tax
        val b3 = RateConversionMath.calculateAccruedInterestWithTaxOrNull(
            principalKurus = principal,
            monthlyRateBps = rateBps,
            taxParameters = tax15,
            startEpochDay = march1,
            endEpochDay = march13,
            dayCountConvention = DayCountConvention.ACTUAL_365,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ACTUAL_CALENDAR_MONTH_DIVISOR,
        )!!
        assertEquals(58_065L, b3.baseInterestKurus)
        assertEquals(8_710L, b3.taxSplit!!.kkdfKurus)
        assertEquals(5_075_485L, principal + b3.taxSplit.totalFinancingCostKurus)

        // THIRTY_360 day count: 2026-01-31 to 2026-03-01 -> 30 days under 30/360
        // Jan 31 -> d1=30; Mar 1 -> d2=1 => 30*(3-1) + (1-30) = 60 - 29 = 31? Wait:
        // 360*0 + 30*(3-1) + (1-30) = 31; whereas 2026-01-01 to 2026-02-01 = 30 days exactly!
        val jan1 = 20_454L
        val feb1 = 20_485L
        assertEquals(2026, RateConversionMath.civilFromEpochDay(jan1).year)
        assertEquals(1, RateConversionMath.civilFromEpochDay(jan1).month)
        assertEquals(30L, RateConversionMath.dayCountBetween(jan1, feb1, DayCountConvention.THIRTY_360))
        assertEquals(31L, RateConversionMath.dayCountBetween(jan1, feb1, DayCountConvention.ACTUAL_365))
    }

    @Test
    fun `ACTUAL_CALENDAR_MONTH_DIVISOR handles leap February and cross-month intervals accurately`() {
        // 2024-02-28 (epochDay=19781) to 2024-03-02 (epochDay=19784): 2 days in leap Feb (29d) + 1 day in Mar (31d)
        val feb28Leap = 19_781L
        val mar02Leap = 19_784L
        val civilFeb = RateConversionMath.civilFromEpochDay(feb28Leap)
        assertEquals(2024, civilFeb.year)
        assertEquals(2, civilFeb.month)
        assertEquals(28, civilFeb.dayOfMonth)
        assertEquals(29, RateConversionMath.daysInCalendarMonthFromEpochDay(feb28Leap))

        // Factor sum = 0.03 * (2/29 + 1/31) = 0.03 * (62 + 29) / 899 = 0.03 * 91 / 899
        // On 10_000_000 krus -> 10_000_000 * 0.03 * 91 / 899 = 27_300_000 / 899 = 30_367.0745... -> 30_367 krus
        val interest = RateConversionMath.calculateAccruedInterestKurusOrNull(
            principalKurus = 10_000_000L,
            monthlyRateBps = 300,
            startEpochDay = feb28Leap,
            endEpochDay = mar02Leap,
            dayCountConvention = DayCountConvention.ACTUAL_365,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ACTUAL_CALENDAR_MONTH_DIVISOR,
        )
        assertEquals(30_367L, interest)
    }

    @Test
    fun `COMPOUND_EQUIVALENT_FROM_MONTHLY computes exact BigDecimal daily factor without Double`() {
        val dailyFactor = RateConversionMath.dailyRateFactorOrNull(
            monthlyRateBps = 300,
            dayCountConvention = DayCountConvention.ACTUAL_365,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.COMPOUND_EQUIVALENT_FROM_MONTHLY,
        )
        assertNotNull(dailyFactor)
        // Check identity: (1 + dailyFactor)^365 == (1 + 0.03)^12 = 1.03^12 = 1.4257608868461793...
        val onePlusDaily = BigDecimal.ONE.add(dailyFactor!!, MathContext.DECIMAL128)
        val annualFromDaily = onePlusDaily.pow(365, MathContext.DECIMAL128)
        val expectedAnnual = BigDecimal("1.03").pow(12, MathContext.DECIMAL128)
        val diff = annualFromDaily.subtract(expectedAnnual).abs()
        assertTrue("Compound equivalence error too high: $diff", diff < BigDecimal("1E-25"))

        // Simple annualized 300*12/3650000 = 0.0009863013... vs compound (1.03^(12/365) - 1) = 0.000972268585...
        val scaled = dailyFactor.setScale(10, RoundingMode.HALF_UP)
        assertEquals(BigDecimal("0.0009722686"), scaled)
    }

    @Test(expected = DomainValidationException::class)
    fun `incompatible convention and monthly-to-daily method throws validation exception`() {
        RateConversionMath.dailyRateFactorOrNull(
            monthlyRateBps = 300,
            dayCountConvention = DayCountConvention.ACTUAL_365,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.THIRTY_DAY_DIVISOR,
        )
    }

    @Test
    fun `SIMPLE_DAILY and COMPOUND_DAILY produce distinct BigDecimal results for multi-day intervals`() {
        val march1 = 20_513L
        val march13 = 20_525L // [march1, march13) = 12 days

        val simple = RateConversionMath.calculateAccruedInterestKurusOrNull(
            principalKurus = 5_000_000L,
            monthlyRateBps = 300,
            startEpochDay = march1,
            endEpochDay = march13,
            dayCountConvention = DayCountConvention.ACTUAL_365,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.COMPOUND_EQUIVALENT_FROM_MONTHLY,
            dailyAccrualMode = DailyAccrualMode.SIMPLE_DAILY,
        )
        val compound = RateConversionMath.calculateAccruedInterestKurusOrNull(
            principalKurus = 5_000_000L,
            monthlyRateBps = 300,
            startEpochDay = march1,
            endEpochDay = march13,
            dayCountConvention = DayCountConvention.ACTUAL_365,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.COMPOUND_EQUIVALENT_FROM_MONTHLY,
            dailyAccrualMode = DailyAccrualMode.COMPOUND_DAILY,
        )

        assertEquals(58_336L, simple)
        assertEquals(58_649L, compound)
    }

    @Test
    fun `THIRTY_360 with COMPOUND_EQUIVALENT_FROM_MONTHLY works under contract and reaches exact 300 bps at 30 days`() {
        val jan1 = 20_454L
        val feb1 = 20_485L // 30 days under THIRTY_360

        val compound30 = RateConversionMath.calculateAccruedInterestKurusOrNull(
            principalKurus = 1_000_000L,
            monthlyRateBps = 300,
            startEpochDay = jan1,
            endEpochDay = feb1,
            dayCountConvention = DayCountConvention.THIRTY_360,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.COMPOUND_EQUIVALENT_FROM_MONTHLY,
            dailyAccrualMode = DailyAccrualMode.COMPOUND_DAILY,
        )
        val simple30 = RateConversionMath.calculateAccruedInterestKurusOrNull(
            principalKurus = 1_000_000L,
            monthlyRateBps = 300,
            startEpochDay = jan1,
            endEpochDay = feb1,
            dayCountConvention = DayCountConvention.THIRTY_360,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.COMPOUND_EQUIVALENT_FROM_MONTHLY,
            dailyAccrualMode = DailyAccrualMode.SIMPLE_DAILY,
        )

        assertEquals(30_000L, compound30)
        assertEquals(29_573L, simple30)
    }

    @Test(expected = DomainValidationException::class)
    fun `THIRTY_360 rejects ACTUAL_CALENDAR_MONTH_DIVISOR`() {
        RateConversionMath.dailyRateFactorOrNull(
            monthlyRateBps = 300,
            dayCountConvention = DayCountConvention.THIRTY_360,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ACTUAL_CALENDAR_MONTH_DIVISOR,
            epochDay = 20_454L,
        )
    }

    @Test
    fun `ACTUAL_CALENDAR_MONTH_DIVISOR supports COMPOUND_DAILY across leap February`() {
        val feb28Leap = 19_781L
        val mar02Leap = 19_784L

        val simple = RateConversionMath.calculateAccruedInterestKurusOrNull(
            principalKurus = 10_000_000L,
            monthlyRateBps = 300,
            startEpochDay = feb28Leap,
            endEpochDay = mar02Leap,
            dayCountConvention = DayCountConvention.ACTUAL_365,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ACTUAL_CALENDAR_MONTH_DIVISOR,
            dailyAccrualMode = DailyAccrualMode.SIMPLE_DAILY,
        )
        val compound = RateConversionMath.calculateAccruedInterestKurusOrNull(
            principalKurus = 10_000_000L,
            monthlyRateBps = 300,
            startEpochDay = feb28Leap,
            endEpochDay = mar02Leap,
            dayCountConvention = DayCountConvention.ACTUAL_365,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ACTUAL_CALENDAR_MONTH_DIVISOR,
            dailyAccrualMode = DailyAccrualMode.COMPOUND_DAILY,
        )

        assertEquals(30_367L, simple)
        assertEquals(30_398L, compound)
    }

    @Test
    fun `ROUND_INTEREST_FIRST vs ROUND_ON_RAW_INTEREST follow exact contract rounding order`() {
        val march1 = 20_513L
        val tax15 = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500)

        // 1_000_000 * (325/10_000 * 12 / 360) * 1 = 1_083.3333... -> base 1_083
        val interestFirst = RateConversionMath.calculateAccruedInterestWithTaxOrNull(
            principalKurus = 1_000_000L,
            monthlyRateBps = 325,
            taxParameters = tax15,
            startEpochDay = march1,
            endEpochDay = march1 + 1L,
            dayCountConvention = DayCountConvention.ACTUAL_360,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X,
            dailyAccrualMode = DailyAccrualMode.SIMPLE_DAILY,
            taxRoundingOrder = TaxRoundingOrder.ROUND_INTEREST_FIRST,
        )!!
        val rawFirst = RateConversionMath.calculateAccruedInterestWithTaxOrNull(
            principalKurus = 1_000_000L,
            monthlyRateBps = 325,
            taxParameters = tax15,
            startEpochDay = march1,
            endEpochDay = march1 + 1L,
            dayCountConvention = DayCountConvention.ACTUAL_360,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X,
            dailyAccrualMode = DailyAccrualMode.SIMPLE_DAILY,
            taxRoundingOrder = TaxRoundingOrder.ROUND_ON_RAW_INTEREST,
        )!!

        assertEquals(1L, interestFirst.dayCount)
        assertEquals(1_083L, interestFirst.baseInterestKurus)
        assertEquals(162L, interestFirst.taxSplit!!.kkdfKurus)
        assertEquals(162L, interestFirst.taxSplit.bsmvKurus)
        assertEquals(1_407L, interestFirst.taxSplit.totalFinancingCostKurus)

        assertEquals(1_083L, rawFirst.baseInterestKurus)
        assertEquals(163L, rawFirst.taxSplit!!.kkdfKurus)
        assertEquals(163L, rawFirst.taxSplit.bsmvKurus)
        assertEquals(1_409L, rawFirst.taxSplit.totalFinancingCostKurus)
    }

    @Test
    fun `zero rate is valid, half-open interval excludes end date, and null policy never defaults`() {
        val march1 = 20_513L
        val tax15 = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500)

        // Zero rate is valid -> 0 interest and 0 tax
        val zeroRate = RateConversionMath.calculateAccruedInterestWithTaxOrNull(
            principalKurus = 5_000_000L,
            monthlyRateBps = 0,
            taxParameters = tax15,
            startEpochDay = march1,
            endEpochDay = march1 + 10L,
            dayCountConvention = DayCountConvention.ACTUAL_365,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X,
            dailyAccrualMode = DailyAccrualMode.COMPOUND_DAILY,
            taxRoundingOrder = TaxRoundingOrder.ROUND_ON_RAW_INTEREST,
        )!!
        assertEquals(10L, zeroRate.dayCount)
        assertEquals(0L, zeroRate.baseInterestKurus)
        assertEquals(0L, zeroRate.taxSplit!!.totalFinancingCostKurus)

        // Half-open [march1, march1) -> 0 days and 0 interest
        val sameDay = RateConversionMath.calculateAccruedInterestWithTaxOrNull(
            principalKurus = 5_000_000L,
            monthlyRateBps = 300,
            taxParameters = tax15,
            startEpochDay = march1,
            endEpochDay = march1,
            dayCountConvention = DayCountConvention.ACTUAL_365,
            monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X,
            dailyAccrualMode = DailyAccrualMode.SIMPLE_DAILY,
            taxRoundingOrder = TaxRoundingOrder.ROUND_INTEREST_FIRST,
        )!!
        assertEquals(0L, sameDay.dayCount)
        assertEquals(0L, sameDay.baseInterestKurus)

        // Missing DailyAccrualMode or TaxRoundingOrder or monthlyRateBps -> null (never defaulted)
        assertNull(
            RateConversionMath.calculateRawAccruedInterestOrNull(
                principalKurus = 5_000_000L,
                monthlyRateBps = 300,
                startEpochDay = march1,
                endEpochDay = march1 + 5L,
                dayCountConvention = DayCountConvention.ACTUAL_365,
                monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X,
                dailyAccrualMode = null,
            )
        )
        assertNull(
            RateConversionMath.calculateAccruedInterestWithTaxOrNull(
                principalKurus = 5_000_000L,
                monthlyRateBps = 300,
                taxParameters = tax15,
                startEpochDay = march1,
                endEpochDay = march1 + 5L,
                dayCountConvention = DayCountConvention.ACTUAL_365,
                monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X,
                dailyAccrualMode = DailyAccrualMode.SIMPLE_DAILY,
                taxRoundingOrder = null,
            )
        )
        assertNull(
            RateConversionMath.calculateAccruedInterestWithTaxOrNull(
                principalKurus = 5_000_000L,
                monthlyRateBps = null,
                taxParameters = tax15,
                startEpochDay = march1,
                endEpochDay = march1 + 5L,
                dayCountConvention = DayCountConvention.ACTUAL_365,
                monthlyToDailyRateMethod = MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X,
                dailyAccrualMode = DailyAccrualMode.SIMPLE_DAILY,
                taxRoundingOrder = TaxRoundingOrder.ROUND_INTEREST_FIRST,
            )
        )
    }
}
