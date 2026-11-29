package com.example.ui.debts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDatePickerState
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
import com.example.domain.engine.AnalysisScenarioMode
import com.example.domain.engine.EarlyClosureCalculationStatus
import com.example.domain.engine.EarlyLoanClosureResult
import com.example.domain.model.DataPrecision
import com.example.domain.model.DayCountConvention
import com.example.domain.model.InstallmentStatus
import com.example.domain.model.LoanInstallment
import com.example.domain.model.LoanPrincipalStatus
import com.example.domain.model.MonthlyToDailyRateMethod
import com.example.ui.common.MILLIS_PER_DAY
import com.example.ui.common.formatEpochDay
import com.example.ui.common.toMoneyText
import com.example.ui.common.todayEpochDay

@Composable
fun LoanDetailScreen(
    viewModel: LoanDetailViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val query by viewModel.closureQuery.collectAsStateWithLifecycle()
    val actionError by viewModel.actionError.collectAsStateWithLifecycle()

    var editingInstallment by rememberSaveable { mutableStateOf<Long?>(null) }
    var showArchiveDialog by rememberSaveable { mutableStateOf(false) }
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
                    state.loan?.name ?: "Kredi Detayı",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (state.loan != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { viewModel.clearError(); showDeleteDialog = true },
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("delete_loan_button"),
                    ) {
                        Icon(
                            Icons.Outlined.Delete,
                            contentDescription = "Krediyi sil",
                            tint = if (state.canDeleteLoan) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    IconButton(
                        onClick = { viewModel.clearError(); showArchiveDialog = true },
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("archive_loan_button"),
                    ) {
                        Icon(Icons.Outlined.Archive, contentDescription = "Krediyi arşivle")
                    }
                }
            }
        }

        if (state.isLoading) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
            return@Column
        }

        val loan = state.loan
        if (loan == null) {
            Text(state.error ?: "Kredi bulunamadı.", modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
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
                        Text("Kalan Planlı Ödeme", style = MaterialTheme.typography.labelLarge)
                        Text(loan.totalScheduledRemainingKurus.toMoneyText(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("Aylık taksit: ${loan.monthlyInstallmentKurus.toMoneyText()} • ${loan.remainingMonths} ay", style = MaterialTheme.typography.bodyMedium)
                        val principalLine = when (loan.principalBalanceStatus) {
                            LoanPrincipalStatus.VERIFIED_UP_TO_DATE ->
                                "Doğrulanmış kalan anapara: ${loan.verifiedRemainingPrincipalKurus?.toMoneyText() ?: "—"}"
                            LoanPrincipalStatus.STALE_UNVERIFIED_PAYMENT ->
                                "Kalan anapara güncel değil (kırılım bekliyor)"
                            LoanPrincipalStatus.UNAVAILABLE ->
                                "Doğrulanmış anapara girilmedi"
                        }
                        Text(principalLine, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            item {
                EarlyClosurePanel(
                    query = query,
                    result = state.earlyClosureResult,
                    error = actionError ?: state.closureError,
                    onApply = { mode, targetDay, lastAccrualDay, assumeContract, principal, rate, kkdf, bsmv, fee, dayCount, method ->
                        viewModel.updateClosureAnalysis(
                            scenarioMode = mode,
                            targetDateEpochDay = targetDay,
                            lastAccrualEpochDay = lastAccrualDay,
                            assumeContractAllows = assumeContract,
                            overridePrincipalText = principal,
                            overrideMonthlyRateText = rate,
                            overrideKkdfText = kkdf,
                            overrideBsmvText = bsmv,
                            overrideFeeText = fee,
                            dayCountConvention = dayCount,
                            rateMethod = method,
                        )
                    },
                )
            }

            item {
                Text("Taksit Planı (${state.installments.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            if (state.installments.isEmpty()) {
                item { Text("Planlı taksit kaydı yok.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                items(state.installments, key = { it.id }) { inst ->
                    LoanInstallmentRow(
                        installment = inst,
                        onEditBreakdown = {
                            viewModel.clearError()
                            editingInstallment = inst.id
                        },
                    )
                }
            }
        }
    }

    editingInstallment?.let { instId ->
        val inst = state.installments.firstOrNull { it.id == instId }
        if (inst != null) {
            InstallmentBreakdownDialog(
                installment = inst,
                error = actionError,
                onDismiss = { editingInstallment = null },
                onSave = { isExact, p, i, k, b ->
                    viewModel.saveInstallmentBreakdown(instId, isExact, p, i, k, b) { editingInstallment = null }
                },
            )
        }
    }

    if (showArchiveDialog) {
        ArchiveConfirmDialog(
            title = "Krediyi Arşivle",
            error = actionError,
            onDismiss = { showArchiveDialog = false },
            onConfirm = { reason -> viewModel.archiveLoan(reason) { showArchiveDialog = false; onBack() } },
        )
    }

    if (showDeleteDialog) {
        DeleteLoanDialog(
            loanName = state.loan?.name.orEmpty(),
            canDelete = state.canDeleteLoan,
            blockedReason = state.deleteBlockedReason,
            error = actionError,
            onDismiss = { showDeleteDialog = false },
            onConfirmDelete = { viewModel.deleteLoan { showDeleteDialog = false; onBack() } },
            onSwitchToArchive = {
                showDeleteDialog = false
                viewModel.clearError()
                showArchiveDialog = true
            },
        )
    }
}

@Composable
private fun DeleteLoanDialog(
    loanName: String,
    canDelete: Boolean,
    blockedReason: String?,
    error: String?,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit,
    onSwitchToArchive: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (canDelete) "Krediyi Sil" else "Kredi Silinemez") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canDelete) {
                    Text(
                        "\"$loanName\" için henüz ödeme veya muhasebe hareketi yok. Kredi ve planlı taksitleri kalıcı olarak silinecek, silme işlemi denetim kaydına işlenecektir.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Text(
                        blockedReason ?: "Finansal hareketi bulunan kredi silinemez. Bunun yerine arşivleyin.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (canDelete) {
                TextButton(
                    onClick = onConfirmDelete,
                    modifier = Modifier.testTag("confirm_delete_loan_button"),
                ) {
                    Text("Kalıcı Olarak Sil", color = MaterialTheme.colorScheme.error)
                }
            } else {
                TextButton(
                    onClick = onSwitchToArchive,
                    modifier = Modifier.testTag("switch_to_archive_button"),
                ) {
                    Text("Arşivle")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (canDelete) "Vazgeç" else "Kapat")
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EarlyClosurePanel(
    query: EarlyClosureQuery,
    result: EarlyLoanClosureResult?,
    error: String?,
    onApply: (
        AnalysisScenarioMode,
        Long,
        Long?,
        Boolean,
        String,
        String,
        String,
        String,
        String,
        DayCountConvention?,
        MonthlyToDailyRateMethod?,
    ) -> Unit,
) {
    var modeName by rememberSaveable { mutableStateOf(query.scenarioMode.name) }
    var targetDay by rememberSaveable { mutableStateOf(query.targetDateEpochDay) }
    var lastAccrualDay by rememberSaveable { mutableStateOf(query.lastAccrualEpochDay) }
    var pickTargetDate by rememberSaveable { mutableStateOf(false) }
    var pickAccrualDate by rememberSaveable { mutableStateOf(false) }
    var assumeContract by rememberSaveable { mutableStateOf(query.assumeContractAllowsEarlyClosure) }
    var overridePrincipal by rememberSaveable { mutableStateOf("") }
    var overrideRate by rememberSaveable { mutableStateOf("") }
    var overrideKkdf by rememberSaveable { mutableStateOf("") }
    var overrideBsmv by rememberSaveable { mutableStateOf("") }
    var overrideFee by rememberSaveable { mutableStateOf("") }
    var dayCountName by rememberSaveable { mutableStateOf<String?>(query.overrideDayCountConvention?.name) }
    var rateMethodName by rememberSaveable { mutableStateOf<String?>(query.overrideRateMethod?.name) }
    val mode = AnalysisScenarioMode.valueOf(modeName)

    Card(
        Modifier.fillMaxWidth().testTag("early_closure_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Erken Kapama Analizi", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { pickTargetDate = true },
                    modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
                ) { Text("Kapama: ${formatEpochDay(targetDay)}") }
                OutlinedButton(
                    onClick = { pickAccrualDate = true },
                    modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
                ) { Text("Son faiz: ${lastAccrualDay?.let { formatEpochDay(it) } ?: "Seç"}") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = mode == AnalysisScenarioMode.STRICT_FACTUAL,
                    onClick = {
                        modeName = AnalysisScenarioMode.STRICT_FACTUAL.name
                        onApply(AnalysisScenarioMode.STRICT_FACTUAL, targetDay, lastAccrualDay, false, "", "", "", "", "", null, null)
                    },
                    label = { Text("Gerçek Veri") },
                    modifier = Modifier.testTag("closure_mode_strict"),
                )
                FilterChip(
                    selected = mode == AnalysisScenarioMode.HYPOTHETICAL_SCENARIO,
                    onClick = {
                        modeName = AnalysisScenarioMode.HYPOTHETICAL_SCENARIO.name
                    },
                    label = { Text("Varsayımsal Senaryo") },
                    modifier = Modifier.testTag("closure_mode_hypothetical"),
                )
            }

            if (mode == AnalysisScenarioMode.HYPOTHETICAL_SCENARIO) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = assumeContract, onCheckedChange = { assumeContract = it })
                    Text("Sözleşme erken kapamaya izin veriyor varsay", style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = overridePrincipal, onValueChange = { overridePrincipal = it },
                        label = { Text("Anapara (₺)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = overrideRate, onValueChange = { overrideRate = it },
                        label = { Text("Aylık faiz %") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = overrideKkdf, onValueChange = { overrideKkdf = it },
                        label = { Text("KKDF %") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = overrideBsmv, onValueChange = { overrideBsmv = it },
                        label = { Text("BSMV %") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = overrideFee, onValueChange = { overrideFee = it },
                        label = { Text("Ceza/İnd %") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(DayCountConvention.values().toList()) { dc ->
                        FilterChip(
                            selected = dayCountName == dc.name,
                            onClick = { dayCountName = if (dayCountName == dc.name) null else dc.name },
                            label = { Text(dc.name) },
                        )
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(
                        listOf(
                            MonthlyToDailyRateMethod.THIRTY_DAY_DIVISOR to "30g",
                            MonthlyToDailyRateMethod.ACTUAL_CALENDAR_MONTH_DIVISOR to "AyGünü",
                            MonthlyToDailyRateMethod.COMPOUND_EQUIVALENT_FROM_MONTHLY to "Bileşik",
                        )
                    ) { (m, label) ->
                        FilterChip(
                            selected = rateMethodName == m.name,
                            onClick = { rateMethodName = if (rateMethodName == m.name) null else m.name },
                            label = { Text(label) },
                        )
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Button(
                    onClick = {
                        onApply(
                            mode,
                            targetDay,
                            lastAccrualDay,
                            assumeContract,
                            overridePrincipal,
                            overrideRate,
                            overrideKkdf,
                            overrideBsmv,
                            overrideFee,
                            dayCountName?.let { DayCountConvention.valueOf(it) },
                            rateMethodName?.let { MonthlyToDailyRateMethod.valueOf(it) },
                        )
                    },
                    modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize().testTag("run_hypothetical_closure"),
                ) { Text("Senaryoyu Hesapla") }
            }

            if (mode == AnalysisScenarioMode.STRICT_FACTUAL) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }

            result?.let { r ->
                Text(
                    "Durum: ${closureStatusLabel(r.status)} • Kesinlik: ${r.precision.name}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = when (r.precision) {
                        DataPrecision.VERIFIED_EXACT -> MaterialTheme.colorScheme.primary
                        DataPrecision.ESTIMATED -> MaterialTheme.colorScheme.tertiary
                        DataPrecision.NONE -> MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.testTag("early_closure_status"),
                )
                r.closureAmountKurus?.let {
                    Text("Kapama tutarı: ${it.toMoneyText()}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                r.savingsVsRemainingScheduleKurus?.let {
                    Text("Planlı taksitlere göre fark: ${it.toMoneyText()}", style = MaterialTheme.typography.bodySmall)
                }
                if (r.accruedInterestKurus != null || r.accruedKkdfKurus != null || r.accruedBsmvKurus != null) {
                    Text(
                        "İşlemiş faiz: ${r.accruedInterestKurus?.toMoneyText() ?: "—"} | KKDF: ${r.accruedKkdfKurus?.toMoneyText() ?: "—"} | BSMV: ${r.accruedBsmvKurus?.toMoneyText() ?: "—"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (r.missingParameters.isNotEmpty()) {
                    Text(
                        "Eksik parametreler: ${r.missingParameters.joinToString()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (r.isHypothetical) {
                    Text(
                        "Uyarı: Varsayımsal senaryo sonucudur; kesin banka teklifi değildir.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
        }
    }

    if (pickTargetDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = targetDay * MILLIS_PER_DAY)
        DatePickerDialog(
            onDismissRequest = { pickTargetDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        targetDay = Math.floorDiv(it, MILLIS_PER_DAY)
                        if (mode == AnalysisScenarioMode.STRICT_FACTUAL) {
                            onApply(mode, targetDay, lastAccrualDay, false, "", "", "", "", "", null, null)
                        }
                    }
                    pickTargetDate = false
                }) { Text("Tamam") }
            },
            dismissButton = { TextButton(onClick = { pickTargetDate = false }) { Text("Vazgeç") } },
        ) { DatePicker(state = state) }
    }

    if (pickAccrualDate) {
        val initDay = lastAccrualDay ?: todayEpochDay()
        val state = rememberDatePickerState(initialSelectedDateMillis = initDay * MILLIS_PER_DAY)
        DatePickerDialog(
            onDismissRequest = { pickAccrualDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        lastAccrualDay = Math.floorDiv(it, MILLIS_PER_DAY)
                        if (mode == AnalysisScenarioMode.STRICT_FACTUAL) {
                            onApply(mode, targetDay, lastAccrualDay, false, "", "", "", "", "", null, null)
                        }
                    }
                    pickAccrualDate = false
                }) { Text("Tamam") }
            },
            dismissButton = { TextButton(onClick = { pickAccrualDate = false }) { Text("Vazgeç") } },
        ) { DatePicker(state = state) }
    }
}

private fun closureStatusLabel(status: EarlyClosureCalculationStatus): String = when (status) {
    EarlyClosureCalculationStatus.VERIFIED_BANK_QUOTE_AVAILABLE -> "Doğrulanmış Banka Teklifi"
    EarlyClosureCalculationStatus.PARAMETRIC_ESTIMATE_AVAILABLE -> "Parametrik Tahmin"
    EarlyClosureCalculationStatus.ALREADY_CLOSED_OR_PAID_OFF -> "Kapatılmış / Ödenmiş"
    EarlyClosureCalculationStatus.BLOCKED_CONTRACT_NOT_VERIFIED -> "Sözleşme Doğrulanmadı (Blokeli)"
    EarlyClosureCalculationStatus.BLOCKED_MISSING_PARAMETERS -> "Eksik Parametre Nedeniyle Hesaplanamadı"
}

@Composable
private fun LoanInstallmentRow(installment: LoanInstallment, onEditBreakdown: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(14.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "${installment.yearMonth} • ${if (installment.status == InstallmentStatus.PAID) "Ödendi" else "Planlı"}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "${installment.installmentAmountKurus.toMoneyText()} • ${installment.breakdownPrecision.name}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                installment.exactBreakdown?.let { eb ->
                    Text(
                        "Anapara ${eb.principalKurus.toMoneyText()} • Faiz ${eb.interestKurus.toMoneyText()} • Vergi ${(eb.kkdfKurus + eb.bsmvKurus).toMoneyText()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (installment.breakdownPrecision != DataPrecision.VERIFIED_EXACT) {
                OutlinedButton(
                    onClick = onEditBreakdown,
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) { Text("Kırılım") }
            }
        }
    }
}

@Composable
private fun InstallmentBreakdownDialog(
    installment: LoanInstallment,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (Boolean, String, String, String, String) -> Unit,
) {
    var isExact by rememberSaveable { mutableStateOf(true) }
    var principal by rememberSaveable { mutableStateOf("") }
    var interest by rememberSaveable { mutableStateOf("") }
    var kkdf by rememberSaveable { mutableStateOf("") }
    var bsmv by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Taksit Kırılımı (${installment.yearMonth})") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Taksit tutarı: ${installment.installmentAmountKurus.toMoneyText()}", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = isExact, onClick = { isExact = true }, label = { Text("Kesin (VERIFIED_EXACT)") })
                    FilterChip(selected = !isExact, onClick = { isExact = false }, label = { Text("Tahmini") })
                }
                OutlinedTextField(value = principal, onValueChange = { principal = it }, label = { Text("Anapara (₺)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = interest, onValueChange = { interest = it }, label = { Text("Faiz (₺)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = kkdf, onValueChange = { kkdf = it }, label = { Text("KKDF (₺)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = bsmv, onValueChange = { bsmv = it }, label = { Text("BSMV (₺)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(isExact, principal, interest, kkdf, bsmv) }) { Text("Kaydet") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}
