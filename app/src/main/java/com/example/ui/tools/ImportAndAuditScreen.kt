package com.example.ui.tools

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.ImportPreview
import com.example.ui.common.toMoneyText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ImportAndAuditScreen(
    viewModel: ImportAndAuditViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val importState by viewModel.importState.collectAsStateWithLifecycle()
    val backupState by viewModel.backupState.collectAsStateWithLifecycle()

    val chainResult by viewModel.chainVerification.collectAsStateWithLifecycle()
    val auditError by viewModel.auditError.collectAsStateWithLifecycle()
    val auditLogs by viewModel.auditLogs.collectAsStateWithLifecycle()
    val integritySummary by viewModel.integritySummary.collectAsStateWithLifecycle()

    var fileName by rememberSaveable { mutableStateOf("borc_tablosu.csv") }
    var csvText by rememberSaveable { mutableStateOf("") }
    var confirmChecked by rememberSaveable { mutableStateOf(false) }

    val context = LocalContext.current
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            val resolvedName = queryDisplayName(context, uri) ?: "secilen_dosya.csv"
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            if (content != null) {
                fileName = resolvedName
                csvText = content
                confirmChecked = false
                viewModel.clearImportError()
            }
        }
    }
    val backupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.createBackup(uri)
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.restoreBackup(uri)
        }
    }



    Column(modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Geri")
            }
            Text(
                "CSV İçe Aktarım & Denetim",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        }

        LazyColumn(
            Modifier
                .fillMaxSize()
                .testTag("import_audit_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Veritabanı Yerel Yedekleme (ZIP / SHA-256)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "SQLite veritabanınızı Android SAF (Storage Access Framework) ile güvenli bir ZIP arşivi olarak kaydedin.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                                    backupLauncher.launch("finans_ajani_backup_$timeStamp.zip")
                                },
                                enabled = !backupState.isWorking,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("create_backup_button"),
                            ) {
                                Text("Yedek Oluştur")
                            }
                            OutlinedButton(
                                onClick = {
                                    restoreLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*"))
                                },
                                enabled = !backupState.isWorking,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("restore_backup_button"),
                            ) {
                                Text("Yedeği Geri Yükle")
                            }
                        }

                        backupState.successMessage?.let { msg ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(msg, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                                backupState.sha256?.let { sha ->
                                    Text("SHA-256: $sha", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }

                        backupState.error?.let { err ->
                            Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }


            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "CSV Şablonu İçe Aktar (Noktalı Virgül ';')",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "Önizleme ve SHA-256 doğrulamalı kullanıcı onayı olmadan veritabanına kayıt yazılmaz.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { filePicker.launch(arrayOf("text/*", "text/csv", "text/comma-separated-values")) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("pick_csv_file_button"),
                            ) {
                                Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                                Text("CSV Dosyası Seç")
                            }
                            TextButton(
                                onClick = {
                                    fileName = "ornek_tablo.csv"
                                    csvText = SAMPLE_TEMPLATE_CSV
                                    confirmChecked = false
                                    viewModel.clearImportError()
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("fill_sample_csv_button"),
                            ) { Text("Örnek Şablon") }
                        }
                        OutlinedTextField(
                            value = fileName,
                            onValueChange = { fileName = it },
                            label = { Text("Dosya adı") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = csvText,
                            onValueChange = {
                                csvText = it
                                confirmChecked = false
                            },
                            label = { Text("CSV içeriği") },
                            minLines = 4,
                            maxLines = 8,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("csv_content_input"),
                        )
                        Button(
                            onClick = {
                                confirmChecked = false
                                viewModel.prepareCsvPreview(fileName, csvText)
                            },
                            enabled = !importState.isWorking,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("prepare_csv_preview_button"),
                        ) {
                            if (importState.isWorking) {
                                CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp))
                            }
                            Text("Önizleme Oluştur")
                        }

                        importState.error?.let { err ->
                            Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            importState.preview?.let { preview ->
                item {
                    ImportPreviewConfirmationCard(
                        preview = preview,
                        confirmChecked = confirmChecked,
                        isWorking = importState.isWorking,
                        onCheckedChange = { confirmChecked = it },
                        onConfirm = { viewModel.confirmAndCommitPreview() },
                        onDiscard = {
                            confirmChecked = false
                            viewModel.discardPreview()
                        },
                    )
                }
            }

            importState.committedBatch?.let { batch ->
                item {
                    Card(
                        Modifier
                            .fillMaxWidth()
                            .testTag("import_committed_card"),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("İçe Aktarım Tamamlandı", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                "${batch.fileName}: ${batch.insertedCount} eklendi, ${batch.updatedCount} güncellendi",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "SHA-256: ${batch.committedDigestSha256?.take(16).orEmpty()}...",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }

            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Denetim Zinciri (Append-Only)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            OutlinedButton(
                                onClick = { viewModel.verifyAuditChain() },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("verify_audit_chain_button"),
                            ) {
                                Icon(Icons.Outlined.VerifiedUser, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                                Text("Zinciri Doğrula")
                            }
                        }

                        chainResult?.let { res ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    if (res.isValid) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (res.isValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                )
                                Text(
                                    if (res.isValid) {
                                        "Denetim zinciri geçerli (${auditLogs.size} kayıt doğrulandı)."
                                    } else {
                                        "Zincir hatası (id=${res.brokenAtLogId}): ${res.reason.orEmpty()}"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (res.isValid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                )
                            }
                        }

                        auditError?.let { err ->
                            Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }

                        integritySummary?.let { sum ->
                            Text(
                                "Yedekleme kapsamı: ${sum.backupDatabaseName} (Otomatik yedek + cihaz aktarımı aktif)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.testTag("integrity_backup_scope"),
                            )
                            Text(
                                "Kayıt bütünlüğü: ${sum.activeAccountCount} hesap, ${sum.activeLoanCount} kredi, ${sum.activeCardCount} kart, ${sum.activeTransactionCount} işlem",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "Likit: ${sum.totalLiquidCashKurus.toMoneyText()} • Kart borcu: ${sum.totalCardDebtKurus.toMoneyText()} • Planlı kredi: ${sum.totalLoanScheduledRemainingKurus.toMoneyText()}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (sum.unverifiedLoanPaymentsCount > 0) {
                                Text(
                                    "Uyarı: ${sum.unverifiedLoanPaymentsCount} kredi ödemesi henüz VERIFIED_EXACT değil.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        }
                    }
                }
            }

            item {
                Text("Son Denetim Kayıtları (${auditLogs.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }

            if (auditLogs.isEmpty()) {
                item {
                    Text("Henüz denetim kaydı yok.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                items(auditLogs.take(30), key = { "audit_${it.id}" }) { entry ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(entry.actionType.labelTr(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                Text(formatTimestamp(entry.createdAtMillis), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(entry.summary, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${entry.entityType}#${entry.entityId} • SHA-256: ${entry.entrySha256.take(12)}...",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportPreviewConfirmationCard(
    preview: ImportPreview,
    confirmChecked: Boolean,
    isWorking: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDiscard: () -> Unit,
) {
    Card(
        Modifier
            .fillMaxWidth()
            .testTag("import_preview_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("İçe Aktarım Önizlemesi", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Yeni kredi: ${preview.diffSummary.newLoansCount}, Güncellenen: ${preview.diffSummary.updatedLoansCount}, Taksit: ${preview.diffSummary.newInstallmentsCount}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "Yeni kart: ${preview.diffSummary.newCardsCount}, Güncellenen: ${preview.diffSummary.updatedCardsCount}, Ekstre: ${preview.diffSummary.newStatementsCount}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "Önizleme SHA-256: ${preview.payloadDigestSha256.take(16)}...",
                style = MaterialTheme.typography.labelSmall,
            )

            preview.loans.forEach { loan ->
                val instTotal = loan.installments.sumOf { it.amountKurus }
                Text(
                    "• Kredi: ${loan.name} (${loan.installments.size} taksit, toplam ${instTotal.toMoneyText()})",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            preview.creditCards.forEach { card ->
                val gapInfo = card.estimatedLimitGapKurus?.let { " • Tahmini fark (ESTIMATED): ${it.toMoneyText()}" }.orEmpty()
                Text(
                    "• Kart: ${card.bankName} (Borç ${card.totalDebtKurus.toMoneyText()}$gapInfo)",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (preview.emptyScheduleYearMonths.isNotEmpty()) {
                Text(
                    "Boş aylar: ${preview.emptyScheduleYearMonths.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            preview.diffSummary.warnings.forEach { warning ->
                Text(
                    "Uyarı: $warning",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = confirmChecked,
                    onCheckedChange = onCheckedChange,
                    modifier = Modifier.testTag("confirm_csv_checkbox"),
                )
                Text(
                    "Önizleme içeriğini inceledim ve onaylıyorum.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onConfirm,
                    enabled = confirmChecked && !isWorking,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("commit_csv_import_button"),
                ) { Text("Onayla ve Aktar") }
                OutlinedButton(
                    onClick = onDiscard,
                    enabled = !isWorking,
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) { Text("Vazgeç") }
            }
        }
    }
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String? {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) return cursor.getString(idx)
        }
    }
    return null
}

private fun formatTimestamp(millis: Long): String {
    val sdf = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
    return sdf.format(Date(millis))
}

private const val SAMPLE_TEMPLATE_CSV = """Ay;Ihtiyac Kredisi
Kasım 2026;5.000,00
Aralık 2026;5.000,00
X BANKASI KREDİ KARTI
KULLANILABİLİR LİMİT;30.000,00
KART LİMİTİ;50.000,00
KALAN EKSTRE BORCU;12.000,00
TOPLAM KART BORCU;18.000,00"""
