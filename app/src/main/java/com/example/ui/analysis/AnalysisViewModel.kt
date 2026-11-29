package com.example.ui.analysis

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.rates.RateConversionMath
import com.example.domain.engine.CashFlowEngine
import com.example.domain.engine.CashFlowSummary
import com.example.domain.engine.MonthlyCashFlowBucket
import com.example.domain.model.CardInstallment
import com.example.domain.model.CreditCard
import com.example.domain.model.DataPrecision
import com.example.domain.model.InstallmentStatus
import com.example.domain.model.Loan
import com.example.domain.model.LoanInstallment
import com.example.domain.model.Transaction
import com.example.domain.model.TransactionType
import com.example.domain.repository.AccountRepository
import com.example.domain.repository.DebtRepository
import com.example.domain.repository.TransactionRepository
import com.example.ui.common.epochDayFromCivil
import com.example.ui.common.todayEpochDay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

enum class AnalysisPeriodMode {
    CURRENT_MONTH,
    ALL_TIME,
    SELECTED_MONTH,
}

data class CategorySpendItem(
    val category: String,
    val totalKurus: Long,
    val cashKurus: Long,
    val cardKurus: Long,
    val shareBps: Int,
)

data class ProjectedMonthlyObligation(
    val yearMonth: String,
    val loanInstallmentsKurus: Long,
    val cardInstallmentsKurus: Long,
    val totalObligationKurus: Long,
    val loanInstallmentCount: Int,
    val cardInstallmentCount: Int,
)

data class AnalysisUiState(
    val isLoading: Boolean = true,
    val periodMode: AnalysisPeriodMode = AnalysisPeriodMode.CURRENT_MONTH,
    val currentYearMonth: String = "",
    val selectedYearMonth: String? = null,
    val availableMonths: List<String> = emptyList(),
    val summary: CashFlowSummary? = null,
    val monthlyBuckets: List<MonthlyCashFlowBucket> = emptyList(),
    val categoryBreakdown: List<CategorySpendItem> = emptyList(),
    val projectionHorizonMonths: Int = 6,
    val projections: List<ProjectedMonthlyObligation> = emptyList(),
    val totalProjectedObligationKurus: Long = 0L,
    val liquidCashBalanceKurus: Long = 0L,
    val activeCardDebtKurus: Long = 0L,
    val hasLoansWithoutInstallmentSchedule: Boolean = false,
    val error: String? = null,
)

internal fun yearMonthFromEpochDay(epochDay: Long): String {
    val civil = RateConversionMath.civilFromEpochDay(epochDay)
    return String.format(Locale.US, "%04d-%02d", civil.year, civil.month)
}

internal fun parseYearMonthOrNull(yearMonth: String): Pair<Int, Int>? {
    val parts = yearMonth.trim().split('-')
    if (parts.size != 2) return null
    val year = parts[0].toIntOrNull() ?: return null
    val month = parts[1].toIntOrNull() ?: return null
    if (month !in 1..12 || year < 1970) return null
    return year to month
}

internal fun addMonthsToYearMonth(yearMonth: String, offsetMonths: Int): String? {
    val (y0, m0) = parseYearMonthOrNull(yearMonth) ?: return null
    val totalMonths = (y0 * 12) + (m0 - 1) + offsetMonths
    if (totalMonths < 0) return null
    val y = totalMonths / 12
    val m = (totalMonths % 12) + 1
    return String.format(Locale.US, "%04d-%02d", y, m)
}

internal fun computeShareBps(partKurus: Long, totalKurus: Long): Int {
    if (totalKurus <= 0L || partKurus <= 0L) return 0
    return BigDecimal.valueOf(partKurus)
        .multiply(BigDecimal(10_000))
        .divide(BigDecimal.valueOf(totalKurus), 0, RoundingMode.HALF_UP)
        .toInt()
        .coerceIn(0, 10_000)
}

internal fun formatBpsAsPercent(bps: Int): String {
    val bd = BigDecimal.valueOf(bps.toLong()).divide(BigDecimal(100), 1, RoundingMode.HALF_UP)
    return "%${bd.toPlainString().replace('.', ',')}"
}

@OptIn(ExperimentalCoroutinesApi::class)
class AnalysisViewModel(
    accountRepository: AccountRepository,
    private val debtRepository: DebtRepository,
    transactionRepository: TransactionRepository,
    private val todayProvider: () -> Long = { todayEpochDay() },
) : ViewModel() {

    private val _periodMode = MutableStateFlow(AnalysisPeriodMode.CURRENT_MONTH)
    private val _selectedYearMonth = MutableStateFlow<String?>(null)
    private val _horizonMonths = MutableStateFlow(6)

    private val allLoanInstallmentsFlow: Flow<Map<Long, List<LoanInstallment>>> =
        debtRepository.observeActiveLoans().flatMapLatest { loans ->
            if (loans.isEmpty()) {
                flowOf(emptyMap())
            } else {
                val perLoanFlows = loans.map { loan ->
                    debtRepository.observeInstallmentsForLoan(loan.id).map { list -> loan.id to list }
                }
                combine(perLoanFlows) { pairs -> pairs.toMap() }
            }
        }

    private val allCardInstallmentsFlow: Flow<Map<Long, List<CardInstallment>>> =
        debtRepository.observeActiveCreditCards().flatMapLatest { cards ->
            if (cards.isEmpty()) {
                flowOf(emptyMap())
            } else {
                val perCardFlows = cards.map { card ->
                    debtRepository.observeCardInstallments(card.id).map { list -> card.id to list }
                }
                combine(perCardFlows) { pairs -> pairs.toMap() }
            }
        }

    private val inputsFlow = combine(
        _periodMode,
        _selectedYearMonth,
        _horizonMonths,
    ) { mode, selectedYm, horizon ->
        Triple(mode, selectedYm, horizon)
    }

    private val portfolioFlow = combine(
        accountRepository.observeActiveAccounts(),
        debtRepository.observeActiveLoans(),
        debtRepository.observeActiveCreditCards(),
        transactionRepository.observeActiveTransactions(),
    ) { accounts, loans, cards, transactions ->
        PortfolioSnapshot(accounts.sumOf { it.currentBalanceKurus }, loans, cards, transactions)
    }

    val uiState: StateFlow<AnalysisUiState> = combine(
        portfolioFlow,
        allLoanInstallmentsFlow,
        allCardInstallmentsFlow,
        inputsFlow,
    ) { portfolio, loanInstallmentsByLoan, cardInstallmentsByCard, (mode, selectedYm, horizon) ->
        val today = todayProvider()
        val currentYm = yearMonthFromEpochDay(today)
        val monthlyBuckets = CashFlowEngine.summarizeByMonth(portfolio.transactions)
        val availableMonths = monthlyBuckets.map { it.yearMonth }.sortedDescending()

        val effectiveSelectedYm = selectedYm?.takeIf { it in availableMonths } ?: availableMonths.firstOrNull()
        val (startDay, endDay) = when (mode) {
            AnalysisPeriodMode.CURRENT_MONTH -> monthBoundsEpochDay(currentYm)
            AnalysisPeriodMode.ALL_TIME -> null to null
            AnalysisPeriodMode.SELECTED_MONTH -> {
                val ym = effectiveSelectedYm ?: currentYm
                monthBoundsEpochDay(ym)
            }
        }

        val summary = CashFlowEngine.summarize(
            transactions = portfolio.transactions,
            startEpochDay = startDay,
            endEpochDayInclusive = endDay,
        )

        val categoryBreakdown = buildCategoryBreakdown(
            transactions = portfolio.transactions,
            startEpochDay = startDay,
            endEpochDayInclusive = endDay,
        )

        val projections = buildProjections(
            currentYearMonth = currentYm,
            horizonMonths = horizon,
            loans = portfolio.loans,
            loanInstallmentsByLoan = loanInstallmentsByLoan,
            cardInstallmentsByCard = cardInstallmentsByCard,
        )

        val hasMissingSchedules = portfolio.loans.any { loan ->
            loan.remainingMonths > 0 &&
                loanInstallmentsByLoan[loan.id].orEmpty().none { !it.isArchived && it.status == InstallmentStatus.PLANNED }
        }

        AnalysisUiState(
            isLoading = false,
            periodMode = mode,
            currentYearMonth = currentYm,
            selectedYearMonth = effectiveSelectedYm,
            availableMonths = availableMonths,
            summary = summary,
            monthlyBuckets = monthlyBuckets.sortedByDescending { it.yearMonth },
            categoryBreakdown = categoryBreakdown,
            projectionHorizonMonths = horizon,
            projections = projections,
            totalProjectedObligationKurus = projections.sumOf { it.totalObligationKurus },
            liquidCashBalanceKurus = portfolio.liquidBalanceKurus,
            activeCardDebtKurus = portfolio.cards.sumOf { it.totalDebtKurus },
            hasLoansWithoutInstallmentSchedule = hasMissingSchedules,
        )
    }.catch { e ->
        emit(AnalysisUiState(isLoading = false, error = e.message ?: e::class.java.simpleName))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AnalysisUiState())

    fun selectPeriodMode(mode: AnalysisPeriodMode) {
        _periodMode.value = mode
    }

    fun selectMonth(yearMonth: String) {
        _selectedYearMonth.value = yearMonth
        _periodMode.value = AnalysisPeriodMode.SELECTED_MONTH
    }

    fun setProjectionHorizon(months: Int) {
        if (months in listOf(3, 6, 12)) {
            _horizonMonths.value = months
        }
    }

    private fun monthBoundsEpochDay(yearMonth: String): Pair<Long?, Long?> {
        val parsed = parseYearMonthOrNull(yearMonth) ?: return null to null
        val (year, month) = parsed
        val start = epochDayFromCivil(year, month, 1)
        val end = start + RateConversionMath.daysInMonth(year, month) - 1L
        return start to end
    }

    private fun buildCategoryBreakdown(
        transactions: List<Transaction>,
        startEpochDay: Long?,
        endEpochDayInclusive: Long?,
    ): List<CategorySpendItem> {
        val spendingTxs = transactions.filter { tx ->
            !tx.isArchived &&
                (tx.type == TransactionType.CASH_EXPENSE || tx.type == TransactionType.CARD_PURCHASE) &&
                (startEpochDay == null || tx.effectiveDateEpochDay >= startEpochDay) &&
                (endEpochDayInclusive == null || tx.effectiveDateEpochDay <= endEpochDayInclusive)
        }
        if (spendingTxs.isEmpty()) return emptyList()

        val grandTotal = spendingTxs.sumOf { it.amountKurus }
        return spendingTxs
            .groupBy { it.category.ifBlank { "Genel" } }
            .map { (cat, list) ->
                val cash = list.filter { it.type == TransactionType.CASH_EXPENSE }.sumOf { it.amountKurus }
                val card = list.filter { it.type == TransactionType.CARD_PURCHASE }.sumOf { it.amountKurus }
                val total = Math.addExact(cash, card)
                CategorySpendItem(
                    category = cat,
                    totalKurus = total,
                    cashKurus = cash,
                    cardKurus = card,
                    shareBps = computeShareBps(total, grandTotal),
                )
            }
            .sortedByDescending { it.totalKurus }
    }

    private fun buildProjections(
        currentYearMonth: String,
        horizonMonths: Int,
        loans: List<Loan>,
        loanInstallmentsByLoan: Map<Long, List<LoanInstallment>>,
        cardInstallmentsByCard: Map<Long, List<CardInstallment>>,
    ): List<ProjectedMonthlyObligation> {
        val activeLoanIds = loans.map { it.id }.toSet()
        val plannedLoanInstallments = loanInstallmentsByLoan
            .filterKeys { it in activeLoanIds }
            .values
            .flatten()
            .filter { !it.isArchived && it.status == InstallmentStatus.PLANNED }

        val cardInstallmentsByMonth = mutableMapOf<String, MutableList<Long>>()
        for (installment in cardInstallmentsByCard.values.flatten()) {
            if (installment.isArchived || installment.remainingInstallments <= 0) continue
            val paidCount = (installment.totalInstallments - installment.remainingInstallments).coerceAtLeast(0)
            for (offset in 0 until installment.remainingInstallments) {
                val ym = addMonthsToYearMonth(installment.startYearMonth, paidCount + offset) ?: continue
                cardInstallmentsByMonth.getOrPut(ym) { mutableListOf() }.add(installment.monthlyAmountKurus)
            }
        }

        return (0 until horizonMonths).mapNotNull { offset ->
            val ym = addMonthsToYearMonth(currentYearMonth, offset) ?: return@mapNotNull null
            val loanRows = plannedLoanInstallments.filter { it.yearMonth == ym }
            val cardAmounts = cardInstallmentsByMonth[ym].orEmpty()
            val loanSum = loanRows.sumOf { it.installmentAmountKurus }
            val cardSum = cardAmounts.sumOf { it }
            ProjectedMonthlyObligation(
                yearMonth = ym,
                loanInstallmentsKurus = loanSum,
                cardInstallmentsKurus = cardSum,
                totalObligationKurus = Math.addExact(loanSum, cardSum),
                loanInstallmentCount = loanRows.size,
                cardInstallmentCount = cardAmounts.size,
            )
        }
    }

    private data class PortfolioSnapshot(
        val liquidBalanceKurus: Long,
        val loans: List<Loan>,
        val cards: List<CreditCard>,
        val transactions: List<Transaction>,
    )
}

internal fun DataPrecision.labelTr(): String = when (this) {
    DataPrecision.VERIFIED_EXACT -> "Doğrulanmış (Kesin)"
    DataPrecision.ESTIMATED -> "Tahmini"
    DataPrecision.NONE -> "Doğrulanmamış"
}
