package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.model.AccountType
import com.example.domain.model.DataPrecision
import com.example.domain.model.TransactionSource
import com.example.domain.model.TransactionType

@Entity(
    tableName = "accounts",
    indices = [
        Index(value = ["syncId"], unique = true),
        Index(value = ["isArchived"]),
    ],
)
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val syncId: String,
    val name: String,
    val accountType: AccountType,
    val openingBalanceKurus: Long,
    val openingBalanceDateEpochDay: Long,
    val currentBalanceKurus: Long,
    val isPrimary: Boolean,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
    val archiveReason: String? = null,
)

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CreditCardEntity::class,
            parentColumns = ["id"],
            childColumns = ["cardId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = LoanEntity::class,
            parentColumns = ["id"],
            childColumns = ["loanId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = RecurringRuleEntity::class,
            parentColumns = ["id"],
            childColumns = ["recurringRuleId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = ImportBatchEntity::class,
            parentColumns = ["id"],
            childColumns = ["importBatchId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["syncId"], unique = true),
        Index(value = ["accountId"]),
        Index(value = ["cardId"]),
        Index(value = ["loanId"]),
        Index(value = ["recurringRuleId"]),
        Index(value = ["importBatchId"]),
        Index(value = ["effectiveDateEpochDay", "recordedAtMillis", "id"]),
        Index(value = ["isArchived"]),
    ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val syncId: String,
    val accountId: Long? = null,
    val cardId: Long? = null,
    val loanId: Long? = null,
    val recurringRuleId: Long? = null,
    val importBatchId: Long? = null,
    val type: TransactionType,
    val category: String,
    val title: String,
    val amountKurus: Long,
    val breakdownPrecision: DataPrecision = DataPrecision.NONE,
    val exactPrincipalKurus: Long? = null,
    val exactInterestKurus: Long? = null,
    val exactKkdfKurus: Long? = null,
    val exactBsmvKurus: Long? = null,
    val estimatedPrincipalKurus: Long? = null,
    val estimatedInterestKurus: Long? = null,
    val estimatedKkdfKurus: Long? = null,
    val estimatedBsmvKurus: Long? = null,
    val effectiveDateEpochDay: Long,
    val recordedAtMillis: Long,
    val accountBalanceAfterKurus: Long? = null,
    val liabilityBalanceAfterKurus: Long? = null,
    val source: TransactionSource = TransactionSource.MANUAL,
    val rowSignature: String? = null,
    val note: String? = null,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
    val archiveReason: String? = null,
)

@Entity(
    tableName = "recurring_rules",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CreditCardEntity::class,
            parentColumns = ["id"],
            childColumns = ["cardId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["syncId"], unique = true),
        Index(value = ["accountId"]),
        Index(value = ["cardId"]),
        Index(value = ["isArchived"]),
    ],
)
data class RecurringRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val syncId: String,
    val accountId: Long? = null,
    val cardId: Long? = null,
    val title: String,
    val type: TransactionType,
    val category: String,
    val amountKurus: Long,
    val dayOfMonth: Int,
    val isActive: Boolean = true,
    val lastGeneratedYearMonth: String? = null,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
    val frequency: com.example.domain.model.RecurringFrequency = com.example.domain.model.RecurringFrequency.MONTHLY,
    val startYearMonth: String? = null,
    val endYearMonth: String? = null,
)
