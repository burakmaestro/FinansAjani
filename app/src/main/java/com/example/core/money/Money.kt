package com.example.core.money

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

@JvmInline
value class Money(val kurus: Long) : Comparable<Money> {
    operator fun plus(other: Money): Money = Money(Math.addExact(kurus, other.kurus))

    operator fun minus(other: Money): Money = Money(Math.subtractExact(kurus, other.kurus))

    operator fun unaryMinus(): Money = Money(Math.negateExact(kurus))

    override fun compareTo(other: Money): Int = kurus.compareTo(other.kurus)

    val isZero: Boolean get() = kurus == 0L
    val isPositive: Boolean get() = kurus > 0L
    val isNegative: Boolean get() = kurus < 0L

    fun formatted(withCurrencySuffix: Boolean = true): String =
        TryMoneyFormatter.format(kurus, withCurrencySuffix)

    companion object {
        val ZERO = Money(0L)

        fun fromKurus(kurus: Long): Money = Money(kurus)

        fun fromLira(lira: Long): Money = Money(Math.multiplyExact(lira, 100L))
    }
}

object TryMoneyParser {
    private val turkishThousandsRegex = Regex("""^\d{1,3}(\.\d{3})+$""")
    private val plainDigitsRegex = Regex("""^\d+$""")
    private val dotDecimalRegex = Regex("""^\d+\.\d{1,2}$""")

    fun parseToKurusOrNull(raw: String?): Long? {
        if (raw == null) return null
        val cleaned = raw
            .replace("\u00A0", " ")
            .replace("TRY", "", ignoreCase = true)
            .replace("TL", "", ignoreCase = true)
            .replace("₺", "")
            .trim()
        if (cleaned.isEmpty()) return null

        val isNegative = when {
            cleaned.startsWith("-") -> true
            cleaned.startsWith("+") -> false
            else -> false
        }
        val unsigned = if (cleaned.startsWith("-") || cleaned.startsWith("+")) {
            cleaned.substring(1).trim()
        } else {
            cleaned
        }
        if (unsigned.isEmpty() || unsigned.contains(" ")) return null

        val kurusUnsigned: Long = if (unsigned.contains(',')) {
            val parts = unsigned.split(',')
            if (parts.size != 2) return null
            val intRaw = parts[0]
            val decRaw = parts[1]
            if (intRaw.isEmpty() || !decRaw.all { it.isDigit() } || decRaw.length > 2) {
                return null
            }
            val intNormalized = when {
                plainDigitsRegex.matches(intRaw) -> intRaw
                turkishThousandsRegex.matches(intRaw) -> intRaw.replace(".", "")
                else -> return null
            }
            val intPart = intNormalized.toLongOrNull() ?: return null
            val decPart = if (decRaw.isEmpty()) 0L else decRaw.padEnd(2, '0').toLongOrNull() ?: return null
            runCatching { Math.addExact(Math.multiplyExact(intPart, 100L), decPart) }.getOrNull() ?: return null
        } else {
            when {
                plainDigitsRegex.matches(unsigned) -> {
                    val intPart = unsigned.toLongOrNull() ?: return null
                    runCatching { Math.multiplyExact(intPart, 100L) }.getOrNull() ?: return null
                }
                turkishThousandsRegex.matches(unsigned) -> {
                    val intPart = unsigned.replace(".", "").toLongOrNull() ?: return null
                    runCatching { Math.multiplyExact(intPart, 100L) }.getOrNull() ?: return null
                }
                dotDecimalRegex.matches(unsigned) -> {
                    val parts = unsigned.split('.')
                    val intPart = parts[0].toLongOrNull() ?: return null
                    val decPart = parts[1].padEnd(2, '0').toLongOrNull() ?: return null
                    runCatching { Math.addExact(Math.multiplyExact(intPart, 100L), decPart) }.getOrNull() ?: return null
                }
                else -> return null
            }
        }

        return if (isNegative) -kurusUnsigned else kurusUnsigned
    }

    fun parseToKurus(raw: String): Long =
        parseToKurusOrNull(raw)
            ?: throw IllegalArgumentException("Gecersiz TRY tutar formati: '$raw'")

    fun parse(raw: String): Money = Money(parseToKurus(raw))
}

object TryMoneyFormatter {
    private val trLocale = Locale.Builder().setLanguage("tr").setRegion("TR").build()

    fun format(kurus: Long, withCurrencySuffix: Boolean = true): String {
        val symbols = DecimalFormatSymbols(trLocale).apply {
            groupingSeparator = '.'
            decimalSeparator = ','
        }
        val formatter = DecimalFormat("#,##0.00", symbols)
        val absKurus = if (kurus == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(kurus)
        val whole = absKurus / 100L
        val cents = absKurus % 100L
        val numeric = formatter.format(whole + (cents / 100.0))
        val prefix = if (kurus < 0) "-" else ""
        return if (withCurrencySuffix) "$prefix$numeric ₺" else "$prefix$numeric"
    }
}
