package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.result.PreviewIntegrityMismatchException
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomSpreadsheetImportRepository
import com.example.domain.model.ImportBatchStatus
import com.example.domain.model.ImportConfirmationReceipt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ImportPreviewIntegrityTest {

    private lateinit var db: AppDatabase
    private lateinit var debtRepo: RoomDebtRepository
    private lateinit var importRepo: RoomSpreadsheetImportRepository
    private var now = 100_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        debtRepo = RoomDebtRepository(db) { now }
        importRepo = RoomSpreadsheetImportRepository(db) { now }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `preview writes nothing to financial tables and rejects tampered, expired, or replayed commits`() = runTest {
        val preview = importRepo.prepareCsvImportPreview(
            fileName = "Ads_z_e-tablo_a722d313.csv",
            csvContent = UnknownFieldsAndPrecisionTest.SAMPLE_TEMPLATE_CSV,
            referenceDateEpochDay = 20_784L,
        )

        // Nothing written before explicit commit
        assertTrue(debtRepo.observeActiveLoans().first().isEmpty())
        assertTrue(debtRepo.observeActiveCreditCards().first().isEmpty())

        // 1. Tampered preview content is rejected even if old digest is sent in receipt
        val tamperedPreview = preview.copy(
            creditCards = preview.creditCards.mapIndexed { idx, card ->
                if (idx == 0) card.copy(totalDebtKurus = card.totalDebtKurus + 1L) else card
            }
        )
        var tamperRejected = false
        try {
            importRepo.commitImportPreview(
                preview = tamperedPreview,
                receipt = ImportConfirmationReceipt(
                    previewId = preview.previewId,
                    confirmedDigestSha256 = preview.payloadDigestSha256,
                    confirmedAtMillis = now + 1_000L,
                ),
            )
        } catch (_: PreviewIntegrityMismatchException) {
            tamperRejected = true
        }
        assertTrue(tamperRejected)
        assertTrue(debtRepo.observeActiveCreditCards().first().isEmpty())

        // 2. Valid untampered commit succeeds once
        val committed = importRepo.commitImportPreview(
            preview = preview,
            receipt = ImportConfirmationReceipt(
                previewId = preview.previewId,
                confirmedDigestSha256 = preview.payloadDigestSha256,
                confirmedAtMillis = now + 2_000L,
            ),
        )
        assertEquals(ImportBatchStatus.COMMITTED, committed.status)
        assertEquals(3, debtRepo.observeActiveLoans().first().size)
        assertEquals(3, debtRepo.observeActiveCreditCards().first().size)

        // 3. Replay of the same preview/receipt is rejected
        var replayRejected = false
        try {
            importRepo.commitImportPreview(
                preview = preview,
                receipt = ImportConfirmationReceipt(
                    previewId = preview.previewId,
                    confirmedDigestSha256 = preview.payloadDigestSha256,
                    confirmedAtMillis = now + 3_000L,
                ),
            )
        } catch (_: PreviewIntegrityMismatchException) {
            replayRejected = true
        }
        assertTrue(replayRejected)
    }

    @Test
    fun `expired preview commit is rejected`() = runTest {
        val preview = importRepo.prepareCsvImportPreview(
            fileName = "Ads_z_e-tablo_a722d313.csv",
            csvContent = UnknownFieldsAndPrecisionTest.SAMPLE_TEMPLATE_CSV,
            referenceDateEpochDay = 20_784L,
        )

        var expiredRejected = false
        try {
            importRepo.commitImportPreview(
                preview = preview,
                receipt = ImportConfirmationReceipt(
                    previewId = preview.previewId,
                    confirmedDigestSha256 = preview.payloadDigestSha256,
                    confirmedAtMillis = preview.expiresAtMillis + 1L,
                ),
            )
        } catch (_: PreviewIntegrityMismatchException) {
            expiredRejected = true
        }
        assertTrue(expiredRejected)
        assertTrue(debtRepo.observeActiveLoans().first().isEmpty())
    }
}
