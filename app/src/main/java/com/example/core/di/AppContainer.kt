package com.example.core.di

import android.content.Context
import com.example.ai.AIService
import com.example.core.backup.DatabaseBackupManager
import com.example.core.ai.AiQuotaManager
import com.example.data.local.db.AppDatabase
import com.example.data.local.repository.RoomAccountRepository
import com.example.data.local.repository.RoomAuditLogRepository
import com.example.data.local.repository.RoomDebtRepository
import com.example.data.local.repository.RoomSpreadsheetImportRepository
import com.example.data.local.repository.RoomTransactionRepository
import com.example.domain.repository.AccountRepository
import com.example.domain.repository.AuditLogRepository
import com.example.domain.repository.DebtRepository
import com.example.domain.repository.SpreadsheetImportRepository
import com.example.domain.repository.TransactionRepository

class AppContainer(context: Context) {
    val database: AppDatabase by lazy { AppDatabase.create(context) }
    val accountRepository: AccountRepository by lazy { RoomAccountRepository(database) }
    val debtRepository: DebtRepository by lazy { RoomDebtRepository(database) }
    val transactionRepository: TransactionRepository by lazy { RoomTransactionRepository(database) }
    val spreadsheetImportRepository: SpreadsheetImportRepository by lazy {
        RoomSpreadsheetImportRepository(database)
    }
    val auditLogRepository: AuditLogRepository by lazy { RoomAuditLogRepository(database) }
    val databaseBackupManager: DatabaseBackupManager by lazy { DatabaseBackupManager(context) }
    val aiQuotaManager: AiQuotaManager by lazy { AiQuotaManager(context.applicationContext) }
    val aiService: AIService by lazy {
        AIService(accountRepository, debtRepository, transactionRepository, aiQuotaManager)
    }
}
