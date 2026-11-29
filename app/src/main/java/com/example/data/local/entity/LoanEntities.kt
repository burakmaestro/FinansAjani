package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.model.DataPrecision
import com.example.domain.model.InstallmentStatus
import com.example.domain.model.LoanCategory
import com.example.domain.model.LoanPrincipalStatus
import com.example.domain.model.LoanStatus

@Entity(
    tableName = "loans",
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
data class LoanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val syncId: String,
    val name: String,
    val loanCategory: LoanCategory? = null,
    val status: LoanStatus = LoanStatus.ACTIVE,
    val originalPrincipalKurus: Long? = null,
    val openingVerifiedPrincipalKurus: Long? = null,
    val openingPrincipalDateEpochDay: Long? = null,
    val verifiedRemainingPrincipalKurus: Long? = null,
    val principalBalanceStatus: LoanPrincipalStatus = LoanPrincipalStatus.UNAVAILABLE,
    val estimatedRemainingPrincipalKurus: Long? = null,
    val monthlyInstallmentKurus: Long,
    val totalScheduledRemainingKurus: Long,
    val reportedClosureAmountKurus: Long? = null,
    val closureQuoteDateEpochDay: Long? = null,
    val accruedDailyInterestKurus: Long? = null,
    val monthlyInterestRateBps: Int? = null,
    val kkdfRateBps: Int? = null,
    val bsmvRateBps: Int? = null,
    val earlyClosureFeeOrDiscountBps: Int? = null,
    val remainingMonths: Int,
    val paymentDayOfMonth: Int? = null,
    val importBatchId: Long? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
    val archiveReason: String? = null,
    val allowsPartialPrepayment: Boolean? = null,
    val earlyClosureContractVerified: Boolean = false,
    val isClosureQuoteVerified: Boolean = false,
    val closureQuoteVerifiedAtMillis: Long? = null,
    val closureQuoteSource: com.example.domain.model.BankDataSourceType? = null,
    val dayCountConvention: com.example.domain.model.DayCountConvention? = null,
    val monthlyToDailyRateMethod: com.example.domain.model.MonthlyToDailyRateMethod? = null,
    val rateConventionSource: com.example.domain.model.BankDataSourceType? = null,
)

@Entity(
    tableName = "loan_installments",
    foreignKeys = [
        ForeignKey(
            entity = LoanEntity::class,
            parentColumns = ["id"],
            childColumns = ["loanId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["paidTransactionId"],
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
        Index(value = ["loanId", "yearMonth"]),
        Index(value = ["yearMonth"]),
        Index(value = ["paidTransactionId"]),
        Index(value = ["importBatchId"]),
        Index(value = ["isArchived"]),
    ],
)
data class LoanInstallmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val loanId: Long,
    val yearMonth: String,
    val installmentAmountKurus: Long,
    val breakdownPrecision: DataPrecision = DataPrecision.NONE,
    val exactPrincipalKurus: Long? = null,
    val exactInterestKurus: Long? = null,
    val exactKkdfKurus: Long? = null,
    val exactBsmvKurus: Long? = null,
    val estimatedPrincipalKurus: Long? = null,
    val estimatedInterestKurus: Long? = null,
    val estimatedKkdfKurus: Long? = null,
    val estimatedBsmvKurus: Long? = null,
    val status: InstallmentStatus = InstallmentStatus.PLANNED,
    val paidTransactionId: Long? = null,
    val importBatchId: Long? = null,
    val updatedAtMillis: Long,
    val isArchived: Boolean = false,
    val archivedAtMillis: Long? = null,
    val dueDateEpochDay: Long? = null,
)
