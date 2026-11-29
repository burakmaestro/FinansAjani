package com.example.data.local.db

import androidx.room.TypeConverter
import com.example.domain.model.AccountType
import com.example.domain.model.AllocationPrecision
import com.example.domain.model.AuditActionType
import com.example.domain.model.BankDataSourceType
import com.example.domain.model.DataPrecision
import com.example.domain.model.DayCountConvention
import com.example.domain.model.ImportBatchStatus
import com.example.domain.model.InstallmentStatus
import com.example.domain.model.LoanCategory
import com.example.domain.model.LoanPrincipalStatus
import com.example.domain.model.LoanStatus
import com.example.domain.model.MonthlyToDailyRateMethod
import com.example.domain.model.RecurringFrequency
import com.example.domain.model.SpreadsheetFormat
import com.example.domain.model.StatementReconciliationStatus
import com.example.domain.model.TransactionSource
import com.example.domain.model.TransactionType

class RoomTypeConverters {
    @TypeConverter fun fromAccountType(v: AccountType): String = v.name
    @TypeConverter fun toAccountType(v: String): AccountType = AccountType.valueOf(v)

    @TypeConverter fun fromLoanCategory(v: LoanCategory?): String? = v?.name
    @TypeConverter fun toLoanCategory(v: String?): LoanCategory? = v?.let { LoanCategory.valueOf(it) }

    @TypeConverter fun fromLoanStatus(v: LoanStatus): String = v.name
    @TypeConverter fun toLoanStatus(v: String): LoanStatus = LoanStatus.valueOf(v)

    @TypeConverter fun fromLoanPrincipalStatus(v: LoanPrincipalStatus): String = v.name
    @TypeConverter fun toLoanPrincipalStatus(v: String): LoanPrincipalStatus = LoanPrincipalStatus.valueOf(v)

    @TypeConverter fun fromDataPrecision(v: DataPrecision): String = v.name
    @TypeConverter fun toDataPrecision(v: String): DataPrecision = DataPrecision.valueOf(v)

    @TypeConverter fun fromInstallmentStatus(v: InstallmentStatus): String = v.name
    @TypeConverter fun toInstallmentStatus(v: String): InstallmentStatus = InstallmentStatus.valueOf(v)

    @TypeConverter fun fromStatementReconciliationStatus(v: StatementReconciliationStatus): String = v.name
    @TypeConverter fun toStatementReconciliationStatus(v: String): StatementReconciliationStatus =
        StatementReconciliationStatus.valueOf(v)

    @TypeConverter fun fromAllocationPrecision(v: AllocationPrecision): String = v.name
    @TypeConverter fun toAllocationPrecision(v: String): AllocationPrecision = AllocationPrecision.valueOf(v)

    @TypeConverter fun fromTransactionType(v: TransactionType): String = v.name
    @TypeConverter fun toTransactionType(v: String): TransactionType = TransactionType.valueOf(v)

    @TypeConverter fun fromTransactionSource(v: TransactionSource): String = v.name
    @TypeConverter fun toTransactionSource(v: String): TransactionSource = TransactionSource.valueOf(v)

    @TypeConverter fun fromSpreadsheetFormat(v: SpreadsheetFormat): String = v.name
    @TypeConverter fun toSpreadsheetFormat(v: String): SpreadsheetFormat = SpreadsheetFormat.valueOf(v)

    @TypeConverter fun fromImportBatchStatus(v: ImportBatchStatus): String = v.name
    @TypeConverter fun toImportBatchStatus(v: String): ImportBatchStatus = ImportBatchStatus.valueOf(v)

    @TypeConverter fun fromAuditActionType(v: AuditActionType): String = v.name
    @TypeConverter fun toAuditActionType(v: String): AuditActionType = AuditActionType.valueOf(v)

    @TypeConverter fun fromDayCountConvention(v: DayCountConvention?): String? = v?.name
    @TypeConverter fun toDayCountConvention(v: String?): DayCountConvention? = v?.let { DayCountConvention.valueOf(it) }

    @TypeConverter fun fromMonthlyToDailyRateMethod(v: MonthlyToDailyRateMethod?): String? = v?.name
    @TypeConverter fun toMonthlyToDailyRateMethod(v: String?): MonthlyToDailyRateMethod? =
        v?.let { MonthlyToDailyRateMethod.valueOf(it) }

    @TypeConverter fun fromBankDataSourceType(v: BankDataSourceType?): String? = v?.name
    @TypeConverter fun toBankDataSourceType(v: String?): BankDataSourceType? =
        v?.let { BankDataSourceType.valueOf(it) }

    @TypeConverter fun fromRecurringFrequency(v: RecurringFrequency): String = v.name
    @TypeConverter fun toRecurringFrequency(v: String): RecurringFrequency = RecurringFrequency.valueOf(v)
}
