package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomAuditLogRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomSpreadsheetImportRepository
import com.example.domain.model.AuditActionType
import com.example.domain.model.DataPrecision
import com.example.domain.model.ImportConfirmationReceipt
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
class PendingHoldVerificationTest {

    private lateinit var db: AppDatabase
    private lateinit var debtRepo: RoomDebtRepository
    private lateinit var importRepo: RoomSpreadsheetImportRepository
    private lateinit var auditRepo: RoomAuditLogRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        debtRepo = RoomDebtRepository(db) { 20_000L }
        importRepo = RoomSpreadsheetImportRepository(db) { 20_000L }
        auditRepo = RoomAuditLogRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `TEB limit gap is stored as estimated and only user verification marks it VERIFIED_EXACT`() = runTest {
        val preview = importRepo.prepareCsvImportPreview(
            fileName = "Ads_z_e-tablo_a722d313.csv",
            csvContent = UnknownFieldsAndPrecisionTest.SAMPLE_TEMPLATE_CSV,
            referenceDateEpochDay = 20_784L,
        )
        importRepo.commitImportPreview(
            preview = preview,
            receipt = ImportConfirmationReceipt(
                previewId = preview.previewId,
                confirmedDigestSha256 = preview.payloadDigestSha256,
                confirmedAtMillis = 20_500L,
            ),
        )

        val teb = debtRepo.observeActiveCreditCards().first()
            .first { it.bankName == "TEB BANKASI KREDİ KARTI" }

        assertEquals(197_011L, teb.estimatedLimitGapKurus)
        assertNull(teb.verifiedPendingAuthorizationKurus)
        assertEquals(DataPrecision.ESTIMATED, teb.pendingAuthorizationPrecision)
        assertEquals(2_392_355L, teb.availableLimitKurus)

        val verified = debtRepo.verifyCreditCardPendingHold(
            cardId = teb.id,
            verifiedPendingAuthorizationKurus = 197_011L,
            note = "Bekleyen market ve akaryakit provizyonu",
        )
        assertEquals(197_011L, verified.verifiedPendingAuthorizationKurus)
        assertEquals(DataPrecision.VERIFIED_EXACT, verified.pendingAuthorizationPrecision)
        assertEquals(2_392_355L, verified.availableLimitKurus)

        val logs = auditRepo.getAllLogsAscending()
        assertTrue(logs.any { it.actionType == AuditActionType.PENDING_HOLD_VERIFIED && it.entityId == teb.id })
    }
}
