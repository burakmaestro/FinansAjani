package com.example.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.rates.RateConversionMath
import com.example.domain.engine.CashFlowEngine
import com.example.domain.repository.AccountRepository
import com.example.domain.repository.DebtRepository
import com.example.domain.repository.TransactionRepository
import com.example.ui.common.epochDayFromCivil
import com.example.ui.common.monthLabel
import com.example.ui.common.nextOccurrenceEpochDay
import com.example.ui.common.toMoneyText
import com.example.ui.common.todayEpochDay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class UpcomingPayment(
    val title: String,
    val amountKurus: Long?,
    val detail: String?,
    val dueEpochDay: Long,
)

data class DashboardUiState(
    val isLoading: Boolean = true,
    val monthLabel: String = "",
    val totalBalanceKurus: Long = 0L,
    val totalLoanRemainingKurus: Long = 0L,
    val totalCardDebtKurus: Long = 0L,
    val monthInflowKurus: Long = 0L,
    val monthOutflowKurus: Long = 0L,
    val monthNetKurus: Long = 0L,
    val monthCardPurchasesKurus: Long = 0L,
    val hasUnclassifiedLoanPayments: Boolean = false,
    val upcoming: List<UpcomingPayment> = emptyList(),
    val error: String? = null,
)

class DashboardViewModel(
    accountRepository: AccountRepository,
    debtRepository: DebtRepository,
    transactionRepository: TransactionRepository,
) : ViewModel() {

    private val stateFlow: Flow<DashboardUiState> = combine(
        accountRepository.observeActiveAccounts(),
        debtRepository.observeActiveLoans(),
        debtRepository.observeActiveCreditCards(),
        transactionRepository.observeActiveTransactions(),
    ) { accounts, loans, cards, transactions ->
        val today = todayEpochDay()
        val civil = RateConversionMath.civilFromEpochDay(today)
        val monthStart = epochDayFromCivil(civil.year, civil.month, 1)
        val monthEnd = monthStart + RateConversionMath.daysInMonth(civil.year, civil.month) - 1
        val summary = CashFlowEngine.summarize(
            transactions = transactions,
            startEpochDay = monthStart,
            endEpochDayInclusive = monthEnd,
        )

        val upcoming = buildList {
            loans.forEach { loan ->
                val day = loan.paymentDayOfMonth ?: return@forEach
                add(
                    UpcomingPayment(
                        title = loan.name,
                        amountKurus = loan.monthlyInstallmentKurus,
                        detail = "Kredi taksiti",
                        dueEpochDay = nextOccurrenceEpochDay(today, day),
                    )
                )
            }
            cards.forEach { card ->
                val day = card.dueDay ?: return@forEach
                add(
                    UpcomingPayment(
                        title = card.bankName,
                        amountKurus = null,
                        detail = "Kart son ödeme • Toplam borç ${card.totalDebtKurus.toMoneyText()}",
                        dueEpochDay = nextOccurrenceEpochDay(today, day),
                    )
                )
            }
        }.sortedBy { it.dueEpochDay }.take(6)

        DashboardUiState(
            isLoading = false,
            monthLabel = monthLabel(today),
            totalBalanceKurus = accounts.sumOf { it.currentBalanceKurus },
            totalLoanRemainingKurus = loans.sumOf { it.totalScheduledRemainingKurus },
            totalCardDebtKurus = cards.sumOf { it.totalDebtKurus },
            monthInflowKurus = summary.cashInflowKurus,
            monthOutflowKurus = summary.totalCashOutflowKurus,
            monthNetKurus = summary.netCashFlowKurus,
            monthCardPurchasesKurus = summary.cardPurchaseExpenseKurus,
            hasUnclassifiedLoanPayments = summary.hasUnclassifiedLoanPayments,
            upcoming = upcoming,
        )
    }.catch { e ->
        emit(DashboardUiState(isLoading = false, error = e.message ?: e::class.java.simpleName))
    }

    val uiState: StateFlow<DashboardUiState> =
        stateFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardUiState())
}
