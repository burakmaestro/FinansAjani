package com.example.ui.transactions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.money.TryMoneyParser
import com.example.domain.model.Account
import com.example.domain.model.ApprovalChallenge
import com.example.domain.model.ArchiveConfirmationReceipt
import com.example.domain.model.CreditCard
import com.example.domain.model.ExactPaymentBreakdown
import com.example.domain.model.Loan
import com.example.domain.model.Transaction
import com.example.domain.model.TransactionType
import com.example.domain.repository.AccountRepository
import com.example.domain.repository.DebtRepository
import com.example.domain.repository.TransactionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class TransactionsViewModel(
    private val transactionRepository: TransactionRepository,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {
    private val filter = MutableStateFlow<TransactionType?>(null)
    val selectedFilter: StateFlow<TransactionType?> = filter.asStateFlow()

    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    val transactions: StateFlow<List<Transaction>> = combine(
        transactionRepository.observeActiveTransactions(),
        filter,
    ) { list, f ->
        val filtered = if (f == null) list else list.filter { it.type == f }
        filtered.sortedWith(
            compareByDescending<Transaction> { it.effectiveDateEpochDay }.thenByDescending { it.recordedAtMillis }
        )
    }.catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setFilter(type: TransactionType?) {
        filter.value = type
    }

    fun clearError() {
        _actionError.value = null
    }

    fun verifyLoanPaymentBreakdown(
        transactionId: Long,
        expectedTotalKurus: Long,
        principalText: String,
        interestText: String,
        kkdfText: String,
        bsmvText: String,
        onSuccess: () -> Unit,
    ) {
        val principal = TryMoneyParser.parseToKurusOrNull(principalText)
        val interest = TryMoneyParser.parseToKurusOrNull(interestText)
        val kkdf = TryMoneyParser.parseToKurusOrNull(kkdfText.ifBlank { "0" })
        val bsmv = TryMoneyParser.parseToKurusOrNull(bsmvText.ifBlank { "0" })

        _actionError.value = when {
            principal == null || principal < 0L -> "Anapara tutarı geçersiz."
            interest == null || interest < 0L -> "Faiz tutarı geçersiz."
            kkdf == null || kkdf < 0L -> "KKDF tutarı geçersiz."
            bsmv == null || bsmv < 0L -> "BSMV tutarı geçersiz."
            principal + interest + kkdf + bsmv != expectedTotalKurus ->
                "Bileşen toplamı işlem tutarıyla eşit olmalı."
            else -> null
        }
        if (_actionError.value != null || principal == null || interest == null || kkdf == null || bsmv == null) {
            return
        }

        viewModelScope.launch {
            try {
                transactionRepository.verifyLoanPaymentBreakdown(
                    transactionId = transactionId,
                    exactBreakdown = ExactPaymentBreakdown(
                        principalKurus = principal,
                        interestKurus = interest,
                        kkdfKurus = kkdf,
                        bsmvKurus = bsmv,
                    ),
                )
                _actionError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _actionError.value = t.message ?: "Kredi dağılımı doğrulanamadı."
            }
        }
    }

    fun prepareArchiveChallenge(
        transactionId: Long,
        onReady: (ApprovalChallenge) -> Unit,
    ) {
        viewModelScope.launch {
            try {
                _actionError.value = null
                onReady(transactionRepository.prepareArchiveChallenge(transactionId))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _actionError.value = t.message ?: "Arşivleme onayı hazırlanamadı."
            }
        }
    }

    fun confirmArchiveTransaction(
        challenge: ApprovalChallenge,
        reason: String,
        onSuccess: () -> Unit,
    ) {
        if (reason.isBlank()) {
            _actionError.value = "Arşivleme sebebi boş olamaz."
            return
        }
        viewModelScope.launch {
            try {
                transactionRepository.confirmArchiveTransaction(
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
                _actionError.value = t.message ?: "İşlem arşivlenemedi."
            }
        }
    }
}

class AddTransactionViewModel(
    private val transactionRepository: TransactionRepository,
    accountRepository: AccountRepository,
    debtRepository: DebtRepository,
) : ViewModel() {

    val accounts: StateFlow<List<Account>> = accountRepository.observeActiveAccounts()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val cards: StateFlow<List<CreditCard>> = debtRepository.observeActiveCreditCards()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val loans: StateFlow<List<Loan>> = debtRepository.observeActiveLoans()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    fun save(
        type: TransactionType,
        title: String,
        category: String,
        amountText: String,
        epochDay: Long,
        accountId: Long?,
        cardId: Long?,
        loanId: Long?,
        note: String,
        onSuccess: () -> Unit,
    ) {
        val amount = TryMoneyParser.parseToKurusOrNull(amountText)
        val needsAccount = type != TransactionType.CARD_PURCHASE
        val needsCard = type == TransactionType.CARD_PURCHASE || type == TransactionType.CARD_PAYMENT
        val needsLoan = type == TransactionType.LOAN_PAYMENT
        _error.value = when {
            title.isBlank() -> "Başlık boş olamaz."
            amount == null || amount <= 0L -> "Tutar geçersiz. Örnek: 1.250,50"
            needsAccount && accountId == null -> "Hesap seç."
            needsCard && cardId == null -> "Kart seç."
            needsLoan && loanId == null -> "Kredi seç."
            else -> null
        }
        if (_error.value != null || amount == null) return

        viewModelScope.launch {
            _saving.value = true
            try {
                transactionRepository.recordTransaction(
                    type = type,
                    title = title.trim(),
                    category = category.trim().ifBlank { "Genel" },
                    amountKurus = amount,
                    effectiveDateEpochDay = epochDay,
                    accountId = if (needsAccount) accountId else null,
                    cardId = if (needsCard) cardId else null,
                    loanId = if (needsLoan) loanId else null,
                    note = note.trim().ifBlank { null },
                )
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _error.value = t.message ?: "İşlem kaydedilemedi."
            } finally {
                _saving.value = false
            }
        }
    }
}
