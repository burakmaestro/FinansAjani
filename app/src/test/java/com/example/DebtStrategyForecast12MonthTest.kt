package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.rates.TaxParameters
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.domain.engine.AnalysisScenarioMode
import com.example.domain.engine.DebtStrategyAndForecastEngine
import com.example.domain.model.CreditCard
import com.example.domain.model.DataPrecision
import com.example.ui.common.epochDayFromCivil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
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
class DebtStrategyForecast12MonthTest {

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
    fun `12 month debt strategy projection verifies outcome invariants and financing costs`() {
        val testCard = CreditCard(
            id = 1L,
            syncId = "c_proj_1",
            bankName = "Projeksiyon Kartı",
            cardLimitKurus = 2_000_000L,
            openingDebtKurus = 1_000_000L, // 10.000 TL
            openingDebtDateEpochDay = nov2026Day,
            totalDebtKurus = 1_000_000L,
            availableLimitKurus = 1_000_000L,
            minPaymentRateBps = 2000, // %20
            contractualInterestRateBps = 425, // %4,25 aylık akdi faiz
            taxParameters = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 1500), // %15 KKDF, %15 BSMV
            createdAtMillis = 1L,
            updatedAtMillis = 1L,
        )

        val result = DebtStrategyAndForecastEngine.comparePayoffStrategies(
            cards = listOf(testCard),
            loans = emptyList(),
            monthlyExtraBudgetKurus = 50_000L, // 500 TL ekstra bütçe
        )

        assertEquals(AnalysisScenarioMode.HYPOTHETICAL_SCENARIO, result.scenarioMode)
        assertNotNull(result.avalancheSimulation)
        val sim = result.avalancheSimulation!!
        
        assertTrue(sim.monthsToPayoff > 0)
        assertTrue(sim.totalPaidKurus >= 1_000_000L)
        assertTrue(sim.totalFinancingCostKurus >= 0L)
    }


    @Test
    fun `monthly strategy details are debt-specific and use requested start month`() {
        fun card(id: Long, name: String, debt: Long) = CreditCard(
            id = id,
            syncId = "card-$id",
            bankName = name,
            cardLimitKurus = 500_000L,
            openingDebtKurus = debt,
            openingDebtDateEpochDay = nov2026Day,
            totalDebtKurus = debt,
            availableLimitKurus = 500_000L - debt,
            minPaymentRateBps = 1000,
            contractualInterestRateBps = 100,
            taxParameters = TaxParameters(kkdfRateBps = 0, bsmvRateBps = 0),
            createdAtMillis = 1L,
            updatedAtMillis = 1L,
        )

        val result = DebtStrategyAndForecastEngine.comparePayoffStrategies(
            cards = listOf(card(1L, "Küçük Kart", 100_000L), card(2L, "Büyük Kart", 200_000L)),
            loans = emptyList(),
            monthlyExtraBudgetKurus = 5_000L,
            startYearMonth = "2026-12",
        )
        val sim = result.avalancheSimulation!!
        val firstMonth = sim.monthlyDetails.filter { it.yearMonth == "2026-12" }

        assertEquals(2, firstMonth.size)
        val small = firstMonth.single { it.debtId == "card_1" }
        val large = firstMonth.single { it.debtId == "card_2" }
        assertEquals(1_000L, small.interestPaidKurus)
        assertEquals(2_000L, large.interestPaidKurus)
        assertEquals(14_800L, small.totalPaymentKurus)
        assertEquals(20_200L, large.totalPaymentKurus)
        assertEquals(4_700L, small.extraPaymentKurus)
        assertEquals(0L, large.extraPaymentKurus)
        assertEquals(13_800L, small.principalPaidKurus)
        assertEquals(18_200L, large.principalPaidKurus)
        assertEquals(86_200L, small.remainingBalanceKurus)
        assertEquals(181_800L, large.remainingBalanceKurus)
        assertEquals(35_000L, firstMonth.sumOf { it.totalPaymentKurus })
    }

    @Test
    fun `monthlyDetails verify 1st month calculation and structure`() {
        // 10.000 TL = 1.000.000 kuruş. 300 bps (%3) faiz = 30.000 kuruş (300 TL).
        val testCard = CreditCard(
            id = 1L, syncId = "c1", bankName = "Test", cardLimitKurus = 2_000_000L,
            openingDebtKurus = 1_000_000L, openingDebtDateEpochDay = nov2026Day,
            totalDebtKurus = 1_000_000L, availableLimitKurus = 1_000_000L,
            minPaymentRateBps = 1000, contractualInterestRateBps = 300,
            taxParameters = TaxParameters(kkdfRateBps = 1500, bsmvRateBps = 500),
            createdAtMillis = 1L, updatedAtMillis = 1L
        )
        val result = DebtStrategyAndForecastEngine.comparePayoffStrategies(listOf(testCard), emptyList(), 0L)
        val sim = result.avalancheSimulation!!
        
        val d1 = sim.monthlyDetails.first()
        assertEquals(1, d1.monthIndex)
        assertEquals("2026-11", d1.yearMonth)
        assertEquals(30000L, d1.interestPaidKurus) // 1M * %3 = 30k
        assertEquals(4500L, d1.kkdfPaidKurus)      // 30k * %15 = 4.5k
        assertEquals(1500L, d1.bsmvPaidKurus)      // 30k * %5 = 1.5k
        assertTrue(sim.monthlyDetails.size == sim.monthsToPayoff)
        assertTrue(sim.monthlyDetails.last().remainingBalanceKurus == 0L)
    }

}

