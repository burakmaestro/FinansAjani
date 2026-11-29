package com.example.ui.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.money.TryMoneyParser
import com.example.domain.model.Account
import com.example.domain.model.AccountType
import com.example.domain.repository.AccountRepository
import com.example.ui.common.todayEpochDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AccountsViewModel(
    private val repository: AccountRepository,
) : ViewModel() {

    val accounts: StateFlow<List<Account>> = repository.observeActiveAccounts()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _formError = MutableStateFlow<String?>(null)
    val formError: StateFlow<String?> = _formError.asStateFlow()

    fun clearError() {
        _formError.value = null
    }

    fun createAccount(
        name: String,
        type: AccountType,
        openingBalanceText: String,
        isPrimary: Boolean,
        onSuccess: () -> Unit,
    ) {
        if (name.isBlank()) {
            _formError.value = "Hesap adı boş olamaz."
            return
        }
        val kurus = TryMoneyParser.parseToKurusOrNull(openingBalanceText.ifBlank { "0" })
        if (kurus == null) {
            _formError.value = "Tutar geçersiz. Örnek: 1.250,50"
            return
        }
        viewModelScope.launch {
            try {
                repository.createAccount(
                    name = name.trim(),
                    accountType = type,
                    openingBalanceKurus = kurus,
                    openingBalanceDateEpochDay = todayEpochDay(),
                    isPrimary = isPrimary,
                )
                _formError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _formError.value = t.message ?: "Hesap oluşturulamadı."
            }
        }
    }
}
