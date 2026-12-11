package com.example.ui.tools

import android.net.Uri
import com.example.core.backup.DatabaseBackupManager
import com.example.data.local.db.AppDatabase

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.ledger.AuditChainVerificationResult
import com.example.domain.model.AuditActionType
import com.example.domain.model.AuditLogEntry
import com.example.domain.model.DataPrecision
import com.example.domain.model.ImportBatch
import com.example.domain.model.ImportConfirmationReceipt
import com.example.domain.model.ImportPreview
import com.example.domain.model.TransactionType
import com.example.domain.repository.AccountRepository
import com.example.domain.repository.AuditLogRepository
import com.example.domain.repository.DebtRepository
import com.example.domain.repository.SpreadsheetImportRepository
import com.example.domain.repository.TransactionRepository
import com.example.ui.common.todayEpochDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class BackupWorkflowState(
    val isWorking: Boolean = false,
    val successMessage: String? = null,
    val sha256: String? = null,
    val error: String? = null,
)


data class ImportWorkflowState(
    val isWorking: Boolean = false,
    val preview: ImportPreview? = null,
    val committedBatch: ImportBatch? = null,
    val error: String? = null,
)

data class FinancialIntegritySummary(
    val backupDatabaseName: String = "finans_ajani.db",
    val activeAccountCount: Int = 0,
    val activeLoanCount: Int = 0,
    val activeCardCount: Int = 0,
    val activeTransactionCount: Int = 0,
    val unverifiedLoanPaymentsCount: Int = 0,
    val totalLiquidCashKurus: Long = 0L,
    val totalCardDebtKurus: Long = 0L,
    val totalLoanScheduledRemainingKurus: Long = 0L,
)

class ImportAndAuditViewModel(
    private val spreadsheetImportRepository: SpreadsheetImportRepository,
    private val auditLogRepository: AuditLogRepository,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val todayProvider: () -> Long = { todayEpochDay() },
    private val databaseBackupManager: DatabaseBackupManager? = null,
    private val database: AppDatabase? = null,
    accountRepository: AccountRepository? = null,
    debtRepository: DebtRepository? = null,
    transactionRepository: TransactionRepository? = null,
) : ViewModel() {

    private val _importState = MutableStateFlow(ImportWorkflowState())
    val importState: StateFlow<ImportWorkflowState> = _importState.asStateFlow()

    private val _backupState = MutableStateFlow(BackupWorkflowState())
    val backupState: StateFlow<BackupWorkflowState> = _backupState.asStateFlow()

    private val _chainVerification = MutableStateFlow<AuditChainVerificationResult?>(null)
    val chainVerification: StateFlow<AuditChainVerificationResult?> = _chainVerification.asStateFlow()

    private val _auditError = MutableStateFlow<String?>(null)
    val auditError: StateFlow<String?> = _auditError.asStateFlow()

    val auditLogs: StateFlow<List<AuditLogEntry>> = auditLogRepository.observeAuditLogs()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val integritySummary: StateFlow<FinancialIntegritySummary?> = if (
        accountRepository != null && debtRepository != null && transactionRepository != null
    ) {
        combine(
            accountRepository.observeActiveAccounts(),
            debtRepository.observeActiveLoans(),
            debtRepository.observeActiveCreditCards(),
            transactionRepository.observeActiveTransactions(),
        ) { accounts, loans, cards, txs ->
            val unverifiedLoanTx = txs.count {
                it.type == TransactionType.LOAN_PAYMENT && it.breakdownPrecision != DataPrecision.VERIFIED_EXACT
            }
            val summary: FinancialIntegritySummary? = FinancialIntegritySummary(
                activeAccountCount = accounts.size,
                activeLoanCount = loans.size,
                activeCardCount = cards.size,
                activeTransactionCount = txs.size,
                unverifiedLoanPaymentsCount = unverifiedLoanTx,
                totalLiquidCashKurus = accounts.sumOf { it.currentBalanceKurus },
                totalCardDebtKurus = cards.sumOf { it.totalDebtKurus },
                totalLoanScheduledRemainingKurus = loans.sumOf { it.totalScheduledRemainingKurus },
            )
            summary
        }.catch { emit(null) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    } else {
        flowOf<FinancialIntegritySummary?>(null)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    fun clearImportError() {
        _importState.value = _importState.value.copy(error = null)
    }

    fun clearBackupMessage() {
        _backupState.value = BackupWorkflowState()
    }

    fun discardPreview() {
        _importState.value = _importState.value.copy(preview = null, error = null)
    }

    fun restoreBackup(sourceUri: Uri) {
        val manager = databaseBackupManager
        val db = database
        if (manager == null || db == null) {
            _backupState.value = _backupState.value.copy(error = "Yedekleme yöneticisi veya veritabanı bulunamadı.")
            return
        }

        viewModelScope.launch {
            _backupState.value = _backupState.value.copy(isWorking = true, error = null, successMessage = null)
            try {
                when (val result = manager.restoreBackup(db, sourceUri)) {
                    is DatabaseBackupManager.RestoreResult.Success -> {
                        _backupState.value = BackupWorkflowState(
                            isWorking = false,
                            successMessage = "Veritabanı yedekten başarıyla geri yüklendi (SHA-256: ${result.sha256.take(16)}...). Lütfen ekranı yenileyin.",
                            sha256 = result.sha256,
                        )
                    }
                    is DatabaseBackupManager.RestoreResult.Error -> {
                        _backupState.value = BackupWorkflowState(
                            isWorking = false,
                            error = result.message,
                        )
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _backupState.value = BackupWorkflowState(
                    isWorking = false,
                    error = t.message ?: "Geri yükleme sırasında bir hata oluştu.",
                )
            }
        }
    }

    fun createBackup(destinationUri: Uri) {
        val manager = databaseBackupManager
        val db = database
        if (manager == null || db == null) {
            _backupState.value = BackupWorkflowState(error = "Yedekleme yöneticisi veya veritabanı bulunamadı.")
            return
        }

        viewModelScope.launch {
            _backupState.value = BackupWorkflowState(isWorking = true)
            try {
                when (val result = manager.createBackup(db, destinationUri)) {
                    is DatabaseBackupManager.BackupResult.Success -> {
                        _backupState.value = BackupWorkflowState(
                            isWorking = false,
                            successMessage = "Yedek başarıyla oluşturuldu.",
                            sha256 = result.sha256,
                        )
                    }
                    is DatabaseBackupManager.BackupResult.Error -> {
                        _backupState.value = BackupWorkflowState(
                            isWorking = false,
                            error = result.message,
                        )
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _backupState.value = BackupWorkflowState(
                    isWorking = false,
                    error = t.message ?: "Yedek oluşturulurken bir hata oluştu.",
                )
            }
        }
    }

    fun prepareCsvPreview(
        fileName: String,
        csvContent: String,
        referenceEpochDay: Long = todayProvider(),
    ) {
        val cleanName = fileName.trim().ifBlank { "manuel_aktarim.csv" }
        if (csvContent.isBlank()) {
            _importState.value = _importState.value.copy(error = "CSV içeriği boş olamaz.")
            return
        }
        viewModelScope.launch {
            _importState.value = ImportWorkflowState(isWorking = true)
            try {
                val preview = spreadsheetImportRepository.prepareCsvImportPreview(
                    fileName = cleanName,
                    csvContent = csvContent,
                    referenceDateEpochDay = referenceEpochDay,
                )
                _importState.value = ImportWorkflowState(isWorking = false, preview = preview)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _importState.value = ImportWorkflowState(
                    isWorking = false,
                    error = t.message ?: "CSV önizlemesi hazırlanamadı.",
                )
            }
        }
    }

    fun confirmAndCommitPreview() {
        val currentPreview = _importState.value.preview ?: run {
            _importState.value = _importState.value.copy(error = "Onaylanacak aktif bir önizleme yok.")
            return
        }
        viewModelScope.launch {
            _importState.value = _importState.value.copy(isWorking = true, error = null)
            try {
                val receipt = ImportConfirmationReceipt(
                    previewId = currentPreview.previewId,
                    confirmedDigestSha256 = currentPreview.payloadDigestSha256,
                    confirmedAtMillis = clockMillis(),
                )
                val batch = spreadsheetImportRepository.commitImportPreview(
                    preview = currentPreview,
                    receipt = receipt,
                )
                _importState.value = ImportWorkflowState(
                    isWorking = false,
                    preview = null,
                    committedBatch = batch,
                )
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _importState.value = _importState.value.copy(
                    isWorking = false,
                    error = t.message ?: "İçe aktarım onaylanamadı.",
                )
            }
        }
    }

    fun verifyAuditChain() {
        viewModelScope.launch {
            _auditError.value = null
            try {
                _chainVerification.value = auditLogRepository.verifyAuditChainIntegrity()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _auditError.value = t.message ?: "Denetim zinciri doğrulanamadı."
            }
        }
    }
}

internal fun AuditActionType.labelTr(): String = when (this) {
    AuditActionType.CREATE -> "Oluşturma"
    AuditActionType.UPDATE -> "Güncelleme"
    AuditActionType.DELETE -> "Silme"
    AuditActionType.LEDGER_RECALCULATED -> "Defter Yeniden Hesaplandı"
    AuditActionType.PENDING_HOLD_VERIFIED -> "Provizyon Doğrulandı"
    AuditActionType.CARD_PAYMENT_ALLOCATED -> "Ekstre Tahsisatı"
    AuditActionType.LOAN_BREAKDOWN_VERIFIED -> "Kredi Dağılımı Doğrulandı"
    AuditActionType.IMPORT_PREVIEW_COMMITTED -> "CSV İçe Aktarım"
    AuditActionType.ARCHIVE_CONFIRMED -> "Arşivleme Onaylandı"
}
