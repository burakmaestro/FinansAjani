package com.example.data.local.repository

import androidx.room.withTransaction
import com.example.core.result.DomainValidationException
import com.example.core.result.InvalidAccountingRuleException
import com.example.core.result.InvalidAllocationException
import com.example.core.result.InvalidInstallmentBreakdownException
import com.example.core.result.PreviewIntegrityMismatchException
import com.example.core.result.UnconfirmedOperationException
import com.example.core.security.CanonicalSerializer
import com.example.core.security.Sha256Hasher
import com.example.data.local.db.AppDatabase
import com.example.data.local.entity.CardPaymentAllocationEntity
import com.example.data.local.entity.TransactionEntity
import com.example.data.local.mapper.toDomain
import com.example.domain.ledger.AccountLedgerRecalculator
import com.example.domain.ledger.CardLedgerRecalculator
import com.example.domain.ledger.CardStatementLedgerRecalculator
import com.example.domain.ledger.LoanLedgerRecalculator
import com.example.domain.model.AllocationPrecision
import com.example.domain.model.ApprovalChallenge
import com.example.domain.model.ArchiveConfirmationReceipt
import com.example.domain.model.AuditActionType
import com.example.domain.model.CardPaymentAllocation
import com.example.domain.model.DataPrecision
import com.example.domain.model.EstimatedPaymentBreakdown
import com.example.domain.model.ExactPaymentBreakdown
import com.example.domain.model.InstallmentStatus
import com.example.domain.model.Transaction
import com.example.domain.model.TransactionSource
import com.example.domain.model.TransactionType
import com.example.domain.repository.StatementAllocationRequest
import com.example.domain.repository.TransactionRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

class RoomTransactionRepository(
    private val db: AppDatabase,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : TransactionRepository {

    private val accountDao = db.accountDao()
    private val transactionDao = db.transactionDao()
    private val cardDao = db.creditCardDao()
    private val statementDao = db.creditCardStatementDao()
    private val allocationDao = db.cardPaymentAllocationDao()
    private val loanDao = db.loanDao()
    private val installmentDao = db.loanInstallmentDao()
    private val auditWriter = AuditTrailWriter(db.financialAuditLogDao())

    override fun observeActiveTransactions(): Flow<List<Transaction>> =
        transactionDao.observeActiveTransactions().map { list -> list.map { it.toDomain() } }

    override fun observeAllTransactionsChronological(): Flow<List<Transaction>> =
        transactionDao.observeAllChronological().map { list -> list.map { it.toDomain() } }

    override fun observeAllocationsForCard(cardId: Long): Flow<List<CardPaymentAllocation>> =
        allocationDao.observeActiveForCard(cardId).map { list -> list.map { it.toDomain() } }

    override suspend fun recordTransaction(
        type: TransactionType,
        title: String,
        category: String,
        amountKurus: Long,
        effectiveDateEpochDay: Long,
        accountId: Long?,
        cardId: Long?,
        loanId: Long?,
        installmentIdToMarkPaid: Long?,
        breakdownPrecision: DataPrecision,
        exactBreakdown: ExactPaymentBreakdown?,
        estimatedBreakdown: EstimatedPaymentBreakdown?,
        initialStatementAllocations: List<StatementAllocationRequest>,
        source: TransactionSource,
        note: String?,
    ): Transaction {
        if (title.trim().isEmpty()) throw DomainValidationException("Islem basligi bos olamaz.")
        if (amountKurus <= 0L) throw DomainValidationException("Islem tutari pozitif olmalidir.")

        validateTypeTargetConstraints(type, accountId, cardId, loanId)
        validateBreakdownConstraints(type, amountKurus, breakdownPrecision, exactBreakdown, estimatedBreakdown)

        val now = clockMillis()

        return db.withTransaction {
            if (accountId != null) {
                val account = accountDao.getById(accountId)
                    ?: throw DomainValidationException("Hesap bulunamadi: $accountId")
                if (account.isArchived) throw DomainValidationException("Arsivlenmis hesaba islem eklenemez.")
            }
            if (cardId != null) {
                val card = cardDao.getById(cardId)
                    ?: throw DomainValidationException("Kredi karti bulunamadi: $cardId")
                if (card.isArchived) throw DomainValidationException("Arsivlenmis karta islem eklenemez.")
            }
            if (loanId != null) {
                val loan = loanDao.getById(loanId)
                    ?: throw DomainValidationException("Kredi bulunamadi: $loanId")
                if (loan.isArchived) throw DomainValidationException("Arsivlenmis krediye odeme eklenemez.")
            }

            if (type != TransactionType.CARD_PAYMENT && initialStatementAllocations.isNotEmpty()) {
                throw InvalidAllocationException("Ekstre tahsisati yalnizca CARD_PAYMENT islemlerinde yapilabilir.")
            }

            val txEntity = TransactionEntity(
                syncId = UUID.randomUUID().toString(),
                accountId = accountId,
                cardId = cardId,
                loanId = loanId,
                type = type,
                category = category.trim(),
                title = title.trim(),
                amountKurus = amountKurus,
                breakdownPrecision = breakdownPrecision,
                exactPrincipalKurus = exactBreakdown?.principalKurus,
                exactInterestKurus = exactBreakdown?.interestKurus,
                exactKkdfKurus = exactBreakdown?.kkdfKurus,
                exactBsmvKurus = exactBreakdown?.bsmvKurus,
                estimatedPrincipalKurus = estimatedBreakdown?.principalKurus,
                estimatedInterestKurus = estimatedBreakdown?.interestKurus,
                estimatedKkdfKurus = estimatedBreakdown?.kkdfKurus,
                estimatedBsmvKurus = estimatedBreakdown?.bsmvKurus,
                effectiveDateEpochDay = effectiveDateEpochDay,
                recordedAtMillis = now,
                source = source,
                note = note,
            )
            val txId = transactionDao.insert(txEntity)

            if (type == TransactionType.CARD_PAYMENT && cardId != null) {
                persistInitialCardAllocations(
                    paymentTxId = txId,
                    paymentAmountKurus = amountKurus,
                    cardId = cardId,
                    requests = initialStatementAllocations,
                    nowMillis = now,
                )
            }

            if (type == TransactionType.LOAN_PAYMENT && loanId != null && installmentIdToMarkPaid != null) {
                val inst = installmentDao.getById(installmentIdToMarkPaid)
                    ?: throw DomainValidationException("Taksit bulunamadi: $installmentIdToMarkPaid")
                if (inst.loanId != loanId || inst.isArchived) {
                    throw DomainValidationException("Taksit ilgili krediye ait degil.")
                }
                installmentDao.update(
                    inst.copy(
                        status = InstallmentStatus.PAID,
                        paidTransactionId = txId,
                        updatedAtMillis = now,
                    )
                )
            }

            if (accountId != null) recalculateAccountLedger(accountId, now)
            if (cardId != null) {
                recalculateCardLedger(cardId, now)
                recalculateCardStatements(cardId, now)
            }
            if (loanId != null) recalculateLoanLedger(loanId, now)

            val persisted = transactionDao.getById(txId)!!
            auditWriter.append(
                entityType = ENTITY_TRANSACTION,
                entityId = txId,
                actionType = AuditActionType.CREATE,
                summary = "Finansal islem kaydedildi (${type.name}): ${persisted.title}",
                afterSnapshotJson = txSnapshot(persisted),
                createdAtMillis = now,
            )
            persisted.toDomain()
        }
    }

    override suspend fun allocateCardPaymentToStatement(
        paymentTransactionId: Long,
        statementId: Long,
        allocatedAmountKurus: Long,
        precision: AllocationPrecision,
    ): CardPaymentAllocation {
        if (allocatedAmountKurus <= 0L) {
            throw InvalidAllocationException("Tahsisat tutari sifirdan buyuk olmalidir.")
        }
        if (precision == AllocationPrecision.UNALLOCATED) {
            throw InvalidAllocationException("Ekstre tahsisatinda UNALLOCATED secilemez.")
        }

        val now = clockMillis()
        return db.withTransaction {
            val tx = transactionDao.getById(paymentTransactionId)
                ?: throw DomainValidationException("Odeme islemi bulunamadi: $paymentTransactionId")
            if (tx.isArchived || tx.type != TransactionType.CARD_PAYMENT || tx.cardId == null) {
                throw InvalidAllocationException("Tahsisat yalnizca aktif bir CARD_PAYMENT islemine yapilabilir.")
            }

            val statement = statementDao.getById(statementId)
                ?: throw DomainValidationException("Kart ekstresi bulunamadi: $statementId")
            if (statement.isArchived) {
                throw InvalidAllocationException("Arsivlenmis ekstreye tahsisat yapilamaz.")
            }
            if (statement.cardId != tx.cardId) {
                throw InvalidAllocationException(
                    "Tahsisat karti (${statement.cardId}) ile odeme karti (${tx.cardId}) ayni olmalidir."
                )
            }

            val existingForTx = allocationDao.getActiveForTransaction(paymentTransactionId)
            val committedForTx = existingForTx
                .filter { it.allocationPrecision != AllocationPrecision.UNALLOCATED }
                .sumOf { it.allocatedAmountKurus }

            if (committedForTx + allocatedAmountKurus > tx.amountKurus) {
                throw InvalidAllocationException(
                    "Toplam tahsisat ($committedForTx + $allocatedAmountKurus) odeme tutarini (${tx.amountKurus}) asamaz."
                )
            }

            if (precision == AllocationPrecision.VERIFIED_EXACT) {
                val allCardAllocations = allocationDao.getActiveForCard(tx.cardId)
                val alreadyVerifiedToStatement = allCardAllocations
                    .filter { it.statementId == statementId && it.allocationPrecision == AllocationPrecision.VERIFIED_EXACT }
                    .sumOf { it.allocatedAmountKurus }
                if (alreadyVerifiedToStatement + allocatedAmountKurus > statement.openingRemainingDebtKurus) {
                    throw InvalidAllocationException(
                        "Kesin tahsisat ($alreadyVerifiedToStatement + $allocatedAmountKurus) ekstrenin kalan borcunu (${statement.openingRemainingDebtKurus}) asamaz."
                    )
                }
            }

            // Rebalance or archive any explicit UNALLOCATED placeholder rows so active sum <= tx.amountKurus
            val unallocatedRows = existingForTx.filter { it.allocationPrecision == AllocationPrecision.UNALLOCATED }
            if (unallocatedRows.isNotEmpty()) {
                for (row in unallocatedRows) {
                    allocationDao.update(
                        row.copy(
                            isArchived = true,
                            archivedAtMillis = now,
                            updatedAtMillis = now,
                        )
                    )
                }
                val newRemainder = tx.amountKurus - (committedForTx + allocatedAmountKurus)
                if (newRemainder > 0L) {
                    allocationDao.insert(
                        CardPaymentAllocationEntity(
                            paymentTransactionId = paymentTransactionId,
                            cardId = tx.cardId,
                            statementId = null,
                            allocatedAmountKurus = newRemainder,
                            allocationPrecision = AllocationPrecision.UNALLOCATED,
                            createdAtMillis = now,
                            updatedAtMillis = now,
                        )
                    )
                }
            }

            val newAllocation = CardPaymentAllocationEntity(
                paymentTransactionId = paymentTransactionId,
                cardId = tx.cardId,
                statementId = statementId,
                allocatedAmountKurus = allocatedAmountKurus,
                allocationPrecision = precision,
                createdAtMillis = now,
                updatedAtMillis = now,
            )
            val id = allocationDao.insert(newAllocation)
            val saved = newAllocation.copy(id = id)

            recalculateCardStatements(tx.cardId, now)

            auditWriter.append(
                entityType = ENTITY_CARD_ALLOCATION,
                entityId = id,
                actionType = AuditActionType.CARD_PAYMENT_ALLOCATED,
                summary = "CARD_PAYMENT ekstreye tahsis edildi (tx=$paymentTransactionId, statement=$statementId)",
                afterSnapshotJson = CanonicalSerializer.canonicalRecord(
                    "id" to id,
                    "paymentTransactionId" to paymentTransactionId,
                    "cardId" to tx.cardId,
                    "statementId" to statementId,
                    "allocatedAmountKurus" to allocatedAmountKurus,
                    "allocationPrecision" to precision.name,
                ),
                createdAtMillis = now,
            )
            saved.toDomain()
        }
    }

    override suspend fun verifyLoanPaymentBreakdown(
        transactionId: Long,
        exactBreakdown: ExactPaymentBreakdown,
    ): Transaction {
        val now = clockMillis()
        return db.withTransaction {
            val existing = transactionDao.getById(transactionId)
                ?: throw DomainValidationException("Islem bulunamadi: $transactionId")
            if (existing.isArchived || existing.type != TransactionType.LOAN_PAYMENT || existing.loanId == null) {
                throw InvalidAccountingRuleException("Yalnizca aktif LOAN_PAYMENT islemi dogrulanabilir.")
            }
            exactBreakdown.validateTotalEquals(existing.amountKurus)

            val updated = existing.copy(
                breakdownPrecision = DataPrecision.VERIFIED_EXACT,
                exactPrincipalKurus = exactBreakdown.principalKurus,
                exactInterestKurus = exactBreakdown.interestKurus,
                exactKkdfKurus = exactBreakdown.kkdfKurus,
                exactBsmvKurus = exactBreakdown.bsmvKurus,
                estimatedPrincipalKurus = null,
                estimatedInterestKurus = null,
                estimatedKkdfKurus = null,
                estimatedBsmvKurus = null,
            )
            transactionDao.update(updated)
            recalculateLoanLedger(existing.loanId, now)

            val reloaded = transactionDao.getById(transactionId)!!
            auditWriter.append(
                entityType = ENTITY_TRANSACTION,
                entityId = transactionId,
                actionType = AuditActionType.LOAN_BREAKDOWN_VERIFIED,
                summary = "Kredi odeme kirilimi kesinlestirildi (tx=$transactionId)",
                beforeSnapshotJson = txSnapshot(existing),
                afterSnapshotJson = txSnapshot(reloaded),
                createdAtMillis = now,
            )
            reloaded.toDomain()
        }
    }

    override suspend fun prepareArchiveChallenge(transactionId: Long): ApprovalChallenge {
        val existing = transactionDao.getById(transactionId)
            ?: throw DomainValidationException("Islem bulunamadi: $transactionId")
        if (existing.isArchived) throw DomainValidationException("Islem zaten arsivlenmis.")
        return auditWriter.issueChallenge(
            entityType = ENTITY_TRANSACTION,
            entityId = transactionId,
            updatedAtMillis = existing.recordedAtMillis,
            snapshotJson = txSnapshot(existing),
            nowMillis = clockMillis(),
        )
    }

    override suspend fun confirmArchiveTransaction(receipt: ArchiveConfirmationReceipt) {
        if (receipt.challenge.entityType != ENTITY_TRANSACTION) {
            throw UnconfirmedOperationException("Arsivleme onay turu islem ile uyusmuyor.")
        }
        if (receipt.confirmedAtMillis > receipt.challenge.expiresAtMillis) {
            throw PreviewIntegrityMismatchException("Arsivleme onay suresi dolmus.")
        }
        val reason = receipt.reason.trim()
        if (reason.isEmpty()) throw UnconfirmedOperationException("Arsivleme nedeni bos birakilamaz.")

        db.withTransaction {
            val existing = transactionDao.getById(receipt.challenge.entityId)
                ?: throw DomainValidationException("Islem bulunamadi: ${receipt.challenge.entityId}")
            if (existing.isArchived) throw DomainValidationException("Islem zaten arsivlenmis.")

            val currentDigest = Sha256Hasher.sha256Hex(
                CanonicalSerializer.canonicalRecord(
                    "entityType" to ENTITY_TRANSACTION,
                    "entityId" to existing.id,
                    "updatedAtMillis" to existing.recordedAtMillis,
                    "snapshotJson" to txSnapshot(existing),
                )
            )
            if (existing.recordedAtMillis != receipt.challenge.expectedUpdatedAtMillis ||
                currentDigest != receipt.challenge.targetDigestSha256
            ) {
                throw PreviewIntegrityMismatchException("Islem kaydi onay sirasinda degismis.")
            }

            val now = receipt.confirmedAtMillis
            val archived = existing.copy(
                isArchived = true,
                archivedAtMillis = now,
                archiveReason = reason,
            )
            transactionDao.update(archived)

            if (existing.type == TransactionType.CARD_PAYMENT) {
                val allocs = allocationDao.getActiveForTransaction(existing.id)
                for (alloc in allocs) {
                    allocationDao.update(
                        alloc.copy(
                            isArchived = true,
                            archivedAtMillis = now,
                            updatedAtMillis = now,
                        )
                    )
                }
            }

            if (existing.type == TransactionType.LOAN_PAYMENT && existing.loanId != null) {
                val installments = installmentDao.getActiveForLoan(existing.loanId)
                for (inst in installments) {
                    if (inst.paidTransactionId == existing.id) {
                        installmentDao.update(
                            inst.copy(
                                status = InstallmentStatus.PLANNED,
                                paidTransactionId = null,
                                updatedAtMillis = now,
                            )
                        )
                    }
                }
            }

            existing.accountId?.let { recalculateAccountLedger(it, now) }
            existing.cardId?.let {
                recalculateCardLedger(it, now)
                recalculateCardStatements(it, now)
            }
            existing.loanId?.let { recalculateLoanLedger(it, now) }

            auditWriter.append(
                entityType = ENTITY_TRANSACTION,
                entityId = existing.id,
                actionType = AuditActionType.ARCHIVE_CONFIRMED,
                summary = "Finansal islem kullanici onayiyla arsivlendi: ${existing.title}",
                beforeSnapshotJson = txSnapshot(existing),
                afterSnapshotJson = txSnapshot(archived),
                approvalDigestSha256 = receipt.challenge.targetDigestSha256,
                createdAtMillis = now,
            )
        }
    }

    private suspend fun persistInitialCardAllocations(
        paymentTxId: Long,
        paymentAmountKurus: Long,
        cardId: Long,
        requests: List<StatementAllocationRequest>,
        nowMillis: Long,
    ) {
        val totalRequested = requests.sumOf { it.allocatedAmountKurus }
        if (totalRequested > paymentAmountKurus) {
            throw InvalidAllocationException(
                "Tahsisat toplami ($totalRequested) odeme tutarini ($paymentAmountKurus) asamaz."
            )
        }

        val allExistingCardAllocs = allocationDao.getActiveForCard(cardId)
        val pendingPerStatement = mutableMapOf<Long, Long>()

        for (req in requests) {
            if (req.allocatedAmountKurus <= 0L) {
                throw InvalidAllocationException("Tahsisat tutari sifirdan buyuk olmalidir.")
            }
            if (req.precision == AllocationPrecision.VERIFIED_EXACT && req.statementId == null) {
                throw InvalidAllocationException("VERIFIED_EXACT tahsisatta hedef ekstre zorunludur.")
            }
            if (req.statementId != null) {
                val st = statementDao.getById(req.statementId)
                    ?: throw DomainValidationException("Kart ekstresi bulunamadi: ${req.statementId}")
                if (st.isArchived || st.cardId != cardId) {
                    throw InvalidAllocationException(
                        "Ekstre (${req.statementId}) odeme kartina ($cardId) ait degil."
                    )
                }
                if (req.precision == AllocationPrecision.VERIFIED_EXACT) {
                    val alreadyVerified = allExistingCardAllocs
                        .filter { it.statementId == st.id && it.allocationPrecision == AllocationPrecision.VERIFIED_EXACT }
                        .sumOf { it.allocatedAmountKurus }
                    val pending = pendingPerStatement[st.id] ?: 0L
                    if (alreadyVerified + pending + req.allocatedAmountKurus > st.openingRemainingDebtKurus) {
                        throw InvalidAllocationException(
                            "Tahsisat tutari ekstrenin kalan borcunu (${st.openingRemainingDebtKurus}) asamaz."
                        )
                    }
                    pendingPerStatement[st.id] = pending + req.allocatedAmountKurus
                }
            }

            allocationDao.insert(
                CardPaymentAllocationEntity(
                    paymentTransactionId = paymentTxId,
                    cardId = cardId,
                    statementId = req.statementId,
                    allocatedAmountKurus = req.allocatedAmountKurus,
                    allocationPrecision = req.precision,
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis,
                )
            )
        }

        val allocatedExplicitly = requests
            .filter { it.precision != AllocationPrecision.UNALLOCATED }
            .sumOf { it.allocatedAmountKurus }
        val explicitUnallocatedRows = requests
            .filter { it.precision == AllocationPrecision.UNALLOCATED }
            .sumOf { it.allocatedAmountKurus }
        val unallocatedRemainder = paymentAmountKurus - allocatedExplicitly - explicitUnallocatedRows
        if (unallocatedRemainder > 0L) {
            allocationDao.insert(
                CardPaymentAllocationEntity(
                    paymentTransactionId = paymentTxId,
                    cardId = cardId,
                    statementId = null,
                    allocatedAmountKurus = unallocatedRemainder,
                    allocationPrecision = AllocationPrecision.UNALLOCATED,
                    createdAtMillis = nowMillis,
                    updatedAtMillis = nowMillis,
                )
            )
        }
    }

    private suspend fun recalculateAccountLedger(accountId: Long, nowMillis: Long) {
        val account = accountDao.getById(accountId) ?: return
        val txs = transactionDao.getActiveForAccountChronological(accountId).map { it.toDomain() }
        val replay = AccountLedgerRecalculator.recalculate(
            openingBalanceKurus = account.openingBalanceKurus,
            openingBalanceDateEpochDay = account.openingBalanceDateEpochDay,
            activeAccountTransactions = txs,
        )
        for ((txId, balanceAfter) in replay.updatedTransactionBalances) {
            transactionDao.updateAccountBalanceAfter(txId, balanceAfter)
        }
        if (account.currentBalanceKurus != replay.finalCurrentBalanceKurus) {
            val updated = account.copy(
                currentBalanceKurus = replay.finalCurrentBalanceKurus,
                updatedAtMillis = nowMillis,
            )
            accountDao.update(updated)
        }
    }

    private suspend fun recalculateCardLedger(cardId: Long, nowMillis: Long) {
        val card = cardDao.getById(cardId) ?: return
        val txs = transactionDao.getActiveForCardChronological(cardId).map { it.toDomain() }
        val replay = CardLedgerRecalculator.recalculate(card.toDomain(), txs)
        for ((txId, liabilityAfter) in replay.updatedTransactionLiabilityBalances) {
            transactionDao.updateLiabilityBalanceAfter(txId, liabilityAfter)
        }
        if (card.totalDebtKurus != replay.finalTotalDebtKurus ||
            card.availableLimitKurus != replay.finalAvailableLimitKurus
        ) {
            cardDao.update(
                card.copy(
                    totalDebtKurus = replay.finalTotalDebtKurus,
                    availableLimitKurus = replay.finalAvailableLimitKurus,
                    updatedAtMillis = nowMillis,
                )
            )
        }
    }

    private suspend fun recalculateCardStatements(cardId: Long, nowMillis: Long) {
        val statements = statementDao.getActiveForCard(cardId)
        if (statements.isEmpty()) return
        val allocations = allocationDao.getActiveForCard(cardId).map { it.toDomain() }
        val payments = transactionDao.getActiveForCardChronological(cardId).map { it.toDomain() }
        for (st in statements) {
            val replay = CardStatementLedgerRecalculator.recalculate(
                statement = st.toDomain(),
                activeCardAllocations = allocations,
                activeCardPayments = payments,
            )
            if (st.verifiedRemainingDebtKurus != replay.verifiedRemainingDebtKurus ||
                st.estimatedRemainingDebtKurus != replay.estimatedRemainingDebtKurus ||
                st.reconciliationStatus != replay.reconciliationStatus
            ) {
                statementDao.update(
                    st.copy(
                        verifiedRemainingDebtKurus = replay.verifiedRemainingDebtKurus,
                        estimatedRemainingDebtKurus = replay.estimatedRemainingDebtKurus,
                        reconciliationStatus = replay.reconciliationStatus,
                        updatedAtMillis = nowMillis,
                    )
                )
            }
        }
    }

    private suspend fun recalculateLoanLedger(loanId: Long, nowMillis: Long) {
        val loan = loanDao.getById(loanId) ?: return
        val payments = transactionDao.getActiveForLoanChronological(loanId).map { it.toDomain() }
        val installments = installmentDao.getActiveForLoan(loanId).map { it.toDomain() }
        val replay = LoanLedgerRecalculator.recalculate(loan.toDomain(), payments, installments)
        for ((txId, liabilityAfter) in replay.updatedTransactionLiabilityBalances) {
            transactionDao.updateLiabilityBalanceAfter(txId, liabilityAfter)
        }
        loanDao.update(
            loan.copy(
                verifiedRemainingPrincipalKurus = replay.verifiedRemainingPrincipalKurus,
                estimatedRemainingPrincipalKurus = replay.estimatedRemainingPrincipalKurus,
                principalBalanceStatus = replay.principalBalanceStatus,
                totalScheduledRemainingKurus = replay.totalScheduledRemainingKurus,
                remainingMonths = replay.remainingMonths,
                updatedAtMillis = nowMillis,
            )
        )
    }

    private fun validateTypeTargetConstraints(
        type: TransactionType,
        accountId: Long?,
        cardId: Long?,
        loanId: Long?,
    ) {
        when (type) {
            TransactionType.CARD_PAYMENT -> {
                if (accountId == null || cardId == null || loanId != null) {
                    throw InvalidAccountingRuleException(
                        "CARD_PAYMENT isleminde kaynak banka hesabi ve hedef kredi karti zorunludur (loanId bos olmalidir)."
                    )
                }
            }
            TransactionType.INCOME, TransactionType.CASH_EXPENSE -> {
                if (accountId == null) {
                    throw InvalidAccountingRuleException("${type.name} isleminde hesap zorunludur.")
                }
            }
            TransactionType.CARD_PURCHASE -> {
                if (cardId == null) {
                    throw InvalidAccountingRuleException("CARD_PURCHASE isleminde kredi karti zorunludur.")
                }
            }
            TransactionType.LOAN_PAYMENT -> {
                if (accountId == null || loanId == null) {
                    throw InvalidAccountingRuleException("LOAN_PAYMENT isleminde hesap ve kredi zorunludur.")
                }
            }
        }
    }

    private fun validateBreakdownConstraints(
        type: TransactionType,
        amountKurus: Long,
        precision: DataPrecision,
        exact: ExactPaymentBreakdown?,
        estimated: EstimatedPaymentBreakdown?,
    ) {
        if (type != TransactionType.LOAN_PAYMENT && precision != DataPrecision.NONE) {
            throw InvalidInstallmentBreakdownException("Taksit kirilimi yalnizca LOAN_PAYMENT icin kullanilabilir.")
        }
        when (precision) {
            DataPrecision.VERIFIED_EXACT -> {
                if (exact == null) {
                    throw InvalidInstallmentBreakdownException("VERIFIED_EXACT odeme kesin bilesen icermelidir.")
                }
                exact.validateTotalEquals(amountKurus)
            }
            DataPrecision.NONE -> {
                if (exact != null || estimated != null) {
                    throw InvalidInstallmentBreakdownException("NONE hassasiyetinde bilesen saklanamaz.")
                }
            }
            DataPrecision.ESTIMATED -> {
                if (exact != null) {
                    throw InvalidInstallmentBreakdownException("ESTIMATED odemede exact bilesen doldurulamaz.")
                }
            }
        }
    }

    private fun txSnapshot(e: TransactionEntity): String = CanonicalSerializer.canonicalRecord(
        "id" to e.id,
        "type" to e.type.name,
        "accountId" to e.accountId,
        "cardId" to e.cardId,
        "loanId" to e.loanId,
        "amountKurus" to e.amountKurus,
        "breakdownPrecision" to e.breakdownPrecision.name,
        "effectiveDateEpochDay" to e.effectiveDateEpochDay,
        "isArchived" to e.isArchived,
    )

    companion object {
        const val ENTITY_TRANSACTION = "TRANSACTION"
        const val ENTITY_CARD_ALLOCATION = "CARD_PAYMENT_ALLOCATION"
    }
}
