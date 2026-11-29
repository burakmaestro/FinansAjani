package com.example.core.rates

/**
 * KKDF and BSMV are always modeled and persisted as distinct parameters.
 * Unknown rates remain null and are never guessed.
 */
data class TaxParameters(
    val kkdfRateBps: Int? = null,
    val bsmvRateBps: Int? = null,
) {
    init {
        kkdfRateBps?.let { require(it >= 0) { "KKDF orani negatif olamaz: $it" } }
        bsmvRateBps?.let { require(it >= 0) { "BSMV orani negatif olamaz: $it" } }
    }

    val areBothKnown: Boolean get() = kkdfRateBps != null && bsmvRateBps != null
}
