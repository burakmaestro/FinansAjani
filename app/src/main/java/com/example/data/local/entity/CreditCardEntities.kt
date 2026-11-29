package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.model.AllocationPrecision
import com.example.domain.model.DataPrecision
import com.example.domain.model.StatementReconciliationStatus

@Entity(
    tableName = "credit_cards",
    foreignKeys = [
        ForeignKey(
            entity = ImportBatchEntity::class,
            parentColumns = ["id"],
            childColumns = ["importBatchId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["syncId"], unique = true),
        Index(value = ["importBatchId"]),
        Index(value = ["isArchived"]),
    ],
)
data class CreditCardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val syncId: String,
    val bankName: String,
    val cardLimitKurus: Long,
    val openingDebtKurus: Long,
    val openingDebtDateEpochDay: Long,
    val totalDebtKurus: Long,
    val availableLimitKurus: Long,
    val estimatedLimitGapKurus: Long? = null,
    val verifiedPendingAuthorizationKurus: Long? = null,
    val pendingAuthorizationPrecision: DataPrecision = DataPrecision.NONE,
    val pendingAuthorizationNote: String? = null,
    val minPaymentRateBps: Int? = null,
    val contractualInterestRateBps: Int? = null,
    val defaultInterestRateBps: Int? = null,
    val kkdfRateBps: Int? = null,
    val bsmvRateBps: Int? = null,
    val statementDay: Int? = null,
    val dueDay: Int? = null,
    val importBatchId: Long? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
    val archiveReason: String? = null,
    val totalDebtIncludesUnbilledInstallments: Boolean? = null,
    val unbilledInstallmentDebtKurus: Long? = null,
    val dayCountConvention: com.example.domain.model.DayCountConvention? = null,
    val monthlyToDailyRateMethod: com.example.domain.model.MonthlyToDailyRateMethod? = null,
    val rateConventionSource: com.example.domain.model.BankDataSourceType? = null,
)

@Entity(
    tableName = "credit_card_statements",
    foreignKeys = [
        ForeignKey(
            entity = CreditCardEntity::class,
            parentColumns = ["id"],
            childColumns = ["cardId"],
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
        Index(value = ["cardId"]),
        Index(value = ["importBatchId"]),
        Index(value = ["isArchived"]),
    ],
)
data class CreditCardStatementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val syncId: String,
    val cardId: Long,
    val statementPeriodLabel: String? = null,
    val statementDateEpochDay: Long? = null,
    val dueDateEpochDay: Long? = null,
    val statementTotalKurus: Long? = null,
    val minimumPaymentKurus: Long? = null,
    val openingRemainingDebtKurus: Long,
    val verifiedRemainingDebtKurus: Long?,
    val estimatedRemainingDebtKurus: Long? = null,
    val reconciliationStatus: StatementReconciliationStatus,
    val importBatchId: Long? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
)

@Entity(
    tableName = "card_payment_allocations",
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["paymentTransactionId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CreditCardEntity::class,
            parentColumns = ["id"],
            childColumns = ["cardId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = CreditCardStatementEntity::class,
            parentColumns = ["id"],
            childColumns = ["statementId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["paymentTransactionId"]),
        Index(value = ["cardId"]),
        Index(value = ["statementId"]),
        Index(value = ["isArchived"]),
    ],
)
data class CardPaymentAllocationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val paymentTransactionId: Long,
    val cardId: Long,
    val statementId: Long? = null,
    val allocatedAmountKurus: Long,
    val allocationPrecision: AllocationPrecision,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
)

@Entity(
    tableName = "card_installments",
    foreignKeys = [
        ForeignKey(
            entity = CreditCardEntity::class,
            parentColumns = ["id"],
            childColumns = ["cardId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["syncId"], unique = true),
        Index(value = ["cardId"]),
        Index(value = ["isArchived"]),
    ],
)
data class CardInstallmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val syncId: String,
    val cardId: Long,
    val description: String,
    val totalAmountKurus: Long,
    val monthlyAmountKurus: Long,
    val totalInstallments: Int,
    val remainingInstallments: Int,
    val startYearMonth: String,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
)
