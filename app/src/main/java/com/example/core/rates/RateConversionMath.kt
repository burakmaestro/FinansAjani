package com.example.core.rates

import com.example.core.result.DomainValidationException
import com.example.domain.model.DayCountConvention
import com.example.domain.model.MonthlyToDailyRateMethod
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

enum class DailyAccrualMode {
    SIMPLE_DAILY,
    COMPOUND_DAILY,
}

enum class TaxRoundingOrder {
    ROUND_INTEREST_FIRST,
    ROUND_ON_RAW_INTEREST,
}

data class CivilDate(
    val year: Int,
    val month: Int,
    val dayOfMonth: Int,
)

data class AccruedInterestWithTax(
    val dayCount: Long,
    val baseInterestKurus: Long,
    val taxSplit: TaxSplitResult?,
    val dailyAccrualMode: DailyAccrualMode? = null,
    val taxRoundingOrder: TaxRoundingOrder? = null,
)

/**
 * Pure BigDecimal conversion between monthly basis-point rates and daily accrual factors.
 * Never assumes 30/360, accrual mode, tax rounding order, or conversion method when contractual fields are null.
 * Date intervals are half-open [startEpochDay, endEpochDay) (start inclusive, end exclusive).
 * Safe on Android minSdk 24 (uses pure integer Gregorian calendar math without java.time).
 */
object RateConversionMath {

    private val INTERNAL_SCALE_MC: MathContext = MathContext(42, RoundingMode.HALF_UP)
    private val MONTHS_PER_YEAR: BigDecimal = BigDecimal(12)
    private val DAYS_30: BigDecimal = BigDecimal(30)
    private val DAYS_360: BigDecimal = BigDecimal(360)
    private val DAYS_365: BigDecimal = BigDecimal(365)
    private val TWO: BigDecimal = BigDecimal(2)

    /**
     * Converts a monthly rate (bps) into a daily BigDecimal factor using explicit contract rules.
     * Returns null if any required contractual parameter is missing (including epochDay when
     * ACTUAL_CALENDAR_MONTH_DIVISOR is selected). Rate 0 is valid; null is missing.
     */
    fun dailyRateFactorOrNull(
        monthlyRateBps: Int?,
        dayCountConvention: DayCountConvention?,
        monthlyToDailyRateMethod: MonthlyToDailyRateMethod?,
        epochDay: Long? = null,
    ): BigDecimal? {
        val rateBps = monthlyRateBps ?: return null
        val convention = dayCountConvention ?: return null
        val method = monthlyToDailyRateMethod ?: return null

        if (rateBps < 0) {
            throw DomainValidationException("Aylik faiz orani negatif olamaz: $rateBps")
        }
        validateConventionMethodCompatibility(convention, method)

        val monthlyRate = BigDecimal.valueOf(rateBps.toLong())
            .divide(BpsMath.BPS_DENOMINATOR, INTERNAL_SCALE_MC)
        if (rateBps == 0) {
            return BigDecimal.ZERO
        }

        return when (method) {
            MonthlyToDailyRateMethod.THIRTY_DAY_DIVISOR -> {
                monthlyRate.divide(DAYS_30, INTERNAL_SCALE_MC)
            }
            MonthlyToDailyRateMethod.ANNUALIZED_SIMPLE_12X -> {
                val yearDays = yearDenominator(convention)
                monthlyRate.multiply(MONTHS_PER_YEAR, INTERNAL_SCALE_MC)
                    .divide(yearDays, INTERNAL_SCALE_MC)
            }
            MonthlyToDailyRateMethod.ACTUAL_CALENDAR_MONTH_DIVISOR -> {
                val day = epochDay ?: return null
                val monthDays = BigDecimal(daysInCalendarMonthFromEpochDay(day))
                monthlyRate.divide(monthDays, INTERNAL_SCALE_MC)
            }
            MonthlyToDailyRateMethod.COMPOUND_EQUIVALENT_FROM_MONTHLY -> {
                val yearDays = yearDenominator(convention)
                val exponent = MONTHS_PER_YEAR.divide(yearDays, INTERNAL_SCALE_MC)
                val base = BigDecimal.ONE.add(monthlyRate, INTERNAL_SCALE_MC)
                val lnBase = bigDecimalLn(base)
                val product = exponent.multiply(lnBase, INTERNAL_SCALE_MC)
                bigDecimalExpMinusOne(product)
            }
        }
    }

    fun validateConventionMethodCompatibility(
        convention: DayCountConvention,
        method: MonthlyToDailyRateMethod,
    ) {
        when (convention) {
            DayCountConvention.THIRTY_360 -> {
                if (method == MonthlyToDailyRateMethod.ACTUAL_CALENDAR_MONTH_DIVISOR) {
                    throw DomainValidationException(
                        "THIRTY_360 gun sayimi $method donusum yontemiyle uyumlu degil."
                    )
                }
            }
            DayCountConvention.ACTUAL_365, DayCountConvention.ACTUAL_360 -> {
                if (method == MonthlyToDailyRateMethod.THIRTY_DAY_DIVISOR) {
                    throw DomainValidationException(
                        "$convention gun sayimi THIRTY_DAY_DIVISOR ile uyumlu degil; sozlesme yontemini belirtin."
                    )
                }
            }
        }
    }

    fun dayCountBetween(
        startEpochDay: Long,
        endEpochDay: Long,
        dayCountConvention: DayCountConvention,
    ): Long {
        if (endEpochDay < startEpochDay) {
            throw DomainValidationException(
                "Bitis tarihi ($endEpochDay) baslangic tarihinden ($startEpochDay) kucuk olamaz."
            )
        }
        return when (dayCountConvention) {
            DayCountConvention.ACTUAL_365,
            DayCountConvention.ACTUAL_360,
            -> endEpochDay - startEpochDay

            DayCountConvention.THIRTY_360 -> {
                val start = civilFromEpochDay(startEpochDay)
                val end = civilFromEpochDay(endEpochDay)
                val d1 = minOf(start.dayOfMonth, 30)
                val d2 = minOf(end.dayOfMonth, 30)
                360L * (end.year - start.year) + 30L * (end.month - start.month) + (d2 - d1)
            }
        }
    }

    /**
     * Explicit contractual raw interest accrual over [startEpochDay, endEpochDay).
     * Never supplies a default for dailyAccrualMode; returns null when any contractual parameter is null.
     */
    fun calculateRawAccruedInterestOrNull(
        principalKurus: Long,
        monthlyRateBps: Int?,
        startEpochDay: Long?,
        endEpochDay: Long?,
        dayCountConvention: DayCountConvention?,
        monthlyToDailyRateMethod: MonthlyToDailyRateMethod?,
        dailyAccrualMode: DailyAccrualMode?,
    ): BigDecimal? {
        if (principalKurus < 0L) {
            throw DomainValidationException("Anapara negatif olamaz: $principalKurus")
        }
        val start = startEpochDay ?: return null
        val end = endEpochDay ?: return null
        val convention = dayCountConvention ?: return null
        val method = monthlyToDailyRateMethod ?: return null
        val accrualMode = dailyAccrualMode ?: return null
        val rateBps = monthlyRateBps ?: return null

        if (end < start) {
            throw DomainValidationException("Bitis tarihi ($end) baslangic tarihinden ($start) kucuk olamaz.")
        }
        if (rateBps < 0) {
            throw DomainValidationException("Aylik faiz orani negatif olamaz: $rateBps")
        }
        validateConventionMethodCompatibility(convention, method)
        if (principalKurus == 0L || rateBps == 0 || start == end) {
            return BigDecimal.ZERO
        }

        val principalDec = BigDecimal.valueOf(principalKurus)

        return if (method == MonthlyToDailyRateMethod.ACTUAL_CALENDAR_MONTH_DIVISOR) {
            var accumulatedFactor = BigDecimal.ZERO
            var cursor = start
            while (cursor < end) {
                val civil = civilFromEpochDay(cursor)
                val daysInMonth = daysInMonth(civil.year, civil.month)
                val remainingInMonth = (daysInMonth - civil.dayOfMonth + 1).toLong()
                val spanDays = minOf(remainingInMonth, end - cursor)
                val dailyFactor = dailyRateFactorOrNull(
                    monthlyRateBps = rateBps,
                    dayCountConvention = convention,
                    monthlyToDailyRateMethod = method,
                    epochDay = cursor,
                ) ?: return null

                when (accrualMode) {
                    DailyAccrualMode.SIMPLE_DAILY -> {
                        val spanFactor = dailyFactor.multiply(BigDecimal.valueOf(spanDays), INTERNAL_SCALE_MC)
                        accumulatedFactor = accumulatedFactor.add(spanFactor, INTERNAL_SCALE_MC)
                    }
                    DailyAccrualMode.COMPOUND_DAILY -> {
                        val spanFactor = compoundFactorMinusOne(dailyFactor, spanDays)
                        accumulatedFactor = composeCompoundFactors(accumulatedFactor, spanFactor)
                    }
                }
                cursor += spanDays
            }
            principalDec.multiply(accumulatedFactor, INTERNAL_SCALE_MC)
        } else {
            val days = dayCountBetween(start, end, convention)
            val dailyFactor = dailyRateFactorOrNull(
                monthlyRateBps = rateBps,
                dayCountConvention = convention,
                monthlyToDailyRateMethod = method,
            ) ?: return null

            val totalFactor = when (accrualMode) {
                DailyAccrualMode.SIMPLE_DAILY ->
                    dailyFactor.multiply(BigDecimal.valueOf(days), INTERNAL_SCALE_MC)
                DailyAccrualMode.COMPOUND_DAILY ->
                    compoundFactorMinusOne(dailyFactor, days)
            }
            principalDec.multiply(totalFactor, INTERNAL_SCALE_MC)
        }
    }

    /**
     * Backward-compatible overload preserving existing simple-daily callers until migrated to explicit DailyAccrualMode.
     */
    fun calculateRawAccruedInterestOrNull(
        principalKurus: Long,
        monthlyRateBps: Int?,
        startEpochDay: Long?,
        endEpochDay: Long?,
        dayCountConvention: DayCountConvention?,
        monthlyToDailyRateMethod: MonthlyToDailyRateMethod?,
    ): BigDecimal? = calculateRawAccruedInterestOrNull(
        principalKurus = principalKurus,
        monthlyRateBps = monthlyRateBps,
        startEpochDay = startEpochDay,
        endEpochDay = endEpochDay,
        dayCountConvention = dayCountConvention,
        monthlyToDailyRateMethod = monthlyToDailyRateMethod,
        dailyAccrualMode = DailyAccrualMode.SIMPLE_DAILY,
    )

    fun calculateAccruedInterestKurusOrNull(
        principalKurus: Long,
        monthlyRateBps: Int?,
        startEpochDay: Long?,
        endEpochDay: Long?,
        dayCountConvention: DayCountConvention?,
        monthlyToDailyRateMethod: MonthlyToDailyRateMethod?,
        dailyAccrualMode: DailyAccrualMode?,
    ): Long? {
        val raw = calculateRawAccruedInterestOrNull(
            principalKurus = principalKurus,
            monthlyRateBps = monthlyRateBps,
            startEpochDay = startEpochDay,
            endEpochDay = endEpochDay,
            dayCountConvention = dayCountConvention,
            monthlyToDailyRateMethod = monthlyToDailyRateMethod,
            dailyAccrualMode = dailyAccrualMode,
        ) ?: return null
        return BpsMath.roundHalfUpToKurus(raw)
    }

    fun calculateAccruedInterestKurusOrNull(
        principalKurus: Long,
        monthlyRateBps: Int?,
        startEpochDay: Long?,
        endEpochDay: Long?,
        dayCountConvention: DayCountConvention?,
        monthlyToDailyRateMethod: MonthlyToDailyRateMethod?,
    ): Long? = calculateAccruedInterestKurusOrNull(
        principalKurus = principalKurus,
        monthlyRateBps = monthlyRateBps,
        startEpochDay = startEpochDay,
        endEpochDay = endEpochDay,
        dayCountConvention = dayCountConvention,
        monthlyToDailyRateMethod = monthlyToDailyRateMethod,
        dailyAccrualMode = DailyAccrualMode.SIMPLE_DAILY,
    )

    /**
     * Explicit contractual accrued interest and separate KKDF/BSMV calculation over [startEpochDay, endEpochDay).
     * Never supplies defaults for dailyAccrualMode or taxRoundingOrder; returns null if any contractual parameter is null.
     */
    fun calculateAccruedInterestWithTaxOrNull(
        principalKurus: Long,
        monthlyRateBps: Int?,
        taxParameters: TaxParameters,
        startEpochDay: Long?,
        endEpochDay: Long?,
        dayCountConvention: DayCountConvention?,
        monthlyToDailyRateMethod: MonthlyToDailyRateMethod?,
        dailyAccrualMode: DailyAccrualMode?,
        taxRoundingOrder: TaxRoundingOrder?,
    ): AccruedInterestWithTax? {
        val start = startEpochDay ?: return null
        val end = endEpochDay ?: return null
        val convention = dayCountConvention ?: return null
        val accrualMode = dailyAccrualMode ?: return null
        val roundingOrder = taxRoundingOrder ?: return null

        val rawInterest = calculateRawAccruedInterestOrNull(
            principalKurus = principalKurus,
            monthlyRateBps = monthlyRateBps,
            startEpochDay = start,
            endEpochDay = end,
            dayCountConvention = convention,
            monthlyToDailyRateMethod = monthlyToDailyRateMethod,
            dailyAccrualMode = accrualMode,
        ) ?: return null

        val baseInterest = BpsMath.roundHalfUpToKurus(rawInterest)
        val days = dayCountBetween(start, end, convention)
        val taxSplit = calculateTaxSplitByOrderOrNull(
            rawInterest = rawInterest,
            roundedBaseInterestKurus = baseInterest,
            taxParameters = taxParameters,
            taxRoundingOrder = roundingOrder,
        )
        return AccruedInterestWithTax(
            dayCount = days,
            baseInterestKurus = baseInterest,
            taxSplit = taxSplit,
            dailyAccrualMode = accrualMode,
            taxRoundingOrder = roundingOrder,
        )
    }

    /**
     * Backward-compatible overload preserving existing callers until migrated to explicit DailyAccrualMode and TaxRoundingOrder.
     */
    fun calculateAccruedInterestWithTaxOrNull(
        principalKurus: Long,
        monthlyRateBps: Int?,
        taxParameters: TaxParameters,
        startEpochDay: Long?,
        endEpochDay: Long?,
        dayCountConvention: DayCountConvention?,
        monthlyToDailyRateMethod: MonthlyToDailyRateMethod?,
    ): AccruedInterestWithTax? = calculateAccruedInterestWithTaxOrNull(
        principalKurus = principalKurus,
        monthlyRateBps = monthlyRateBps,
        taxParameters = taxParameters,
        startEpochDay = startEpochDay,
        endEpochDay = endEpochDay,
        dayCountConvention = dayCountConvention,
        monthlyToDailyRateMethod = monthlyToDailyRateMethod,
        dailyAccrualMode = DailyAccrualMode.SIMPLE_DAILY,
        taxRoundingOrder = TaxRoundingOrder.ROUND_INTEREST_FIRST,
    )

    private fun calculateTaxSplitByOrderOrNull(
        rawInterest: BigDecimal,
        roundedBaseInterestKurus: Long,
        taxParameters: TaxParameters,
        taxRoundingOrder: TaxRoundingOrder,
    ): TaxSplitResult? {
        return when (taxRoundingOrder) {
            TaxRoundingOrder.ROUND_INTEREST_FIRST -> {
                BpsMath.calculateTaxSplitOrNull(roundedBaseInterestKurus, taxParameters)
            }
            TaxRoundingOrder.ROUND_ON_RAW_INTEREST -> {
                val kkdfRate = taxParameters.kkdfRateBps ?: return null
                val bsmvRate = taxParameters.bsmvRateBps ?: return null
                val kkdfKurus = BpsMath.roundHalfUpToKurus(
                    rawInterest
                        .multiply(BigDecimal.valueOf(kkdfRate.toLong()), INTERNAL_SCALE_MC)
                        .divide(BpsMath.BPS_DENOMINATOR, INTERNAL_SCALE_MC)
                )
                val bsmvKurus = BpsMath.roundHalfUpToKurus(
                    rawInterest
                        .multiply(BigDecimal.valueOf(bsmvRate.toLong()), INTERNAL_SCALE_MC)
                        .divide(BpsMath.BPS_DENOMINATOR, INTERNAL_SCALE_MC)
                )
                val total = try {
                    Math.addExact(roundedBaseInterestKurus, Math.addExact(kkdfKurus, bsmvKurus))
                } catch (ex: ArithmeticException) {
                    throw DomainValidationException("Toplam finansman maliyeti Long sinirini asiyor.")
                }
                TaxSplitResult(
                    interestKurus = roundedBaseInterestKurus,
                    kkdfKurus = kkdfKurus,
                    bsmvKurus = bsmvKurus,
                    totalFinancingCostKurus = total,
                )
            }
        }
    }

    /**
     * Exact BigDecimal calculation of ((1 + dailyFactor)^days) - 1 via binary exponentiation
     * on (1 + a)(1 + b) - 1 = a + b + a*b to avoid catastrophic cancellation.
     */
    private fun compoundFactorMinusOne(dailyFactor: BigDecimal, days: Long): BigDecimal {
        if (days <= 0L || dailyFactor.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ZERO
        }
        var base = dailyFactor
        var result = BigDecimal.ZERO
        var exp = days
        while (exp > 0L) {
            if ((exp and 1L) == 1L) {
                result = composeCompoundFactors(result, base)
            }
            exp = exp ushr 1
            if (exp > 0L) {
                base = composeCompoundFactors(base, base)
            }
        }
        return result
    }

    private fun composeCompoundFactors(a: BigDecimal, b: BigDecimal): BigDecimal =
        a.add(b, INTERNAL_SCALE_MC)
            .add(a.multiply(b, INTERNAL_SCALE_MC), INTERNAL_SCALE_MC)

    /**
     * Howard Hinnant civil-from-days algorithm (Unix epoch 0 = 1970-01-01).
     */
    fun civilFromEpochDay(epochDay: Long): CivilDate {
        val z = epochDay + 719_468L
        val era = (if (z >= 0L) z else z - 146_096L) / 146_097L
        val doe = z - era * 146_097L
        val yoe = (doe - doe / 1_460L + doe / 36_524L - doe / 146_096L) / 365L
        val y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val day = (doy - (153L * mp + 2L) / 5L + 1L).toInt()
        val month = (mp + if (mp < 10L) 3L else -9L).toInt()
        val year = (y + if (month <= 2) 1L else 0L).toInt()
        return CivilDate(year = year, month = month, dayOfMonth = day)
    }

    fun daysInCalendarMonthFromEpochDay(epochDay: Long): Int {
        val civil = civilFromEpochDay(epochDay)
        return daysInMonth(civil.year, civil.month)
    }

    fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if (isLeapYear(year)) 29 else 28
        else -> throw DomainValidationException("Gecersiz ay: $month")
    }

    fun isLeapYear(year: Int): Boolean =
        year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)

    private fun yearDenominator(convention: DayCountConvention): BigDecimal = when (convention) {
        DayCountConvention.ACTUAL_365 -> DAYS_365
        DayCountConvention.ACTUAL_360, DayCountConvention.THIRTY_360 -> DAYS_360
    }

    /**
     * Pure BigDecimal natural logarithm ln(x) for x > 0 using binary range reduction
     * and the fast-converging series ln(v) = 2 * sum_{k=0..inf} ((v-1)/(v+1))^(2k+1) / (2k+1).
     */
    private fun bigDecimalLn(value: BigDecimal): BigDecimal {
        if (value <= BigDecimal.ZERO) {
            throw DomainValidationException("Logaritma pozitif deger gerektirir: $value")
        }
        if (value.compareTo(BigDecimal.ONE) == 0) return BigDecimal.ZERO

        var v = value
        var pow2 = 0
        val upperBound = TWO
        val half = BigDecimal("0.5")
        while (v >= upperBound) {
            v = v.divide(TWO, INTERNAL_SCALE_MC)
            pow2++
        }
        while (v < half) {
            v = v.multiply(TWO, INTERNAL_SCALE_MC)
            pow2--
        }

        val lnV = lnNearOne(v)
        if (pow2 == 0) return lnV

        val ln2 = lnNearOne(TWO)
        return lnV.add(ln2.multiply(BigDecimal(pow2), INTERNAL_SCALE_MC), INTERNAL_SCALE_MC)
    }

    private fun lnNearOne(v: BigDecimal): BigDecimal {
        val t = v.subtract(BigDecimal.ONE, INTERNAL_SCALE_MC)
            .divide(v.add(BigDecimal.ONE, INTERNAL_SCALE_MC), INTERNAL_SCALE_MC)
        val t2 = t.multiply(t, INTERNAL_SCALE_MC)
        var term = t
        var sum = t
        var n = 3
        val threshold = BigDecimal("1E-40")
        while (term.abs() > threshold) {
            term = term.multiply(t2, INTERNAL_SCALE_MC)
            val contrib = term.divide(BigDecimal(n), INTERNAL_SCALE_MC)
            sum = sum.add(contrib, INTERNAL_SCALE_MC)
            n += 2
        }
        return sum.multiply(TWO, INTERNAL_SCALE_MC)
    }

    /**
     * Pure BigDecimal exp(x) - 1 using argument halving when |x| >= 0.25 and Taylor series.
     */
    private fun bigDecimalExpMinusOne(x: BigDecimal): BigDecimal {
        if (x.compareTo(BigDecimal.ZERO) == 0) return BigDecimal.ZERO

        var reduced = x
        var squarings = 0
        val limit = BigDecimal("0.25")
        while (reduced.abs() >= limit) {
            reduced = reduced.divide(TWO, INTERNAL_SCALE_MC)
            squarings++
        }

        var term = reduced
        var sum = reduced
        var k = 2
        val threshold = BigDecimal("1E-40")
        while (term.abs() > threshold) {
            term = term.multiply(reduced, INTERNAL_SCALE_MC)
                .divide(BigDecimal(k), INTERNAL_SCALE_MC)
            sum = sum.add(term, INTERNAL_SCALE_MC)
            k++
        }

        // Rebuild exp(x) - 1 from y = exp(x/2) - 1 via (1+y)^2 - 1 = 2y + y^2
        repeat(squarings) {
            sum = sum.multiply(TWO, INTERNAL_SCALE_MC)
                .add(sum.multiply(sum, INTERNAL_SCALE_MC), INTERNAL_SCALE_MC)
        }
        return sum
    }
}
