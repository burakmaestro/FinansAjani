package com.example.domain.model

enum class AccountType {
    BANK_CHECKING,
    CASH,
    SAVINGS,
}

enum class LoanCategory {
    PERSONAL_NEED,
    MORTGAGE,
    VEHICLE,
    CONSUMER_FINANCE,
}

enum class LoanStatus {
    ACTIVE,
    CLOSED_EARLY,
    PAID_OFF,
}

enum class LoanPrincipalStatus {
    UNAVAILABLE,
    VERIFIED_UP_TO_DATE,
    STALE_UNVERIFIED_PAYMENT,
}

enum class DataPrecision {
    NONE,
    ESTIMATED,
    VERIFIED_EXACT,
}

enum class InstallmentStatus {
    PLANNED,
    PAID,
    CLOSED_EARLY,
}

enum class StatementReconciliationStatus {
    VERIFIED_EXACT,
    UNALLOCATED_PAYMENT_PENDING,
    SNAPSHOT_WITHOUT_CYCLE_DATES,
}

enum class AllocationPrecision {
    UNALLOCATED,
    ESTIMATED,
    VERIFIED_EXACT,
}

enum class TransactionType {
    INCOME,
    CASH_EXPENSE,
    CARD_PURCHASE,
    CARD_PAYMENT,
    LOAN_PAYMENT;

    /**
     * Computed solely from transaction type; never persisted as a mutable column.
     * CARD_PAYMENT is an intra-balance transfer and never counts as a second expense.
     */
    val countsAsDirectExpense: Boolean
        get() = this == CASH_EXPENSE || this == CARD_PURCHASE
}

enum class TransactionSource {
    MANUAL,
    XLSX_IMPORT,
    CSV_IMPORT,
    RECURRING,
}

enum class SpreadsheetFormat {
    XLSX,
    CSV,
}

enum class ImportBatchStatus {
    PREVIEW_PENDING,
    COMMITTED,
    EXPIRED,
    CANCELLED,
}

enum class AuditActionType {
    CREATE,
    UPDATE,
    DELETE,
    LEDGER_RECALCULATED,
    PENDING_HOLD_VERIFIED,
    CARD_PAYMENT_ALLOCATED,
    LOAN_BREAKDOWN_VERIFIED,
    IMPORT_PREVIEW_COMMITTED,
    ARCHIVE_CONFIRMED,
}

enum class DayCountConvention {
    ACTUAL_365,
    ACTUAL_360,
    THIRTY_360,
}

enum class MonthlyToDailyRateMethod {
    ANNUALIZED_SIMPLE_12X,
    ACTUAL_CALENDAR_MONTH_DIVISOR,
    THIRTY_DAY_DIVISOR,
    COMPOUND_EQUIVALENT_FROM_MONTHLY,
}

enum class BankDataSourceType {
    BANK_PORTAL_OR_BRANCH_QUOTE,
    SIGNED_CONTRACT_DOCUMENT,
    BANK_PAYMENT_SCHEDULE,
    OFFICIAL_BANK_STATEMENT,
    SPREADSHEET_IMPORT_UNVERIFIED,
    USER_MANUAL_ENTRY,
}

enum class RecurringFrequency {
    MONTHLY,
    BIWEEKLY,
    WEEKLY,
    QUARTERLY,
    YEARLY,
}

