package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.result.DomainValidationException
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.model.AccountType
import com.example.domain.model.DeleteConfirmationReceipt
import com.example.domain.model.TransactionType
import com.example.domain.model.RecurringRule
import com.example.domain.model.RecurringFrequency
import com.example.data.local.entity.RecurringRuleEntity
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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomAccountRepositoryTest {

    private lateinit var db: AppDatabase
    private lateinit var accountRepo: RoomAccountRepository
    private lateinit var txRepo: RoomTransactionRepository
    private var now = 100_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        accountRepo = RoomAccountRepository(db) { ++now }
        txRepo = RoomTransactionRepository(db) { ++now }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `cannot delete primary account`() = runTest {
        val primaryAcc = accountRepo.createAccount("Ana Hesap", AccountType.BANK_CHECKING, 100_000L, 20_000L, isPrimary = true)

        var failed = false
        try {
            accountRepo.prepareDeleteAccountChallenge(primaryAcc.id)
        } catch (e: DomainValidationException) {
            failed = true
            assertTrue(e.message!!.contains("Birincil hesap silinemez"))
        }
        assertTrue(failed)
    }

    @Test
    fun `cannot delete account with active transactions`() = runTest {
        val acc = accountRepo.createAccount("Normal Hesap", AccountType.CASH, 50_000L, 20_000L, isPrimary = false)
        txRepo.recordTransaction(
            type = TransactionType.CASH_EXPENSE,
            title = "Market",
            category = "Gıda",
            amountKurus = 5_000L,
            effectiveDateEpochDay = 20_001L,
            accountId = acc.id,
        )

        var failed = false
        try {
            accountRepo.prepareDeleteAccountChallenge(acc.id)
        } catch (e: DomainValidationException) {
            failed = true
            assertTrue(e.message!!.contains("işlem bulunduğu için silinemez"))
        }
        assertTrue(failed)
    }

    @Test
    fun `cannot delete account with active recurring rules`() = runTest {
        val acc = accountRepo.createAccount("Normal Hesap", AccountType.CASH, 50_000L, 20_000L, isPrimary = false)
        db.recurringRuleDao().insert(
            RecurringRuleEntity(
                syncId = UUID.randomUUID().toString(),
                accountId = acc.id,
                cardId = null,
                title = "Kira",
                type = TransactionType.CASH_EXPENSE,
                category = "Ev",
                amountKurus = 10_000L,
                dayOfMonth = 1,
                isActive = true,
                isArchived = false,
                frequency = RecurringFrequency.MONTHLY,
            )
        )

        var failed = false
        try {
            accountRepo.prepareDeleteAccountChallenge(acc.id)
        } catch (e: DomainValidationException) {
            failed = true
            assertTrue(e.message!!.contains("tekrarlayan kural bulunduğu için silinemez"))
        }
        assertTrue(failed)
    }

    @Test
    fun `can successfully delete unlinked non-primary account with challenge and receipt`() = runTest {
        val acc = accountRepo.createAccount("Kapanacak Hesap", AccountType.CASH, 10_000L, 20_000L, isPrimary = false)

        val challenge = accountRepo.prepareDeleteAccountChallenge(acc.id)
        accountRepo.confirmDeleteAccount(
            DeleteConfirmationReceipt(
                challenge = challenge,
                confirmedAtMillis = ++now,
            )
        )

        val activeAccounts = accountRepo.observeActiveAccounts().first()
        assertTrue(activeAccounts.none { it.id == acc.id })
    }
}
