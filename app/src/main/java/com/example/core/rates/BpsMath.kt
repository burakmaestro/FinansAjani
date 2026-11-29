package com.example.core.rates

import com.example.core.result.DomainValidationException
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

data class TaxSplitResult(
    val interestKurus: Long,
    val kkdfKurus: Long,
    val bsmvKurus: Long,
    val totalFinancingCostKurus: Long,
) {
    init {
        require(interestKurus >= 0L && kkdfKurus >= 0L && bsmvKurus >= 0L) {
            "Faiz ve vergi tutarlari negatif olamaz."
        }
        require(totalFinancingCostKurus == interestKurus + kkdfKurus + bsmvKurus) {
            "Toplam finansman maliyeti tutari bilesenlerin toplamiyla eslesmiyor."
        }
    }
}

/**
 * Deterministic fixed-point financial arithmetic using Long kurus and Int basis points (bps).
 * Double and Float are intentionally excluded; all intermediate operations use BigDecimal
 * and round HALF_UP to Long kurus only at result boundaries.
 */
object BpsMath {

    const val BPS_DENOMINATOR_LONG: Long = 10_000L
    val BPS_DENOMINATOR: BigDecimal = BigDecimal(BPS_DENOMINATOR_LONG)
    val MATH_CONTEXT: MathContext = MathContext.DECIMAL128

    fun roundHalfUpToKurus(value: BigDecimal): Long =
        try {
            value.setScale(0, RoundingMode.HALF_UP).longValueExact()
        } catch (ex: ArithmeticException) {
            throw DomainValidationException("Kurus tutari Long sinirini asiyor: $value")
        }

    /**
     * Computes roundHalfUp(amountKurus * rateBps / 10_000).
     * Supports signed rateBps (e.g. early closure fees > 0 or discounts < 0).
     */
    fun applyBps(amountKurus: Long, rateBps: Int): Long {
        val raw = BigDecimal.valueOf(amountKurus)
            .multiply(BigDecimal.valueOf(rateBps.toLong()), MATH_CONTEXT)
            .divide(BPS_DENOMINATOR, MATH_CONTEXT)
        return roundHalfUpToKurus(raw)
    }

    fun applyNonNegativeBps(amountKurus: Long, rateBps: Int): Long {
        if (rateBps < 0) {
            throw DomainValidationException("Baz puan orani negatif olamaz: $rateBps")
        }
        return applyBps(amountKurus, rateBps)
    }

    /**
     * Computes roundHalfUp(numerator * 10_000 / denominator) as basis points.
     */
    fun applyRatioBps(numerator: Long, denominator: Long): Int {
        if (denominator <= 0L) {
            throw DomainValidationException("Oran paydasi pozitif olmalidir: $denominator")
        }
        val raw = BigDecimal.valueOf(numerator)
            .multiply(BPS_DENOMINATOR, MATH_CONTEXT)
            .divide(BigDecimal.valueOf(denominator), MATH_CONTEXT)
        val rounded = roundHalfUpToKurus(raw)
        if (rounded < Int.MIN_VALUE || rounded > Int.MAX_VALUE) {
            throw DomainValidationException("Hesaplanan bps degeri Int sinirini asiyor: $rounded")
        }
        return rounded.toInt()
    }

    /**
     * Applies KKDF and BSMV separately to an already HALF_UP-rounded base interest amount.
     * Returns null when either tax rate is unknown; never guesses missing tax parameters.
     */
    fun calculateTaxSplitOrNull(
        interestKurus: Long,
        taxParameters: TaxParameters,
    ): TaxSplitResult? {
        if (interestKurus < 0L) {
            throw DomainValidationException("Baz faiz tutari negatif olamaz: $interestKurus")
        }
        val kkdfRate = taxParameters.kkdfRateBps ?: return null
        val bsmvRate = taxParameters.bsmvRateBps ?: return null

        val kkdfKurus = applyNonNegativeBps(interestKurus, kkdfRate)
        val bsmvKurus = applyNonNegativeBps(interestKurus, bsmvRate)
        val total = try {
            Math.addExact(interestKurus, Math.addExact(kkdfKurus, bsmvKurus))
        } catch (ex: ArithmeticException) {
            throw DomainValidationException("Toplam finansman maliyeti Long sinirini asiyor.")
        }

        return TaxSplitResult(
            interestKurus = interestKurus,
            kkdfKurus = kkdfKurus,
            bsmvKurus = bsmvKurus,
            totalFinancingCostKurus = total,
        )
    }

    /**
     * Computes effective monthly rate including separate KKDF and BSMV:
     * roundHalfUp(baseMonthlyRateBps * (10_000 + kkdfRateBps + bsmvRateBps) / 10_000).
     * Returns null when base rate or either tax rate is unknown.
     */
    fun effectiveMonthlyRateBpsOrNull(
        baseMonthlyRateBps: Int?,
        taxParameters: TaxParameters,
    ): Int? {
        val base = baseMonthlyRateBps ?: return null
        if (base < 0) {
            throw DomainValidationException("Aylik faiz orani negatif olamaz: $base")
        }
        val kkdfRate = taxParameters.kkdfRateBps ?: return null
        val bsmvRate = taxParameters.bsmvRateBps ?: return null

        val multiplier = BPS_DENOMINATOR_LONG + kkdfRate.toLong() + bsmvRate.toLong()
        val raw = BigDecimal.valueOf(base.toLong())
            .multiply(BigDecimal.valueOf(multiplier), MATH_CONTEXT)
            .divide(BPS_DENOMINATOR, MATH_CONTEXT)
        val rounded = roundHalfUpToKurus(raw)
        if (rounded > Int.MAX_VALUE) {
            throw DomainValidationException("Efektif oran Int sinirini asiyor: $rounded")
        }
        return rounded.toInt()
    }
}
