package com.example.data.local.db

import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Installs SQLite-level triggers that enforce accounting, allocation, breakdown sum,
 * and append-only audit log invariants independently of repository callers.
 */
object SqliteIntegrityTriggers {

    fun installAll(db: SupportSQLiteDatabase) {
        installAuditImmutabilityTriggers(db)
        installTransactionInvariantTriggers(db)
        installLoanInstallmentInvariantTriggers(db)
        installCardPaymentAllocationInvariantTriggers(db)
    }

    private fun installAuditImmutabilityTriggers(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS prevent_audit_log_update
            BEFORE UPDATE ON financial_audit_logs
            BEGIN
                SELECT RAISE(ABORT, 'financial_audit_logs is append-only and cannot be updated');
            END;
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS prevent_audit_log_delete
            BEFORE DELETE ON financial_audit_logs
            BEGIN
                SELECT RAISE(ABORT, 'financial_audit_logs is append-only and cannot be deleted');
            END;
            """.trimIndent()
        )
    }

    private fun installTransactionInvariantTriggers(db: SupportSQLiteDatabase) {
        val body = """
            SELECT CASE
                WHEN NEW.amountKurus <= 0 THEN
                    RAISE(ABORT, 'transactions.amountKurus must be positive')
                WHEN NEW.type = 'CARD_PAYMENT' AND (NEW.accountId IS NULL OR NEW.cardId IS NULL OR NEW.loanId IS NOT NULL) THEN
                    RAISE(ABORT, 'CARD_PAYMENT requires non-null accountId, non-null cardId, and null loanId')
                WHEN NEW.type IN ('INCOME', 'CASH_EXPENSE') AND NEW.accountId IS NULL THEN
                    RAISE(ABORT, 'INCOME and CASH_EXPENSE require non-null accountId')
                WHEN NEW.type = 'CARD_PURCHASE' AND NEW.cardId IS NULL THEN
                    RAISE(ABORT, 'CARD_PURCHASE requires non-null cardId')
                WHEN NEW.type = 'LOAN_PAYMENT' AND (NEW.accountId IS NULL OR NEW.loanId IS NULL) THEN
                    RAISE(ABORT, 'LOAN_PAYMENT requires non-null accountId and loanId')
                WHEN NEW.breakdownPrecision = 'VERIFIED_EXACT' AND (
                    NEW.exactPrincipalKurus IS NULL OR
                    NEW.exactInterestKurus IS NULL OR
                    NEW.exactKkdfKurus IS NULL OR
                    NEW.exactBsmvKurus IS NULL OR
                    NEW.exactPrincipalKurus < 0 OR
                    NEW.exactInterestKurus < 0 OR
                    NEW.exactKkdfKurus < 0 OR
                    NEW.exactBsmvKurus < 0 OR
                    (NEW.exactPrincipalKurus + NEW.exactInterestKurus + NEW.exactKkdfKurus + NEW.exactBsmvKurus) != NEW.amountKurus
                ) THEN
                    RAISE(ABORT, 'VERIFIED_EXACT transaction breakdown must sum to amountKurus')
                WHEN NEW.breakdownPrecision = 'NONE' AND (
                    NEW.exactPrincipalKurus IS NOT NULL OR
                    NEW.exactInterestKurus IS NOT NULL OR
                    NEW.exactKkdfKurus IS NOT NULL OR
                    NEW.exactBsmvKurus IS NOT NULL OR
                    NEW.estimatedPrincipalKurus IS NOT NULL OR
                    NEW.estimatedInterestKurus IS NOT NULL OR
                    NEW.estimatedKkdfKurus IS NOT NULL OR
                    NEW.estimatedBsmvKurus IS NOT NULL
                ) THEN
                    RAISE(ABORT, 'NONE breakdownPrecision cannot store component amounts')
                WHEN NEW.breakdownPrecision = 'ESTIMATED' AND (
                    NEW.exactPrincipalKurus IS NOT NULL OR
                    NEW.exactInterestKurus IS NOT NULL OR
                    NEW.exactKkdfKurus IS NOT NULL OR
                    NEW.exactBsmvKurus IS NOT NULL
                ) THEN
                    RAISE(ABORT, 'ESTIMATED breakdownPrecision cannot populate exact columns')
            END;
        """.trimIndent()

        db.execSQL("CREATE TRIGGER IF NOT EXISTS enforce_tx_invariants_insert BEFORE INSERT ON transactions BEGIN $body END;")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS enforce_tx_invariants_update BEFORE UPDATE ON transactions BEGIN $body END;")
    }

    private fun installLoanInstallmentInvariantTriggers(db: SupportSQLiteDatabase) {
        val body = """
            SELECT CASE
                WHEN NEW.installmentAmountKurus <= 0 THEN
                    RAISE(ABORT, 'loan_installments.installmentAmountKurus must be positive')
                WHEN NEW.breakdownPrecision = 'VERIFIED_EXACT' AND (
                    NEW.exactPrincipalKurus IS NULL OR
                    NEW.exactInterestKurus IS NULL OR
                    NEW.exactKkdfKurus IS NULL OR
                    NEW.exactBsmvKurus IS NULL OR
                    NEW.exactPrincipalKurus < 0 OR
                    NEW.exactInterestKurus < 0 OR
                    NEW.exactKkdfKurus < 0 OR
                    NEW.exactBsmvKurus < 0 OR
                    (NEW.exactPrincipalKurus + NEW.exactInterestKurus + NEW.exactKkdfKurus + NEW.exactBsmvKurus) != NEW.installmentAmountKurus
                ) THEN
                    RAISE(ABORT, 'VERIFIED_EXACT installment breakdown must sum to installmentAmountKurus')
                WHEN NEW.breakdownPrecision = 'NONE' AND (
                    NEW.exactPrincipalKurus IS NOT NULL OR
                    NEW.exactInterestKurus IS NOT NULL OR
                    NEW.exactKkdfKurus IS NOT NULL OR
                    NEW.exactBsmvKurus IS NOT NULL OR
                    NEW.estimatedPrincipalKurus IS NOT NULL OR
                    NEW.estimatedInterestKurus IS NOT NULL OR
                    NEW.estimatedKkdfKurus IS NOT NULL OR
                    NEW.estimatedBsmvKurus IS NOT NULL
                ) THEN
                    RAISE(ABORT, 'NONE installment cannot store breakdown components')
                WHEN NEW.breakdownPrecision = 'ESTIMATED' AND (
                    NEW.exactPrincipalKurus IS NOT NULL OR
                    NEW.exactInterestKurus IS NOT NULL OR
                    NEW.exactKkdfKurus IS NOT NULL OR
                    NEW.exactBsmvKurus IS NOT NULL
                ) THEN
                    RAISE(ABORT, 'ESTIMATED installment cannot populate exact columns')
            END;
        """.trimIndent()

        db.execSQL("CREATE TRIGGER IF NOT EXISTS enforce_installment_invariants_insert BEFORE INSERT ON loan_installments BEGIN $body END;")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS enforce_installment_invariants_update BEFORE UPDATE ON loan_installments BEGIN $body END;")
    }

    private fun installCardPaymentAllocationInvariantTriggers(db: SupportSQLiteDatabase) {
        val insertBody = """
            SELECT CASE
                WHEN NEW.allocatedAmountKurus <= 0 THEN
                    RAISE(ABORT, 'allocatedAmountKurus must be positive')
                WHEN NEW.allocationPrecision = 'VERIFIED_EXACT' AND NEW.statementId IS NULL THEN
                    RAISE(ABORT, 'VERIFIED_EXACT allocation requires non-null statementId')
                WHEN NOT EXISTS (
                    SELECT 1 FROM transactions t
                    WHERE t.id = NEW.paymentTransactionId
                      AND t.type = 'CARD_PAYMENT'
                      AND t.cardId = NEW.cardId
                      AND t.isArchived = 0
                ) THEN
                    RAISE(ABORT, 'Allocation paymentTransactionId must be an active CARD_PAYMENT on the same cardId')
                WHEN NEW.statementId IS NOT NULL AND NOT EXISTS (
                    SELECT 1 FROM credit_card_statements s
                    WHERE s.id = NEW.statementId
                      AND s.cardId = NEW.cardId
                      AND s.isArchived = 0
                ) THEN
                    RAISE(ABORT, 'Allocation statementId must belong to the same cardId')
                WHEN NEW.isArchived = 0 AND (
                    (SELECT COALESCE(SUM(a.allocatedAmountKurus), 0)
                     FROM card_payment_allocations a
                     WHERE a.paymentTransactionId = NEW.paymentTransactionId
                       AND a.isArchived = 0) + NEW.allocatedAmountKurus
                ) > (SELECT t.amountKurus FROM transactions t WHERE t.id = NEW.paymentTransactionId) THEN
                    RAISE(ABORT, 'Total allocated amount exceeds CARD_PAYMENT transaction amount')
                WHEN NEW.isArchived = 0 AND NEW.statementId IS NOT NULL AND NEW.allocationPrecision = 'VERIFIED_EXACT' AND (
                    (SELECT COALESCE(SUM(a.allocatedAmountKurus), 0)
                     FROM card_payment_allocations a
                     WHERE a.statementId = NEW.statementId
                       AND a.isArchived = 0
                       AND a.allocationPrecision = 'VERIFIED_EXACT') + NEW.allocatedAmountKurus
                ) > (SELECT s.openingRemainingDebtKurus FROM credit_card_statements s WHERE s.id = NEW.statementId) THEN
                    RAISE(ABORT, 'Verified allocations exceed statement remaining debt')
            END;
        """.trimIndent()

        val updateBody = """
            SELECT CASE
                WHEN NEW.allocatedAmountKurus <= 0 THEN
                    RAISE(ABORT, 'allocatedAmountKurus must be positive')
                WHEN NEW.allocationPrecision = 'VERIFIED_EXACT' AND NEW.statementId IS NULL THEN
                    RAISE(ABORT, 'VERIFIED_EXACT allocation requires non-null statementId')
                WHEN NOT EXISTS (
                    SELECT 1 FROM transactions t
                    WHERE t.id = NEW.paymentTransactionId
                      AND t.type = 'CARD_PAYMENT'
                      AND t.cardId = NEW.cardId
                      AND t.isArchived = 0
                ) THEN
                    RAISE(ABORT, 'Allocation paymentTransactionId must be an active CARD_PAYMENT on the same cardId')
                WHEN NEW.statementId IS NOT NULL AND NOT EXISTS (
                    SELECT 1 FROM credit_card_statements s
                    WHERE s.id = NEW.statementId
                      AND s.cardId = NEW.cardId
                      AND s.isArchived = 0
                ) THEN
                    RAISE(ABORT, 'Allocation statementId must belong to the same cardId')
                WHEN NEW.isArchived = 0 AND (
                    (SELECT COALESCE(SUM(a.allocatedAmountKurus), 0)
                     FROM card_payment_allocations a
                     WHERE a.paymentTransactionId = NEW.paymentTransactionId
                       AND a.isArchived = 0
                       AND a.id != NEW.id) + NEW.allocatedAmountKurus
                ) > (SELECT t.amountKurus FROM transactions t WHERE t.id = NEW.paymentTransactionId) THEN
                    RAISE(ABORT, 'Total allocated amount exceeds CARD_PAYMENT transaction amount')
                WHEN NEW.isArchived = 0 AND NEW.statementId IS NOT NULL AND NEW.allocationPrecision = 'VERIFIED_EXACT' AND (
                    (SELECT COALESCE(SUM(a.allocatedAmountKurus), 0)
                     FROM card_payment_allocations a
                     WHERE a.statementId = NEW.statementId
                       AND a.isArchived = 0
                       AND a.allocationPrecision = 'VERIFIED_EXACT'
                       AND a.id != NEW.id) + NEW.allocatedAmountKurus
                ) > (SELECT s.openingRemainingDebtKurus FROM credit_card_statements s WHERE s.id = NEW.statementId) THEN
                    RAISE(ABORT, 'Verified allocations exceed statement remaining debt')
            END;
        """.trimIndent()

        db.execSQL("CREATE TRIGGER IF NOT EXISTS enforce_allocation_invariants_insert BEFORE INSERT ON card_payment_allocations BEGIN $insertBody END;")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS enforce_allocation_invariants_update BEFORE UPDATE ON card_payment_allocations BEGIN $updateBody END;")
    }
}
