package com.example.ui.debts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.AllocationPrecision
import com.example.domain.model.CardInstallment
import com.example.domain.model.CreditCardStatement
import com.example.domain.model.DataPrecision
import com.example.domain.model.StatementReconciliationStatus
import com.example.ui.common.formatEpochDay
import com.example.ui.common.toMoneyText
import com.example.ui.common.todayEpochDay

@Composable
fun CardDetailScreen(
    viewModel: CardDetailViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val actionError by viewModel.actionError.collectAsStateWithLifecycle()

    var showHoldDialog by rememberSaveable { mutableStateOf(false) }
    var showStatementDialog by rememberSaveable { mutableStateOf(false) }
    var showInstallmentDialog by rememberSaveable { mutableStateOf(false) }
    var allocatePaymentTxId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showArchiveDialog by rememberSaveable { mutableStateOf(false) }
    var showEditDialog by rememberSaveable { mutableStateOf(false) }
    var showDeleteDialog by rememberSaveable { mutableStateOf(false) }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Geri")
                }
                Text(
                    state.card?.bankName ?: "Kart Detayı",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (state.card != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { viewModel.clearError(); showEditDialog = true }) { Text("Düzenle") }
                    TextButton(onClick = { viewModel.clearError(); showDeleteDialog = true }) { Text("Sil") }
                    IconButton(
                        onClick = { viewModel.clearError(); showArchiveDialog = true },
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("archive_card_button"),
                    ) {
                        Icon(Icons.Outlined.Archive, contentDescription = "Kartı arşivle")
                    }
                }
            }
        }

        actionError?.let { Text(it, modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }

        if (state.isLoading) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
            return@Column
        }

        val card = state.card
        if (card == null) {
            Text(
                state.error ?: "Kredi kartı bulunamadı.",
                modifier = Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.error,
            )
            return@Column
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Güncel Kart Borcu", style = MaterialTheme.typography.labelLarge)
                        Text(card.totalDebtKurus.toMoneyText(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "Limit: ${card.cardLimitKurus.toMoneyText()} • Kullanılabilir: ${card.availableLimitKurus.toMoneyText()}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        val holdLabel = when (card.pendingAuthorizationPrecision) {
                            DataPrecision.VERIFIED_EXACT ->
                                "Doğrulanmış provizyon: ${(card.verifiedPendingAuthorizationKurus ?: 0L).toMoneyText()}"
                            DataPrecision.ESTIMATED ->
                                "Tahmini limit farkı: ${(card.estimatedLimitGapKurus ?: 0L).toMoneyText()}"
                            DataPrecision.NONE -> "Provizyon henüz doğrulanmadı"
                        }
                        Text(holdLabel, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(
                            onClick = { viewModel.clearError(); showHoldDialog = true },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("verify_hold_button"),
                        ) { Text("Provizyon Doğrula") }
                    }
                }
            }

            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Ekstreler (${state.statements.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    TextButton(
                        onClick = { viewModel.clearError(); showStatementDialog = true },
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("add_statement_button"),
                    ) { Text("+ Ekstre Ekle") }
                }
            }
            if (state.statements.isEmpty()) {
                item { Text("Henüz ekstre kaydı yok.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                items(state.statements, key = { "stmt_${it.id}" }) { stmt ->
                    StatementRow(stmt)
                }
            }

            if (state.cardPayments.isNotEmpty() && state.statements.isNotEmpty()) {
                item {
                    Text("Kart Ödemeleri (Ekstre Tahsisatı)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                items(state.cardPayments, key = { "pay_${it.transaction.id}" }) { pay ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.padding(14.dp).fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(pay.transaction.title, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${formatEpochDay(pay.transaction.effectiveDateEpochDay)} • Tahsis edilen: ${pay.allocatedKurus.toMoneyText()} / ${pay.transaction.amountKurus.toMoneyText()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (pay.unallocatedKurus > 0L) {
                                TextButton(
                                    onClick = { viewModel.clearError(); allocatePaymentTxId = pay.transaction.id },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) { Text("Tahsis Et") }
                            }
                        }
                    }
                }
            }

            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Kart Taksitleri (${state.installments.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    TextButton(
                        onClick = { viewModel.clearError(); showInstallmentDialog = true },
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("add_card_installment_button"),
                    ) { Text("+ Taksit Ekle") }
                }
            }
            if (state.installments.isEmpty()) {
                item { Text("Kayıtlı kart taksiti yok.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                items(state.installments, key = { "cinst_${it.id}" }) { inst ->
                    CardInstallmentRow(inst)
                }
            }
        }
    }

    if (showHoldDialog) {
        VerifyHoldDialog(
            error = actionError,
            onDismiss = { showHoldDialog = false },
            onConfirm = { amount, note -> viewModel.verifyPendingHold(amount, note) { showHoldDialog = false } },
        )
    }
    if (showStatementDialog) {
        AddStatementDialog(
            error = actionError,
            onDismiss = { showStatementDialog = false },
            onSave = { period, opening, total, minPay, includeDates ->
                val today = todayEpochDay()
                viewModel.addStatement(
                    periodLabel = period,
                    openingDebtText = opening,
                    statementTotalText = total,
                    minimumPaymentText = minPay,
                    statementDateEpochDay = if (includeDates) today else null,
                    dueDateEpochDay = if (includeDates) today + 10L else null,
                ) { showStatementDialog = false }
            },
        )
    }
    if (showInstallmentDialog) {
        AddCardInstallmentDialog(
            error = actionError,
            onDismiss = { showInstallmentDialog = false },
            onSave = { desc, total, monthly, totalCount, remCount, startYm ->
                viewModel.addInstallment(desc, total, monthly, totalCount, remCount, startYm) { showInstallmentDialog = false }
            },
        )
    }
    allocatePaymentTxId?.let { txId ->
        val payment = state.cardPayments.firstOrNull { it.transaction.id == txId }
        if (payment != null) {
            AllocatePaymentDialog(
                statements = state.statements,
                maxAmountKurus = payment.unallocatedKurus,
                error = actionError,
                onDismiss = { allocatePaymentTxId = null },
                onConfirm = { statementId, amountText, precision ->
                    viewModel.allocatePaymentToStatement(txId, statementId, amountText, precision) {
                        allocatePaymentTxId = null
                    }
                },
            )
        }
    }
    if (showEditDialog) {
        state.card?.let { card ->
            EditCreditCardDialog(
                card = card,
                error = actionError,
                onDismiss = { showEditDialog = false },
                onSave = { bank, limit, statementDay, dueDay, contractual, kkdf, bsmv, minimum, defaultRate ->
                    viewModel.editCard(
                        bankName = bank,
                        cardLimitText = limit,
                        statementDayText = statementDay,
                        dueDayText = dueDay,
                        contractualRatePercentText = contractual,
                        kkdfPercentText = kkdf,
                        bsmvPercentText = bsmv,
                        minPaymentRatePercentText = minimum,
                        defaultRatePercentText = defaultRate,
                    ) { showEditDialog = false }
                },
            )
        }
    }
    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Kredi kartı silinsin mi?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Kart yalnızca işlem, ekstre, taksit veya tekrarlayan kural bağlantısı yoksa silinebilir. Bağlantılı finansal kayıtlar korunur; silme engellenirse arşivleme seçeneğini kullanın.")
                    actionError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.deleteCard { showDeleteDialog = false; onBack() } }) { Text("Sil") }
            },
            dismissButton = { TextButton(onClick = { showDeleteDialog = false }) { Text("Vazgeç") } },
        )
    }
    if (showArchiveDialog) {
        ArchiveConfirmDialog(
            title = "Kartı Arşivle",
            error = actionError,
            onDismiss = { showArchiveDialog = false },
            onConfirm = { reason -> viewModel.archiveCard(reason) { showArchiveDialog = false; onBack() } },
        )
    }
}

@Composable
private fun EditCreditCardDialog(
    card: com.example.domain.model.CreditCard,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, String, String, String, String, String) -> Unit,
) {
    fun percentText(bps: Int?): String = bps?.let { "${it / 100}.${(it % 100).toString().padStart(2, '0')}" } ?: ""
    var bank by rememberSaveable { mutableStateOf(card.bankName) }
    var limit by rememberSaveable { mutableStateOf("${card.cardLimitKurus / 100}.${(card.cardLimitKurus % 100).toString().padStart(2, '0')}") }
    var statementDay by rememberSaveable { mutableStateOf(card.statementDay?.toString() ?: "") }
    var dueDay by rememberSaveable { mutableStateOf(card.dueDay?.toString() ?: "") }
    var contractual by rememberSaveable { mutableStateOf(percentText(card.contractualInterestRateBps)) }
    var kkdf by rememberSaveable { mutableStateOf(percentText(card.taxParameters.kkdfRateBps)) }
    var bsmv by rememberSaveable { mutableStateOf(percentText(card.taxParameters.bsmvRateBps)) }
    var minimum by rememberSaveable { mutableStateOf(percentText(card.minPaymentRateBps)) }
    var defaultRate by rememberSaveable { mutableStateOf(percentText(card.defaultInterestRateBps)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Kredi kartını düzenle") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardEditField(bank, "Banka / kart adı", { bank = it })
                CardEditField(limit, "Kart limiti (₺)", { limit = it }, KeyboardType.Decimal)
                CardEditField(statementDay, "Ekstre kesim günü", { statementDay = it }, KeyboardType.Number)
                CardEditField(dueDay, "Son ödeme günü", { dueDay = it }, KeyboardType.Number)
                CardEditField(contractual, "Akdi faiz (%)", { contractual = it }, KeyboardType.Decimal)
                CardEditField(defaultRate, "Gecikme faizi (%)", { defaultRate = it }, KeyboardType.Decimal)
                CardEditField(minimum, "Asgari ödeme (%)", { minimum = it }, KeyboardType.Decimal)
                CardEditField(kkdf, "KKDF (%)", { kkdf = it }, KeyboardType.Decimal)
                CardEditField(bsmv, "BSMV (%)", { bsmv = it }, KeyboardType.Decimal)
                Text("Ekstre, taksit ve ödeme geçmişi korunur.", style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(bank, limit, statementDay, dueDay, contractual, kkdf, bsmv, minimum, defaultRate) }) { Text("Kaydet") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}

@Composable
private fun CardEditField(
    value: String,
    label: String,
    onValueChange: (String) -> Unit,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun StatementRow(stmt: CreditCardStatement) {
    val statusLabel = when (stmt.reconciliationStatus) {
        StatementReconciliationStatus.VERIFIED_EXACT -> "Kesin Mutabık"
        StatementReconciliationStatus.UNALLOCATED_PAYMENT_PENDING -> "Tahsis Bekliyor"
        StatementReconciliationStatus.SNAPSHOT_WITHOUT_CYCLE_DATES -> "Dönem Tarihsiz Anlık Görüntü"
    }
    val remaining = stmt.verifiedRemainingDebtKurus ?: stmt.estimatedRemainingDebtKurus ?: stmt.openingRemainingDebtKurus
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stmt.statementPeriodLabel ?: "Ekstre #${stmt.id}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(remaining.toMoneyText(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            Text(statusLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            stmt.statementTotalKurus?.let {
                Text("Ekstre toplamı: ${it.toMoneyText()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CardInstallmentRow(inst: CardInstallment) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(14.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(inst.description, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "${inst.remainingInstallments}/${inst.totalInstallments} taksit • Başlangıç: ${inst.startYearMonth}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("${inst.monthlyAmountKurus.toMoneyText()}/ay", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun VerifyHoldDialog(error: String?, onDismiss: () -> Unit, onConfirm: (String, String) -> Unit) {
    var amount by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Provizyon / Bloke Doğrula") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it },
                    label = { Text("Provizyon tutarı (₺)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note, onValueChange = { note = it },
                    label = { Text("Not (opsiyonel)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(amount, note) }) { Text("Doğrula") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}

@Composable
private fun AddStatementDialog(
    error: String?,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, Boolean) -> Unit,
) {
    var period by rememberSaveable { mutableStateOf("") }
    var openingDebt by rememberSaveable { mutableStateOf("") }
    var total by rememberSaveable { mutableStateOf("") }
    var minPayment by rememberSaveable { mutableStateOf("") }
    var includeCycleDates by rememberSaveable { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Yeni Ekstre") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = period, onValueChange = { period = it },
                    label = { Text("Dönem etiketi (ör. 2026-11)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = openingDebt, onValueChange = { openingDebt = it },
                    label = { Text("Kalan ekstre borcu (₺)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = total, onValueChange = { total = it },
                    label = { Text("Ekstre toplamı (₺, opsiyonel)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = minPayment, onValueChange = { minPayment = it },
                    label = { Text("Asgari ödeme (₺, opsiyonel)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                )
                FilterChip(
                    selected = includeCycleDates,
                    onClick = { includeCycleDates = !includeCycleDates },
                    label = { Text("Bugünkü kesim/vade (+10g) ile ekle") },
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(period, openingDebt, total, minPayment, includeCycleDates) }) { Text("Kaydet") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}

@Composable
private fun AddCardInstallmentDialog(
    error: String?,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, String, String) -> Unit,
) {
    var desc by rememberSaveable { mutableStateOf("") }
    var total by rememberSaveable { mutableStateOf("") }
    var monthly by rememberSaveable { mutableStateOf("") }
    var totalCount by rememberSaveable { mutableStateOf("") }
    var remCount by rememberSaveable { mutableStateOf("") }
    var startYm by rememberSaveable { mutableStateOf(buildPlannedYearMonths(todayEpochDay(), 1).first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Yeni Kart Taksiti") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Açıklama") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = total, onValueChange = { total = it }, label = { Text("Toplam tutar (₺)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = monthly, onValueChange = { monthly = it }, label = { Text("Aylık tutar (₺)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = totalCount, onValueChange = { totalCount = it }, label = { Text("Toplam ay") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    OutlinedTextField(value = remCount, onValueChange = { remCount = it }, label = { Text("Kalan ay") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = startYm, onValueChange = { startYm = it }, label = { Text("Başlangıç (YYYY-AA)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(desc, total, monthly, totalCount, remCount, startYm) }) { Text("Kaydet") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}

@Composable
private fun AllocatePaymentDialog(
    statements: List<CreditCardStatement>,
    maxAmountKurus: Long,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (Long, String, AllocationPrecision) -> Unit,
) {
    var selectedStmtId by rememberSaveable { mutableStateOf(statements.firstOrNull()?.id) }
    var amount by rememberSaveable { mutableStateOf("") }
    var isExact by rememberSaveable { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ödemeyi Ekstreye Tahsis Et") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Tahsis edilebilir tutar: ${maxAmountKurus.toMoneyText()}", style = MaterialTheme.typography.bodySmall)
                statements.forEach { s ->
                    FilterChip(
                        selected = selectedStmtId == s.id,
                        onClick = { selectedStmtId = s.id },
                        label = { Text("${s.statementPeriodLabel ?: "Ekstre #${s.id}"} (${(s.verifiedRemainingDebtKurus ?: s.openingRemainingDebtKurus).toMoneyText()})") },
                    )
                }
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it },
                    label = { Text("Tahsis tutarı (₺)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = isExact, onClick = { isExact = true }, label = { Text("Kesin") })
                    FilterChip(selected = !isExact, onClick = { isExact = false }, label = { Text("Tahmini") })
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val stmtId = selectedStmtId ?: return@TextButton
                    onConfirm(stmtId, amount, if (isExact) AllocationPrecision.VERIFIED_EXACT else AllocationPrecision.ESTIMATED)
                },
            ) { Text("Tahsis Et") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}

@Composable
internal fun ArchiveConfirmDialog(
    title: String,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var reason by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Kayıt silinmez; denetim zinciriyle arşivlenir.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = reason, onValueChange = { reason = it },
                    label = { Text("Arşivleme nedeni") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(reason) }) { Text("Onayla") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}
