package com.example.data.local.repository

import com.example.data.local.db.AppDatabase
import com.example.data.local.mapper.toDomain
import com.example.domain.ledger.AuditChainHasher
import com.example.domain.ledger.AuditChainVerificationResult
import com.example.domain.model.AuditLogEntry
import com.example.domain.repository.AuditLogRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomAuditLogRepository(
    db: AppDatabase,
) : AuditLogRepository {

    private val auditLogDao = db.financialAuditLogDao()

    override fun observeAuditLogs(): Flow<List<AuditLogEntry>> =
        auditLogDao.observeDescending().map { list -> list.map { it.toDomain() } }

    override suspend fun getAllLogsAscending(): List<AuditLogEntry> =
        auditLogDao.getAllAscending().map { it.toDomain() }

    override suspend fun verifyAuditChainIntegrity(): AuditChainVerificationResult {
        val logs = getAllLogsAscending()
        return AuditChainHasher.verifyChain(logs)
    }
}
