package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.model.AuditActionType
import com.example.domain.model.ImportBatchStatus
import com.example.domain.model.SpreadsheetFormat

@Entity(
    tableName = "import_batches",
    indices = [
        Index(value = ["previewId"], unique = true),
        Index(value = ["status"]),
    ],
)
data class ImportBatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val previewId: String,
    val fileName: String,
    val fileFormat: SpreadsheetFormat,
    val delimiter: String? = null,
    val payloadDigestSha256: String,
    val canonicalPreviewJson: String,
    val templateLayoutJson: String,
    val status: ImportBatchStatus,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
    val committedAtMillis: Long? = null,
    val committedDigestSha256: String? = null,
    val insertedCount: Int = 0,
    val updatedCount: Int = 0,
    val skippedCount: Int = 0,
)

@Entity(
    tableName = "financial_audit_logs",
    indices = [
        Index(value = ["entityType", "entityId"]),
        Index(value = ["createdAtMillis"]),
    ],
)
data class FinancialAuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val entityType: String,
    val entityId: Long,
    val actionType: AuditActionType,
    val summary: String,
    val beforeSnapshotJson: String? = null,
    val afterSnapshotJson: String? = null,
    val approvalDigestSha256: String? = null,
    val previousEntrySha256: String? = null,
    val entrySha256: String,
    val createdAtMillis: Long,
)
