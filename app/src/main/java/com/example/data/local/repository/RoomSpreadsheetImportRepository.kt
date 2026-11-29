package com.example.data.local.repository

import androidx.room.withTransaction
import com.example.core.money.TryMoneyParser
import com.example.core.result.DomainValidationException
import com.example.core.result.PreviewIntegrityMismatchException
import com.example.core.security.CanonicalSerializer
import com.example.core.security.Sha256Hasher
import com.example.data.local.db.AppDatabase
import com.example.data.local.entity.CreditCardEntity
import com.example.data.local.entity.CreditCardStatementEntity
import com.example.data.local.entity.ImportBatchEntity
import com.example.data.local.entity.LoanEntity
import com.example.data.local.entity.LoanInstallmentEntity
import com.example.data.local.mapper.toDomain
import com.example.domain.model.AuditActionType
import com.example.domain.model.DataPrecision
import com.example.domain.model.ImportBatch
import com.example.domain.model.ImportBatchStatus
import com.example.domain.model.ImportConfirmationReceipt
import com.example.domain.model.ImportPreview
import com.example.domain.model.ImportPreviewCreditCard
import com.example.domain.model.ImportPreviewDiffSummary
import com.example.domain.model.ImportPreviewInstallment
import com.example.domain.model.ImportPreviewLoan
import com.example.domain.model.LoanPrincipalStatus
import com.example.domain.model.SpreadsheetFormat
import com.example.domain.model.StatementReconciliationStatus
import com.example.domain.repository.SpreadsheetImportRepository
import java.util.Locale
import java.util.UUID

class RoomSpreadsheetImportRepository(
    private val db: AppDatabase,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : SpreadsheetImportRepository {

    private val loanDao = db.loanDao()
    private val installmentDao = db.loanInstallmentDao()
    private val cardDao = db.creditCardDao()
    private val statementDao = db.creditCardStatementDao()
    private val importBatchDao = db.importBatchDao()
    private val auditWriter = AuditTrailWriter(db.financialAuditLogDao())

    override suspend fun prepareCsvImportPreview(
        fileName: String,
        csvContent: String,
        referenceDateEpochDay: Long,
    ): ImportPreview {
        val parsed = parseSemisTemplateCsv(csvContent)
        val warnings = mutableListOf<String>()
        var newLoans = 0
        var updatedLoans = 0
        var newInstallments = 0
        var newCards = 0
        var updatedCards = 0

        for (loan in parsed.loans) {
            val existing = loanDao.findActiveByName(loan.name)
            if (existing == null) newLoans++ else updatedLoans++
            newInstallments += loan.installments.size
        }

        for (card in parsed.creditCards) {
            val existing = cardDao.findActiveByBankName(card.bankName)
            if (existing == null) newCards++ else updatedCards++
            if (card.estimatedLimitGapKurus != null) {
                warnings += "${card.bankName}: Kullanilabilir limit ile borc arasinda ${card.estimatedLimitGapKurus} kurus aciklanmayan fark bulundu (tahmini limit farki olarak isaretlendi)."
            }
        }

        val diffSummary = ImportPreviewDiffSummary(
            newLoansCount = newLoans,
            updatedLoansCount = updatedLoans,
            newInstallmentsCount = newInstallments,
            newCardsCount = newCards,
            updatedCardsCount = updatedCards,
            newStatementsCount = parsed.creditCards.size,
            warnings = warnings,
        )

        val previewId = UUID.randomUUID().toString()
        val now = clockMillis()
        val expiresAt = now + PREVIEW_TTL_MILLIS
        val canonicalPayload = buildCanonicalPreviewPayload(
            fileName = fileName,
            fileFormat = SpreadsheetFormat.CSV,
            delimiter = ";",
            referenceDateEpochDay = referenceDateEpochDay,
            loans = parsed.loans,
            creditCards = parsed.creditCards,
            emptyScheduleYearMonths = parsed.emptyMonths,
        )
        val digest = Sha256Hasher.sha256Hex(canonicalPayload)
        val layoutJson = CanonicalSerializer.canonicalRecord(
            "delimiter" to ";",
            "loanColumns" to parsed.loans.joinToString("|") { it.name },
            "emptyScheduleMonths" to parsed.emptyMonths.joinToString("|"),
            "cardCount" to parsed.creditCards.size,
        )

        importBatchDao.insert(
            ImportBatchEntity(
                previewId = previewId,
                fileName = fileName,
                fileFormat = SpreadsheetFormat.CSV,
                delimiter = ";",
                payloadDigestSha256 = digest,
                canonicalPreviewJson = canonicalPayload,
                templateLayoutJson = layoutJson,
                status = ImportBatchStatus.PREVIEW_PENDING,
                createdAtMillis = now,
                expiresAtMillis = expiresAt,
            )
        )

        return ImportPreview(
            previewId = previewId,
            fileName = fileName,
            fileFormat = SpreadsheetFormat.CSV,
            delimiter = ";",
            referenceDateEpochDay = referenceDateEpochDay,
            loans = parsed.loans,
            creditCards = parsed.creditCards,
            emptyScheduleYearMonths = parsed.emptyMonths,
            diffSummary = diffSummary,
            canonicalPayloadJson = canonicalPayload,
            payloadDigestSha256 = digest,
            createdAtMillis = now,
            expiresAtMillis = expiresAt,
        )
    }

    override suspend fun commitImportPreview(
        preview: ImportPreview,
        receipt: ImportConfirmationReceipt,
    ): ImportBatch {
        if (preview.previewId != receipt.previewId) {
            throw PreviewIntegrityMismatchException("Onizleme kimligi onay makbuzu ile eslesmiyor.")
        }

        val recomputedCanonical = buildCanonicalPreviewPayload(
            fileName = preview.fileName,
            fileFormat = preview.fileFormat,
            delimiter = preview.delimiter,
            referenceDateEpochDay = preview.referenceDateEpochDay,
            loans = preview.loans,
            creditCards = preview.creditCards,
            emptyScheduleYearMonths = preview.emptyScheduleYearMonths,
        )
        val recomputedDigest = Sha256Hasher.sha256Hex(recomputedCanonical)

        return db.withTransaction {
            val batch = importBatchDao.getByPreviewId(preview.previewId)
                ?: throw PreviewIntegrityMismatchException("Onizleme kaydi bulunamadi: ${preview.previewId}")

            if (batch.status != ImportBatchStatus.PREVIEW_PENDING) {
                throw PreviewIntegrityMismatchException(
                    "Bu onizleme daha once islenmis veya gecersiz (durum=${batch.status})."
                )
            }
            if (receipt.confirmedAtMillis > batch.expiresAtMillis) {
                importBatchDao.update(batch.copy(status = ImportBatchStatus.EXPIRED))
                throw PreviewIntegrityMismatchException("Onizleme onay suresi dolmus.")
            }
            if (recomputedDigest != batch.payloadDigestSha256 ||
                receipt.confirmedDigestSha256 != batch.payloadDigestSha256
            ) {
                throw PreviewIntegrityMismatchException(
                    "Onizleme icerigi onay asamasinda degistirilmis; SHA-256 dogrulamasi basarisiz."
                )
            }

            val now = receipt.confirmedAtMillis
            var inserted = 0
            var updated = 0

            for (loanPreview in preview.loans) {
                val existingLoan = loanDao.findActiveByName(loanPreview.name)
                val scheduledTotal = loanPreview.installments.sumOf { it.amountKurus }
                val loanId = if (existingLoan == null) {
                    val entity = LoanEntity(
                        syncId = UUID.randomUUID().toString(),
                        name = loanPreview.name,
                        loanCategory = null,
                        originalPrincipalKurus = null,
                        openingVerifiedPrincipalKurus = null,
                        openingPrincipalDateEpochDay = null,
                        verifiedRemainingPrincipalKurus = null,
                        principalBalanceStatus = LoanPrincipalStatus.UNAVAILABLE,
                        estimatedRemainingPrincipalKurus = null,
                        monthlyInstallmentKurus = loanPreview.monthlyInstallmentKurus,
                        totalScheduledRemainingKurus = scheduledTotal,
                        reportedClosureAmountKurus = loanPreview.reportedClosureAmountKurus,
                        closureQuoteDateEpochDay = null,
                        monthlyInterestRateBps = null,
                        kkdfRateBps = null,
                        bsmvRateBps = null,
                        earlyClosureFeeOrDiscountBps = null,
                        remainingMonths = loanPreview.installments.size,
                        paymentDayOfMonth = null,
                        importBatchId = batch.id,
                        createdAtMillis = now,
                        updatedAtMillis = now,
                    )
                    inserted++
                    loanDao.insert(entity)
                } else {
                    updated++
                    loanDao.update(
                        existingLoan.copy(
                            monthlyInstallmentKurus = loanPreview.monthlyInstallmentKurus,
                            totalScheduledRemainingKurus = scheduledTotal,
                            reportedClosureAmountKurus = loanPreview.reportedClosureAmountKurus
                                ?: existingLoan.reportedClosureAmountKurus,
                            remainingMonths = loanPreview.installments.size,
                            importBatchId = batch.id,
                            updatedAtMillis = now,
                        )
                    )
                    existingLoan.id
                }

                val existingInstallments = installmentDao.getActiveForLoan(loanId)
                    .associateBy { it.yearMonth }
                val toInsert = mutableListOf<LoanInstallmentEntity>()
                for (inst in loanPreview.installments) {
                    val match = existingInstallments[inst.yearMonth]
                    if (match == null) {
                        toInsert += LoanInstallmentEntity(
                            loanId = loanId,
                            yearMonth = inst.yearMonth,
                            installmentAmountKurus = inst.amountKurus,
                            breakdownPrecision = DataPrecision.NONE,
                            importBatchId = batch.id,
                            updatedAtMillis = now,
                        )
                        inserted++
                    } else if (match.installmentAmountKurus != inst.amountKurus) {
                        installmentDao.update(
                            match.copy(
                                installmentAmountKurus = inst.amountKurus,
                                importBatchId = batch.id,
                                updatedAtMillis = now,
                            )
                        )
                        updated++
                    }
                }
                if (toInsert.isNotEmpty()) {
                    installmentDao.insertAll(toInsert)
                }
            }

            for (cardPreview in preview.creditCards) {
                val existingCard = cardDao.findActiveByBankName(cardPreview.bankName)
                val gapPrecision = if (cardPreview.estimatedLimitGapKurus != null) {
                    DataPrecision.ESTIMATED
                } else {
                    DataPrecision.NONE
                }

                val cardId = if (existingCard == null) {
                    inserted++
                    cardDao.insert(
                        CreditCardEntity(
                            syncId = UUID.randomUUID().toString(),
                            bankName = cardPreview.bankName,
                            cardLimitKurus = cardPreview.cardLimitKurus,
                            openingDebtKurus = cardPreview.totalDebtKurus,
                            openingDebtDateEpochDay = preview.referenceDateEpochDay,
                            totalDebtKurus = cardPreview.totalDebtKurus,
                            availableLimitKurus = cardPreview.availableLimitKurus,
                            estimatedLimitGapKurus = cardPreview.estimatedLimitGapKurus,
                            verifiedPendingAuthorizationKurus = null,
                            pendingAuthorizationPrecision = gapPrecision,
                            minPaymentRateBps = null,
                            contractualInterestRateBps = null,
                            defaultInterestRateBps = null,
                            kkdfRateBps = null,
                            bsmvRateBps = null,
                            statementDay = null,
                            dueDay = null,
                            importBatchId = batch.id,
                            createdAtMillis = now,
                            updatedAtMillis = now,
                        )
                    )
                } else {
                    updated++
                    cardDao.update(
                        existingCard.copy(
                            cardLimitKurus = cardPreview.cardLimitKurus,
                            openingDebtKurus = cardPreview.totalDebtKurus,
                            openingDebtDateEpochDay = preview.referenceDateEpochDay,
                            totalDebtKurus = cardPreview.totalDebtKurus,
                            availableLimitKurus = cardPreview.availableLimitKurus,
                            estimatedLimitGapKurus = cardPreview.estimatedLimitGapKurus,
                            pendingAuthorizationPrecision = if (existingCard.verifiedPendingAuthorizationKurus != null) {
                                DataPrecision.VERIFIED_EXACT
                            } else {
                                gapPrecision
                            },
                            importBatchId = batch.id,
                            updatedAtMillis = now,
                        )
                    )
                    existingCard.id
                }

                inserted++
                statementDao.insert(
                    CreditCardStatementEntity(
                        syncId = UUID.randomUUID().toString(),
                        cardId = cardId,
                        statementPeriodLabel = null,
                        statementDateEpochDay = null,
                        dueDateEpochDay = null,
                        statementTotalKurus = null,
                        minimumPaymentKurus = null,
                        openingRemainingDebtKurus = cardPreview.remainingStatementDebtKurus,
                        verifiedRemainingDebtKurus = cardPreview.remainingStatementDebtKurus,
                        estimatedRemainingDebtKurus = null,
                        reconciliationStatus = StatementReconciliationStatus.SNAPSHOT_WITHOUT_CYCLE_DATES,
                        importBatchId = batch.id,
                        createdAtMillis = now,
                        updatedAtMillis = now,
                    )
                )
            }

            val committedBatch = batch.copy(
                status = ImportBatchStatus.COMMITTED,
                committedAtMillis = now,
                committedDigestSha256 = recomputedDigest,
                insertedCount = inserted,
                updatedCount = updated,
            )
            importBatchDao.update(committedBatch)

            auditWriter.append(
                entityType = ENTITY_IMPORT_BATCH,
                entityId = batch.id,
                actionType = AuditActionType.IMPORT_PREVIEW_COMMITTED,
                summary = "Dosya aktarimi SHA-256 onayiyla islendi: ${preview.fileName}",
                afterSnapshotJson = CanonicalSerializer.canonicalRecord(
                    "previewId" to preview.previewId,
                    "insertedCount" to inserted,
                    "updatedCount" to updated,
                ),
                approvalDigestSha256 = recomputedDigest,
                createdAtMillis = now,
            )

            committedBatch.toDomain()
        }
    }

    private data class ParsedTemplate(
        val loans: List<ImportPreviewLoan>,
        val emptyMonths: List<String>,
        val creditCards: List<ImportPreviewCreditCard>,
    )

    private fun parseSemisTemplateCsv(rawCsv: String): ParsedTemplate {
        val lines = rawCsv.replace("\uFEFF", "").lines()
        if (lines.isEmpty()) throw DomainValidationException("CSV icerigi bos.")

        val headerCells = lines.first().split(';')
        val loanColumns = mutableListOf<Pair<Int, String>>()
        for (idx in 1 until headerCells.size) {
            val title = headerCells[idx].trim()
            if (title.isNotEmpty()) loanColumns += idx to title
        }

        val installmentsByCol = loanColumns.associate { it.first to mutableListOf<ImportPreviewInstallment>() }
        val emptyMonths = mutableListOf<String>()
        val closureByLoanName = mutableMapOf<String, Long>()
        val cards = mutableListOf<ImportPreviewCreditCard>()

        var i = 1
        while (i < lines.size) {
            val cells = lines[i].split(';')
            val col0 = cells.getOrNull(0)?.trim().orEmpty()
            val yearMonth = parseTurkishMonthYear(col0)
            if (yearMonth != null) {
                var anyInstallmentInRow = false
                for ((colIdx, _) in loanColumns) {
                    val amountRaw = cells.getOrNull(colIdx)?.trim().orEmpty()
                    if (amountRaw.isNotEmpty()) {
                        val kurus = TryMoneyParser.parseToKurus(amountRaw)
                        installmentsByCol[colIdx]!!.add(ImportPreviewInstallment(yearMonth, kurus))
                        anyInstallmentInRow = true
                    }
                }
                if (!anyInstallmentInRow) {
                    emptyMonths += yearMonth
                }
                i++
                continue
            }

            if (cells.drop(1).any { it.contains("KAPAMA TUTAR", ignoreCase = true) } && i + 1 < lines.size) {
                val closureHeaders = cells
                val closureValues = lines[i + 1].split(';')
                for (colIdx in 1 until closureHeaders.size) {
                    val header = closureHeaders.getOrNull(colIdx)?.trim().orEmpty()
                    val valRaw = closureValues.getOrNull(colIdx)?.trim().orEmpty()
                    if (header.isNotEmpty() && valRaw.isNotEmpty()) {
                        val matchedLoan = matchLoanName(header, loanColumns.map { it.second })
                        if (matchedLoan != null) {
                            closureByLoanName[matchedLoan] = TryMoneyParser.parseToKurus(valRaw)
                        }
                    }
                }
                i += 2
                continue
            }

            if (col0.contains("KREDİ KARTI", ignoreCase = true) ||
                col0.contains("KREDI KARTI", ignoreCase = true)
            ) {
                val bankName = col0
                var availableLimit: Long? = null
                var cardLimit: Long? = null
                var remainingStatement: Long? = null
                var totalDebt: Long? = null

                var j = i + 1
                while (j < lines.size && j <= i + 6) {
                    val rowCells = lines[j].split(';')
                    val label = rowCells.getOrNull(0)?.trim().orEmpty().uppercase(TR_LOCALE)
                    val valueRaw = rowCells.getOrNull(1)?.trim().orEmpty()
                    if (label.isEmpty() ||
                        label.contains("KREDİ KARTI") ||
                        label.contains("KREDI KARTI")
                    ) {
                        break
                    }
                    when {
                        label.contains("KULLANILABİLİR") || label.contains("KULLANILABILIR") ->
                            availableLimit = TryMoneyParser.parseToKurus(valueRaw)
                        label.contains("KART LİMİTİ") || label.contains("KART LIMITI") ->
                            cardLimit = TryMoneyParser.parseToKurus(valueRaw)
                        label.contains("KALAN EXTRE") || label.contains("KALAN EKSTRE") ->
                            remainingStatement = TryMoneyParser.parseToKurus(valueRaw)
                        label.contains("TOPLAM KART BORÇU") || label.contains("TOPLAM KART BORCU") ->
                            totalDebt = TryMoneyParser.parseToKurus(valueRaw)
                    }
                    j++
                }

                if (cardLimit != null && availableLimit != null && remainingStatement != null && totalDebt != null) {
                    val rawGap = cardLimit - totalDebt - availableLimit
                    val estimatedGap = if (rawGap > 0L) rawGap else null
                    cards += ImportPreviewCreditCard(
                        bankName = bankName,
                        cardLimitKurus = cardLimit,
                        availableLimitKurus = availableLimit,
                        remainingStatementDebtKurus = remainingStatement,
                        totalDebtKurus = totalDebt,
                        estimatedLimitGapKurus = estimatedGap,
                    )
                }
                i = j
                continue
            }

            i++
        }

        val loans = loanColumns.mapNotNull { (colIdx, loanName) ->
            val installments = installmentsByCol[colIdx].orEmpty()
            if (installments.isEmpty()) return@mapNotNull null
            ImportPreviewLoan(
                name = loanName,
                monthlyInstallmentKurus = installments.first().amountKurus,
                reportedClosureAmountKurus = closureByLoanName[loanName],
                installments = installments,
            )
        }

        return ParsedTemplate(
            loans = loans,
            emptyMonths = emptyMonths,
            creditCards = cards,
        )
    }

    private fun matchLoanName(closureHeader: String, loanNames: List<String>): String? {
        val exact = loanNames.firstOrNull { it.equals(closureHeader, ignoreCase = true) }
        if (exact != null) return exact
        val normalizedHeader = closureHeader
            .replace("KAPAMA TUTAR", "", ignoreCase = true)
            .replace("KREDİ", "", ignoreCase = true)
            .replace("KREDI", "", ignoreCase = true)
            .trim()
        return loanNames.firstOrNull { name ->
            name.contains(normalizedHeader, ignoreCase = true)
        }
    }

    private fun parseTurkishMonthYear(cell: String): String? {
        val parts = cell.trim().split(Regex("""\s+"""))
        if (parts.size != 2) return null
        val monthNum = TURKISH_MONTHS[parts[0].lowercase(Locale.Builder().setLanguage("tr").setRegion("TR").build())]
            ?: return null
        val year = parts[1].toIntOrNull() ?: return null
        return "%04d-%02d".format(Locale.US, year, monthNum)
    }

    private fun buildCanonicalPreviewPayload(
        fileName: String,
        fileFormat: SpreadsheetFormat,
        delimiter: String?,
        referenceDateEpochDay: Long,
        loans: List<ImportPreviewLoan>,
        creditCards: List<ImportPreviewCreditCard>,
        emptyScheduleYearMonths: List<String>,
    ): String {
        val loanJsonList = loans.map { loan ->
            val instJson = loan.installments.map { inst ->
                CanonicalSerializer.canonicalRecord(
                    "yearMonth" to inst.yearMonth,
                    "amountKurus" to inst.amountKurus,
                )
            }
            CanonicalSerializer.canonicalRecord(
                "name" to loan.name,
                "monthlyInstallmentKurus" to loan.monthlyInstallmentKurus,
                "reportedClosureAmountKurus" to loan.reportedClosureAmountKurus,
                "installments" to CanonicalSerializer.canonicalList(instJson),
            )
        }
        val cardJsonList = creditCards.map { card ->
            CanonicalSerializer.canonicalRecord(
                "bankName" to card.bankName,
                "cardLimitKurus" to card.cardLimitKurus,
                "availableLimitKurus" to card.availableLimitKurus,
                "remainingStatementDebtKurus" to card.remainingStatementDebtKurus,
                "totalDebtKurus" to card.totalDebtKurus,
                "estimatedLimitGapKurus" to card.estimatedLimitGapKurus,
            )
        }
        return CanonicalSerializer.canonicalRecord(
            "fileName" to fileName,
            "fileFormat" to fileFormat.name,
            "delimiter" to delimiter,
            "referenceDateEpochDay" to referenceDateEpochDay,
            "loans" to CanonicalSerializer.canonicalList(loanJsonList),
            "creditCards" to CanonicalSerializer.canonicalList(cardJsonList),
            "emptyScheduleYearMonths" to emptyScheduleYearMonths.joinToString(","),
        )
    }

    companion object {
        const val ENTITY_IMPORT_BATCH = "IMPORT_BATCH"
        const val PREVIEW_TTL_MILLIS = 30L * 60L * 1000L
        private val TR_LOCALE = Locale.Builder().setLanguage("tr").setRegion("TR").build()

        private val TURKISH_MONTHS = mapOf(
            "ocak" to 1,
            "şubat" to 2,
            "subat" to 2,
            "mart" to 3,
            "nisan" to 4,
            "mayıs" to 5,
            "mayis" to 5,
            "haziran" to 6,
            "temmuz" to 7,
            "ağustos" to 8,
            "agustos" to 8,
            "eylül" to 9,
            "eylul" to 9,
            "ekim" to 10,
            "kasım" to 11,
            "kasim" to 11,
            "aralık" to 12,
            "aralik" to 12,
        )
    }
}
