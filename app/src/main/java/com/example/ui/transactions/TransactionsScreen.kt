package com.example.ui.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.ApprovalChallenge
import com.example.domain.model.DataPrecision
import com.example.domain.model.Transaction
import com.example.domain.model.TransactionType
import com.example.ui.common.formatEpochDay
import com.example.ui.common.label
import com.example.ui.common.toMoneyText

@Composable
fun TransactionsScreen(
    viewModel: TransactionsViewModel,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val transactions by viewModel.transactions.collectAsStateWithLifecycle()
    val filter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val actionError by viewModel.actionError.collectAsStateWithLifecycle()

    var verifyTargetTx by remember { mutableStateOf<Transaction?>(null) }
    var archiveChallenge by remember { mutableStateOf<ApprovalChallenge?>(null) }
    var archiveTargetTitle by rememberSaveable { mutableStateOf("") }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Text(
                "İşlemler",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp),
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    FilterChip(selected = filter == null, onClick = { viewModel.setFilter(null) }, label = { Text("Tümü") })
                }
                items(TransactionType.values().toList()) { t ->
                    FilterChip(selected = filter == t, onClick = { viewModel.setFilter(t) }, label = { Text(t.label()) })
                }
            }
            actionError?.let { err ->
                if (verifyTargetTx == null && archiveChallenge == null) {
                    Text(
                        err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (transactions.isEmpty()) {
                    item {
                        Text(
                            "Kayıtlı işlem yok. + ile ilk işlemi ekle.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(transactions, key = { it.id }) { tx ->
                    val isIncome = tx.type == TransactionType.INCOME
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(tx.title, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "${tx.type.label()} • ${tx.category} • ${formatEpochDay(tx.effectiveDateEpochDay)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        (if (isIncome) "+" else "-") + tx.amountKurus.toMoneyText(),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isIncome) MaterialTheme.colorScheme.primary else Color.Unspecified,
                                    )
                                    IconButton(
                                        onClick = {
                                            viewModel.clearError()
                                            viewModel.prepareArchiveChallenge(tx.id) { ch ->
                                                archiveTargetTitle = tx.title
                                                archiveChallenge = ch
                                            }
                                        },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("archive_tx_${tx.id}"),
                                    ) {
                                        Icon(Icons.Outlined.Archive, contentDescription = "İşlemi arşivle")
                                    }
                                }
                            }
                            if (tx.type == TransactionType.LOAN_PAYMENT) {
                                val precisionText = when (tx.breakdownPrecision) {
                                    DataPrecision.VERIFIED_EXACT -> {
                                        val ex = tx.exactBreakdown
                                        if (ex != null) {
                                            "Kesin (VERIFIED_EXACT): Anapara ${ex.principalKurus.toMoneyText()} • Finansman ${ex.financingCostKurus.toMoneyText()}"
                                        } else {
                                            "Kesin dağılım doğrulandı"
                                        }
                                    }
                                    DataPrecision.ESTIMATED -> "Tahmini dağılım (ESTIMATED) — henüz doğrulanmadı"
                                    DataPrecision.NONE -> "Anapara/faiz dağılımı doğrulanmadı (NONE)"
                                }
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        precisionText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (tx.breakdownPrecision == DataPrecision.VERIFIED_EXACT) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.tertiary
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (tx.breakdownPrecision != DataPrecision.VERIFIED_EXACT) {
                                        TextButton(
                                            onClick = {
                                                viewModel.clearError()
                                                verifyTargetTx = tx
                                            },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("verify_loan_tx_${tx.id}"),
                                        ) { Text("Dağılımı Doğrula") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = onAddClick,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .testTag("add_transaction_fab"),
        ) { Icon(Icons.Filled.Add, contentDescription = "İşlem ekle") }
    }

    verifyTargetTx?.let { tx ->
        VerifyLoanPaymentDialog(
            transaction = tx,
            error = actionError,
            onDismiss = {
                viewModel.clearError()
                verifyTargetTx = null
            },
            onConfirm = { principal, interest, kkdf, bsmv ->
                viewModel.verifyLoanPaymentBreakdown(
                    transactionId = tx.id,
                    expectedTotalKurus = tx.amountKurus,
                    principalText = principal,
                    interestText = interest,
                    kkdfText = kkdf,
                    bsmvText = bsmv,
                    onSuccess = { verifyTargetTx = null },
                )
            },
        )
    }

    archiveChallenge?.let { ch ->
        ArchiveTransactionDialog(
            title = archiveTargetTitle,
            error = actionError,
            onDismiss = {
                viewModel.clearError()
                archiveChallenge = null
            },
            onConfirm = { reason ->
                viewModel.confirmArchiveTransaction(ch, reason) {
                    archiveChallenge = null
                }
            },
        )
    }
}

@Composable
private fun VerifyLoanPaymentDialog(
    transaction: Transaction,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (String, String, String, String) -> Unit,
) {
    var principal by rememberSaveable { mutableStateOf("") }
    var interest by rememberSaveable { mutableStateOf("") }
    var kkdf by rememberSaveable { mutableStateOf("0") }
    var bsmv by rememberSaveable { mutableStateOf("0") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Kredi Ödeme Dağılımı") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "İşlem tutarı: ${transaction.amountKurus.toMoneyText()} (Bileşen toplamı eşit olmalı)",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = principal,
                    onValueChange = { principal = it },
                    label = { Text("Anapara (₺)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = interest,
                    onValueChange = { interest = it },
                    label = { Text("Faiz (₺)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = kkdf,
                        onValueChange = { kkdf = it },
                        label = { Text("KKDF (₺)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = bsmv,
                        onValueChange = { bsmv = it },
                        label = { Text("BSMV (₺)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(principal, interest, kkdf, bsmv) }) { Text("Doğrula") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Vazgeç") }
        },
    )
}

@Composable
private fun ArchiveTransactionDialog(
    title: String,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var reason by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("İşlemi Arşivle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("'$title' kaydını arşivlemek defter bakiyelerini yeniden hesaplar.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Arşivleme sebebi") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(reason) }) { Text("Arşivle") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Vazgeç") }
        },
    )
}
