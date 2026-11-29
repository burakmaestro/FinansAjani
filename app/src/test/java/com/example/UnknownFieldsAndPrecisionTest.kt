package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.result.InvalidInstallmentBreakdownException
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomSpreadsheetImportRepository
import com.example.domain.model.DataPrecision
import com.example.domain.model.EstimatedPaymentBreakdown
import com.example.domain.model.ExactPaymentBreakdown
import com.example.domain.model.ImportConfirmationReceipt
import com.example.domain.model.LoanPrincipalStatus
import com.example.domain.model.StatementReconciliationStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UnknownFieldsAndPrecisionTest {

    private lateinit var db: AppDatabase
    private lateinit var debtRepo: RoomDebtRepository
    private lateinit var importRepo: RoomSpreadsheetImportRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        debtRepo = RoomDebtRepository(db) { 10_000L }
        importRepo = RoomSpreadsheetImportRepository(db) { 10_000L }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `csv import leaves unknown KKDF BSMV interest principal and statement cycle dates null`() = runTest {
        val preview = importRepo.prepareCsvImportPreview(
            fileName = "Ads_z_e-tablo_a722d313.csv",
            csvContent = SAMPLE_TEMPLATE_CSV,
            referenceDateEpochDay = 20_784L,
        )
        importRepo.commitImportPreview(
            preview = preview,
            receipt = ImportConfirmationReceipt(
                previewId = preview.previewId,
                confirmedDigestSha256 = preview.payloadDigestSha256,
                confirmedAtMillis = 10_500L,
            ),
        )

        val loans = debtRepo.observeActiveLoans().first()
        assertEquals(3, loans.size)
        for (loan in loans) {
            assertNull(loan.taxParameters.kkdfRateBps)
            assertNull(loan.taxParameters.bsmvRateBps)
            assertNull(loan.monthlyInterestRateBps)
            assertNull(loan.openingVerifiedPrincipalKurus)
            assertNull(loan.verifiedRemainingPrincipalKurus)
            assertEquals(LoanPrincipalStatus.UNAVAILABLE, loan.principalBalanceStatus)

            val installments = debtRepo.observeInstallmentsForLoan(loan.id).first()
            assertTrue(installments.isNotEmpty())
            for (inst in installments) {
                assertEquals(DataPrecision.NONE, inst.breakdownPrecision)
                assertNull(inst.exactBreakdown)
                assertNull(inst.estimatedBreakdown)
            }
        }

        val cards = debtRepo.observeActiveCreditCards().first()
        assertEquals(3, cards.size)
        for (card in cards) {
            assertNull(card.taxParameters.kkdfRateBps)
            assertNull(card.taxParameters.bsmvRateBps)
            assertNull(card.minPaymentRateBps)
            assertNull(card.contractualInterestRateBps)
            assertNull(card.statementDay)
            assertNull(card.dueDay)

            val statements = debtRepo.observeStatementsForCard(card.id).first()
            assertEquals(1, statements.size)
            val st = statements.first()
            assertNull(st.statementDateEpochDay)
            assertNull(st.dueDateEpochDay)
            assertNull(st.statementTotalKurus)
            assertEquals(StatementReconciliationStatus.SNAPSHOT_WITHOUT_CYCLE_DATES, st.reconciliationStatus)
        }
    }

    @Test
    fun `estimated breakdown never populates exact fields and cannot overwrite verified exact`() = runTest {
        val loan = debtRepo.createLoan(
            name = "Test Kredi",
            monthlyInstallmentKurus = 257_064L,
            plannedInstallmentYearMonths = listOf("2026-12"),
        )
        val installment = debtRepo.observeInstallmentsForLoan(loan.id).first().first()

        val estimated = debtRepo.setLoanInstallmentEstimatedBreakdown(
            installmentId = installment.id,
            estimatedBreakdown = EstimatedPaymentBreakdown(
                principalKurus = 180_000L,
                interestKurus = 59_280L,
                kkdfKurus = 8_892L,
                bsmvKurus = 8_892L,
            ),
        )
        assertEquals(DataPrecision.ESTIMATED, estimated.breakdownPrecision)
        assertNull(estimated.exactBreakdown)
        assertEquals(180_000L, estimated.estimatedBreakdown?.principalKurus)

        val verified = debtRepo.setLoanInstallmentExactBreakdown(
            installmentId = installment.id,
            exactBreakdown = ExactPaymentBreakdown(
                principalKurus = 185_000L,
                interestKurus = 55_434L,
                kkdfKurus = 8_315L,
                bsmvKurus = 8_315L,
            ),
        )
        assertEquals(DataPrecision.VERIFIED_EXACT, verified.breakdownPrecision)
        assertEquals(185_000L, verified.exactBreakdown?.principalKurus)

        var overwriteRejected = false
        try {
            debtRepo.setLoanInstallmentEstimatedBreakdown(
                installmentId = installment.id,
                estimatedBreakdown = EstimatedPaymentBreakdown(170_000L, null, null, null),
            )
        } catch (_: InvalidInstallmentBreakdownException) {
            overwriteRejected = true
        }
        assertTrue(overwriteRejected)
    }

    companion object {
        val SAMPLE_TEMPLATE_CSV = """
            ;AKBANK İHTİYAÇ KREDİSİ;GETİR FİNAS KREDİ;MEDİAMARKT KREDİ;;;;;;;;;;;;;;;;;;;;;;
            Aralık 2026;2.570,64TL;7.642,76TL;2.717,23TL;;;;;;;;;;;;;;;;;;;;;;
            Ocak 2027;2.570,64TL;7.642,76TL;2.717,23TL;;;;;;;;;;;;;;;;;;;;;;
            Temmuz 2027;2.570,64TL;7.642,76TL;2.717,23TL;;;;;;;;;;;;;;;;;;;;;;
            Nisan 2028;;7.642,76TL;;;;;;;;;;;;;;;;;;;;;;;
            Mayıs 2028;;;;;;;;;;;;;;;;;;;;;;;;;
            ;AKBANK KREDİ KAPAMA TUTAR;GETİR FİNAS KREDİ KAPAMA TUTAR;MEDİAMARKT KREDİ;;;;;;;;;;;;;;;;;;;;;;
            ;26.474,96TL;84.150TL;17.676,68TL;;;;;;;;;;;;;;;;;;;;;;
            TEB BANKASI KREDİ KARTI;;;;;;;;;;;;;;;;;;;;;;;;;
            KULLANILABİLİR LİMİT :;23.923,55TL;;;;;;;;;;;;;;;;;;;;;;;;
            KART LİMİTİ:;48.000TL;;;;;;;;;;;;;;;;;;;;;;;;
            KALAN EXTRE BORÇU:;9.736,82TL;;;;;;;;;;;;;;;;;;;;;;;;
            TOPLAM KART BORÇU:;22.106,34TL;;;;;;;;;;;;;;;;;;;;;;;;
            AKBANK KREDİ KARTI;;;;;;;;;;;;;;;;;;;;;;;;;
            KULLANILABİLİR LİMİT :;642,56TL;;;;;;;;;;;;;;;;;;;;;;;;
            KART LİMİTİ:;15.000TL;;;;;;;;;;;;;;;;;;;;;;;;
            KALAN EXTRE BORÇU:;0TL;;;;;;;;;;;;;;;;;;;;;;;;
            TOPLAM KART BORÇU:;14.357,44TL;;;;;;;;;;;;;;;;;;;;;;;;
            VAKIF BANK KREDİ KARTI;;;;;;;;;;;;;;;;;;;;;;;;;
            KULLANILABİLİR LİMİT :;436,55TL;;;;;;;;;;;;;;;;;;;;;;;;
            KART LİMİTİ:;10.000TL;;;;;;;;;;;;;;;;;;;;;;;;
            KALAN EXTRE BORÇU:;0TL;;;;;;;;;;;;;;;;;;;;;;;;
            TOPLAM KART BORÇU:;9563,45;;;;;;;;;;;;;;;;;;;;;;;;
        """.trimIndent()
    }
}
