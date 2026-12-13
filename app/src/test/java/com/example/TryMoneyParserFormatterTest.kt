package com.example

import com.example.core.money.Money
import com.example.core.money.TryMoneyFormatter
import com.example.core.money.TryMoneyParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TryMoneyParserFormatterTest {

    @Test
    fun `parses all Turkish spreadsheet money formats accurately into kurus`() {
        assertEquals(257064L, TryMoneyParser.parseToKurus("2.570,64TL"))
        assertEquals(764276L, TryMoneyParser.parseToKurus("7.642,76TL"))
        assertEquals(271723L, TryMoneyParser.parseToKurus("2.717,23TL"))
        assertEquals(2647496L, TryMoneyParser.parseToKurus("26.474,96TL"))
        assertEquals(8415000L, TryMoneyParser.parseToKurus("84.150TL"))
        assertEquals(1767668L, TryMoneyParser.parseToKurus("17.676,68TL"))
        assertEquals(2392355L, TryMoneyParser.parseToKurus("23.923,55TL"))
        assertEquals(4800000L, TryMoneyParser.parseToKurus("48.000TL"))
        assertEquals(973682L, TryMoneyParser.parseToKurus("9.736,82TL"))
        assertEquals(2210634L, TryMoneyParser.parseToKurus("22.106,34TL"))
        assertEquals(64256L, TryMoneyParser.parseToKurus("642,56TL"))
        assertEquals(1500000L, TryMoneyParser.parseToKurus("15.000TL"))
        assertEquals(0L, TryMoneyParser.parseToKurus("0TL"))
        assertEquals(1435744L, TryMoneyParser.parseToKurus("14.357,44TL"))
        assertEquals(43655L, TryMoneyParser.parseToKurus("436,55TL"))
        assertEquals(1000000L, TryMoneyParser.parseToKurus("10.000TL"))
        assertEquals(956345L, TryMoneyParser.parseToKurus("9563,45"))
    }

    @Test
    fun `parses negative amounts and rejects invalid inputs`() {
        assertEquals(-125050L, TryMoneyParser.parseToKurus("-1.250,50 ₺"))
        assertEquals(1250L, TryMoneyParser.parseToKurus("12,5 TL"))
        assertNull(TryMoneyParser.parseToKurusOrNull(""))
        assertNull(TryMoneyParser.parseToKurusOrNull("   "))
        assertNull(TryMoneyParser.parseToKurusOrNull("12,345"))
        assertNull(TryMoneyParser.parseToKurusOrNull("abc"))
    }

    @Test
    fun `verifies core mathematical rules for MoneyTextField raw input interpretation`() {
        // Rule 1: No comma = Full Lira (e.g., 17099 -> 17.099,00 TL -> 1.709.900 kuruş)
        assertEquals(1_709_900L, TryMoneyParser.parseToKurus("17099"))
        assertEquals(1_709_900L, TryMoneyParser.parseToKurus("17.099"))

        // Rule 2: With comma = Lira and Cents (e.g., 17099,10 -> 17.099,10 TL -> 1.709.910 kuruş)
        assertEquals(1_709_910L, TryMoneyParser.parseToKurus("17099,10"))
        assertEquals(1_709_910L, TryMoneyParser.parseToKurus("17.099,10"))

        // Intermediate states (e.g., "17099,") -> parsed correctly or as 1709900L
        assertEquals(1_709_900L, TryMoneyParser.parseToKurus("17099,"))
    }

    @Test
    fun `formats kurus amounts in Turkish TRY format`() {
        assertEquals("2.570,64 ₺", TryMoneyFormatter.format(257064L))
        assertEquals("84.150,00 ₺", TryMoneyFormatter.format(8415000L))
        assertEquals("-436,55 ₺", Money(-43655L).formatted())
        assertEquals("0,00", TryMoneyFormatter.format(0L, withCurrencySuffix = false))
    }
}
