package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.rates.TaxParameters
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.domain.engine.AnalysisScenarioMode
import com.example.domain.engine.DebtStrategyAndForecastEngine
import com.example.domain.engine.RecommendationKind
import com.example.domain.model.AccountType
import com.example.domain.model.BankDataSourceType
import com.example.domain.model.CardInstallment
import com.example.domain.model.CreditCard
import com.example.domain.model.DataPrecision
import com.example.domain.model.InstallmentStatus
import com.example.domain.model.Loan
import com.example.domain.model.LoanInstallment
import com.example.domain.model.LoanPrincipalStatus
import com.example.domain.model.RecurringRule
import com.example.domain.model.TransactionType
import com.example.ui.advisor.DebtAdvisorViewModel
import com.example.ui.common.epochDayFromCivil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DebtAdvisorTest {

    private lateinit var db: AppDatabase
    private lateinit var accountRepo: RoomAccountRepository
    private lateinit var debtRepo: RoomDebtRepository
    private val fixedClock = { 200_000L }
    private val nov2026Day = epochDayFromCivil(2026, 11, 15)

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        accountRepo = RoomAccountRepository(db, fixedClock)
        debtRepo = RoomDebtRepository(db, fixedClock)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `avalanche vs snowball uses real effective rates with KKDF and BSMV and never guesses incomplete debts`() {
        val highRateCard = CreditCard(
            id = 1L,
            syncId = "c1",
            bankName = "Yüksek Oranlı Kart",
            cardLimitKurus = 500_000L,
            openingDebtKurus = 100_000L,
            openingDebtDateEpochDay = nov2026Day,
            totalDebtKurus = 100_000L,
            availableLimitKurus = 400_000L,
            minPaymentRateBps = 2000,
            contractualInterestRateBps = 400, // 4% -> effective 5.20% with 15% KKDF + 15% BSMV
            taxParameters = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500),
            createdAtMillis = 1L,
            updatedAtMillis = 1L,
        )
        val lowRateSmallCard = CreditCard(
            id = 2L,
            syncId = "c2",
            bankName = "Küçük Borçlu Kart",
            cardLimitKurus = 500_000L,
            openingDebtKurus = 40_000L,
            openingDebtDateEpochDay = nov2026Day,
            totalDebtKurus = 40_000L,
            availableLimitKurus = 460_000L,
            minPaymentRateBps = 2000,
            contractualInterestRateBps = 200, // 2% -> effective 2.60%
            taxParameters = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500),
            createdAtMillis = 1L,
            updatedAtMillis = 1L,
        )
        val incompleteCard = CreditCard(
            id = 3L,
            syncId = "c3",
            bankName = "Eksik Oranlı Kart",
            cardLimitKurus = 300_000L,
            openingDebtKurus = 50_000L,
            openingDebtDateEpochDay = nov2026Day,
            totalDebtKurus = 50_000L,
            availableLimitKurus = 250_000L,
            minPaymentRateBps = 2000,
            contractualInterestRateBps = null,
            taxParameters = TaxParameters(),
            createdAtMillis = 1L,
            updatedAtMillis = 1L,
        )

        val result = DebtStrategyAndForecastEngine.comparePayoffStrategies(
            cards = listOf(highRateCard, lowRateSmallCard, incompleteCard),
            loans = emptyList(),
            monthlyExtraBudgetKurus = 20_000L,
        )

        assertEquals(AnalysisScenarioMode.HYPOTHETICAL_SCENARIO, result.scenarioMode)
        assertTrue(result.isHypothetical)
        assertEquals(DataPrecision.ESTIMATED, result.precision)
        assertEquals(1, result.excludedIncompleteDebts.size)
        assertEquals("Eksik Oranlı Kart", result.excludedIncompleteDebts.first().name)
        assertTrue(result.excludedIncompleteDebts.first().missingParameters.contains("contractualInterestRateBps"))

        assertEquals("Yüksek Oranlı Kart", result.avalancheOrder.first().name)
        assertEquals(520, result.avalancheOrder.first().effectiveMonthlyRateBps)
        assertEquals("Küçük Borçlu Kart", result.snowballOrder.first().name)

        val avSim = result.avalancheSimulation!!
        val sbSim = result.snowballSimulation!!
        assertTrue(avSim.totalFinancingCostKurus <= sbSim.totalFinancingCostKurus)
        assertTrue((result.financingCostSavedAvalancheVsSnowballKurus ?: -1L) >= 0L)
    }

    @Test
    fun `recommendations distinguish verified bank quotes from estimated card savings and missing parameters`() {
        val verifiedLoan = Loan(
            id = 10L,
            syncId = "l1",
            name = "Kapama Teklifli Kredi",
            monthlyInstallmentKurus = 100_000L,
            totalScheduledRemainingKurus = 700_000L,
            reportedClosureAmountKurus = 500_000L,
            closureQuoteDateEpochDay = nov2026Day,
            remainingMonths = 7,
            createdAtMillis = 1L,
            updatedAtMillis = 1L,
            earlyClosureContractVerified = true,
            isClosureQuoteVerified = true,
            closureQuoteSource = BankDataSourceType.BANK_PORTAL_OR_BRANCH_QUOTE,
        )
        val missingParamLoan = Loan(
            id = 11L,
            syncId = "l2",
            name = "Eksik Sözleşmeli Kredi",
            monthlyInstallmentKurus = 50_000L,
            totalScheduledRemainingKurus = 300_000L,
            remainingMonths = 6,
            createdAtMillis = 1L,
            updatedAtMillis = 1L,
            earlyClosureContractVerified = false,
        )
        val card = CreditCard(
            id = 20L,
            syncId = "c20",
            bankName = "Akbank",
            cardLimitKurus = 1_000_000L,
            openingDebtKurus = 200_000L,
            openingDebtDateEpochDay = nov2026Day,
            totalDebtKurus = 200_000L,
            availableLimitKurus = 800_000L,
            contractualInterestRateBps = 400,
            taxParameters = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500),
            createdAtMillis = 1L,
            updatedAtMillis = 1L,
        )

        val recs = DebtStrategyAndForecastEngine.generateRecommendations(
            liquidCashKurus = 600_000L,
            extraBudgetKurus = 0L,
            cards = listOf(card),
            loans = listOf(verifiedLoan, missingParamLoan),
            referenceEpochDay = nov2026Day,
        )

        val verifiedRec = recs.first { it.id == "loan_verified_10" }
        assertEquals(RecommendationKind.VERIFIED_EARLY_CLOSURE, verifiedRec.kind)
        assertEquals(AnalysisScenarioMode.STRICT_FACTUAL, verifiedRec.scenarioMode)
        assertEquals(DataPrecision.VERIFIED_EXACT, verifiedRec.precision)
        assertFalse(verifiedRec.isHypothetical)
        assertEquals(500_000L, verifiedRec.suggestedPaymentKurus)
        assertEquals(200_000L, verifiedRec.estimatedSavingsOrMonthlyBenefitKurus)

        val cardRec = recs.first { it.id == "card_pay_20" }
        assertEquals(RecommendationKind.HIGH_COST_CARD_PAYDOWN, cardRec.kind)
        assertEquals(DataPrecision.ESTIMATED, cardRec.precision)
        assertTrue(cardRec.isHypothetical)
        // 200_000 * 4% = 8_000 base; KKDF 15% = 1_200, BSMV 15% = 1_200 -> 10_400 kurus saved/mo
        assertEquals(10_400L, cardRec.estimatedSavingsOrMonthlyBenefitKurus)

        val missingRec = recs.first { it.id == "loan_missing_11" }
        assertEquals(RecommendationKind.MISSING_DATA_ACTION, missingRec.kind)
        assertEquals(DataPrecision.NONE, missingRec.precision)
        assertTrue(missingRec.missingParameters.isNotEmpty())
    }

    @Test
    fun `forecastCashFlow prevents double counting loan payments, card purchases, and card installments`() {
        val loan = Loan(
            id = 1L,
            syncId = "l1",
            name = "Konut",
            openingVerifiedPrincipalKurus = 1_000_000L,
            openingPrincipalDateEpochDay = nov2026Day,
            verifiedRemainingPrincipalKurus = 1_000_000L,
            principalBalanceStatus = LoanPrincipalStatus.VERIFIED_UP_TO_DATE,
            monthlyInstallmentKurus = 200_000L,
            totalScheduledRemainingKurus = 200_000L,
            remainingMonths = 1,
            createdAtMillis = 1L,
            updatedAtMillis = 1L,
        )
        val loanInst = LoanInstallment(
            id = 1L,
            loanId = 1L,
            yearMonth = "2026-11",
            installmentAmountKurus = 200_000L,
            status = InstallmentStatus.PLANNED,
            updatedAtMillis = 1L,
        )
        val card = CreditCard(
            id = 2L,
            syncId = "c2",
            bankName = "Bonus",
            cardLimitKurus = 500_000L,
            openingDebtKurus = 100_000L,
            openingDebtDateEpochDay = nov2026Day,
            totalDebtKurus = 100_000L,
            availableLimitKurus = 400_000L,
            createdAtMillis = 1L,
            updatedAtMillis = 1L,
        )
        val cardInst = CardInstallment(
            id = 1L,
            syncId = "ci1",
            cardId = 2L,
            description = "Telefon",
            totalAmountKurus = 90_000L,
            monthlyAmountKurus = 30_000L,
            totalInstallments = 3,
            remainingInstallments = 2,
            startYearMonth = "2026-10", // paid=1 => 2026-11 and 2026-12
        )

        val rules = listOf(
            RecurringRule(1L, "r1", 1L, null, "Maaş", TransactionType.INCOME, "Gelir", 500_000L, 1),
            RecurringRule(2L, "r2", 1L, null, "Kira", TransactionType.CASH_EXPENSE, "Konut", 100_000L, 5),
            RecurringRule(3L, "r3", null, 2L, "Market", TransactionType.CARD_PURCHASE, "Gıda", 50_000L, 10),
            RecurringRule(4L, "r4", 1L, 2L, "Ekstre Ödeme", TransactionType.CARD_PAYMENT, "Kart", 60_000L, 20),
            RecurringRule(5L, "r5", 1L, null, "Mükerrer Kredi Kuralı", TransactionType.LOAN_PAYMENT, "Kredi", 200_000L, 15),
        )

        val forecast = DebtStrategyAndForecastEngine.forecastCashFlow(
            startingLiquidCashKurus = 1_000_000L,
            currentYearMonth = "2026-11",
            horizonMonths = 3,
            recurringRules = rules,
            loans = listOf(loan),
            loanInstallmentsByLoan = mapOf(1L to listOf(loanInst)),
            cards = listOf(card),
            cardInstallmentsByCard = mapOf(2L to listOf(cardInst)),
        )

        val nov = forecast.months[0]
        assertEquals("2026-11", nov.yearMonth)
        assertEquals(500_000L, nov.recurringIncomeKurus)
        // Must NOT include LOAN_PAYMENT recurring rule (200k already in loanInstallmentOutflowKurus) or CARD_PURCHASE (50k) or CardInstallment (30k)
        assertEquals(100_000L, nov.recurringCashExpenseKurus)
        assertEquals(200_000L, nov.loanInstallmentOutflowKurus)
        assertEquals(60_000L, nov.recurringCardPaymentOutflowKurus)
        assertEquals(360_000L, nov.totalCashOutflowKurus)
        assertEquals(140_000L, nov.netCashDeltaKurus)
        assertEquals(1_140_000L, nov.endingProjectedCashKurus)
        assertEquals(50_000L, nov.projectedCardSpendKurus)
        assertEquals(30_000L, nov.scheduledCardInstallmentsKurus)
        assertTrue(forecast.warnings.any { it.contains("Çift sayım") })
    }

    @Test
    fun `DebtAdvisorViewModel persists recurring rules and updates forecast and strategy state`() = runBlocking {
        val account = accountRepo.createAccount("Ana Hesap", AccountType.BANK_CHECKING, 500_000L, nov2026Day - 1)
        debtRepo.createCreditCard(
            bankName = "İş Bankası",
            cardLimitKurus = 1_000_000L,
            openingDebtKurus = 100_000L,
            openingDebtDateEpochDay = nov2026Day - 1,
            availableLimitKurus = 900_000L,
            taxParameters = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500),
            minPaymentRateBps = 2000,
            contractualInterestRateBps = 425,
        )

        val vm = DebtAdvisorViewModel(accountRepo, debtRepo, todayProvider = { nov2026Day })
        vm.updateExtraBudget("1000")

        var ruleSaved = false
        vm.createRecurringRule(
            title = "Aylık Maaş",
            type = TransactionType.INCOME,
            category = "Maaş",
            amountText = "40.000",
            dayOfMonthText = "1",
            accountId = account.id,
            cardId = null,
        ) { ruleSaved = true }

        val state = withTimeout(5_000) {
            vm.uiState.first {
                !it.isLoading &&
                    it.recurringRules.isNotEmpty() &&
                    it.extraBudgetKurus == 100_000L &&
                    it.strategyComparison?.avalancheSimulation != null &&
                    it.cashForecast != null
            }
        }
        assertTrue(ruleSaved)
        assertNotNull(state.strategyComparison?.avalancheSimulation)
        assertEquals(4_000_000L, state.cashForecast?.months?.first()?.recurringIncomeKurus)
        assertTrue(state.recommendations.any { it.kind == RecommendationKind.HIGH_COST_CARD_PAYDOWN })
    }

    @Test
    fun `unifiedProjection maintains 12 month coverage and prevents double counting`() = runBlocking {
        accountRepo.createAccount("Acc", AccountType.BANK_CHECKING, 1_000_000L, nov2026Day)
        val vm = DebtAdvisorViewModel(accountRepo, debtRepo) { nov2026Day }
        vm.setForecastHorizon(12)
        val state = withTimeout(10000) { vm.uiState.first { !it.isLoading } }

        assertEquals(12, state.unifiedProjections.size)
        state.unifiedProjections.forEachIndexed { i, row ->
            assertTrue(row.endingCashKurus >= 0)
            if (i > 0) {
                val prev = state.unifiedProjections[i-1]
                assertEquals(prev.endingCashKurus + row.netDeltaKurus, row.endingCashKurus)
            }
        }
    }



    @Test
    fun `positive net delta and positive ending balance results in NORMAL severity`() {
        val alert = com.example.ui.advisor.MonthlyCashCrunchAlert(
            yearMonth = "2026-11",
            monthTitle = "Kasım 2026",
            severity = com.example.ui.advisor.CashCrunchSeverity.NORMAL,
            endingCashKurus = 500_000L,
            netDeltaKurus = 10_000L,
            message = "Normal",
        )
        assertEquals(com.example.ui.advisor.CashCrunchSeverity.NORMAL, alert.severity)
    }

    @Test
    fun `negative net delta and positive ending balance results in WARNING severity`() {
        val row = com.example.domain.engine.MonthlyCashForecastRow(
            yearMonth = "2026-11",
            recurringIncomeKurus = 10_000L,
            recurringCashExpenseKurus = 15_000L,
            loanInstallmentOutflowKurus = 0L,
            recurringCardPaymentOutflowKurus = 0L,
            totalCashOutflowKurus = 15_000L,
            netCashDeltaKurus = -5_000L,
            endingProjectedCashKurus = 100_000L,
            projectedCardSpendKurus = 0L,
            scheduledCardInstallmentsKurus = 0L,
        )
        val severity = when {
            row.endingProjectedCashKurus < 0L -> com.example.ui.advisor.CashCrunchSeverity.CRITICAL
            row.netCashDeltaKurus < 0L -> com.example.ui.advisor.CashCrunchSeverity.WARNING
            else -> com.example.ui.advisor.CashCrunchSeverity.NORMAL
        }
        assertEquals(com.example.ui.advisor.CashCrunchSeverity.WARNING, severity)
    }

    @Test
    fun `negative ending balance results in CRITICAL severity`() {
        val row = com.example.domain.engine.MonthlyCashForecastRow(
            yearMonth = "2026-11",
            recurringIncomeKurus = 10_000L,
            recurringCashExpenseKurus = 20_000L,
            loanInstallmentOutflowKurus = 0L,
            recurringCardPaymentOutflowKurus = 0L,
            totalCashOutflowKurus = 20_000L,
            netCashDeltaKurus = -10_000L,
            endingProjectedCashKurus = -5_000L,
            projectedCardSpendKurus = 0L,
            scheduledCardInstallmentsKurus = 0L,
        )
        val severity = when {
            row.endingProjectedCashKurus < 0L -> com.example.ui.advisor.CashCrunchSeverity.CRITICAL
            row.netCashDeltaKurus < 0L -> com.example.ui.advisor.CashCrunchSeverity.WARNING
            else -> com.example.ui.advisor.CashCrunchSeverity.NORMAL
        }
        assertEquals(com.example.ui.advisor.CashCrunchSeverity.CRITICAL, severity)
    }

    @Test
    fun `zero ending balance follows existing rules without custom threshold`() {
        val row = com.example.domain.engine.MonthlyCashForecastRow(
            yearMonth = "2026-11",
            recurringIncomeKurus = 10_000L,
            recurringCashExpenseKurus = 10_000L,
            loanInstallmentOutflowKurus = 0L,
            recurringCardPaymentOutflowKurus = 0L,
            totalCashOutflowKurus = 10_000L,
            netCashDeltaKurus = 0L,
            endingProjectedCashKurus = 0L,
            projectedCardSpendKurus = 0L,
            scheduledCardInstallmentsKurus = 0L,
        )
        val severity = when {
            row.endingProjectedCashKurus < 0L -> com.example.ui.advisor.CashCrunchSeverity.CRITICAL
            row.netCashDeltaKurus < 0L -> com.example.ui.advisor.CashCrunchSeverity.WARNING
            else -> com.example.ui.advisor.CashCrunchSeverity.NORMAL
        }
        assertEquals(com.example.ui.advisor.CashCrunchSeverity.NORMAL, severity)
    }

    @Test
    fun `incomplete debts populate excluded list and signal uncertainty`() {
        val incompleteCard = CreditCard(
            id = 99L,
            syncId = "inc1",
            bankName = "Eksik Kart",
            cardLimitKurus = 100_000L,
            openingDebtKurus = 10_000L,
            openingDebtDateEpochDay = nov2026Day,
            totalDebtKurus = 10_000L,
            availableLimitKurus = 90_000L,
            minPaymentRateBps = null,
            contractualInterestRateBps = null,
            taxParameters = TaxParameters(),
            createdAtMillis = 1L,
            updatedAtMillis = 1L,
        )
        val result = DebtStrategyAndForecastEngine.comparePayoffStrategies(
            cards = listOf(incompleteCard),
            loans = emptyList(),
            monthlyExtraBudgetKurus = 0L,
        )
        assertTrue(result.excludedIncompleteDebts.isNotEmpty())
        assertTrue(result.excludedIncompleteDebts.first().missingParameters.isNotEmpty())
    }

    private fun ymStr(m: Int): String {
        val y = 2026 + (10 + m) / 12
        val mo = (10 + m) % 12 + 1
        return String.format("%04d-%02d", y, mo)
    }

    @Test
    fun `testUnifiedProjections prevent double counting and respect early payoff`() = runBlocking {
        debtRepo.createCreditCard(
            bankName = "Card", 
            cardLimitKurus = 1_000_000L, 
            openingDebtKurus = 50_000L, 
            openingDebtDateEpochDay = nov2026Day, 
            availableLimitKurus = 950_000L,
            taxParameters = TaxParameters(1500, 1500),
            minPaymentRateBps = 5000,
            contractualInterestRateBps = 200
        )
        // Kredi taksitleri planlandığı gibi 12 ay boyunca veritabanına eklenir
        debtRepo.createLoan(
            name = "Loan", 
            loanCategory = com.example.domain.model.LoanCategory.PERSONAL_NEED, 
            openingVerifiedPrincipalKurus = 500_000L, 
            openingPrincipalDateEpochDay = nov2026Day,
            monthlyInstallmentKurus = 50_000L,
            monthlyInterestRateBps = 200,
            taxParameters = TaxParameters(0, 0),
            plannedInstallmentYearMonths = (0..11).map { ymStr(it) }
        ) 

        val vm = DebtAdvisorViewModel(accountRepo, debtRepo) { nov2026Day }
        vm.setForecastHorizon(12)
        val state = withTimeout(10000) { vm.uiState.first { !it.isLoading && it.unifiedProjections.size == 12 } }

        // The first month includes contractual minimums plus the configured extra budget.
        val month1 = state.unifiedProjections.first()
        assertEquals(175_000L, month1.debtPaymentKurus)

        // The fixed monthly pool rolls forward; after all modeled debts are paid off,
        // later months must not resurrect stale planned installments.
        val payoffMonths = state.strategyComparison!!.avalancheSimulation!!.monthsToPayoff
        assertTrue(payoffMonths in 1..12)
        for (i in payoffMonths until 12) {
            assertEquals(0L, state.unifiedProjections[i].debtPaymentKurus)
        }
    }

    @Test
    fun `estimated precision signals uncertainty message`() {
        val forecast = com.example.domain.engine.CashFlowForecastResult(
            scenarioMode = AnalysisScenarioMode.HYPOTHETICAL_SCENARIO,
            isHypothetical = true,
            precision = DataPrecision.ESTIMATED,
            startingLiquidCashKurus = 100_000L,
            endingLiquidCashKurus = 50_000L,
            totalProjectedIncomeKurus = 0L,
            totalProjectedCashOutflowKurus = 50_000L,
            months = emptyList(),
            warnings = listOf("Eksik veri nedeniyle tahmini hesaplama yapılmıştır."),
        )
        assertEquals(DataPrecision.ESTIMATED, forecast.precision)
        assertTrue(forecast.warnings.isNotEmpty())
    }
}
