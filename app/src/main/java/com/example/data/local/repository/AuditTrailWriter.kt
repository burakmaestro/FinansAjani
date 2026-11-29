package com.example.data.local.repository

import java.util.UUID

import com.example.core.security.CanonicalSerializer
import com.example.core.security.Sha256Hasher
import com.example.data.local.dao.FinancialAuditLogDao
import com.example.data.local.entity.FinancialAuditLogEntity
import com.example.domain.ledger.AuditChainHasher
import com.example.domain.model.ApprovalChallenge
import com.example.domain.model.AuditActionType

internal class AuditTrailWriter(
    private val auditLogDao: FinancialAuditLogDao,
) {
    suspend fun append(
        entityType: String,
        entityId: Long,
        actionType: AuditActionType,
        summary: String,
        beforeSnapshotJson: String? = null,
        afterSnapshotJson: String? = null,
        approvalDigestSha256: String? = null,
        createdAtMillis: Long,
    ) {
        val previousHash = auditLogDao.getLatestEntrySha256()
        val entryHash = AuditChainHasher.computeEntrySha256(
            entityType = entityType,
            entityId = entityId,
            actionType = actionType.name,
            summary = summary,
            beforeSnapshotJson = beforeSnapshotJson,
            afterSnapshotJson = afterSnapshotJson,
            approvalDigestSha256 = approvalDigestSha256,
            previousEntrySha256 = previousHash,
            createdAtMillis = createdAtMillis,
        )
        auditLogDao.insert(
            FinancialAuditLogEntity(
                entityType = entityType,
                entityId = entityId,
                actionType = actionType,
                summary = summary,
                beforeSnapshotJson = beforeSnapshotJson,
                afterSnapshotJson = afterSnapshotJson,
                approvalDigestSha256 = approvalDigestSha256,
                previousEntrySha256 = previousHash,
                entrySha256 = entryHash,
                createdAtMillis = createdAtMillis,
            )
        )
    }

    fun issueChallenge(
        entityType: String,
        entityId: Long,
        updatedAtMillis: Long,
        snapshotJson: String,
        nowMillis: Long,
        ttlMillis: Long = DEFAULT_CHALLENGE_TTL_MILLIS,
    ): ApprovalChallenge {
        val canonical = CanonicalSerializer.canonicalRecord(
            "entityType" to entityType,
            "entityId" to entityId,
            "updatedAtMillis" to updatedAtMillis,
            "snapshotJson" to snapshotJson,
        )
        return ApprovalChallenge(
            entityType = entityType,
            entityId = entityId,
            expectedUpdatedAtMillis = updatedAtMillis,
            targetDigestSha256 = Sha256Hasher.sha256Hex(canonical),
            issuedAtMillis = nowMillis,
            expiresAtMillis = nowMillis + ttlMillis,
            nonce = UUID.randomUUID().toString(),
        )

    }

    companion object {
        const val DEFAULT_CHALLENGE_TTL_MILLIS = 15L * 60L * 1000L
    }
}
