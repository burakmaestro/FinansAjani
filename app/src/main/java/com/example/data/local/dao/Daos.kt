package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.local.entity.AccountEntity
import com.example.data.local.entity.CardInstallmentEntity
import com.example.data.local.entity.CardPaymentAllocationEntity
import com.example.data.local.entity.CreditCardEntity
import com.example.data.local.entity.CreditCardStatementEntity
import com.example.data.local.entity.FinancialAuditLogEntity
import com.example.data.local.entity.ImportBatchEntity
import com.example.data.local.entity.LoanEntity
import com.example.data.local.entity.LoanInstallmentEntity
import com.example.data.local.entity.RecurringRuleEntity
import com.example.data.local.entity.TransactionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE isArchived = 0 ORDER BY isPrimary DESC, id ASC")
    fun observeActiveAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getById(id: Long): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: AccountEntity): Long

    @Update
    suspend fun update(entity: AccountEntity)

    @Query("DELETE FROM accounts WHERE id = :accountId")
    suspend fun deleteById(accountId: Long): Int

    @Query("SELECT * FROM accounts WHERE isArchived = 0 AND isPrimary = 1")
    suspend fun getActivePrimaryAccounts(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE isArchived = 0 AND id != :excludedId ORDER BY id ASC LIMIT 1")
    suspend fun getFirstActiveExcluding(excludedId: Long): AccountEntity?

    @Query("UPDATE accounts SET isPrimary = 0, updatedAtMillis = :nowMillis WHERE isArchived = 0 AND isPrimary = 1")
    suspend fun clearPrimaryFlags(nowMillis: Long)

    @Query("SELECT COUNT(*) FROM transactions WHERE accountId = :accountId AND isArchived = 0")
    suspend fun countActiveTransactionsForAccount(accountId: Long): Int

    @Query("SELECT COUNT(*) FROM recurring_rules WHERE accountId = :accountId AND isArchived = 0")
    suspend fun countActiveRecurringRulesForAccount(accountId: Long): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE accountId = :accountId AND isArchived = 0")
    suspend fun countActiveTransactionsForAccount(accountId: Long): Int

    @Query("SELECT COUNT(*) FROM recurring_rules WHERE accountId = :accountId AND isArchived = 0")
    suspend fun countActiveRecurringRulesForAccount(accountId: Long)
}

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions WHERE isArchived = 0 ORDER BY effectiveDateEpochDay DESC, recordedAtMillis DESC, id DESC")
    fun observeActiveTransactions(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY effectiveDateEpochDay ASC, recordedAtMillis ASC, id ASC")
    fun observeAllChronological(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun getById(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE accountId = :accountId AND isArchived = 0 ORDER BY effectiveDateEpochDay ASC, recordedAtMillis ASC, id ASC")
    suspend fun getActiveForAccountChronological(accountId: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE cardId = :cardId AND isArchived = 0 ORDER BY effectiveDateEpochDay ASC, recordedAtMillis ASC, id ASC")
    suspend fun getActiveForCardChronological(cardId: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE loanId = :loanId AND isArchived = 0 ORDER BY effectiveDateEpochDay ASC, recordedAtMillis ASC, id ASC")
    suspend fun getActiveForLoanChronological(loanId: Long): List<TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions WHERE accountId = :accountId")
    suspend fun countAllForAccount(accountId: Long): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE loanId = :loanId")
    suspend fun countAllForLoan(loanId: Long): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE cardId = :cardId")
    suspend fun countAllForCard(cardId: Long): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE loanId = :loanId")
    fun observeCountForLoan(loanId: Long): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: TransactionEntity): Long

    @Update
    suspend fun update(entity: TransactionEntity)

    @Query("UPDATE transactions SET accountBalanceAfterKurus = :balanceAfterKurus WHERE id = :txId")
    suspend fun updateAccountBalanceAfter(txId: Long, balanceAfterKurus: Long?)

    @Query("UPDATE transactions SET liabilityBalanceAfterKurus = :liabilityAfterKurus WHERE id = :txId")
    suspend fun updateLiabilityBalanceAfter(txId: Long, liabilityAfterKurus: Long?)
}

@Dao
interface LoanDao {
    @Query("SELECT * FROM loans WHERE isArchived = 0 ORDER BY id ASC")
    fun observeActiveLoans(): Flow<List<LoanEntity>>

    @Query("SELECT * FROM loans WHERE id = :id")
    suspend fun getById(id: Long): LoanEntity?

    @Query("SELECT * FROM loans WHERE name = :name AND isArchived = 0 LIMIT 1")
    suspend fun findActiveByName(name: String): LoanEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: LoanEntity): Long

    @Update
    suspend fun update(entity: LoanEntity)

    @Query("DELETE FROM loans WHERE id = :loanId")
    suspend fun deleteById(loanId: Long): Int
}

@Dao
interface LoanInstallmentDao {
    @Query("SELECT * FROM loan_installments WHERE loanId = :loanId AND isArchived = 0 ORDER BY yearMonth ASC")
    fun observeForLoan(loanId: Long): Flow<List<LoanInstallmentEntity>>

    @Query("SELECT * FROM loan_installments WHERE loanId = :loanId AND isArchived = 0 ORDER BY yearMonth ASC")
    suspend fun getActiveForLoan(loanId: Long): List<LoanInstallmentEntity>

    @Query("SELECT * FROM loan_installments WHERE loanId = :loanId")
    suspend fun getAllForLoan(loanId: Long): List<LoanInstallmentEntity>

    @Query("SELECT * FROM loan_installments WHERE id = :id")
    suspend fun getById(id: Long): LoanInstallmentEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(entities: List<LoanInstallmentEntity>): List<Long>

    @Update
    suspend fun update(entity: LoanInstallmentEntity)

    @Query("DELETE FROM loan_installments WHERE loanId = :loanId")
    suspend fun deleteByLoanId(loanId: Long)
}

@Dao
interface CreditCardDao {
    @Query("SELECT * FROM credit_cards WHERE isArchived = 0 ORDER BY id ASC")
    fun observeActiveCards(): Flow<List<CreditCardEntity>>

    @Query("SELECT * FROM credit_cards WHERE id = :id")
    suspend fun getById(id: Long): CreditCardEntity?

    @Query("SELECT * FROM credit_cards WHERE bankName = :bankName AND isArchived = 0 LIMIT 1")
    suspend fun findActiveByBankName(bankName: String): CreditCardEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: CreditCardEntity): Long

    @Update
    suspend fun update(entity: CreditCardEntity)

    @Query("DELETE FROM credit_cards WHERE id = :cardId")
    suspend fun deleteById(cardId: Long): Int
}

@Dao
interface CreditCardStatementDao {
    @Query("SELECT * FROM credit_card_statements WHERE cardId = :cardId AND isArchived = 0 ORDER BY id ASC")
    fun observeForCard(cardId: Long): Flow<List<CreditCardStatementEntity>>

    @Query("SELECT * FROM credit_card_statements WHERE cardId = :cardId AND isArchived = 0 ORDER BY id ASC")
    suspend fun getActiveForCard(cardId: Long): List<CreditCardStatementEntity>

    @Query("SELECT * FROM credit_card_statements WHERE id = :id")
    suspend fun getById(id: Long): CreditCardStatementEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: CreditCardStatementEntity): Long

    @Update
    suspend fun update(entity: CreditCardStatementEntity)

    @Query("SELECT COUNT(*) FROM credit_card_statements WHERE cardId = :cardId")
    suspend fun countAllForCard(cardId: Long): Int
}

@Dao
interface CardPaymentAllocationDao {
    @Query("SELECT * FROM card_payment_allocations WHERE cardId = :cardId AND isArchived = 0 ORDER BY createdAtMillis ASC, id ASC")
    fun observeActiveForCard(cardId: Long): Flow<List<CardPaymentAllocationEntity>>

    @Query("SELECT * FROM card_payment_allocations WHERE cardId = :cardId AND isArchived = 0 ORDER BY createdAtMillis ASC, id ASC")
    suspend fun getActiveForCard(cardId: Long): List<CardPaymentAllocationEntity>

    @Query("SELECT * FROM card_payment_allocations WHERE paymentTransactionId = :txId AND isArchived = 0 ORDER BY id ASC")
    suspend fun getActiveForTransaction(txId: Long): List<CardPaymentAllocationEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: CardPaymentAllocationEntity): Long

    @Update
    suspend fun update(entity: CardPaymentAllocationEntity)

    @Query("SELECT COUNT(*) FROM card_payment_allocations WHERE cardId = :cardId")
    suspend fun countAllForCard(cardId: Long): Int
}

@Dao
interface CardInstallmentDao {
    @Query("SELECT * FROM card_installments WHERE cardId = :cardId AND isArchived = 0 ORDER BY startYearMonth ASC")
    fun observeForCard(cardId: Long): Flow<List<CardInstallmentEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: CardInstallmentEntity): Long

    @Query("SELECT COUNT(*) FROM card_installments WHERE cardId = :cardId")
    suspend fun countAllForCard(cardId: Long): Int
}

@Dao
interface RecurringRuleDao {
    @Query("SELECT * FROM recurring_rules WHERE isArchived = 0 ORDER BY dayOfMonth ASC")
    fun observeActive(): Flow<List<RecurringRuleEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: RecurringRuleEntity): Long

    @Update
    suspend fun update(entity: RecurringRuleEntity)

    @Query("SELECT COUNT(*) FROM recurring_rules WHERE accountId = :accountId")
    suspend fun countAllForAccount(accountId: Long): Int

    @Query("SELECT COUNT(*) FROM recurring_rules WHERE cardId = :cardId")
    suspend fun countAllForCard(cardId: Long): Int
}

@Dao
interface ImportBatchDao {
    @Query("SELECT * FROM import_batches WHERE previewId = :previewId LIMIT 1")
    suspend fun getByPreviewId(previewId: String): ImportBatchEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: ImportBatchEntity): Long

    @Update
    suspend fun update(entity: ImportBatchEntity)
}

/**
 * Strictly append-only DAO for audit logs. Update and Delete methods are intentionally absent
 * and blocked at the SQLite engine level via BEFORE UPDATE / BEFORE DELETE triggers.
 */
@Dao
interface FinancialAuditLogDao {
    @Query("SELECT * FROM financial_audit_logs ORDER BY id DESC")
    fun observeDescending(): Flow<List<FinancialAuditLogEntity>>

    @Query("SELECT * FROM financial_audit_logs ORDER BY id ASC")
    suspend fun getAllAscending(): List<FinancialAuditLogEntity>

    @Query("SELECT entrySha256 FROM financial_audit_logs ORDER BY id DESC LIMIT 1")
    suspend fun getLatestEntrySha256(): String?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: FinancialAuditLogEntity): Long
}
