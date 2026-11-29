package com.example.ui.debts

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
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.example.domain.model.CreditCard
import com.example.domain.model.DataPrecision
import com.example.domain.model.Loan
import com.example.domain.model.LoanCategory
import com.example.domain.model.LoanPrincipalStatus
import com.example.ui.common.toMoneyText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebtsScreen(
    viewModel: DebtsViewModel,
    onLoanClick: (Long) -> Unit,
    onCardClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val loans by viewModel.loans.collectAsStateWithLifecycle()
    val cards by viewModel.cards.collectAsStateWithLifecycle()
    val formError by viewModel.formError.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }

    val totalLoanRemaining = loans.sumOf { it.totalScheduledRemainingKurus }
    val totalCardDebt = cards.sumOf { it.totalDebtKurus }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Text(
                "Borçlar",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DebtTotalCard(
                    title = "Kalan Kredi (Planlı)",
                    value = totalLoanRemaining.toMoneyText(),
                    modifier = Modifier.weight(1f),
                )
                DebtTotalCard(
                    title = "Toplam Kart Borcu",
                    value = totalCardDebt.toMoneyText(),
                    modifier = Modifier.weight(1f),
                )
            }
            SecondaryTabRow(selectedTabIndex = selectedTab, modifier = Modifier.padding(top = 8.dp)) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Krediler (${loans.size})") },
                    modifier = Modifier.testTag("debts_tab_loans").minimumInteractiveComponentSize(),
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Kredi Kartları (${cards.size})") },
                    modifier = Modifier.testTag("debts_tab_cards").minimumInteractiveComponentSize(),
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (selectedTab == 0) {
                    if (loans.isEmpty()) {
                        item {
                            DebtEmptyState(
                                icon = Icons.Filled.AccountBalance,
                                title = "Kayıtlı kredi yok",
                                subtitle = "Sağ alttaki + ile ilk kredini ekleyip taksit ve erken kapama analizi yap.",
                            )
                        }
                    } else {
                        items(loans, key = { it.id }) { loan ->
                            LoanSummaryRow(loan = loan, onClick = { onLoanClick(loan.id) })
                        }
                    }
                } else {
                    if (cards.isEmpty()) {
                        item {
                            DebtEmptyState(
                                icon = Icons.Filled.CreditCard,
                                title = "Kayıtlı kredi kartı yok",
                                subtitle = "Sağ alttaki + ile kredi kartı, ekstre ve taksit takibine başla.",
                            )
                        }
                    } else {
                        items(cards, key = { it.id }) { card ->
                            CardSummaryRow(card = card, onClick = { onCardClick(card.id) })
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                viewModel.clearError()
                showAddDialog = true
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .testTag("add_debt_fab"),
        ) {
            Icon(
                Icons.Filled.Add,
                contentDescription = if (selectedTab == 0) "Kredi ekle" else "Kredi kartı ekle",
            )
        }
    }

    if (showAddDialog) {
        if (selectedTab == 0) {
            AddLoanDialog(
                error = formError,
                onDismiss = { showAddDialog = false },
                onSave = { name, category, inst, months, principal, day, rate, kkdf, bsmv ->
                    viewModel.createLoan(
                        name = name,
                        category = category,
                        monthlyInstallmentText = inst,
                        remainingMonthsText = months,
                        verifiedPrincipalText = principal,
                        paymentDayText = day,
                        monthlyRatePercentText = rate,
                        kkdfPercentText = kkdf,
                        bsmvPercentText = bsmv,
                    ) { showAddDialog = false }
                },
            )
        } else {
            AddCreditCardDialog(
                error = formError,
                onDismiss = { showAddDialog = false },
                onSave = { bank, limit, debt, avail, hold, stmtDay, dueDay, rate, kkdf, bsmv ->
                    viewModel.createCreditCard(
                        bankName = bank,
                        cardLimitText = limit,
                        openingDebtText = debt,
                        availableLimitText = avail,
                        pendingHoldText = hold,
                        statementDayText = stmtDay,
                        dueDayText = dueDay,
                        contractualRatePercentText = rate,
                        kkdfPercentText = kkdf,
                        bsmvPercentText = bsmv,
                    ) { showAddDialog = false }
                },
            )
        }
    }
}

@Composable
private fun DebtTotalCard(title: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun DebtEmptyState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LoanSummaryRow(loan: Loan, onClick: () -> Unit) {
    val principalStatusText = when (loan.principalBalanceStatus) {
        LoanPrincipalStatus.VERIFIED_UP_TO_DATE ->
            "Doğrulanmış anapara: ${loan.verifiedRemainingPrincipalKurus?.toMoneyText() ?: "—"}"
        LoanPrincipalStatus.STALE_UNVERIFIED_PAYMENT ->
            "Anapara güncel değil (kırılım bekliyor)"
        LoanPrincipalStatus.UNAVAILABLE ->
            "Anapara bilgisi yok"
    }
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .testTag("loan_item_${loan.id}"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(loan.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    loan.totalScheduledRemainingKurus.toMoneyText(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                "Aylık taksit: ${loan.monthlyInstallmentKurus.toMoneyText()} • ${loan.remainingMonths} ay kalan",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                principalStatusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (loan.principalBalanceStatus == LoanPrincipalStatus.VERIFIED_UP_TO_DATE) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.tertiary
                },
            )
        }
    }
}

@Composable
private fun CardSummaryRow(card: CreditCard, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .testTag("card_item_${card.id}"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(card.bankName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    card.totalDebtKurus.toMoneyText(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                "Limit: ${card.cardLimitKurus.toMoneyText()} • Kullanılabilir: ${card.availableLimitKurus.toMoneyText()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val holdText = when (card.pendingAuthorizationPrecision) {
                DataPrecision.VERIFIED_EXACT ->
                    "Doğrulanmış provizyon: ${(card.verifiedPendingAuthorizationKurus ?: 0L).toMoneyText()}"
                DataPrecision.ESTIMATED ->
                    "Tahmini limit farkı: ${(card.estimatedLimitGapKurus ?: 0L).toMoneyText()}"
                DataPrecision.NONE -> "Provizyon doğrulanmadı"
            }
            Text(holdText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }
    }
}

@Composable
private fun AddLoanDialog(
    error: String?,
    onDismiss: () -> Unit,
    onSave: (String, LoanCategory?, String, String, String, String, String, String, String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var categoryName by rememberSaveable { mutableStateOf<String?>(null) }
    var monthlyInst by rememberSaveable { mutableStateOf("") }
    var remainingMonths by rememberSaveable { mutableStateOf("") }
    var verifiedPrincipal by rememberSaveable { mutableStateOf("") }
    var paymentDay by rememberSaveable { mutableStateOf("") }
    var monthlyRate by rememberSaveable { mutableStateOf("") }
    var kkdfRate by rememberSaveable { mutableStateOf("") }
    var bsmvRate by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Yeni Kredi") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Kredi adı") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("loan_name_input"),
                )
                Text("Kredi türü (isteğe bağlı)", style = MaterialTheme.typography.labelMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(LoanCategory.values().toList()) { cat ->
                        FilterChip(
                            selected = categoryName == cat.name,
                            onClick = { categoryName = if (categoryName == cat.name) null else cat.name },
                            label = { Text(cat.labelTr()) },
                        )
                    }
                }
                OutlinedTextField(
                    value = monthlyInst,
                    onValueChange = { monthlyInst = it },
                    label = { Text("Aylık taksit (₺)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("loan_installment_input"),
                )
                OutlinedTextField(
                    value = remainingMonths,
                    onValueChange = { remainingMonths = it },
                    label = { Text("Kalan taksit sayısı (ay)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("loan_months_input"),
                )
                OutlinedTextField(
                    value = verifiedPrincipal,
                    onValueChange = { verifiedPrincipal = it },
                    label = { Text("Doğrulanmış kalan anapara (₺, opsiyonel)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = paymentDay,
                    onValueChange = { paymentDay = it },
                    label = { Text("Ödeme günü (1-31, opsiyonel)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = monthlyRate,
                        onValueChange = { monthlyRate = it },
                        label = { Text("Aylık faiz %") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = kkdfRate,
                        onValueChange = { kkdfRate = it },
                        label = { Text("KKDF %") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = bsmvRate,
                        onValueChange = { bsmvRate = it },
                        label = { Text("BSMV %") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cat = categoryName?.let { LoanCategory.valueOf(it) }
                    onSave(name, cat, monthlyInst, remainingMonths, verifiedPrincipal, paymentDay, monthlyRate, kkdfRate, bsmvRate)
                },
                modifier = Modifier.testTag("save_loan_button"),
            ) { Text("Kaydet") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}

@Composable
private fun AddCreditCardDialog(
    error: String?,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, String, String, String, String, String, String) -> Unit,
) {
    var bankName by rememberSaveable { mutableStateOf("") }
    var cardLimit by rememberSaveable { mutableStateOf("") }
    var openingDebt by rememberSaveable { mutableStateOf("") }
    var availableLimit by rememberSaveable { mutableStateOf("") }
    var pendingHold by rememberSaveable { mutableStateOf("") }
    var statementDay by rememberSaveable { mutableStateOf("") }
    var dueDay by rememberSaveable { mutableStateOf("") }
    var contractualRate by rememberSaveable { mutableStateOf("") }
    var kkdfRate by rememberSaveable { mutableStateOf("") }
    var bsmvRate by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Yeni Kredi Kartı") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = bankName,
                    onValueChange = { bankName = it },
                    label = { Text("Banka / Kart adı") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("card_name_input"),
                )
                OutlinedTextField(
                    value = cardLimit,
                    onValueChange = { cardLimit = it },
                    label = { Text("Kart limiti (₺)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("card_limit_input"),
                )
                OutlinedTextField(
                    value = openingDebt,
                    onValueChange = { openingDebt = it },
                    label = { Text("Güncel borç (₺)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("card_debt_input"),
                )
                OutlinedTextField(
                    value = availableLimit,
                    onValueChange = { availableLimit = it },
                    label = { Text("Kullanılabilir limit (₺)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("card_available_input"),
                )
                OutlinedTextField(
                    value = pendingHold,
                    onValueChange = { pendingHold = it },
                    label = { Text("Doğrulanmış provizyon (₺, opsiyonel)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = statementDay,
                        onValueChange = { statementDay = it },
                        label = { Text("Kesim günü") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = dueDay,
                        onValueChange = { dueDay = it },
                        label = { Text("Son ödeme") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = contractualRate,
                        onValueChange = { contractualRate = it },
                        label = { Text("Akdi %") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = kkdfRate,
                        onValueChange = { kkdfRate = it },
                        label = { Text("KKDF %") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = bsmvRate,
                        onValueChange = { bsmvRate = it },
                        label = { Text("BSMV %") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        bankName, cardLimit, openingDebt, availableLimit, pendingHold,
                        statementDay, dueDay, contractualRate, kkdfRate, bsmvRate,
                    )
                },
                modifier = Modifier.testTag("save_card_button"),
            ) { Text("Kaydet") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}
