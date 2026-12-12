package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomAuditLogRepository
import com.example.domain.model.AuditActionType
import com.example.core.result.DomainValidationException
import com.example.core.result.UnconfirmedOperationException
import com.example.domain.model.AccountType
import com.example.domain.model.DeleteConfirmationReceipt
import com.example.domain.model.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AccountRepositoryManagementTest {
    private lateinit var db: AppDatabase
    private lateinit var repository: RoomAccountRepository
    private lateinit var transactionRepository: RoomTransactionRepository
    private var accountId: Long = 0L

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        repository = RoomAccountRepository(db) { 10_000L }
        transactionRepository = RoomTransactionRepository(db) { 10_000L }
        accountId = repository.createAccount(
            name = "Yapı Kredi",
            accountType = AccountType.BANK_CHECKING,
            openingBalanceKurus = 25_000L,
            openingBalanceDateEpochDay = 20_000L,
            isPrimary = true,
        ).id
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun updateAccount_preservesLedgerBalances() = runBlocking {
        val updated = repository.updateAccount(
            accountId = accountId,
            name = "Yapı Kredi Maaş",
            accountType = AccountType.SAVINGS,
            isPrimary = true,
        )
        assertEquals("Yapı Kredi Maaş", updated.name)
        assertEquals(AccountType.SAVINGS, updated.accountType)
        assertEquals(25_000L, updated.openingBalanceKurus)
        assertEquals(25_000L, updated.currentBalanceKurus)
        assertTrue(updated.isPrimary)
    }

    @Test
    fun deleteEmptyAccount_requiresChallengeAndRemovesAccount() = runBlocking {
        val secondaryAccount = repository.createAccount(
            name = "Günlük Hesap",
            accountType = AccountType.BANK_CHECKING,
            openingBalanceKurus = 0L,
            openingBalanceDateEpochDay = 20_000L,
            isPrimary = false,
        )
        repository.updateAccount(
            accountId = secondaryAccount.id,
            name = "Günlük Hesap",
            accountType = AccountType.BANK_CHECKING,
            isPrimary = true,
        )

        val challenge = repository.prepareDeleteAccountChallenge(accountId)
        repository.confirmDeleteAccount(
            DeleteConfirmationReceipt(challenge = challenge, confirmedAtMillis = 10_000L)
        )

        assertTrue(repository.getAccountById(accountId)!!.isArchived)
        val remainingAccounts = repository.observeActiveAccounts().first()
        assertEquals(1, remainingAccounts.size)
        assertEquals(secondaryAccount.id, remainingAccounts.single().id)
        assertTrue(remainingAccounts.single().isPrimary)
    }

    @Test
    fun deleteAccountWithTransactions_isBlocked() = runBlocking {
        transactionRepository.recordTransaction(
            type = TransactionType.INCOME,
            title = "Maaş",
            category = "Gelir",
            amountKurus = 5_000L,
            effectiveDateEpochDay = 20_001L,
            accountId = accountId,
        )
        var blocked = false
        try {
            repository.prepareDeleteAccountChallenge(accountId)
        } catch (_: Exception) {
            blocked = true
        }
        assertTrue(blocked)
        assertFalse(repository.observeActiveAccounts().first().none { it.id == accountId })
    }

    @Test
    fun deleteAccountWithRecurringRules_isBlocked() = runBlocking {
        val debtRepository = RoomDebtRepository(db) { 10_000L }
        debtRepository.createRecurringRule(
            title = "Kira",
            type = TransactionType.CASH_EXPENSE,
            category = "Konut",
            amountKurus = 1_000_000L,
            dayOfMonth = 1,
            accountId = accountId,
        )

        var exceptionThrown = false
        try {
            repository.prepareDeleteAccountChallenge(accountId)
        } catch (e: DomainValidationException) {
            exceptionThrown = true
        }
        assertTrue(exceptionThrown)
        assertTrue(repository.observeActiveAccounts().first().any { it.id == accountId })
    }


    @Test
    fun deleteAccount_rejectsArchiveChallenge() = runBlocking {
        val archiveChallenge = repository.prepareArchiveChallenge(accountId)
        var rejected = false
        try {
            repository.confirmDeleteAccount(
                DeleteConfirmationReceipt(
                    challenge = archiveChallenge,
                    confirmedAtMillis = 10_000L,
                )
            )
        } catch (_: UnconfirmedOperationException) {
            rejected = true
        }
        assertTrue(rejected)
        assertTrue(repository.getAccountById(accountId) != null)
    }

    @Test
    fun primaryAccountMustBeTransferredBeforeDeletion() = runBlocking {
        val secondaryAccount = repository.createAccount(
            name = "Garanti",
            accountType = AccountType.BANK_CHECKING,
            openingBalanceKurus = 10_000L,
            openingBalanceDateEpochDay = 20_000L,
            isPrimary = false,
        )

        var primaryDeletionBlocked = false
        try {
            repository.prepareDeleteAccountChallenge(accountId)
        } catch (_: DomainValidationException) {
            primaryDeletionBlocked = true
        }
        assertTrue(primaryDeletionBlocked)
        assertTrue(repository.getAccountById(accountId)!!.isPrimary)

        var primaryDemotionBlocked = false
        try {
            repository.updateAccount(
                accountId = accountId,
                name = "Yapı Kredi",
                accountType = AccountType.BANK_CHECKING,
                isPrimary = false,
            )
        } catch (_: DomainValidationException) {
            primaryDemotionBlocked = true
        }
        assertTrue(primaryDemotionBlocked)
        assertTrue(repository.getAccountById(accountId)!!.isPrimary)

        repository.updateAccount(
            accountId = secondaryAccount.id,
            name = secondaryAccount.name,
            accountType = secondaryAccount.accountType,
            isPrimary = true,
        )

        val formerPrimary = repository.getAccountById(accountId)!!
        assertFalse(formerPrimary.isPrimary)
        assertTrue(repository.getAccountById(secondaryAccount.id)!!.isPrimary)

        val challenge = repository.prepareDeleteAccountChallenge(accountId)
        repository.confirmDeleteAccount(
            DeleteConfirmationReceipt(challenge = challenge, confirmedAtMillis = 10_000L)
        )

        assertTrue(repository.getAccountById(accountId)!!.isArchived)
        val activeAccounts = repository.observeActiveAccounts().first()
        assertEquals(1, activeAccounts.size)
        assertEquals(secondaryAccount.id, activeAccounts.single().id)
        assertTrue(activeAccounts.single().isPrimary)

        val auditRepository = RoomAuditLogRepository(db)
        val auditLogs = auditRepository.getAllLogsAscending()
        assertTrue(auditLogs.any { it.actionType == AuditActionType.DELETE && it.entityId == accountId })
        assertTrue(auditLogs.any { it.actionType == AuditActionType.UPDATE && it.entityId == secondaryAccount.id })
    }
}
