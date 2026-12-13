package com.example.data.local.repository

import androidx.room.withTransaction
import com.example.core.rates.TaxParameters
import com.example.core.result.DomainValidationException
import com.example.core.result.InvalidInstallmentBreakdownException
import com.example.core.result.PreviewIntegrityMismatchException
import com.example.core.result.UnconfirmedOperationException
import com.example.core.security.CanonicalSerializer
import com.example.core.security.Sha256Hasher
import com.example.data.local.db.AppDatabase
import com.example.data.local.entity.CardInstallmentEntity
import com.example.data.local.entity.CardPaymentAllocationEntity
import com.example.data.local.entity.CreditCardEntity
import com.example.data.local.entity.CreditCardStatementEntity
import com.example.data.local.entity.LoanEntity
import com.example.data.local.entity.LoanInstallmentEntity
import com.example.data.local.entity.RecurringRuleEntity
import com.example.data.local.mapper.toDomain
import com.example.domain.ledger.CardLedgerRecalculator
import com.example.domain.ledger.LoanLedgerRecalculator
import com.example.domain.model.ApprovalChallenge
import com.example.domain.model.ArchiveConfirmationReceipt
import com.example.domain.model.AuditActionType
import com.example.domain.model.CardInstallment
import com.example.domain.model.CreditCard
import com.example.domain.model.CreditCardStatement
import com.example.domain.model.DataPrecision
import com.example.domain.model.DeleteConfirmationReceipt
import com.example.domain.model.EstimatedPaymentBreakdown
import com.example.domain.model.ExactPaymentBreakdown
import com.example.domain.model.InstallmentStatus
import com.example.domain.model.Loan
import com.example.domain.model.LoanCategory
import com.example.domain.model.LoanInstallment
import com.example.domain.model.LoanPrincipalStatus
import com.example.domain.model.RecurringRule
import com.example.domain.model.StatementReconciliationStatus
import com.example.domain.model.TransactionType
import com.example.domain.repository.DebtRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock


class RoomDebtRepository(
    private val db: AppDatabase,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : DebtRepository {

    private val loanDao = db.loanDao()
    private val installmentDao = db.loanInstallmentDao()
    private val mutex = Mutex()
    private val consumedNonces = mutableSetOf<String>()


    private val cardDao = db.creditCardDao()
    private val statementDao = db.creditCardStatementDao()
    private val cardInstallmentDao = db.cardInstallmentDao()
    private val cardPaymentAllocationDao = db.cardPaymentAllocationDao()
    private val recurringRuleDao = db.recurringRuleDao()
    private val transactionDao = db.transactionDao()
    private val auditWriter = AuditTrailWriter(db.financialAuditLogDao())

    override fun observeActiveLoans(): Flow<List<Loan>> =
        loanDao.observeActiveLoans().map { list -> list.map { it.toDomain() } }

    override fun observeInstallmentsForLoan(loanId: Long): Flow<List<LoanInstallment>> =
        installmentDao.observeForLoan(loanId).map { list -> list.map { it.toDomain() } }
    private suspend fun consumeChallenge(challenge: ApprovalChallenge) {
        val now = clockMillis()
        if (now > challenge.expiresAtMillis) {
            throw PreviewIntegrityMismatchException("Onay suresi dolmus.")
        }
        if (now < challenge.issuedAtMillis) {
            throw DomainValidationException("Sistem saati gecersiz (challenge tarihinden once).")
        }
        mutex.withLock {
            if (!consumedNonces.add(challenge.nonce)) {
                throw UnconfirmedOperationException("Bu onay kodu zaten kullanilmis veya gecersiz.")
            }
        }
    }



    override fun observeActiveCreditCards(): Flow<List<CreditCard>> =
        cardDao.observeActiveCards().map { list -> list.map { it.toDomain() } }

    override fun observeStatementsForCard(cardId: Long): Flow<List<CreditCardStatement>> =
        statementDao.observeForCard(cardId).map { list -> list.map { it.toDomain() } }

    override fun observeCardInstallments(cardId: Long): Flow<List<CardInstallment>> =
        cardInstallmentDao.observeForCard(cardId).map { list -> list.map { it.toDomain() } }

    override suspend fun createLoan(
        name: String,
        loanCategory: LoanCategory?,
        openingVerifiedPrincipalKurus: Long?,
        openingPrincipalDateEpochDay: Long?,
        monthlyInstallmentKurus: Long,
        reportedClosureAmountKurus: Long?,
        closureQuoteDateEpochDay: Long?,
        monthlyInterestRateBps: Int?,
        taxParameters: TaxParameters,
        earlyClosureFeeOrDiscountBps: Int?,
        paymentDayOfMonth: Int?,
        plannedInstallmentYearMonths: List<String>,
    ): Loan {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) throw DomainValidationException("Kredi adi bos olamaz.")
        if (monthlyInstallmentKurus <= 0L) throw DomainValidationException("Aylik taksit tutari pozitif olmalidir.")
        if (openingVerifiedPrincipalKurus != null && openingVerifiedPrincipalKurus < 0L) {
            throw DomainValidationException("Anapara negatif olamaz.")
        }

        val now = clockMillis()
        val initialPrincipalStatus = if (openingVerifiedPrincipalKurus != null) {
            LoanPrincipalStatus.VERIFIED_UP_TO_DATE
        } else {
            LoanPrincipalStatus.UNAVAILABLE
        }
        val scheduledTotal = monthlyInstallmentKurus * plannedInstallmentYearMonths.size

        return db.withTransaction {
            val loanEntity = LoanEntity(
                syncId = UUID.randomUUID().toString(),
                name = trimmed,
                loanCategory = loanCategory,
                openingVerifiedPrincipalKurus = openingVerifiedPrincipalKurus,
                openingPrincipalDateEpochDay = openingPrincipalDateEpochDay,
                verifiedRemainingPrincipalKurus = openingVerifiedPrincipalKurus,
                principalBalanceStatus = initialPrincipalStatus,
                monthlyInstallmentKurus = monthlyInstallmentKurus,
                totalScheduledRemainingKurus = scheduledTotal,
                reportedClosureAmountKurus = reportedClosureAmountKurus,
                closureQuoteDateEpochDay = closureQuoteDateEpochDay,
                monthlyInterestRateBps = monthlyInterestRateBps,
                kkdfRateBps = taxParameters.kkdfRateBps,
                bsmvRateBps = taxParameters.bsmvRateBps,
                earlyClosureFeeOrDiscountBps = earlyClosureFeeOrDiscountBps,
                remainingMonths = plannedInstallmentYearMonths.size,
                paymentDayOfMonth = paymentDayOfMonth,
                createdAtMillis = now,
                updatedAtMillis = now,
            )
            val loanId = loanDao.insert(loanEntity)
            if (plannedInstallmentYearMonths.isNotEmpty()) {
                installmentDao.insertAll(
                    plannedInstallmentYearMonths.map { ym ->
                        LoanInstallmentEntity(
                            loanId = loanId,
                            yearMonth = ym,
                            installmentAmountKurus = monthlyInstallmentKurus,
                            breakdownPrecision = DataPrecision.NONE,
                            updatedAtMillis = now,
                        )
                    }
                )
            }
            val saved = loanEntity.copy(id = loanId)
            auditWriter.append(
                entityType = ENTITY_LOAN,
                entityId = loanId,
                actionType = AuditActionType.CREATE,
                summary = "Kredi tanimlandi: ${saved.name}",
                afterSnapshotJson = loanSnapshot(saved),
                createdAtMillis = now,
            )
            saved.toDomain()
        }
    }

    override suspend fun setLoanInstallmentExactBreakdown(
        installmentId: Long,
        exactBreakdown: ExactPaymentBreakdown,
    ): LoanInstallment {
        val now = clockMillis()
        return db.withTransaction {
            val existing = installmentDao.getById(installmentId)
                ?: throw DomainValidationException("Kredi taksiti bulunamadi: $installmentId")
            exactBreakdown.validateTotalEquals(existing.installmentAmountKurus)

            val updated = existing.copy(
                breakdownPrecision = DataPrecision.VERIFIED_EXACT,
                exactPrincipalKurus = exactBreakdown.principalKurus,
                exactInterestKurus = exactBreakdown.interestKurus,
                exactKkdfKurus = exactBreakdown.kkdfKurus,
                exactBsmvKurus = exactBreakdown.bsmvKurus,
                updatedAtMillis = now,
            )
            installmentDao.update(updated)
            auditWriter.append(
                entityType = ENTITY_LOAN_INSTALLMENT,
                entityId = installmentId,
                actionType = AuditActionType.LOAN_BREAKDOWN_VERIFIED,
                summary = "Taksit kesin kirilimi kaydedildi: ${existing.yearMonth}",
                beforeSnapshotJson = installmentSnapshot(existing),
                afterSnapshotJson = installmentSnapshot(updated),
                createdAtMillis = now,
            )
            updated.toDomain()
        }
    }

    override suspend fun setLoanInstallmentEstimatedBreakdown(
        installmentId: Long,
        estimatedBreakdown: EstimatedPaymentBreakdown,
    ): LoanInstallment {
        val now = clockMillis()
        return db.withTransaction {
            val existing = installmentDao.getById(installmentId)
                ?: throw DomainValidationException("Kredi taksiti bulunamadi: $installmentId")
            if (existing.breakdownPrecision == DataPrecision.VERIFIED_EXACT) {
                throw InvalidInstallmentBreakdownException(
                    "Kesinlesmis (VERIFIED_EXACT) taksit kirilimi tahmini veriyle ezilemez."
                )
            }

            val updated = existing.copy(
                breakdownPrecision = DataPrecision.ESTIMATED,
                exactPrincipalKurus = null,
                exactInterestKurus = null,
                exactKkdfKurus = null,
                exactBsmvKurus = null,
                estimatedPrincipalKurus = estimatedBreakdown.principalKurus,
                estimatedInterestKurus = estimatedBreakdown.interestKurus,
                estimatedKkdfKurus = estimatedBreakdown.kkdfKurus,
                estimatedBsmvKurus = estimatedBreakdown.bsmvKurus,
                updatedAtMillis = now,
            )
            installmentDao.update(updated)
            auditWriter.append(
                entityType = ENTITY_LOAN_INSTALLMENT,
                entityId = installmentId,
                actionType = AuditActionType.UPDATE,
                summary = "Taksit tahmini kirilimi kaydedildi: ${existing.yearMonth}",
                beforeSnapshotJson = installmentSnapshot(existing),
                afterSnapshotJson = installmentSnapshot(updated),
                createdAtMillis = now,
            )
            updated.toDomain()
        }
    }

    override suspend fun createCreditCard(
        bankName: String,
        cardLimitKurus: Long,
        openingDebtKurus: Long,
        openingDebtDateEpochDay: Long,
        availableLimitKurus: Long,
        estimatedLimitGapKurus: Long?,
        verifiedPendingAuthorizationKurus: Long?,
        taxParameters: TaxParameters,
        minPaymentRateBps: Int?,
        contractualInterestRateBps: Int?,
        defaultInterestRateBps: Int?,
        statementDay: Int?,
        dueDay: Int?,
    ): CreditCard {
        val trimmed = bankName.trim()
        if (trimmed.isEmpty()) throw DomainValidationException("Kart adi bos olamaz.")
        if (cardLimitKurus < 0L) throw DomainValidationException("Kart limiti negatif olamaz.")

        val precision = when {
            verifiedPendingAuthorizationKurus != null -> DataPrecision.VERIFIED_EXACT
            estimatedLimitGapKurus != null -> DataPrecision.ESTIMATED
            else -> DataPrecision.NONE
        }
        val now = clockMillis()

        return db.withTransaction {
            val entity = CreditCardEntity(
                syncId = UUID.randomUUID().toString(),
                bankName = trimmed,
                cardLimitKurus = cardLimitKurus,
                openingDebtKurus = openingDebtKurus,
                openingDebtDateEpochDay = openingDebtDateEpochDay,
                totalDebtKurus = openingDebtKurus,
                availableLimitKurus = availableLimitKurus,
                estimatedLimitGapKurus = estimatedLimitGapKurus,
                verifiedPendingAuthorizationKurus = verifiedPendingAuthorizationKurus,
                pendingAuthorizationPrecision = precision,
                minPaymentRateBps = minPaymentRateBps,
                contractualInterestRateBps = contractualInterestRateBps,
                defaultInterestRateBps = defaultInterestRateBps,
                kkdfRateBps = taxParameters.kkdfRateBps,
                bsmvRateBps = taxParameters.bsmvRateBps,
                statementDay = statementDay,
                dueDay = dueDay,
                createdAtMillis = now,
                updatedAtMillis = now,
            )
            val id = cardDao.insert(entity)
            val saved = entity.copy(id = id)
            auditWriter.append(
                entityType = ENTITY_CARD,
                entityId = id,
                actionType = AuditActionType.CREATE,
                summary = "Kredi karti tanimlandi: ${saved.bankName}",
                afterSnapshotJson = cardSnapshot(saved),
                createdAtMillis = now,
            )
            saved.toDomain()
        }
    }

    override suspend fun createCreditCardStatement(
        cardId: Long,
        statementPeriodLabel: String?,
        statementDateEpochDay: Long?,
        dueDateEpochDay: Long?,
        statementTotalKurus: Long?,
        minimumPaymentKurus: Long?,
        openingRemainingDebtKurus: Long,
    ): CreditCardStatement {
        if (openingRemainingDebtKurus < 0L) {
            throw DomainValidationException("Ekstre kalan borcu negatif olamaz.")
        }
        val now = clockMillis()
        return db.withTransaction {
            val card = cardDao.getById(cardId)
                ?: throw DomainValidationException("Kredi karti bulunamadi: $cardId")
            if (card.isArchived) throw DomainValidationException("Arsivlenmis karta ekstre eklenemez.")

            val status = if (statementDateEpochDay != null && dueDateEpochDay != null && statementTotalKurus != null) {
                StatementReconciliationStatus.VERIFIED_EXACT
            } else {
                StatementReconciliationStatus.SNAPSHOT_WITHOUT_CYCLE_DATES
            }

            val entity = CreditCardStatementEntity(
                syncId = UUID.randomUUID().toString(),
                cardId = cardId,
                statementPeriodLabel = statementPeriodLabel,
                statementDateEpochDay = statementDateEpochDay,
                dueDateEpochDay = dueDateEpochDay,
                statementTotalKurus = statementTotalKurus,
                minimumPaymentKurus = minimumPaymentKurus,
                openingRemainingDebtKurus = openingRemainingDebtKurus,
                verifiedRemainingDebtKurus = openingRemainingDebtKurus,
                estimatedRemainingDebtKurus = null,
                reconciliationStatus = status,
                createdAtMillis = now,
                updatedAtMillis = now,
            )
            val id = statementDao.insert(entity)
            val saved = entity.copy(id = id)
            auditWriter.append(
                entityType = ENTITY_CARD_STATEMENT,
                entityId = id,
                actionType = AuditActionType.CREATE,
                summary = "Kart ekstresi olusturuldu (cardId=$cardId)",
                afterSnapshotJson = statementSnapshot(saved),
                createdAtMillis = now,
            )
            saved.toDomain()
        }
    }

    override suspend fun verifyCreditCardPendingHold(
        cardId: Long,
        verifiedPendingAuthorizationKurus: Long,
        note: String?,
    ): CreditCard {
        if (verifiedPendingAuthorizationKurus < 0L) {
            throw DomainValidationException("Provizyon/bloke tutari negatif olamaz.")
        }
        val now = clockMillis()
        return db.withTransaction {
            val existing = cardDao.getById(cardId)
                ?: throw DomainValidationException("Kredi karti bulunamadi: $cardId")
            if (existing.isArchived) throw DomainValidationException("Arsivlenmis kart guncellenemez.")

            val updatedBeforeReplay = existing.copy(
                verifiedPendingAuthorizationKurus = verifiedPendingAuthorizationKurus,
                pendingAuthorizationPrecision = DataPrecision.VERIFIED_EXACT,
                pendingAuthorizationNote = note,
                updatedAtMillis = now,
            )
            val cardTxs = transactionDao.getActiveForCardChronological(cardId).map { it.toDomain() }
            val replay = CardLedgerRecalculator.recalculate(updatedBeforeReplay.toDomain(), cardTxs)
            val finalCard = updatedBeforeReplay.copy(
                totalDebtKurus = replay.finalTotalDebtKurus,
                availableLimitKurus = replay.finalAvailableLimitKurus,
            )
            cardDao.update(finalCard)
            auditWriter.append(
                entityType = ENTITY_CARD,
                entityId = cardId,
                actionType = AuditActionType.PENDING_HOLD_VERIFIED,
                summary = "Kart provizyon/bloke tutari kullanici tarafindan dogrulandi: ${existing.bankName}",
                beforeSnapshotJson = cardSnapshot(existing),
                afterSnapshotJson = cardSnapshot(finalCard),
                createdAtMillis = now,
            )
            finalCard.toDomain()
        }
    }

    override suspend fun addCardInstallment(
        cardId: Long,
        description: String,
        totalAmountKurus: Long,
        monthlyAmountKurus: Long,
        totalInstallments: Int,
        remainingInstallments: Int,
        startYearMonth: String,
    ): CardInstallment {
        val trimmed = description.trim()
        if (trimmed.isEmpty()) throw DomainValidationException("Taksit aciklamasi bos olamaz.")
        if (totalAmountKurus <= 0L || monthlyAmountKurus <= 0L) {
            throw DomainValidationException("Taksit tutarlari pozitif olmalidir.")
        }
        if (remainingInstallments < 0 || remainingInstallments > totalInstallments) {
            throw DomainValidationException("Kalan taksit sayisi gecersiz.")
        }
        val now = clockMillis()
        return db.withTransaction {
            val card = cardDao.getById(cardId)
                ?: throw DomainValidationException("Kredi karti bulunamadi: $cardId")
            if (card.isArchived) throw DomainValidationException("Arsivlenmis karta taksit eklenemez.")

            val entity = CardInstallmentEntity(
                syncId = UUID.randomUUID().toString(),
                cardId = cardId,
                description = trimmed,
                totalAmountKurus = totalAmountKurus,
                monthlyAmountKurus = monthlyAmountKurus,
                totalInstallments = totalInstallments,
                remainingInstallments = remainingInstallments,
                startYearMonth = startYearMonth,
            )
            val id = cardInstallmentDao.insert(entity)
            val saved = entity.copy(id = id)
            auditWriter.append(
                entityType = ENTITY_CARD_INSTALLMENT,
                entityId = id,
                actionType = AuditActionType.CREATE,
                summary = "Kart taksiti eklendi: ${saved.description}",
                afterSnapshotJson = CanonicalSerializer.canonicalRecord(
                    "id" to id,
                    "cardId" to cardId,
                    "monthlyAmountKurus" to monthlyAmountKurus,
                    "remainingInstallments" to remainingInstallments,
                ),
                createdAtMillis = now,
            )
            saved.toDomain()
        }
    }

    override fun observeActiveRecurringRules(): Flow<List<RecurringRule>> =
        recurringRuleDao.observeActive().map { list -> list.map { it.toDomain() } }

    override suspend fun createRecurringRule(
        title: String,
        type: TransactionType,
        category: String,
        amountKurus: Long,
        dayOfMonth: Int,
        accountId: Long?,
        cardId: Long?,
    ): RecurringRule {
        if (title.trim().isEmpty()) throw DomainValidationException("Tekrarli kalem basligi bos olamaz.")
        if (amountKurus <= 0L) throw DomainValidationException("Tutar pozitif olmalidir.")
        if (dayOfMonth !in 1..31) throw DomainValidationException("Ayin gunu 1-31 arasinda olmalidir.")
        val now = clockMillis()
        return db.withTransaction {
            val entity = RecurringRuleEntity(
                syncId = UUID.randomUUID().toString(),
                accountId = accountId,
                cardId = cardId,
                title = title.trim(),
                type = type,
                category = category.trim(),
                amountKurus = amountKurus,
                dayOfMonth = dayOfMonth,
            )
            val id = recurringRuleDao.insert(entity)
            val saved = entity.copy(id = id)
            auditWriter.append(
                entityType = ENTITY_RECURRING_RULE,
                entityId = id,
                actionType = AuditActionType.CREATE,
                summary = "Tekrarli islem kurali eklendi: ${saved.title}",
                afterSnapshotJson = CanonicalSerializer.canonicalRecord(
                    "id" to id,
                    "title" to saved.title,
                    "type" to saved.type.name,
                    "amountKurus" to saved.amountKurus,
                ),
                createdAtMillis = now,
            )
            saved.toDomain()
        }
    }

    override fun observeLoanHasTransactions(loanId: Long): Flow<Boolean> =
        transactionDao.observeCountForLoan(loanId).map { it > 0 }

    private suspend fun assertLoanDeletable(loanId: Long): LoanEntity {
        val existing = loanDao.getById(loanId)
            ?: throw DomainValidationException("Kredi bulunamadi: $loanId")
        if (existing.isArchived) {
            throw DomainValidationException("Arsivlenmis kredi silinemez.")
        }
        val txCount = transactionDao.countAllForLoan(loanId)
        if (txCount > 0) {
            throw DomainValidationException("Bu krediye bagli $txCount adet odeme/muhasebe hareketi oldugu icin silinemez. Bunun yerine arsivleyin.")
        }
        val installments = installmentDao.getAllForLoan(loanId)
        val hasMovement = installments.any {
            it.status != InstallmentStatus.PLANNED ||
                it.paidTransactionId != null ||
                it.breakdownPrecision != DataPrecision.NONE ||
                it.isArchived
        }
        if (hasMovement || existing.verifiedRemainingPrincipalKurus != existing.openingVerifiedPrincipalKurus) {
            throw DomainValidationException("Odeme veya muhasebe hareketi bulunan kredi silinemez. Bunun yerine arsivleyin.")
        }


        return existing
    }

    override suspend fun prepareLoanDeleteChallenge(loanId: Long): ApprovalChallenge {
        val existing = assertLoanDeletable(loanId)
        return auditWriter.issueChallenge(
            entityType = ENTITY_LOAN_DELETE,
            entityId = loanId,
            updatedAtMillis = existing.updatedAtMillis,
            snapshotJson = loanSnapshot(existing),
            nowMillis = clockMillis(),
        )
    }

    override suspend fun confirmDeleteLoan(receipt: DeleteConfirmationReceipt) {
        if (receipt.challenge.entityType != ENTITY_LOAN_DELETE) {
            throw UnconfirmedOperationException("Silme onay turu kredi ile uyusmuyor.")
        }
        if (receipt.confirmedAtMillis > receipt.challenge.expiresAtMillis) {
            throw PreviewIntegrityMismatchException("Silme onay suresi dolmus.")
        }

        db.withTransaction {
            val existing = assertLoanDeletable(receipt.challenge.entityId)
            val currentDigest = Sha256Hasher.sha256Hex(
                CanonicalSerializer.canonicalRecord(
                    "entityType" to ENTITY_LOAN_DELETE,
                    "entityId" to existing.id,
                    "updatedAtMillis" to existing.updatedAtMillis,
                    "snapshotJson" to loanSnapshot(existing),
                )
            )
            if (existing.updatedAtMillis != receipt.challenge.expectedUpdatedAtMillis ||
                currentDigest != receipt.challenge.targetDigestSha256
            ) {
                throw PreviewIntegrityMismatchException("Kredi kaydi onay sirasinda degismis.")
            }
            consumeChallenge(receipt.challenge)

            val beforeJson = loanSnapshot(existing)
            installmentDao.deleteByLoanId(existing.id)
            val deletedRows = loanDao.deleteById(existing.id)
            if (deletedRows != 1) {
                throw DomainValidationException("Kredi silinemedi: ${existing.id}")
            }
            auditWriter.append(
                entityType = ENTITY_LOAN,
                entityId = existing.id,
                actionType = AuditActionType.DELETE,
                summary = "Hareketi olmayan kredi kullanici onayiyla silindi: ${existing.name}",
                beforeSnapshotJson = beforeJson,
                afterSnapshotJson = null,
                approvalDigestSha256 = receipt.challenge.targetDigestSha256,
                createdAtMillis = receipt.confirmedAtMillis,
            )
        }
    }

    override suspend fun prepareLoanArchiveChallenge(loanId: Long): ApprovalChallenge {
        val existing = loanDao.getById(loanId)
            ?: throw DomainValidationException("Kredi bulunamadi: $loanId")
        if (existing.isArchived) throw DomainValidationException("Kredi zaten arsivlenmis.")
        return auditWriter.issueChallenge(
            entityType = ENTITY_LOAN,
            entityId = loanId,
            updatedAtMillis = existing.updatedAtMillis,
            snapshotJson = loanSnapshot(existing),
            nowMillis = clockMillis(),
        )
    }

    override suspend fun confirmArchiveLoan(receipt: ArchiveConfirmationReceipt) {
        if (receipt.challenge.entityType != ENTITY_LOAN) {
            throw UnconfirmedOperationException("Arsivleme onay turu kredi ile uyusmuyor.")
        }
        if (receipt.confirmedAtMillis > receipt.challenge.expiresAtMillis) {
            throw PreviewIntegrityMismatchException("Arsivleme onay suresi dolmus.")

        }
        val reason = receipt.reason.trim()
        if (reason.isEmpty()) throw UnconfirmedOperationException("Arsivleme nedeni bos birakilamaz.")

        db.withTransaction {
            val existing = loanDao.getById(receipt.challenge.entityId)
                ?: throw DomainValidationException("Kredi bulunamadi: ${receipt.challenge.entityId}")
            if (existing.isArchived) throw DomainValidationException("Kredi zaten arsivlenmis.")

            val currentDigest = Sha256Hasher.sha256Hex(
                CanonicalSerializer.canonicalRecord(
                    "entityType" to ENTITY_LOAN,
                    "entityId" to existing.id,
                    "updatedAtMillis" to existing.updatedAtMillis,
                    "snapshotJson" to loanSnapshot(existing),
                )
            )
            if (existing.updatedAtMillis != receipt.challenge.expectedUpdatedAtMillis ||
                currentDigest != receipt.challenge.targetDigestSha256
            ) {
                throw PreviewIntegrityMismatchException("Kredi kaydi onay sirasinda degismis.")
            }
            consumeChallenge(receipt.challenge)

            val now = receipt.confirmedAtMillis
            val updated = existing.copy(
                isArchived = true,
                archivedAtMillis = now,
                archiveReason = reason,
                updatedAtMillis = now,
            )
            loanDao.update(updated)
            auditWriter.append(
                entityType = ENTITY_LOAN,
                entityId = existing.id,
                actionType = AuditActionType.ARCHIVE_CONFIRMED,
                summary = "Kredi kullanici onayiyla arsivlendi: ${existing.name}",
                beforeSnapshotJson = loanSnapshot(existing),
                afterSnapshotJson = loanSnapshot(updated),
                approvalDigestSha256 = receipt.challenge.targetDigestSha256,
                createdAtMillis = now,
            )
        }
    }

    override suspend fun prepareCardArchiveChallenge(cardId: Long): ApprovalChallenge {
        val existing = cardDao.getById(cardId)
            ?: throw DomainValidationException("Kredi karti bulunamadi: $cardId")
        if (existing.isArchived) throw DomainValidationException("Kredi karti zaten arsivlenmis.")
        return auditWriter.issueChallenge(
            entityType = ENTITY_CARD,
            entityId = cardId,
            updatedAtMillis = existing.updatedAtMillis,
            snapshotJson = cardSnapshot(existing),
            nowMillis = clockMillis(),
        )
    }

    override suspend fun confirmArchiveCard(receipt: ArchiveConfirmationReceipt) {
        if (receipt.challenge.entityType != ENTITY_CARD) {
            throw UnconfirmedOperationException("Arsivleme onay turu kredi karti ile uyusmuyor.")
        }
        if (receipt.confirmedAtMillis > receipt.challenge.expiresAtMillis) {
            throw PreviewIntegrityMismatchException("Arsivleme onay suresi dolmus.")
        }
        val reason = receipt.reason.trim()
        if (reason.isEmpty()) throw UnconfirmedOperationException("Arsivleme nedeni bos birakilamaz.")

        db.withTransaction {
            val existing = cardDao.getById(receipt.challenge.entityId)
                ?: throw DomainValidationException("Kredi karti bulunamadi: ${receipt.challenge.entityId}")
            if (existing.isArchived) throw DomainValidationException("Kredi karti zaten arsivlenmis.")

            val currentDigest = Sha256Hasher.sha256Hex(
                CanonicalSerializer.canonicalRecord(
                    "entityType" to ENTITY_CARD,
                    "entityId" to existing.id,
                    "updatedAtMillis" to existing.updatedAtMillis,
                    "snapshotJson" to cardSnapshot(existing),
                )
            )
            if (existing.updatedAtMillis != receipt.challenge.expectedUpdatedAtMillis ||
                currentDigest != receipt.challenge.targetDigestSha256
            ) {
                throw PreviewIntegrityMismatchException("Kart kaydi onay sirasinda degismis.")
            }
            consumeChallenge(receipt.challenge)

            val now = receipt.confirmedAtMillis
            val updated = existing.copy(
                isArchived = true,
                archivedAtMillis = now,
                archiveReason = reason,
                updatedAtMillis = now,
            )
            cardDao.update(updated)
            auditWriter.append(
                entityType = ENTITY_CARD,
                entityId = existing.id,
                actionType = AuditActionType.ARCHIVE_CONFIRMED,
                summary = "Kredi karti kullanici onayiyla arsivlendi: ${existing.bankName}",
                beforeSnapshotJson = cardSnapshot(existing),
                afterSnapshotJson = cardSnapshot(updated),
                approvalDigestSha256 = receipt.challenge.targetDigestSha256,
                createdAtMillis = now,
            )
        }
    }

    // ========== UPDATE LOAN ==========
    override suspend fun updateLoan(
        loanId: Long,
        name: String?,
        loanCategory: LoanCategory?,
        monthlyInstallmentKurus: Long?,
        remainingMonths: Int?,
        paymentDayOfMonth: Int?,
        monthlyInterestRateBps: Int?,
        taxParameters: TaxParameters?,
        earlyClosureFeeOrDiscountBps: Int?,
    ): Loan {
        val now = clockMillis()
        return db.withTransaction {
            val existing = loanDao.getById(loanId)
                ?: throw DomainValidationException("Kredi bulunamadı: $loanId")
            if (existing.isArchived) throw DomainValidationException("Arşivlenmiş kredi güncellenemez.")

            val updated = existing.copy(
                name = name?.trim()?.takeIf { it.isNotEmpty() } ?: existing.name,
                loanCategory = loanCategory ?: existing.loanCategory,
                monthlyInstallmentKurus = monthlyInstallmentKurus ?: existing.monthlyInstallmentKurus,
                remainingMonths = remainingMonths ?: existing.remainingMonths,
                paymentDayOfMonth = paymentDayOfMonth ?: existing.paymentDayOfMonth,
                monthlyInterestRateBps = monthlyInterestRateBps ?: existing.monthlyInterestRateBps,
                kkdfRateBps = taxParameters?.kkdfRateBps ?: existing.kkdfRateBps,
                bsmvRateBps = taxParameters?.bsmvRateBps ?: existing.bsmvRateBps,
                earlyClosureFeeOrDiscountBps = earlyClosureFeeOrDiscountBps ?: existing.earlyClosureFeeOrDiscountBps,
                updatedAtMillis = now,
            )
            loanDao.update(updated)
            auditWriter.append(
                entityType = ENTITY_LOAN,
                entityId = existing.id,
                actionType = AuditActionType.UPDATE,
                summary = "Kredi güncellendi: ${updated.name}",
                beforeSnapshotJson = loanSnapshot(existing),
                afterSnapshotJson = loanSnapshot(updated),
                createdAtMillis = now,
            )
            updated.toDomain()
        }
    }

    // ========== LOAN PRINCIPAL CHANGE ==========
    override suspend fun prepareLoanPrincipalChangeChallenge(loanId: Long): ApprovalChallenge {
        val existing = loanDao.getById(loanId)
            ?: throw DomainValidationException("Kredi bulunamadı: $loanId")
        if (existing.isArchived) throw DomainValidationException("Arşivlenmiş kredi güncellenemez.")
        return auditWriter.issueChallenge(
            entityType = ENTITY_LOAN,
            entityId = loanId,
            updatedAtMillis = existing.updatedAtMillis,
            snapshotJson = loanSnapshot(existing),
            nowMillis = clockMillis(),
        )
    }

    override suspend fun confirmLoanPrincipalChange(
        receipt: DeleteConfirmationReceipt,
        newPrincipalKurus: Long,
    ): Loan {
        if (receipt.challenge.entityType != ENTITY_LOAN) {
            throw UnconfirmedOperationException("Anapara değişikliği onay türü kredi ile uyuşmuyor.")
        }
        if (newPrincipalKurus < 0L) throw DomainValidationException("Anapara negatif olamaz.")
        if (receipt.confirmedAtMillis > receipt.challenge.expiresAtMillis) {
            throw PreviewIntegrityMismatchException("Anapara değişikliği onay süresi dolmuş.")
        }

        return db.withTransaction {
            val existing = loanDao.getById(receipt.challenge.entityId)
                ?: throw DomainValidationException("Kredi bulunamadı: ${receipt.challenge.entityId}")
            if (existing.isArchived) throw DomainValidationException("Arşivlenmiş kredi güncellenemez.")

            val currentDigest = Sha256Hasher.sha256Hex(
                CanonicalSerializer.canonicalRecord(
                    "entityType" to ENTITY_LOAN,
                    "entityId" to existing.id,
                    "updatedAtMillis" to existing.updatedAtMillis,
                    "snapshotJson" to loanSnapshot(existing),
                )
            )
            if (existing.updatedAtMillis != receipt.challenge.expectedUpdatedAtMillis ||
                currentDigest != receipt.challenge.targetDigestSha256
            ) {
                throw PreviewIntegrityMismatchException("Kredi kaydı onay sırasında değişmiş.")
            }
            consumeChallenge(receipt.challenge)

            val now = clockMillis()
            val updated = existing.copy(
                verifiedRemainingPrincipalKurus = newPrincipalKurus,
                updatedAtMillis = now,
            )
            loanDao.update(updated)
            auditWriter.append(
                entityType = ENTITY_LOAN,
                entityId = existing.id,
                actionType = AuditActionType.UPDATE,
                summary = "Kredi anapara kullanıcı onayıyla güncellendi: ${existing.name}",
                beforeSnapshotJson = loanSnapshot(existing),
                afterSnapshotJson = loanSnapshot(updated),
                approvalDigestSha256 = receipt.challenge.targetDigestSha256,
                createdAtMillis = now,
            )
            updated.toDomain()
        }
    }

    // ========== UPDATE CARD ==========
    override suspend fun updateCard(
        cardId: Long,
        bankName: String?,
        cardLimitKurus: Long?,
        statementDay: Int?,
        dueDay: Int?,
        contractualInterestRateBps: Int?,
        minPaymentRateBps: Int?,
        defaultInterestRateBps: Int?,
        kkdfRateBps: Int?,
        bsmvRateBps: Int?,
    ): CreditCard {
        val now = clockMillis()
        return db.withTransaction {
            val existing = cardDao.getById(cardId)
                ?: throw DomainValidationException("Kredi kartı bulunamadı: $cardId")
            if (existing.isArchived) throw DomainValidationException("Arşivlenmiş kart güncellenemez.")

            val updatedBeforeReplay = existing.copy(
                bankName = bankName?.trim()?.takeIf { it.isNotEmpty() } ?: existing.bankName,
                cardLimitKurus = cardLimitKurus ?: existing.cardLimitKurus,

                statementDay = statementDay ?: existing.statementDay,
                dueDay = dueDay ?: existing.dueDay,
                contractualInterestRateBps = contractualInterestRateBps ?: existing.contractualInterestRateBps,
                minPaymentRateBps = minPaymentRateBps ?: existing.minPaymentRateBps,
                defaultInterestRateBps = defaultInterestRateBps ?: existing.defaultInterestRateBps,
                kkdfRateBps = kkdfRateBps ?: existing.kkdfRateBps,
                bsmvRateBps = bsmvRateBps ?: existing.bsmvRateBps,
                updatedAtMillis = now,
            )
            val cardTxs = transactionDao.getActiveForCardChronological(cardId).map { it.toDomain() }
            val replay = CardLedgerRecalculator.recalculate(updatedBeforeReplay.toDomain(), cardTxs)
            val finalCard = updatedBeforeReplay.copy(
                totalDebtKurus = replay.finalTotalDebtKurus,
                availableLimitKurus = replay.finalAvailableLimitKurus,
            )
            cardDao.update(finalCard)
            auditWriter.append(
                entityType = ENTITY_CARD,
                entityId = existing.id,
                actionType = AuditActionType.UPDATE,
                summary = "Kredi kartı güncellendi: ${finalCard.bankName}",
                beforeSnapshotJson = cardSnapshot(existing),
                afterSnapshotJson = cardSnapshot(finalCard),
                createdAtMillis = now,
            )
            finalCard.toDomain()
        }
    }

    // ========== CARD OPENING DEBT CHANGE ==========
    override suspend fun prepareCardOpeningDebtChangeChallenge(cardId: Long): ApprovalChallenge {
        val existing = cardDao.getById(cardId)
            ?: throw DomainValidationException("Kredi kartı bulunamadı: $cardId")
        if (existing.isArchived) throw DomainValidationException("Arşivlenmiş kart güncellenemez.")
        return auditWriter.issueChallenge(
            entityType = ENTITY_CARD,
            entityId = cardId,
            updatedAtMillis = existing.updatedAtMillis,
            snapshotJson = cardSnapshot(existing),
            nowMillis = clockMillis(),
        )
    }

    override suspend fun confirmCardOpeningDebtChange(
        receipt: DeleteConfirmationReceipt,
        newOpeningDebtKurus: Long,
    ): CreditCard {
        if (receipt.challenge.entityType != ENTITY_CARD) {
            throw UnconfirmedOperationException("Açılış borcu değişikliği onay türü kredi kartı ile uyuşmuyor.")
        }
        if (newOpeningDebtKurus < 0L) throw DomainValidationException("Açılış borcu negatif olamaz.")
        if (receipt.confirmedAtMillis > receipt.challenge.expiresAtMillis) {
            throw PreviewIntegrityMismatchException("Açılış borcu değişikliği onay süresi dolmuş.")
        }

        return db.withTransaction {
            val existing = cardDao.getById(receipt.challenge.entityId)
                ?: throw DomainValidationException("Kredi kartı bulunamadı: ${receipt.challenge.entityId}")
            if (existing.isArchived) throw DomainValidationException("Arşivlenmiş kart güncellenemez.")

            val currentDigest = Sha256Hasher.sha256Hex(
                CanonicalSerializer.canonicalRecord(
                    "entityType" to ENTITY_CARD,
                    "entityId" to existing.id,
                    "updatedAtMillis" to existing.updatedAtMillis,
                    "snapshotJson" to cardSnapshot(existing),
                )
            )
            if (existing.updatedAtMillis != receipt.challenge.expectedUpdatedAtMillis ||
                currentDigest != receipt.challenge.targetDigestSha256
            ) {
                throw PreviewIntegrityMismatchException("Kart kaydı onay sırasında değişmiş.")
            }
            consumeChallenge(receipt.challenge)

            val now = clockMillis()
            val updatedBeforeReplay = existing.copy(
                openingDebtKurus = newOpeningDebtKurus,
                updatedAtMillis = now,
            )
            val cardTxs = transactionDao.getActiveForCardChronological(existing.id).map { it.toDomain() }
            val replay = CardLedgerRecalculator.recalculate(updatedBeforeReplay.toDomain(), cardTxs)
            val finalCard = updatedBeforeReplay.copy(
                totalDebtKurus = replay.finalTotalDebtKurus,
                availableLimitKurus = replay.finalAvailableLimitKurus,
            )
            cardDao.update(finalCard)
            auditWriter.append(
                entityType = ENTITY_CARD,
                entityId = existing.id,
                actionType = AuditActionType.UPDATE,
                summary = "Kart açılış borcu kullanıcı onayıyla güncellendi: ${existing.bankName}",
                beforeSnapshotJson = cardSnapshot(existing),
                afterSnapshotJson = cardSnapshot(finalCard),
                approvalDigestSha256 = receipt.challenge.targetDigestSha256,
                createdAtMillis = now,
            )
            finalCard.toDomain()
        }
    }

    // ========== CARD DELETE ==========
    private suspend fun assertCardDeletable(cardId: Long): CreditCardEntity {
        val existing = cardDao.getById(cardId)
            ?: throw DomainValidationException("Kredi kartı bulunamadı: $cardId")
        if (existing.isArchived) {
            throw DomainValidationException("Arşivlenmiş kredi kartı silinemez.")
        }
        if (existing.totalDebtKurus > 0L || existing.openingDebtKurus > 0L) {
            throw DomainValidationException("Borcu olan kredi kartı silinemez. Önce borcu kapatın veya bu kartı arşivleyin.")
        }

        val txCount = transactionDao.countAllForCard(cardId)
        if (txCount > 0) {
            throw DomainValidationException("Bu karta bağlı $txCount adet işlem bulunduğu için silinemez. Bunun yerine arşivleyin.")
        }
        val allocCount = cardPaymentAllocationDao.countAllForCard(cardId)
        if (allocCount > 0) {
            throw DomainValidationException("Bu karta bağlı $allocCount adet tahsisat bulunduğu için silinemez. Bunun yerine arşivleyin.")
        }
        val instCount = cardInstallmentDao.countAllForCard(cardId)
        if (instCount > 0) {
            throw DomainValidationException("Bu karta bağlı $instCount adet taksit bulunduğu için silinemez. Bunun yerine arşivleyin.")
        }
        val stmtCount = statementDao.countAllForCard(cardId)
        if (stmtCount > 0) {
            throw DomainValidationException("Bu karta bağlı $stmtCount adet ekstre bulunduğu için silinemez. Bunun yerine arşivleyin.")
        }
        val ruleCount = recurringRuleDao.countAllForCard(cardId)
        if (ruleCount > 0) {
            throw DomainValidationException("Bu karta bağlı $ruleCount adet tekrarlayan kural bulunduğu için silinemez. Bunun yerine arşivleyin.")
        }
        return existing
    }

    override suspend fun prepareCardDeleteChallenge(cardId: Long): ApprovalChallenge {
        val existing = assertCardDeletable(cardId)
        return auditWriter.issueChallenge(
            entityType = ENTITY_CARD,
            entityId = cardId,
            updatedAtMillis = existing.updatedAtMillis,
            snapshotJson = cardSnapshot(existing),
            nowMillis = clockMillis(),
        )
    }

    override suspend fun confirmDeleteCard(receipt: DeleteConfirmationReceipt) {
        if (receipt.challenge.entityType != ENTITY_CARD) {
            throw UnconfirmedOperationException("Silme onay türü kredi kartı ile uyuşmuyor.")
        }
        if (receipt.confirmedAtMillis > receipt.challenge.expiresAtMillis) {
            throw PreviewIntegrityMismatchException("Silme onay süresi dolmuş.")
        }

        db.withTransaction {
            val existing = assertCardDeletable(receipt.challenge.entityId)
            val currentDigest = Sha256Hasher.sha256Hex(
                CanonicalSerializer.canonicalRecord(
                    "entityType" to ENTITY_CARD,
                    "entityId" to existing.id,
                    "updatedAtMillis" to existing.updatedAtMillis,
                    "snapshotJson" to cardSnapshot(existing),
                )
            )
            if (existing.updatedAtMillis != receipt.challenge.expectedUpdatedAtMillis ||
                currentDigest != receipt.challenge.targetDigestSha256
            ) {
                throw PreviewIntegrityMismatchException("Kredi kartı kaydı onay sırasında değişmiş.")
            }

            val beforeJson = cardSnapshot(existing)
            val deletedRows = cardDao.deleteById(existing.id)
            if (deletedRows != 1) {
                throw DomainValidationException("Kredi kartı silinemedi: ${existing.id}")
            }
            auditWriter.append(
                entityType = ENTITY_CARD,
                entityId = existing.id,
                actionType = AuditActionType.DELETE,
                summary = "Kredi kartı kullanıcı onayıyla silindi: ${existing.bankName}",
                beforeSnapshotJson = beforeJson,
                afterSnapshotJson = null,
                approvalDigestSha256 = receipt.challenge.targetDigestSha256,
                createdAtMillis = receipt.confirmedAtMillis,
            )
        }
    }

    private fun loanSnapshot(e: LoanEntity): String = CanonicalSerializer.canonicalRecord(
        "id" to e.id,
        "name" to e.name,
        "monthlyInstallmentKurus" to e.monthlyInstallmentKurus,
        "verifiedRemainingPrincipalKurus" to e.verifiedRemainingPrincipalKurus,
        "principalBalanceStatus" to e.principalBalanceStatus.name,
        "reportedClosureAmountKurus" to e.reportedClosureAmountKurus,
        "kkdfRateBps" to e.kkdfRateBps,
        "bsmvRateBps" to e.bsmvRateBps,
        "isArchived" to e.isArchived,
    )

    private fun installmentSnapshot(e: LoanInstallmentEntity): String = CanonicalSerializer.canonicalRecord(
        "id" to e.id,
        "loanId" to e.loanId,
        "yearMonth" to e.yearMonth,
        "installmentAmountKurus" to e.installmentAmountKurus,
        "breakdownPrecision" to e.breakdownPrecision.name,
        "exactPrincipalKurus" to e.exactPrincipalKurus,
        "status" to e.status.name,
    )

    private fun cardSnapshot(e: CreditCardEntity): String = CanonicalSerializer.canonicalRecord(
        "id" to e.id,
        "bankName" to e.bankName,
        "cardLimitKurus" to e.cardLimitKurus,
        "totalDebtKurus" to e.totalDebtKurus,
        "availableLimitKurus" to e.availableLimitKurus,
        "estimatedLimitGapKurus" to e.estimatedLimitGapKurus,
        "verifiedPendingAuthorizationKurus" to e.verifiedPendingAuthorizationKurus,
        "pendingAuthorizationPrecision" to e.pendingAuthorizationPrecision.name,
        "isArchived" to e.isArchived,
    )

    private fun statementSnapshot(e: CreditCardStatementEntity): String = CanonicalSerializer.canonicalRecord(
        "id" to e.id,
        "cardId" to e.cardId,
        "openingRemainingDebtKurus" to e.openingRemainingDebtKurus,
        "verifiedRemainingDebtKurus" to e.verifiedRemainingDebtKurus,
        "reconciliationStatus" to e.reconciliationStatus.name,
    )

    companion object {
        const val ENTITY_LOAN = "LOAN"
        const val ENTITY_LOAN_DELETE = "LOAN_DELETE"
        const val ENTITY_LOAN_INSTALLMENT = "LOAN_INSTALLMENT"
        const val ENTITY_CARD = "CREDIT_CARD"
        const val ENTITY_CARD_STATEMENT = "CREDIT_CARD_STATEMENT"
        const val ENTITY_CARD_INSTALLMENT = "CARD_INSTALLMENT"
        const val ENTITY_RECURRING_RULE = "RECURRING_RULE"
    }
}
