package com.example.data.local.repository

import androidx.room.withTransaction
import com.example.core.result.DomainValidationException
import com.example.core.result.PreviewIntegrityMismatchException
import com.example.core.result.UnconfirmedOperationException
import com.example.core.security.CanonicalSerializer
import com.example.core.security.Sha256Hasher
import com.example.data.local.db.AppDatabase
import com.example.data.local.entity.AccountEntity
import com.example.data.local.mapper.toDomain
import com.example.domain.model.Account
import com.example.domain.model.AccountType
import com.example.domain.model.ApprovalChallenge
import com.example.domain.model.ArchiveConfirmationReceipt
import com.example.domain.model.DeleteConfirmationReceipt
import com.example.domain.model.AuditActionType
import com.example.domain.repository.AccountRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

class RoomAccountRepository(
    private val db: AppDatabase,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : AccountRepository {

    private val accountDao = db.accountDao()
    private val auditWriter = AuditTrailWriter(db.financialAuditLogDao())

    override fun observeActiveAccounts(): Flow<List<Account>> =
        accountDao.observeActiveAccounts().map { list -> list.map { it.toDomain() } }

    override suspend fun getAccountById(accountId: Long): Account? =
        accountDao.getById(accountId)?.toDomain()

    override suspend fun createAccount(
        name: String,
        accountType: AccountType,
        openingBalanceKurus: Long,
        openingBalanceDateEpochDay: Long,
        isPrimary: Boolean,
    ): Account {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) throw DomainValidationException("Hesap adi bos olamaz.")

        val now = clockMillis()
        return db.withTransaction {
            val entity = AccountEntity(
                syncId = UUID.randomUUID().toString(),
                name = trimmed,
                accountType = accountType,
                openingBalanceKurus = openingBalanceKurus,
                openingBalanceDateEpochDay = openingBalanceDateEpochDay,
                currentBalanceKurus = openingBalanceKurus,
                isPrimary = isPrimary,
                createdAtMillis = now,
                updatedAtMillis = now,
            )
            val id = accountDao.insert(entity)
            val saved = entity.copy(id = id)
            auditWriter.append(
                entityType = ENTITY_ACCOUNT,
                entityId = id,
                actionType = AuditActionType.CREATE,
                summary = "Hesap olusturuldu: ${saved.name}",
                afterSnapshotJson = snapshot(saved),
                createdAtMillis = now,
            )
            saved.toDomain()
        }
    }

    override suspend fun prepareArchiveChallenge(accountId: Long): ApprovalChallenge {
        val existing = accountDao.getById(accountId)
            ?: throw DomainValidationException("Hesap bulunamadi: $accountId")
        if (existing.isArchived) throw DomainValidationException("Hesap zaten arsivlenmis.")
        return auditWriter.issueChallenge(
            entityType = ENTITY_ACCOUNT,
            entityId = accountId,
            updatedAtMillis = existing.updatedAtMillis,
            snapshotJson = snapshot(existing),
            nowMillis = clockMillis(),
        )
    }

    override suspend fun confirmArchiveAccount(receipt: ArchiveConfirmationReceipt) {
        if (receipt.challenge.entityType != ENTITY_ACCOUNT) {
            throw UnconfirmedOperationException("Arsivleme onay turu hesap ile uyusmuyor.")
        }
        if (receipt.confirmedAtMillis > receipt.challenge.expiresAtMillis) {
            throw PreviewIntegrityMismatchException("Arsivleme onay suresi dolmus.")
        }
        val reason = receipt.reason.trim()
        if (reason.isEmpty()) throw UnconfirmedOperationException("Arsivleme nedeni bos birakilamaz.")

        db.withTransaction {
            val existing = accountDao.getById(receipt.challenge.entityId)
                ?: throw DomainValidationException("Hesap bulunamadi: ${receipt.challenge.entityId}")
            if (existing.isArchived) throw DomainValidationException("Hesap zaten arsivlenmis.")

            val currentDigest = Sha256Hasher.sha256Hex(
                CanonicalSerializer.canonicalRecord(
                    "entityType" to ENTITY_ACCOUNT,
                    "entityId" to existing.id,
                    "updatedAtMillis" to existing.updatedAtMillis,
                    "snapshotJson" to snapshot(existing),
                )
            )
            if (existing.updatedAtMillis != receipt.challenge.expectedUpdatedAtMillis ||
                currentDigest != receipt.challenge.targetDigestSha256
            ) {
                throw PreviewIntegrityMismatchException(
                    "Hesap kaydi onay sirasinda degismis; yeniden onay gerekiyor."
                )
            }

            val now = receipt.confirmedAtMillis
            val updated = existing.copy(
                isArchived = true,
                archivedAtMillis = now,
                archiveReason = reason,
                updatedAtMillis = now,
            )
            accountDao.update(updated)
            auditWriter.append(
                entityType = ENTITY_ACCOUNT,
                entityId = existing.id,
                actionType = AuditActionType.ARCHIVE_CONFIRMED,
                summary = "Hesap kullanici onayiyla arsivlendi: ${existing.name}",
                beforeSnapshotJson = snapshot(existing),
                afterSnapshotJson = snapshot(updated),
                approvalDigestSha256 = receipt.challenge.targetDigestSha256,
                createdAtMillis = now,
            )
        }
    }

    override suspend fun updateAccount(
        accountId: Long,
        name: String,
        accountType: AccountType,
        isPrimary: Boolean,
    ): Account {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) throw DomainValidationException("Hesap adi bos olamaz.")
        val existing = accountDao.getById(accountId)
            ?: throw DomainValidationException("Hesap bulunamadi: $accountId")
        if (existing.isArchived) throw DomainValidationException("Hesap arsivlenmis; guncellenemez.")

        val now = clockMillis()
        val updated = existing.copy(
            name = trimmed,
            accountType = accountType,
            isPrimary = isPrimary,
            updatedAtMillis = now,
        )
        db.withTransaction {
            accountDao.update(updated)
            auditWriter.append(
                entityType = ENTITY_ACCOUNT,
                entityId = updated.id,
                actionType = AuditActionType.UPDATE,
                summary = "Hesap guncellendi: ${updated.name}",
                beforeSnapshotJson = snapshot(existing),
                afterSnapshotJson = snapshot(updated),
                createdAtMillis = now,
            )
        }
        return updated.toDomain()
    }

    override suspend fun prepareDeleteAccountChallenge(accountId: Long): ApprovalChallenge {
        val existing = assertAccountDeletable(accountId)
        return auditWriter.issueChallenge(
            entityType = ENTITY_ACCOUNT_DELETE,
            entityId = accountId,
            updatedAtMillis = existing.updatedAtMillis,
            snapshotJson = snapshot(existing),
            nowMillis = clockMillis(),
        )
    }

    override suspend fun confirmDeleteAccount(receipt: DeleteConfirmationReceipt) {
        if (receipt.challenge.entityType != ENTITY_ACCOUNT_DELETE) {
            throw UnconfirmedOperationException("Silme onay turu hesap ile uyusmuyor.")
        }
        if (receipt.confirmedAtMillis > receipt.challenge.expiresAtMillis) {
            throw PreviewIntegrityMismatchException("Silme onay suresi dolmus.")
        }

        db.withTransaction {
            val existing = assertAccountDeletable(receipt.challenge.entityId)

            val currentDigest = Sha256Hasher.sha256Hex(
                CanonicalSerializer.canonicalRecord(
                    "entityType" to ENTITY_ACCOUNT_DELETE,
                    "entityId" to existing.id,
                    "updatedAtMillis" to existing.updatedAtMillis,
                    "snapshotJson" to snapshot(existing),
                )
            )
            if (existing.updatedAtMillis != receipt.challenge.expectedUpdatedAtMillis ||
                currentDigest != receipt.challenge.targetDigestSha256
            ) {
                throw PreviewIntegrityMismatchException(
                    "Hesap kaydi onay sirasinda degismis; yeniden onay gerekiyor."
                )
            }

            val now = receipt.confirmedAtMillis
            val updated = existing.copy(
                isArchived = true,
                archivedAtMillis = now,
                archiveReason = null,
                updatedAtMillis = now,
            )
            accountDao.update(updated)
            auditWriter.append(
                entityType = ENTITY_ACCOUNT,
                entityId = existing.id,
                actionType = AuditActionType.DELETE,
                summary = "Hesap kullanici onayiyla silindi: ${existing.name}",
                beforeSnapshotJson = snapshot(existing),
                afterSnapshotJson = null,
                approvalDigestSha256 = receipt.challenge.targetDigestSha256,
                createdAtMillis = now,
            )
        }
    }

    private suspend fun assertAccountDeletable(accountId: Long): AccountEntity {
        val existing = accountDao.getById(accountId)
            ?: throw DomainValidationException("Hesap bulunamadi: $accountId")
        if (existing.isArchived) {
            throw DomainValidationException("Arsivlenmis hesap silinemez.")
        }
        if (existing.isPrimary) {
            throw DomainValidationException("Birincil hesap silinemez. Önce başka bir hesabı birincil yapın.")
        }
        val txCount = accountDao.countActiveTransactionsForAccount(accountId)
        if (txCount > 0) {
            throw DomainValidationException("Bu hesaba bağlı $txCount adet işlem bulunduğu için silinemez. Bunun yerine arşivleyin.")
        }
        val ruleCount = accountDao.countActiveRecurringRulesForAccount(accountId)
        if (ruleCount > 0) {
            throw DomainValidationException("Bu hesaba bağlı $ruleCount adet tekrarlayan kural bulunduğu için silinemez. Bunun yerine arşivleyin.")
        }
        return existing
    }

    private fun snapshot(e: AccountEntity): String = CanonicalSerializer.canonicalRecord(
        "id" to e.id,
        "name" to e.name,
        "accountType" to e.accountType.name,
        "openingBalanceKurus" to e.openingBalanceKurus,
        "openingBalanceDateEpochDay" to e.openingBalanceDateEpochDay,
        "currentBalanceKurus" to e.currentBalanceKurus,
        "isArchived" to e.isArchived,
    )

    companion object {
        const val ENTITY_ACCOUNT = "ACCOUNT"
        const val ENTITY_ACCOUNT_DELETE = "ACCOUNT_DELETE"
    }
}
