package com.example.ui.advisor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.money.TryMoneyParser
import com.example.domain.engine.AnalysisScenarioMode
import com.example.domain.engine.CashFlowForecastResult
import com.example.domain.engine.DebtStrategyAndForecastEngine
import com.example.domain.engine.DebtStrategyComparisonResult
import com.example.domain.engine.PaymentRecommendation
import com.example.domain.model.Account
import com.example.domain.model.CardInstallment
import com.example.domain.model.CreditCard
import com.example.domain.model.Loan
import com.example.domain.model.LoanInstallment
import com.example.domain.model.RecurringRule
import com.example.domain.model.TransactionType
import com.example.domain.repository.AccountRepository
import com.example.domain.repository.DebtRepository
import com.example.ui.common.yearMonthToMonthLabel
import com.example.ui.common.toMoneyText
import com.example.ui.analysis.yearMonthFromEpochDay
import com.example.ui.common.todayEpochDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DebtAdvisorUiState(
    val isLoading: Boolean = true,
    val liquidCashKurus: Long = 0L,
    val extraBudgetText: String = "0",
    val extraBudgetKurus: Long = 0L,
    val forecastHorizonMonths: Int = 6,
    val accounts: List<Account> = emptyList(),
    val cards: List<CreditCard> = emptyList(),
    val loans: List<Loan> = emptyList(),
    val recurringRules: List<RecurringRule> = emptyList(),
    val strategyComparison: DebtStrategyComparisonResult? = null,
    val recommendations: List<PaymentRecommendation> = emptyList(),
    val cashForecast: CashFlowForecastResult? = null,
    val unifiedProjections: List<UnifiedMonthlyProjectionRow> = emptyList(),
    val crunchAlerts: List<MonthlyCashCrunchAlert> = emptyList(),
    val error: String? = null,
)


enum class CashCrunchSeverity {
    NORMAL,
    WARNING,
    CRITICAL,
}

data class MonthlyCashCrunchAlert(
    val yearMonth: String,
    val monthTitle: String,
    val severity: CashCrunchSeverity,
    val endingCashKurus: Long,
    val netDeltaKurus: Long,
    val message: String,
)
data class UnifiedMonthlyProjectionRow(
    val yearMonth: String,
    val incomeKurus: Long,
    val expenseKurus: Long,
    val debtPaymentKurus: Long,
    val netDeltaKurus: Long,
    val endingCashKurus: Long,
)


@OptIn(ExperimentalCoroutinesApi::class)
class DebtAdvisorViewModel(
    accountRepository: AccountRepository,
    private val debtRepository: DebtRepository,
    private val todayProvider: () -> Long = { todayEpochDay() },
) : ViewModel() {

    private val _extraBudgetText = MutableStateFlow("0")
    private val _forecastHorizon = MutableStateFlow(6)
    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    private val allLoanInstallmentsFlow: Flow<Map<Long, List<LoanInstallment>>> =
        debtRepository.observeActiveLoans().flatMapLatest { loans ->
            if (loans.isEmpty()) {
                flowOf(emptyMap())
            } else {
                combine(loans.map { loan ->
                    debtRepository.observeInstallmentsForLoan(loan.id).map { loan.id to it }
                }) { it.toMap() }
            }

        }

    private val allCardInstallmentsFlow: Flow<Map<Long, List<CardInstallment>>> =
        debtRepository.observeActiveCreditCards().flatMapLatest { cards ->
            if (cards.isEmpty()) {
                flowOf(emptyMap())
            } else {
                combine(cards.map { card ->
                    debtRepository.observeCardInstallments(card.id).map { card.id to it }
                }) { it.toMap() }
            }
        }

    private val baseDataFlow = combine(
        accountRepository.observeActiveAccounts(),
        debtRepository.observeActiveLoans(),
        debtRepository.observeActiveCreditCards(),
        debtRepository.observeActiveRecurringRules(),
    ) { accounts, loans, cards, rules ->
        BaseSnapshot(accounts, loans, cards, rules)
    }

    val uiState: StateFlow<DebtAdvisorUiState> = combine(
        baseDataFlow,
        allLoanInstallmentsFlow,
        allCardInstallmentsFlow,
        _extraBudgetText,
        _forecastHorizon,
    ) { base, loanInsts, cardInsts, extraText, horizon ->
        val today = todayProvider()
        val currentYm = yearMonthFromEpochDay(today)
        val liquidCash = base.accounts.sumOf { it.currentBalanceKurus }
        val parsedExtra = TryMoneyParser.parseToKurusOrNull(extraText.ifBlank { "0" }) ?: 0L
        val safeExtra = parsedExtra.coerceAtLeast(0L)

        val comparison = DebtStrategyAndForecastEngine.comparePayoffStrategies(
            cards = base.cards,
            loans = base.loans,
            monthlyExtraBudgetKurus = safeExtra,
            startYearMonth = currentYm,
        )
        val recommendations = DebtStrategyAndForecastEngine.generateRecommendations(
            liquidCashKurus = liquidCash,
            extraBudgetKurus = safeExtra,
            cards = base.cards,
            loans = base.loans,
            referenceEpochDay = today,
        )
        val forecast = DebtStrategyAndForecastEngine.forecastCashFlow(
            startingLiquidCashKurus = liquidCash,
            currentYearMonth = currentYm,
            horizonMonths = horizon,
            recurringRules = base.rules,
            loans = base.loans,
            loanInstallmentsByLoan = loanInsts,
            cards = base.cards,
            cardInstallmentsByCard = cardInsts,
        )

        val simulationDetails = comparison.avalancheSimulation?.monthlyDetails.orEmpty()
        var runningCashKurus = liquidCash

        val unifiedProjections = forecast.months.map { row ->
            val strategyPayments = simulationDetails
                .asSequence()
                .filter { it.yearMonth == row.yearMonth }
                .sumOf { it.totalPaymentKurus }
            // The strategy simulation already includes the modeled minimum/scheduled payments.
            // Use all per-debt rows for the month; never take only the first debt's row.
            val hasExplicitDebtPaymentRules = base.rules.any { rule ->
                !rule.isArchived && rule.isActive &&
                    (rule.type == TransactionType.CARD_PAYMENT || rule.type == TransactionType.LOAN_PAYMENT)
            }
            val canUseCompleteStrategyProjection =
                comparison.avalancheSimulation != null &&
                    comparison.excludedIncompleteDebts.isEmpty() &&
                    !hasExplicitDebtPaymentRules
            val effectiveDebtPayment = if (canUseCompleteStrategyProjection) {
                strategyPayments
            } else {
                Math.addExact(row.loanInstallmentOutflowKurus, row.recurringCardPaymentOutflowKurus)
            }

            val netDelta = row.recurringIncomeKurus - row.recurringCashExpenseKurus - effectiveDebtPayment
            runningCashKurus += netDelta

            UnifiedMonthlyProjectionRow(
                yearMonth = row.yearMonth,
                incomeKurus = row.recurringIncomeKurus,
                expenseKurus = row.recurringCashExpenseKurus,
                debtPaymentKurus = effectiveDebtPayment,
                netDeltaKurus = netDelta,
                endingCashKurus = runningCashKurus
            )
        }

        DebtAdvisorUiState(
            isLoading = false,
            liquidCashKurus = liquidCash,
            extraBudgetText = extraText,
            extraBudgetKurus = safeExtra,
            forecastHorizonMonths = horizon,
            accounts = base.accounts,
            cards = base.cards,
            loans = base.loans,
            recurringRules = base.rules,
            strategyComparison = comparison,
            recommendations = recommendations,
            cashForecast = forecast,
            unifiedProjections = unifiedProjections,
            crunchAlerts = forecast.months.mapNotNull { row ->
                val severity = when {
                    row.endingProjectedCashKurus < 0L -> CashCrunchSeverity.CRITICAL
                    row.netCashDeltaKurus < 0L -> CashCrunchSeverity.WARNING
                    else -> null
                }
                severity?.let {
                    MonthlyCashCrunchAlert(
                        yearMonth = row.yearMonth,
                        monthTitle = yearMonthToMonthLabel(row.yearMonth),
                        severity = it,
                        endingCashKurus = row.endingProjectedCashKurus,
                        netDeltaKurus = row.netCashDeltaKurus,
                        message = if (it == CashCrunchSeverity.CRITICAL) 
                            "Kritik nakit açığı: ${row.endingProjectedCashKurus.toMoneyText()}" 
                            else "Net nakit azalıyor: ${row.netCashDeltaKurus.toMoneyText()}, dönem sonu: ${row.endingProjectedCashKurus.toMoneyText()}"
                    )
                }
            } ?: emptyList(),
        )
    }.catch { e ->
        emit(DebtAdvisorUiState(isLoading = false, error = e.message ?: e::class.java.simpleName))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DebtAdvisorUiState())

    fun clearError() {
        _actionError.value = null
    }

    fun updateExtraBudget(rawText: String) {
        _extraBudgetText.value = rawText
        val parsed = TryMoneyParser.parseToKurusOrNull(rawText.ifBlank { "0" })
        _actionError.value = if (parsed == null || parsed < 0L) {
            "Ek aylık bütçe geçersiz. Örnek: 2.500"
        } else {
            null
        }
    }

    fun setForecastHorizon(months: Int) {
        if (months in listOf(3, 6, 12)) {
            _forecastHorizon.value = months
        }
    }

    fun createRecurringRule(
        title: String,
        type: TransactionType,
        category: String,
        amountText: String,
        dayOfMonthText: String,
        accountId: Long?,
        cardId: Long?,
        onSuccess: () -> Unit,
    ) {
        val amount = TryMoneyParser.parseToKurusOrNull(amountText)
        val day = dayOfMonthText.trim().toIntOrNull()
        val needsAccount = type == TransactionType.INCOME ||
            type == TransactionType.CASH_EXPENSE ||
            type == TransactionType.CARD_PAYMENT
        val needsCard = type == TransactionType.CARD_PURCHASE || type == TransactionType.CARD_PAYMENT

        _actionError.value = when {
            title.isBlank() -> "Başlık boş olamaz."
            amount == null || amount <= 0L -> "Tutar pozitif olmalı."
            day == null || day !in 1..31 -> "Ayın günü 1-31 arası olmalı."
            needsAccount && accountId == null -> "Hesap seçilmelidir."
            needsCard && cardId == null -> "Kart seçilmelidir."
            else -> null
        }
        if (_actionError.value != null || amount == null || day == null) return

        viewModelScope.launch {
            try {
                debtRepository.createRecurringRule(
                    title = title.trim(),
                    type = type,
                    category = category.trim().ifBlank { "Düzenli" },
                    amountKurus = amount,
                    dayOfMonth = day,
                    accountId = if (needsAccount) accountId else null,
                    cardId = if (needsCard) cardId else null,
                )
                _actionError.value = null
                onSuccess()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _actionError.value = t.message ?: "Düzenli kural eklenemedi."
            }
        }
    }

    private data class BaseSnapshot(
        val accounts: List<Account>,
        val loans: List<Loan>,
        val cards: List<CreditCard>,
        val rules: List<RecurringRule>,
    )
}

internal fun AnalysisScenarioMode.labelTr(): String = when (this) {
    AnalysisScenarioMode.STRICT_FACTUAL -> "KESİN VERİ (STRICT_FACTUAL)"
    AnalysisScenarioMode.HYPOTHETICAL_SCENARIO -> "VARSAYIMSAL SENARYO"
}
