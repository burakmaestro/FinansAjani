package com.example.core.money

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Paylaşılmış, sıkı Türkçe para formatlama kurallarına (Long tabanlı kuruş hassasiyeti) uyan
 * Compose para giriş bileşeni.
 *
 * Özellikler:
 * - Canlı binlik noktası formatlaması ve imleç (cursor) koruma mekanizması.
 * - Ortada ekleme, silme, backspace, yapıştırma ve ara girişler ("17099,") tam desteklenir.
 * - Long taşmalarına karşı güvenli koruma (`Math.multiplyExact` / `Math.addExact`).
 */
@Composable
fun MoneyTextField(
    value: Long?,
    onValueChange: (Long?) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Tutar (₺)",
    enabled: Boolean = true,
    isError: Boolean = false,
    singleLine: Boolean = true
) {
    val trLocale = remember { Locale.Builder().setLanguage("tr").setRegion("TR").build() }
    val symbols = remember(trLocale) {
        DecimalFormatSymbols(trLocale).apply {
            groupingSeparator = '.'
            decimalSeparator = ','
        }
    }
    val wholeFormatter = remember(symbols) {
        DecimalFormat("#,##0", symbols)
    }

    val formatKurusToString: (Long?) -> String = { kurusVal ->
        if (kurusVal == null) {
            ""
        } else {
            val absKurus = if (kurusVal == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(kurusVal)
            val whole = absKurus / 100L
            val cents = absKurus % 100L
            val prefix = if (kurusVal < 0) "-" else ""
            val wholeFormatted = wholeFormatter.format(whole)
            String.format(Locale.ROOT, "%s%s,%02d", prefix, wholeFormatted, cents)
        }
    }

    var textFieldValue by remember {
        val initialText = formatKurusToString(value)
        mutableStateOf(TextFieldValue(text = initialText, selection = TextRange(initialText.length)))
    }

    var lastParsedKurus by remember { mutableStateOf(value) }

    LaunchedEffect(value) {
        if (value != lastParsedKurus) {
            lastParsedKurus = value
            val newText = formatKurusToString(value)
            textFieldValue = TextFieldValue(text = newText, selection = TextRange(newText.length))
        }
    }

    OutlinedTextField(
        value = textFieldValue,
        onValueChange = { newValue ->
            val oldText = textFieldValue.text
            val newText = newValue.text

            if (newText.isEmpty()) {
                textFieldValue = TextFieldValue(text = "", selection = TextRange(0))
                lastParsedKurus = null
                onValueChange(null)
                return@OutlinedTextField
            }

            val parsedKurus = TryMoneyParser.parseToKurusOrNull(newText)
            if (parsedKurus == null) {
                return@OutlinedTextField
            }

            val formattedText = formatKurusToString(parsedKurus)

            val oldCursor = newValue.selection.end
            var digitsBeforeCursor = 0
            for (i in 0 until minOf(oldCursor, oldText.length)) {
                if (oldText[i].isDigit()) {
                    digitsBeforeCursor++
                }
            }

            var newCursor = formattedText.length
            var currentDigitCount = 0
            for (i in formattedText.indices) {
                if (formattedText[i].isDigit()) {
                    currentDigitCount++
                    if (currentDigitCount > digitsBeforeCursor) {
                        newCursor = i
                        break
                    }
                }
            }
            if (digitsBeforeCursor >= formattedText.count { it.isDigit() }) {
                newCursor = formattedText.length
            }

            val finalDisplay = if (newText.endsWith(",") && !formattedText.endsWith(",")) {
                val unsigned = newText.replace("\u00A0", " ").replace("TRY", "", ignoreCase = true).replace("TL", "", ignoreCase = true).replace("₺", "").trim()
                val commaIdx = unsigned.indexOf(',')
                if (commaIdx != -1) {
                    val intPartRaw = unsigned.substring(0, commaIdx).replace(".", "")
                    val intPartVal = intPartRaw.toLongOrNull() ?: 0L
                    val wholeFormatted = wholeFormatter.format(intPartVal)
                    val prefix = if (unsigned.startsWith("-")) "-" else ""
                    "$prefix$wholeFormatted,"
                } else {
                    formattedText
                }
            } else {
                formattedText
            }

            val adjustedCursor = if (newText.endsWith(",")) finalDisplay.length else newCursor

            textFieldValue = TextFieldValue(
                text = finalDisplay,
                selection = TextRange(adjustedCursor.coerceIn(0, finalDisplay.length))
            )
            lastParsedKurus = parsedKurus
            onValueChange(parsedKurus)
        },
        modifier = modifier,
        label = { Text(label) },
        enabled = enabled,
        isError = isError,
        singleLine = singleLine,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )
}




