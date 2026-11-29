package com.example

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import com.example.core.result.PreviewIntegrityMismatchException
import com.example.core.result.UnconfirmedOperationException
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomAuditLogRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.ledger.AuditChainHasher
import com.example.domain.model.AccountType
import com.example.domain.model.ArchiveConfirmationReceipt
import com.example.domain.model.AuditActionType
import com.example.domain.model.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ArchiveApprovalAndImmutableAuditTest {

    private lateinit var db: AppDatabase
    private lateinit var accountRepo: RoomAccountRepository
    private lateinit var txRepo: RoomTransactionRepository
    private lateinit var auditRepo: RoomAuditLogRepository
    private var now = 1_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        accountRepo = RoomAccountRepository(db) { ++now }
        txRepo = RoomTransactionRepository(db) { ++now }
        auditRepo = RoomAuditLogRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `archiving requires valid unmutated challenge and preserves physical history`() = runTest {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 1_000_000L, 20_750L, true)
        val tx = txRepo.recordTransaction(
            type = TransactionType.CASH_EXPENSE,
            title = "Market",
            category = "Gida",
            amountKurus = 50_000L,
            effectiveDateEpochDay = 20_751L,
            accountId = account.id,
        )

        val challenge = txRepo.prepareArchiveChallenge(tx.id)

        // Blank reason rejected
        var blankReasonRejected = false
        try {
            txRepo.confirmArchiveTransaction(
                ArchiveConfirmationReceipt(challenge, reason = "   ", confirmedAtMillis = ++now)
            )
        } catch (_: UnconfirmedOperationException) {
            blankReasonRejected = true
        }
        assertTrue(blankReasonRejected)

        // Tampered challenge digest rejected
        var badDigestRejected = false
        try {
            txRepo.confirmArchiveTransaction(
                ArchiveConfirmationReceipt(
                    challenge = challenge.copy(targetDigestSha256 = "0".repeat(64)),
                    reason = "Yanlis kayit",
                    confirmedAtMillis = ++now,
                )
            )
        } catch (_: PreviewIntegrityMismatchException) {
            badDigestRejected = true
        }
        assertTrue(badDigestRejected)

        // Valid archive marks isArchived=true without physical DELETE
        txRepo.confirmArchiveTransaction(
            ArchiveConfirmationReceipt(challenge, reason = "Mukerrer giris", confirmedAtMillis = ++now)
        )
        assertTrue(txRepo.observeActiveTransactions().first().isEmpty())
        val archivedRow = txRepo.observeAllTransactionsChronological().first().first { it.id == tx.id }
        assertTrue(archivedRow.isArchived)
        assertEquals("Mukerrer giris", archivedRow.archiveReason)
    }

    @Test
    fun `sqlite triggers block UPDATE and DELETE on financial_audit_logs and chain verifier detects tampering`() = runTest {
        accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 500_000L, 20_750L, true)
        val logs = auditRepo.getAllLogsAscending()
        assertTrue(logs.isNotEmpty())
        assertTrue(logs.any { it.actionType == AuditActionType.CREATE })

        // Verify intact hash chain
        val validCheck = auditRepo.verifyAuditChainIntegrity()
        assertTrue(validCheck.isValid)

        // Direct SQL UPDATE must fail due to BEFORE UPDATE trigger
        val writableDb = db.openHelper.writableDatabase
        var updateBlocked = false
        try {

    @Test
    fun `challenge cannot be reused`() = runTest {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 1_000_000L, 20_750L, true)
        val tx = txRepo.recordTransaction(
            type = TransactionType.CASH_EXPENSE,
            title = "Test",
            category = "Test",
            amountKurus = 100L,
            effectiveDateEpochDay = 20_751L,
            accountId = account.id,
        )
        val challenge = txRepo.prepareArchiveChallenge(tx.id)
        txRepo.confirmArchiveTransaction(ArchiveConfirmationReceipt(challenge, "OK", ++now))
        
        var reused = false
        try {
            txRepo.confirmArchiveTransaction(ArchiveConfirmationReceipt(challenge, "Retry", ++now))
        } catch (_: UnconfirmedOperationException) {
            reused = true
        }
        assertTrue(reused)
    }

    @Test
    fun `expired challenge is rejected`() = runTest {
        val account = accountRepo.createAccount("Vadesiz", AccountType.BANK_CHECKING, 1_000_000L, 20_750L, true)
        val tx = txRepo.recordTransaction(
            type = TransactionType.CASH_EXPENSE,
            title = "Test",
            category = "Test",
            amountKurus = 100L,
            effectiveDateEpochDay = 20_751L,
            accountId = account.id,
        )
        val challenge = txRepo.prepareArchiveChallenge(tx.id)
        
        var expired = false
        try {
            txRepo.confirmArchiveTransaction(ArchiveConfirmationReceipt(challenge, "OK", challenge.expiresAtMillis + 1000L))
        } catch (_: PreviewIntegrityMismatchException) {
            expired = true
        }
        assertTrue(expired)
    }

            writableDb.execSQL("UPDATE financial_audit_logs SET summary = 'Degistirildi' WHERE id = 1")
        } catch (_: SQLiteException) {
            updateBlocked = true
        }
        assertTrue(updateBlocked)

        // Direct SQL DELETE must fail due to BEFORE DELETE trigger
        var deleteBlocked = false
        try {
            writableDb.execSQL("DELETE FROM financial_audit_logs WHERE id = 1")
        } catch (_: SQLiteException) {
            deleteBlocked = true
        }
        assertTrue(deleteBlocked)

        // Chain verifier detects an offline-simulated tampering in-memory
        val tamperedList = logs.mapIndexed { idx, entry ->
            if (idx == 0) entry.copy(summary = "Offline manipule edildi") else entry
        }
        val tamperedCheck = AuditChainHasher.verifyChain(tamperedList)
        assertFalse(tamperedCheck.isValid)
        assertNotNull(tamperedCheck.brokenAtLogId)
    }
}
