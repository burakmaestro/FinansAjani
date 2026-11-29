package com.example.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.core.money.Money
import com.example.core.rates.RateConversionMath
import com.example.domain.model.AccountType
import com.example.domain.model.TransactionType
import java.util.Calendar
import java.util.Locale

const val MILLIS_PER_DAY = 86_400_000L

private val MONTH_NAMES_TR = listOf(
    "Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran",
    "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık",
)

/** Basit ViewModel factory; her ekran kendi bağımlılıklarını AppContainer'dan verir. */
fun <VM : ViewModel> simpleFactory(builder: () -> VM): ViewModelProvider.Factory =
    object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = builder() as T
    }

fun Long.toMoneyText(): String = Money(this).formatted()

fun epochDayFromCivil(year: Int, month: Int, day: Int): Long {
    val y = (if (month <= 2) year - 1 else year).toLong()
    val era = (if (y >= 0) y else y - 399) / 400
    val yoe = y - era * 400
    val mp = (month + (if (month > 2) -3 else 9)).toLong()
    val doy = (153 * mp + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146_097 + doe - 719_468
}

/** Cihazın yerel tarihine göre bugünün epoch gün değeri (API 24 uyumlu, java.time yok). */
fun todayEpochDay(): Long {
    val c = Calendar.getInstance()
    return epochDayFromCivil(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
}

fun formatEpochDay(epochDay: Long): String {
    val c = RateConversionMath.civilFromEpochDay(epochDay)
    return String.format(Locale.US, "%02d.%02d.%04d", c.dayOfMonth, c.month, c.year)
}

fun monthLabel(epochDay: Long): String {
    val c = RateConversionMath.civilFromEpochDay(epochDay)
    return "${MONTH_NAMES_TR[c.month - 1]} ${c.year}"
}

/** Ay içindeki gün (ör. 31) kısa aylarda ayın son gününe sıkıştırılır. */
fun nextOccurrenceEpochDay(todayEpochDay: Long, dayOfMonth: Int): Long {
    val c = RateConversionMath.civilFromEpochDay(todayEpochDay)
    val candidate = { year: Int, month: Int ->
        val d = minOf(dayOfMonth.coerceAtLeast(1), RateConversionMath.daysInMonth(year, month))
        epochDayFromCivil(year, month, d)
    }
    val thisMonth = candidate(c.year, c.month)
    if (thisMonth >= todayEpochDay) return thisMonth
    return if (c.month == 12) candidate(c.year + 1, 1) else candidate(c.year, c.month + 1)
}

fun AccountType.label(): String = when (this) {
    AccountType.BANK_CHECKING -> "Vadesiz hesap"
    AccountType.CASH -> "Nakit"
    AccountType.SAVINGS -> "Birikim"
    else -> "Diğer"
}

fun yearMonthToMonthLabel(yearMonth: String): String {
    val parts = yearMonth.split('-')
    if (parts.size != 2) return yearMonth
    val year = parts[0].toIntOrNull() ?: return yearMonth
    val month = parts[1].toIntOrNull() ?: return yearMonth
    if (month !in 1..12) return yearMonth
    return "${MONTH_NAMES_TR[month - 1]} $year"
}

fun TransactionType.label(): String = when (this) {
    TransactionType.INCOME -> "Gelir"
    TransactionType.CASH_EXPENSE -> "Nakit gider"
    TransactionType.CARD_PURCHASE -> "Kart harcaması"
    TransactionType.CARD_PAYMENT -> "Kart ödemesi"
    TransactionType.LOAN_PAYMENT -> "Kredi ödemesi"
}
