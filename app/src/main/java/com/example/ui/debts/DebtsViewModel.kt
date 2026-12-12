package com.example.ui.debts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.money.TryMoneyParser
import com.example.core.rates.RateConversionMath
import com.example.core.rates.TaxParameters
import com.example.domain.engine.AnalysisScenarioMode
import com.example.domain.engine.EarlyLoanClosureCalculator
import com.example.domain.engine.EarlyLoanClosureResult
import com.example.domain.engine.HypotheticalEarlyClosureAssumptions
import com.example.domain.model.AllocationPrecision
import com.example.domain.model.ApprovalChallenge
import com.example.domain.model.ArchiveConfirmationReceipt
import com.example.domain.model.CardInstallment
import com.example.domain.model.CardPaymentAllocation
import com.example.domain.model.CreditCard
import com.example.domain.model.CreditCardStatement
import com.example.domain.model.DataPrecision
import com.example.domain.model.DayCountConvention
import com.example.domain.model.DeleteConfirmationReceipt
import com.example.domain.model.EstimatedPaymentBreakdown
import com.example.domain.model.ExactPaymentBreakdown
import com.example.domain.model.InstallmentStatus
import com.example.domain.model.Loan
import com.example.domain.model.LoanCategory
import com.example.domain.model.LoanInstallment
import com.example.domain.model.MonthlyToDailyRateMethod
import com.example.domain.model.Transaction
import com.example.domain.model.TransactionType
import com.example.domain.repository.DebtRepository
import com.example.domain.repository.TransactionRepository
import com.example.ui.common.todayEpochDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

internal fun parsePercentToBpsOrNull(raw: String?): Int? {
    val bps = parseSignedPercentToBpsOrNull(raw) ?: return null
    return if (bps < 0) null else bps
}

internal fun parseSignedPercentToBpsOrNull(raw: String?): Int? {
    val trimmed = raw?.trim()?.replace("%", "")?.replace(',', '.') ?: return null
    if (trimmed.isEmpty()) return null
    return try {
        val bd = BigDecimal(trimmed)
        val bps = bd.multiply(BigDecimal(100)).setScale(0, RoundingMode.HALF_UP).longValueExact()
        if (bps < Int.MIN_VALUE || bps > Int.MAX_VALUE) null else bps.toInt()
    } catch (_: Exception) {
        null
    }
}

internal fun buildPlannedYearMonths(startEpochDay: Long, count: Int): List<String> {
    val civil = RateConversionMath.civilFromEpochDay(startEpochDay)
    var y = civil.year
    var m = civil.month
    return List(count) {
        val ym = String.format(Locale.US, "%04d-%02d", y, m)
        if (m == 12) {
            y += 1
            m = 1
        } else {
            m += 1
        }
        ym
    }
}

internal fun LoanCategory.labelTr(): String = when (this) {
    LoanCategory.PERSONAL_NEED -> "İhtiyaç"
    LoanCategory.MORTGAGE -> "Konut"
    LoanCategory.VEHICLE -> "Taşıt"
    LoanCategory.CONSUMER_FINANCE -> "Tüketici Finansmanı"
}

class DebtsViewModel(
    private val debtRepository: DebtRepository,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    val loans: StateFlow<List<Loan>> = debtRepository.observeActiveLoans()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val cards: StateFlow<List<CreditCard>> = debtRepository.observeActiveCreditCards()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _formError = MutableStateFlow<String?>(null)
    val formError: StateFlow<String?> = _formError.asStateFlow()

    fun clearError() {
        _formError.value = null
    }

    fun createCreditCard(
        bankName: String,
        cardLimitText: String,
        openingDebtText: String,
        availableLimitText: String,
        pendingHoldText: String,
        statementDayText: String,
        dueDayText: String,
        contractualRatePercentText: String,
        kkdfPercentText: String,
        bsmvPercentText: String,
        onSuccess: () -> Unit,
    ) {
        val limit = TryMoneyParser.parseToKurusOrNull(cardLimitText)
        val debt = TryMoneyParser.parseToKurusOrNull(openingDebtText.ifBlank { "0" })
        val available = TryMoneyParser.parseToKurusOrNull(availableLimitText)
        val pendingHold = if (pendingHoldText.isBlank()) null else TryMoneyParser.parseToKurusOrNull(pendingHoldText)
        val statementDay = if (statementDayText.isBlank()) null else statementDayText.trim().toIntOrNull()
        val dueDay = if (dueDayText.isBlank()) null else dueDayText.trim().toIntOrNull()
        val contractualBps = if (contractualRatePercentText.isBlank()) null else parsePercentToBpsOrNull(contractualRatePercentText)
        val kkdfBps = if (kkdfPercentText.isBlank()) null else parsePercentToBpsOrNull(kkdfPercentText)
        val bsmvBps = if (bsmvPercentText.isBlank()) null else parsePercentToBpsOrNull(bsmvPercentText)

        _formError.value = when {
            bankName.isBlank() -> "Banka / kart adı boş olamaz."
            limit == null || limit < 0L -> "Kart limiti geçersiz."
            debt == null || debt < 0L -> "Kart borcu geçersiz."
            available == null || available < 0L -> "Kullanılabilir limit geçersiz."
            pendingHoldText.isNotBlank() && (pendingHold == null || pendingHold < 0L) -> "Provizyon tutarı geçersiz."
            statementDayText.isNotBlank() && (statementDay == null || statementDay !in 1..31) -> "Kesim günü 1-31 olmalı."
            dueDayText.isNotBlank() && (dueDay == null || dueDay !in 1..31) -> "Son ödeme günü 1-31 olmalı."
            contractualRatePercentText.isNotBlank() && contractualBps == null -> "Akdi faiz oranı geçersiz."
            kkdfPercentText.isNotBlank() && kkdfBps == null -> "KKDF oranı geçersiz."
            bsmvPercentText.isNotBlank() && bsmvBps == null -> "BSMV oranı geçersiz."
            else -> null
        }
        if (_formError.value != null || limit == null || debt == null || available == null) return

        viewModelScope.launch {
            try {
                debtRepository.createCreditCard(
                    bankName = bankName.trim(),
                    cardLimitKurus = limit,
                    openingDebtKurus = debt,
                    openingDebtDateEpochDay = todayEpochDay(),
                    availableLimitKurus = available,
                    verifiedPendingAuthorizationKurus = pendingHold,
                    taxParameters = TaxParameters(kkdfRateBps = kkdfBps, bsmvRateBps = bsmvBps),
                    contractualInterestRateBps = contractualBps,
                    statementDay = statementDay,
                    dueDay = dueDay,
                )
                _formError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _formError.value = t.message ?: "Kart eklenemedi."
            }
        }
    }

    fun createLoan(
        name: String,
        category: LoanCategory?,
        monthlyInstallmentText: String,
        remainingMonthsText: String,
        verifiedPrincipalText: String,
        paymentDayText: String,
        monthlyRatePercentText: String,
        kkdfPercentText: String,
        bsmvPercentText: String,
        onSuccess: () -> Unit,
    ) {
        val installment = TryMoneyParser.parseToKurusOrNull(monthlyInstallmentText)
        val months = remainingMonthsText.trim().toIntOrNull()
        val principal = if (verifiedPrincipalText.isBlank()) null else TryMoneyParser.parseToKurusOrNull(verifiedPrincipalText)
        val paymentDay = if (paymentDayText.isBlank()) null else paymentDayText.trim().toIntOrNull()
        val monthlyRateBps = if (monthlyRatePercentText.isBlank()) null else parsePercentToBpsOrNull(monthlyRatePercentText)
        val kkdfBps = if (kkdfPercentText.isBlank()) null else parsePercentToBpsOrNull(kkdfPercentText)
        val bsmvBps = if (bsmvPercentText.isBlank()) null else parsePercentToBpsOrNull(bsmvPercentText)

        _formError.value = when {
            name.isBlank() -> "Kredi adı boş olamaz."
            installment == null || installment <= 0L -> "Aylık taksit tutarı pozitif olmalı."
            months == null || months !in 1..360 -> "Kalan ay sayısı 1-360 arası olmalı."
            verifiedPrincipalText.isNotBlank() && (principal == null || principal < 0L) -> "Doğrulanmış anapara geçersiz."
            paymentDayText.isNotBlank() && (paymentDay == null || paymentDay !in 1..31) -> "Ödeme günü 1-31 olmalı."
            monthlyRatePercentText.isNotBlank() && monthlyRateBps == null -> "Aylık faiz oranı geçersiz."
            kkdfPercentText.isNotBlank() && kkdfBps == null -> "KKDF oranı geçersiz."
            bsmvPercentText.isNotBlank() && bsmvBps == null -> "BSMV oranı geçersiz."
            else -> null
        }
        if (_formError.value != null || installment == null || months == null) return

        val today = todayEpochDay()
        viewModelScope.launch {
            try {
                debtRepository.createLoan(
                    name = name.trim(),
                    loanCategory = category,
                    openingVerifiedPrincipalKurus = principal,
                    openingPrincipalDateEpochDay = if (principal != null) today else null,
                    monthlyInstallmentKurus = installment,
                    monthlyInterestRateBps = monthlyRateBps,
                    taxParameters = TaxParameters(kkdfRateBps = kkdfBps, bsmvRateBps = bsmvBps),
                    paymentDayOfMonth = paymentDay,
                    plannedInstallmentYearMonths = buildPlannedYearMonths(today, months),
                )
                _formError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _formError.value = t.message ?: "Kredi eklenemedi."
            }
        }
    }

    fun editLoan(
        loanId: Long,
        name: String?,
        category: LoanCategory?,
        monthlyInstallmentText: String?,
        remainingMonthsText: String?,
        verifiedPrincipalText: String?,
        paymentDayText: String?,
        monthlyRatePercentText: String?,
        kkdfPercentText: String?,
        bsmvPercentText: String?,
        onSuccess: () -> Unit,
    ) {
        val installment = monthlyInstallmentText?.let { TryMoneyParser.parseToKurusOrNull(it) }
        val months = remainingMonthsText?.trim()?.toIntOrNull()
        val principal = verifiedPrincipalText?.let { TryMoneyParser.parseToKurusOrNull(it) }
        val paymentDay = paymentDayText?.trim()?.toIntOrNull()
        val monthlyRateBps = monthlyRatePercentText?.let { parsePercentToBpsOrNull(it) }
        val kkdfBps = kkdfPercentText?.let { parsePercentToBpsOrNull(it) }
        val bsmvBps = bsmvPercentText?.let { parsePercentToBpsOrNull(it) }

        _formError.value = when {
            name?.isBlank() == true -> "Kredi adı boş olamaz."
            monthlyInstallmentText?.isNotBlank() == true && (installment == null || installment <= 0L) -> "Aylık taksit tutarı pozitif olmalı."
            months != null && months !in 1..360 -> "Kalan ay sayısı 1-360 arası olmalı."
            verifiedPrincipalText?.isNotBlank() == true && (principal == null || principal < 0L) -> "Doğrulanmış anapara geçersiz."
            paymentDayText?.isNotBlank() == true && (paymentDay == null || paymentDay !in 1..31) -> "Ödeme günü 1-31 olmalı."
            monthlyRatePercentText?.isNotBlank() == true && monthlyRateBps == null -> "Aylık faiz oranı geçersiz."
            kkdfPercentText?.isNotBlank() == true && kkdfBps == null -> "KKDF oranı geçersiz."
            bsmvPercentText?.isNotBlank() == true && bsmvBps == null -> "BSMV oranı geçersiz."
            else -> null
        }
        if (_formError.value != null) return

        viewModelScope.launch {
            try {
                debtRepository.updateLoan(
                    loanId = loanId,
                    name = name?.trim(),
                    loanCategory = category,
                    monthlyInstallmentKurus = installment,
                    remainingMonths = months,
                    paymentDayOfMonth = paymentDay,
                    monthlyInterestRateBps = monthlyRateBps,
                    taxParameters = if (kkdfBps != null || bsmvBps != null) TaxParameters(kkdfRateBps = kkdfBps, bsmvRateBps = bsmvBps) else null,
                    earlyClosureFeeOrDiscountBps = null,
                )
                _formError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _formError.value = t.message ?: "Kredi güncellenemedi."
            }
        }
    }

    fun editCard(
        cardId: Long,
        bankName: String?,
        cardLimitText: String?,
        statementDayText: String?,
        dueDayText: String?,
        contractualRatePercentText: String?,
        kkdfPercentText: String?,
        bsmvPercentText: String?,
        minPaymentRatePercentText: String?,
        defaultRatePercentText: String?,
        onSuccess: () -> Unit,
    ) {
        val limit = cardLimitText?.let { TryMoneyParser.parseToKurusOrNull(it) }
        val statementDay = statementDayText?.trim()?.toIntOrNull()
        val dueDay = dueDayText?.trim()?.toIntOrNull()
        val contractualBps = contractualRatePercentText?.let { parsePercentToBpsOrNull(it) }
        val kkdfBps = kkdfPercentText?.let { parsePercentToBpsOrNull(it) }
        val bsmvBps = bsmvPercentText?.let { parsePercentToBpsOrNull(it) }
        val minPaymentBps = minPaymentRatePercentText?.let { parsePercentToBpsOrNull(it) }
        val defaultBps = defaultRatePercentText?.let { parsePercentToBpsOrNull(it) }

        _formError.value = when {
            bankName?.isBlank() == true -> "Banka / kart adı boş olamaz."
            limit != null && limit < 0L -> "Kart limiti geçersiz."
            statementDayText?.isNotBlank() == true && (statementDay == null || statementDay !in 1..31) -> "Kesim günü 1-31 olmalı."
            dueDayText?.isNotBlank() == true && (dueDay == null || dueDay !in 1..31) -> "Son ödeme günü 1-31 olmalı."
            contractualRatePercentText?.isNotBlank() == true && contractualBps == null -> "Akdi faiz oranı geçersiz."
            kkdfPercentText?.isNotBlank() == true && kkdfBps == null -> "KKDF oranı geçersiz."
            bsmvPercentText?.isNotBlank() == true && bsmvBps == null -> "BSMV oranı geçersiz."
            minPaymentRatePercentText?.isNotBlank() == true && minPaymentBps == null -> "Minimum ödeme oranı geçersiz."
            defaultRatePercentText?.isNotBlank() == true && defaultBps == null -> "Varsayılan faiz oranı geçersiz."
            else -> null
        }
        if (_formError.value != null) return

        viewModelScope.launch {
            try {
                debtRepository.updateCard(
                    cardId = cardId,
                    bankName = bankName?.trim(),
                    cardLimitKurus = limit,
                    statementDay = statementDay,
                    dueDay = dueDay,
                    contractualInterestRateBps = contractualBps,
                    minPaymentRateBps = minPaymentBps,
                    defaultInterestRateBps = defaultBps,
                    kkdfRateBps = kkdfBps,
                    bsmvRateBps = bsmvBps,
                )
                _formError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _formError.value = t.message ?: "Kart güncellenemedi."
            }
        }
    }

    fun deleteCard(cardId: Long, onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                val challenge = debtRepository.prepareCardDeleteChallenge(cardId)
                debtRepository.confirmDeleteCard(
                    DeleteConfirmationReceipt(
                        challenge = challenge,
                        confirmedAtMillis = clockMillis(),
                    )
                )
                _formError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _formError.value = t.message ?: "Kart silinemedi."
            }
        }
    }
}


data class CardPaymentAllocatable(
    val transaction: Transaction,
    val allocatedKurus: Long,
) {
    val unallocatedKurus: Long get() = (transaction.amountKurus - allocatedKurus).coerceAtLeast(0L)
}

data class CardDetailUiState(
    val isLoading: Boolean = true,
    val card: CreditCard? = null,
    val statements: List<CreditCardStatement> = emptyList(),
    val installments: List<CardInstallment> = emptyList(),
    val cardPayments: List<CardPaymentAllocatable> = emptyList(),
    val error: String? = null,
)

class CardDetailViewModel(
    private val cardId: Long,
    private val debtRepository: DebtRepository,
    private val transactionRepository: TransactionRepository,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    val uiState: StateFlow<CardDetailUiState> = combine(
        debtRepository.observeActiveCreditCards().map { list -> list.firstOrNull { it.id == cardId } },
        debtRepository.observeStatementsForCard(cardId),
        debtRepository.observeCardInstallments(cardId),
        transactionRepository.observeActiveTransactions(),
        transactionRepository.observeAllocationsForCard(cardId),
    ) { card, statements, installments, transactions, allocations ->
        val payments = transactions
            .filter { it.cardId == cardId && it.type == TransactionType.CARD_PAYMENT }
            .sortedByDescending { it.effectiveDateEpochDay }
            .map { tx ->
                val committed = allocations
                    .filter {
                        it.paymentTransactionId == tx.id &&
                            it.allocationPrecision != AllocationPrecision.UNALLOCATED
                    }
                    .sumOf { it.allocatedAmountKurus }
                CardPaymentAllocatable(tx, committed)
            }
        CardDetailUiState(
            isLoading = false,
            card = card,
            statements = statements,
            installments = installments,
            cardPayments = payments,
        )
    }.catch { e ->
        emit(CardDetailUiState(isLoading = false, error = e.message ?: "Kart detayı okunamadı."))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CardDetailUiState())

    fun clearError() {
        _actionError.value = null
    }

    fun verifyPendingHold(amountText: String, note: String, onSuccess: () -> Unit) {
        val amount = TryMoneyParser.parseToKurusOrNull(amountText)
        if (amount == null || amount < 0L) {
            _actionError.value = "Provizyon tutarı geçersiz."
            return
        }
        viewModelScope.launch {
            try {
                debtRepository.verifyCreditCardPendingHold(
                    cardId = cardId,
                    verifiedPendingAuthorizationKurus = amount,
                    note = note.trim().ifBlank { null },
                )
                _actionError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _actionError.value = t.message ?: "Provizyon güncellenemedi."
            }
        }
    }

    fun addStatement(
        periodLabel: String,
        openingDebtText: String,
        statementTotalText: String,
        minimumPaymentText: String,
        statementDateEpochDay: Long?,
        dueDateEpochDay: Long?,
        onSuccess: () -> Unit,
    ) {
        val openingDebt = TryMoneyParser.parseToKurusOrNull(openingDebtText)
        val total = if (statementTotalText.isBlank()) null else TryMoneyParser.parseToKurusOrNull(statementTotalText)
        val minPay = if (minimumPaymentText.isBlank()) null else TryMoneyParser.parseToKurusOrNull(minimumPaymentText)

        _actionError.value = when {
            openingDebt == null || openingDebt < 0L -> "Ekstre kalan borcu geçersiz."
            statementTotalText.isNotBlank() && (total == null || total < 0L) -> "Ekstre toplamı geçersiz."
            minimumPaymentText.isNotBlank() && (minPay == null || minPay < 0L) -> "Asgari ödeme geçersiz."
            else -> null
        }
        if (_actionError.value != null || openingDebt == null) return

        viewModelScope.launch {
            try {
                debtRepository.createCreditCardStatement(
                    cardId = cardId,
                    statementPeriodLabel = periodLabel.trim().ifBlank { null },
                    statementDateEpochDay = statementDateEpochDay,
                    dueDateEpochDay = dueDateEpochDay,
                    statementTotalKurus = total,
                    minimumPaymentKurus = minPay,
                    openingRemainingDebtKurus = openingDebt,
                )
                _actionError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _actionError.value = t.message ?: "Ekstre eklenemedi."
            }
        }
    }

    fun addInstallment(
        description: String,
        totalAmountText: String,
        monthlyAmountText: String,
        totalCountText: String,
        remainingCountText: String,
        startYearMonth: String,
        onSuccess: () -> Unit,
    ) {
        val total = TryMoneyParser.parseToKurusOrNull(totalAmountText)
        val monthly = TryMoneyParser.parseToKurusOrNull(monthlyAmountText)
        val totalCount = totalCountText.trim().toIntOrNull()
        val remainingCount = remainingCountText.trim().toIntOrNull()
        val ym = startYearMonth.trim().ifBlank { buildPlannedYearMonths(todayEpochDay(), 1).first() }

        _actionError.value = when {
            description.isBlank() -> "Taksit açıklaması boş olamaz."
            total == null || total <= 0L -> "Toplam tutar pozitif olmalı."
            monthly == null || monthly <= 0L -> "Aylık tutar pozitif olmalı."
            totalCount == null || totalCount <= 0 -> "Toplam taksit sayısı pozitif olmalı."
            remainingCount == null || remainingCount !in 0..totalCount -> "Kalan taksit 0-$totalCount arası olmalı."
            !Regex("""^\d{4}-(0[1-9]|1[0-2])$""").matches(ym) -> "Başlangıç ayı YYYY-AA biçiminde olmalı."
            else -> null
        }
        if (_actionError.value != null || total == null || monthly == null || totalCount == null || remainingCount == null) return

        viewModelScope.launch {
            try {
                debtRepository.addCardInstallment(
                    cardId = cardId,
                    description = description.trim(),
                    totalAmountKurus = total,
                    monthlyAmountKurus = monthly,
                    totalInstallments = totalCount,
                    remainingInstallments = remainingCount,
                    startYearMonth = ym,
                )
                _actionError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _actionError.value = t.message ?: "Kart taksiti eklenemedi."
            }
        }
    }

    fun allocatePaymentToStatement(
        paymentTxId: Long,
        statementId: Long,
        amountText: String,
        precision: AllocationPrecision,
        onSuccess: () -> Unit,
    ) {
        val amount = TryMoneyParser.parseToKurusOrNull(amountText)
        if (amount == null || amount <= 0L) {
            _actionError.value = "Tahsisat tutarı pozitif olmalı."
            return
        }
        viewModelScope.launch {
            try {
                transactionRepository.allocateCardPaymentToStatement(
                    paymentTransactionId = paymentTxId,
                    statementId = statementId,
                    allocatedAmountKurus = amount,
                    precision = precision,
                )
                _actionError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _actionError.value = t.message ?: "Tahsisat kaydedilemedi."
            }
        }
    }

    fun archiveCard(reason: String, onSuccess: () -> Unit) {
        if (reason.isBlank()) {
            _actionError.value = "Arşivleme nedeni boş olamaz."
            return
        }
        viewModelScope.launch {
            try {
                val challenge = debtRepository.prepareCardArchiveChallenge(cardId)
                debtRepository.confirmArchiveCard(
                    ArchiveConfirmationReceipt(
                        challenge = challenge,
                        reason = reason.trim(),
                        confirmedAtMillis = clockMillis(),
                    )
                )
                _actionError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _actionError.value = t.message ?: "Kart arşivlenemedi."
            }
        }
    }

    fun editCard(
        bankName: String?,
        cardLimitText: String?,
        statementDayText: String?,
        dueDayText: String?,
        contractualRatePercentText: String?,
        kkdfPercentText: String?,
        bsmvPercentText: String?,
        minPaymentRatePercentText: String?,
        defaultRatePercentText: String?,
        onSuccess: () -> Unit,
    ) {
        val limit = cardLimitText?.let { TryMoneyParser.parseToKurusOrNull(it) }
        val statementDay = statementDayText?.trim()?.toIntOrNull()
        val dueDay = dueDayText?.trim()?.toIntOrNull()
        val contractualBps = contractualRatePercentText?.let { parsePercentToBpsOrNull(it) }
        val kkdfBps = kkdfPercentText?.let { parsePercentToBpsOrNull(it) }
        val bsmvBps = bsmvPercentText?.let { parsePercentToBpsOrNull(it) }
        val minPaymentBps = minPaymentRatePercentText?.let { parsePercentToBpsOrNull(it) }
        val defaultBps = defaultRatePercentText?.let { parsePercentToBpsOrNull(it) }

        _actionError.value = when {
            bankName?.isBlank() == true -> "Banka / kart adı boş olamaz."
            limit != null && limit < 0L -> "Kart limiti geçersiz."
            statementDayText?.isNotBlank() == true && (statementDay == null || statementDay !in 1..31) -> "Kesim günü 1-31 olmalı."
            dueDayText?.isNotBlank() == true && (dueDay == null || dueDay !in 1..31) -> "Son ödeme günü 1-31 olmalı."
            contractualRatePercentText?.isNotBlank() == true && contractualBps == null -> "Akdi faiz oranı geçersiz."
            kkdfPercentText?.isNotBlank() == true && kkdfBps == null -> "KKDF oranı geçersiz."
            bsmvPercentText?.isNotBlank() == true && bsmvBps == null -> "BSMV oranı geçersiz."
            minPaymentRatePercentText?.isNotBlank() == true && minPaymentBps == null -> "Minimum ödeme oranı geçersiz."
            defaultRatePercentText?.isNotBlank() == true && defaultBps == null -> "Varsayılan faiz oranı geçersiz."
            else -> null
        }
        if (_actionError.value != null) return

        viewModelScope.launch {
            try {
                debtRepository.updateCard(
                    cardId = cardId,
                    bankName = bankName?.trim(),
                    cardLimitKurus = limit,
                    statementDay = statementDay,
                    dueDay = dueDay,
                    contractualInterestRateBps = contractualBps,
                    minPaymentRateBps = minPaymentBps,
                    defaultInterestRateBps = defaultBps,
                    kkdfRateBps = kkdfBps,
                    bsmvRateBps = bsmvBps,
                )
                _actionError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _actionError.value = t.message ?: "Kart güncellenemedi."
            }
        }
    }

    fun deleteCard(onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                val challenge = debtRepository.prepareCardDeleteChallenge(cardId)
                debtRepository.confirmDeleteCard(
                    DeleteConfirmationReceipt(
                        challenge = challenge,
                        confirmedAtMillis = clockMillis(),
                    )
                )
                _actionError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _actionError.value = t.message ?: "Kart silinemedi."
            }
        }
    }
}

data class EarlyClosureQuery(
    val targetDateEpochDay: Long = todayEpochDay(),
    val lastAccrualEpochDay: Long? = null,
    val scenarioMode: AnalysisScenarioMode = AnalysisScenarioMode.STRICT_FACTUAL,
    val assumeContractAllowsEarlyClosure: Boolean = false,
    val overridePrincipalKurus: Long? = null,
    val overrideMonthlyRateBps: Int? = null,
    val overrideKkdfBps: Int? = null,
    val overrideBsmvBps: Int? = null,
    val overrideFeeOrDiscountBps: Int? = null,
    val overrideDayCountConvention: DayCountConvention? = null,
    val overrideRateMethod: MonthlyToDailyRateMethod? = null,
)

data class LoanDetailUiState(
    val isLoading: Boolean = true,
    val loan: Loan? = null,
    val installments: List<LoanInstallment> = emptyList(),
    val hasTransactions: Boolean = false,
    val canDeleteLoan: Boolean = false,
    val deleteBlockedReason: String? = null,
    val earlyClosureResult: EarlyLoanClosureResult? = null,
    val closureError: String? = null,
    val error: String? = null,
)

class LoanDetailViewModel(
    private val loanId: Long,
    private val debtRepository: DebtRepository,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    private val _closureQuery = MutableStateFlow(EarlyClosureQuery())
    val closureQuery: StateFlow<EarlyClosureQuery> = _closureQuery.asStateFlow()

    private val loanFlow: Flow<Loan?> = debtRepository.observeActiveLoans().map { list ->
        list.firstOrNull { it.id == loanId }
    }

    val uiState: StateFlow<LoanDetailUiState> = combine(
        loanFlow,
        debtRepository.observeInstallmentsForLoan(loanId),
        debtRepository.observeLoanHasTransactions(loanId),
        _closureQuery,
    ) { loan, installments, hasTransactions, query ->
        var closureError: String? = null
        val closureResult = loan?.let {
            val assumptions = if (query.scenarioMode == AnalysisScenarioMode.HYPOTHETICAL_SCENARIO) {
                HypotheticalEarlyClosureAssumptions(
                    assumeContractAllowsEarlyClosure = query.assumeContractAllowsEarlyClosure,
                    overrideRemainingPrincipalKurus = query.overridePrincipalKurus,
                    overrideMonthlyInterestRateBps = query.overrideMonthlyRateBps,
                    overrideKkdfRateBps = query.overrideKkdfBps,
                    overrideBsmvRateBps = query.overrideBsmvBps,
                    overrideEarlyClosureFeeOrDiscountBps = query.overrideFeeOrDiscountBps,
                    overrideDayCountConvention = query.overrideDayCountConvention,
                    overrideMonthlyToDailyRateMethod = query.overrideRateMethod,
                    overrideLastInterestAccrualEpochDay = query.lastAccrualEpochDay,
                )
            } else {
                null
            }
            try {
                EarlyLoanClosureCalculator.calculate(
                    loan = it,
                    targetDateEpochDay = query.targetDateEpochDay,
                    lastInterestAccrualEpochDay = query.lastAccrualEpochDay,
                    scenarioMode = query.scenarioMode,
                    hypotheticalAssumptions = assumptions,
                )
            } catch (t: Throwable) {
                closureError = t.message ?: "Erken kapama hesaplanamadı."
                null
            }
        }
        val hasInstallmentMovement = installments.any {
            it.status != InstallmentStatus.PLANNED ||
                it.paidTransactionId != null ||
                it.breakdownPrecision != DataPrecision.NONE
        }
        val hasPrincipalChange = loan != null &&
            loan.verifiedRemainingPrincipalKurus != loan.openingVerifiedPrincipalKurus
        val canDelete = loan != null &&
            !loan.isArchived &&
            !hasTransactions &&
            !hasInstallmentMovement &&
            !hasPrincipalChange
        val deleteBlockedReason = when {
            loan == null -> null
            hasTransactions ->
                "Bu krediye bağlı ödeme veya muhasebe hareketi bulunduğu için doğrudan silinemez. Kayıt bütünlüğü için Arşivle seçeneğini kullanın."
            hasInstallmentMovement || hasPrincipalChange ->
                "Bu kredide ödenmiş veya kırılımı işlenmiş taksit bulunduğu için doğrudan silinemez. Bunun yerine Arşivle seçeneğini kullanın."
            else -> null
        }
        LoanDetailUiState(
            isLoading = false,
            loan = loan,
            installments = installments,
            hasTransactions = hasTransactions,
            canDeleteLoan = canDelete,
            deleteBlockedReason = deleteBlockedReason,
            earlyClosureResult = closureResult,
            closureError = closureError,
        )
    }.catch { e ->
        emit(LoanDetailUiState(isLoading = false, error = e.message ?: "Kredi detayı okunamadı."))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LoanDetailUiState())

    fun clearError() {
        _actionError.value = null
    }

    fun updateClosureAnalysis(
        scenarioMode: AnalysisScenarioMode,
        targetDateEpochDay: Long,
        lastAccrualEpochDay: Long?,
        assumeContractAllows: Boolean,
        overridePrincipalText: String,
        overrideMonthlyRateText: String,
        overrideKkdfText: String,
        overrideBsmvText: String,
        overrideFeeText: String,
        dayCountConvention: DayCountConvention?,
        rateMethod: MonthlyToDailyRateMethod?,
    ) {
        val principal = if (overridePrincipalText.isBlank()) null else TryMoneyParser.parseToKurusOrNull(overridePrincipalText)
        val rate = if (overrideMonthlyRateText.isBlank()) null else parsePercentToBpsOrNull(overrideMonthlyRateText)
        val kkdf = if (overrideKkdfText.isBlank()) null else parsePercentToBpsOrNull(overrideKkdfText)
        val bsmv = if (overrideBsmvText.isBlank()) null else parsePercentToBpsOrNull(overrideBsmvText)
        val fee = if (overrideFeeText.isBlank()) null else parseSignedPercentToBpsOrNull(overrideFeeText)

        if (lastAccrualEpochDay != null && targetDateEpochDay < lastAccrualEpochDay) {
            _actionError.value = "Kapama tarihi son faiz tahakkuk tarihinden önce olamaz."
            return
        }
        if (scenarioMode == AnalysisScenarioMode.HYPOTHETICAL_SCENARIO) {
            val compatError = if (dayCountConvention != null && rateMethod != null) {
                runCatching { RateConversionMath.validateConventionMethodCompatibility(dayCountConvention, rateMethod) }
                    .exceptionOrNull()?.message
            } else {
                null
            }
            val validationError = when {
                overridePrincipalText.isNotBlank() && (principal == null || principal < 0L) -> "Varsayımsal anapara geçersiz."
                overrideMonthlyRateText.isNotBlank() && rate == null -> "Varsayımsal faiz oranı geçersiz."
                overrideKkdfText.isNotBlank() && kkdf == null -> "Varsayımsal KKDF oranı geçersiz."
                overrideBsmvText.isNotBlank() && bsmv == null -> "Varsayımsal BSMV oranı geçersiz."
                overrideFeeText.isNotBlank() && fee == null -> "Erken kapama ücret/indirim oranı geçersiz."
                compatError != null -> compatError
                else -> null
            }
            if (validationError != null) {
                _actionError.value = validationError
                return
            }
        }
        _actionError.value = null
        _closureQuery.value = EarlyClosureQuery(
            targetDateEpochDay = targetDateEpochDay,
            lastAccrualEpochDay = lastAccrualEpochDay,
            scenarioMode = scenarioMode,
            assumeContractAllowsEarlyClosure = assumeContractAllows,
            overridePrincipalKurus = principal,
            overrideMonthlyRateBps = rate,
            overrideKkdfBps = kkdf,
            overrideBsmvBps = bsmv,
            overrideFeeOrDiscountBps = fee,
            overrideDayCountConvention = dayCountConvention,
            overrideRateMethod = rateMethod,
        )
    }

    fun saveInstallmentBreakdown(
        installmentId: Long,
        isExact: Boolean,
        principalText: String,
        interestText: String,
        kkdfText: String,
        bsmvText: String,
        onSuccess: () -> Unit,
    ) {
        val p = if (principalText.isBlank()) null else TryMoneyParser.parseToKurusOrNull(principalText)
        val i = if (interestText.isBlank()) null else TryMoneyParser.parseToKurusOrNull(interestText)
        val k = if (kkdfText.isBlank()) null else TryMoneyParser.parseToKurusOrNull(kkdfText)
        val b = if (bsmvText.isBlank()) null else TryMoneyParser.parseToKurusOrNull(bsmvText)

        if (isExact && (p == null || i == null || k == null || b == null)) {
            _actionError.value = "VERIFIED_EXACT için tüm kırılım alanları girilmelidir."
            return
        }
        if ((principalText.isNotBlank() && (p == null || p < 0L)) ||
            (interestText.isNotBlank() && (i == null || i < 0L)) ||
            (kkdfText.isNotBlank() && (k == null || k < 0L)) ||
            (bsmvText.isNotBlank() && (b == null || b < 0L))
        ) {
            _actionError.value = "Kırılım tutarları negatif veya geçersiz olamaz."
            return
        }

        viewModelScope.launch {
            try {
                if (isExact) {
                    debtRepository.setLoanInstallmentExactBreakdown(
                        installmentId = installmentId,
                        exactBreakdown = ExactPaymentBreakdown(
                            principalKurus = requireNotNull(p),
                            interestKurus = requireNotNull(i),
                            kkdfKurus = requireNotNull(k),
                            bsmvKurus = requireNotNull(b),
                        ),
                    )
                } else {
                    debtRepository.setLoanInstallmentEstimatedBreakdown(
                        installmentId = installmentId,
                        estimatedBreakdown = EstimatedPaymentBreakdown(
                            principalKurus = p,
                            interestKurus = i,
                            kkdfKurus = k,
                            bsmvKurus = b,
                        ),
                    )
                }
                _actionError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _actionError.value = t.message ?: "Taksit kırılımı kaydedilemedi."
            }
        }
    }

    fun archiveLoan(reason: String, onSuccess: () -> Unit) {
        if (reason.isBlank()) {
            _actionError.value = "Arşivleme nedeni boş olamaz."
            return
        }
        viewModelScope.launch {
            try {
                val challenge = debtRepository.prepareLoanArchiveChallenge(loanId)
                debtRepository.confirmArchiveLoan(
                    ArchiveConfirmationReceipt(
                        challenge = challenge,
                        reason = reason.trim(),
                        confirmedAtMillis = clockMillis(),
                    )
                )
                _actionError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _actionError.value = t.message ?: "Kredi arşivlenemedi."
            }
        }
    }

    fun deleteLoan(onSuccess: () -> Unit) {
        viewModelScope.launch {
            try {
                val challenge = debtRepository.prepareLoanDeleteChallenge(loanId)
                debtRepository.confirmDeleteLoan(
                    DeleteConfirmationReceipt(
                        challenge = challenge,
                        confirmedAtMillis = clockMillis(),
                    )
                )
                _actionError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _actionError.value = t.message ?: "Kredi silinemedi."
            }
        }
    }
}

