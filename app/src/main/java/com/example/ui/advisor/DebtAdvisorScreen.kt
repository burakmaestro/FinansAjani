package com.example.ui.advisor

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
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import com.example.domain.engine.AnalysisScenarioMode
import com.example.domain.engine.CashFlowForecastResult
import com.example.domain.engine.DebtStrategyComparisonResult
import com.example.domain.engine.PaymentRecommendation
import com.example.domain.engine.RecommendationKind
import com.example.domain.engine.DebtItemKind

import com.example.domain.engine.StrategySimulationOutcome
import com.example.domain.model.Account
import com.example.domain.model.CreditCard
import com.example.domain.model.DataPrecision
import com.example.domain.model.TransactionType
import com.example.ui.analysis.formatBpsAsPercent
import com.example.ui.analysis.labelTr
import com.example.ui.common.label
import com.example.ui.common.toMoneyText

@Composable
fun DebtAdvisorScreen(
    viewModel: DebtAdvisorViewModel,
    onBack: () -> Unit,
    onLoanClick: (Long) -> Unit,
    onCardClick: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val actionError by viewModel.actionError.collectAsStateWithLifecycle()
    var showAddRuleDialog by rememberSaveable { mutableStateOf(false) }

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
                "Strateji & Nakit Tahmini",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        }

        if (state.isLoading) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
            return@Column
        }

        LazyColumn(
            Modifier
                .fillMaxSize()
                .testTag("debt_advisor_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.error?.let { err ->
                item {
                    Card(
                        Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Text(err, Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }

            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Strateji Ek Aylık Bütçesi", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = state.extraBudgetText,
                            onValueChange = viewModel::updateExtraBudget,
                            label = { Text("Aylık ek ödeme bütçesi (₺)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("extra_budget_input"),
                        )
                        Text(
                            "Mevcut likit hesap bakiyesi: ${state.liquidCashKurus.toMoneyText()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        actionError?.let { err ->
                            if (!showAddRuleDialog) {
                                Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    "Avantajlı Ödeme Önerileri",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            if (state.recommendations.isEmpty()) {
                item {
                    Text(
                        "Öneri üretilecek aktif borç bulunmuyor.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(state.recommendations, key = { it.id }) { rec ->
                    RecommendationCard(rec = rec)
                }
            }

            state.strategyComparison?.let { comp ->
                item {
                    Text(
                        "Borç Ödeme Stratejisi: Çığ vs Kartopu",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                item {
                    StrategyComparisonSection(
                        comparison = comp,
                        onCardClick = onCardClick,
                        onLoanClick = onLoanClick,
                    )
                }
            }

            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Düzenli Gelir/Gider (${state.recurringRules.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    OutlinedButton(
                        onClick = {
                            viewModel.clearError()
                            showAddRuleDialog = true
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("add_recurring_rule_button"),
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                        Text("Kural Ekle")
                    }
                }
            }

            if (state.recurringRules.isEmpty()) {
                item {
                    Text(
                        "Düzenli gelir veya gider kuralı yok. Ekleyerek gelecek ay net nakit tahminini oluşturun.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(state.recurringRules, key = { "rule_${it.id}" }) { rule ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier
                                .padding(12.dp)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(rule.title, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${rule.type.label()} • ${rule.category} • Her ayın ${rule.dayOfMonth}. günü",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                rule.amountKurus.toMoneyText(),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            state.cashForecast?.let { forecast ->
                item {
                    ForecastSectionHeader(
                        horizon = state.forecastHorizonMonths,
                        onSelectHorizon = viewModel::setForecastHorizon,
                    )
                }
                item {
                    ForecastSummaryCard(forecast = forecast)
                }
                items(forecast.months, key = { "fc_${it.yearMonth}" }) { row ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(row.yearMonth, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Dönem sonu nakit: ${row.endingProjectedCashKurus.toMoneyText()}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (row.endingProjectedCashKurus >= 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                )
                            }
                            Text(
                                "Gelir: +${row.recurringIncomeKurus.toMoneyText()} • Nakit gider: -${row.recurringCashExpenseKurus.toMoneyText()} • Kredi taksit: -${row.loanInstallmentOutflowKurus.toMoneyText()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (row.recurringCardPaymentOutflowKurus > 0L || row.scheduledCardInstallmentsKurus > 0L || row.projectedCardSpendKurus > 0L) {
                                Text(
                                    "Kart ödeme çıkışı: ${row.recurringCardPaymentOutflowKurus.toMoneyText()} • Kart taksit yükü: ${row.scheduledCardInstallmentsKurus.toMoneyText()} • Kart harcama: ${row.projectedCardSpendKurus.toMoneyText()}",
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

    if (showAddRuleDialog) {
        AddRecurringRuleDialog(
            accounts = state.accounts,
            cards = state.cards,
            error = actionError,
            onDismiss = {
                viewModel.clearError()
                showAddRuleDialog = false
            },
            onSave = { title, type, category, amount, day, accountId, cardId ->
                viewModel.createRecurringRule(title, type, category, amount, day, accountId, cardId) {
                    showAddRuleDialog = false
                }
            },
        )
    }
}

@Composable
private fun RecommendationCard(rec: PaymentRecommendation) {
    val containerColor = when (rec.kind) {
        RecommendationKind.VERIFIED_EARLY_CLOSURE -> MaterialTheme.colorScheme.primaryContainer
        RecommendationKind.MISSING_DATA_ACTION -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(rec.scenarioMode.labelTr(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface) {
                    Text(
                        rec.precision.labelTr(),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text(rec.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(rec.detail, style = MaterialTheme.typography.bodySmall)
            rec.suggestedPaymentKurus?.let { pay ->
                Text("Önerilen ödeme / kapama: ${pay.toMoneyText()}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            }
            rec.estimatedSavingsOrMonthlyBenefitKurus?.let { save ->
                Text(
                    if (rec.kind == RecommendationKind.HIGH_COST_CARD_PAYDOWN) {
                        "Aylık faiz+vergi tasarruf etkisi: ${save.toMoneyText()}"
                    } else {
                        "Kalan taksitlere göre net tasarruf: ${save.toMoneyText()}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (rec.missingParameters.isNotEmpty()) {
                Text(
                    "Eksik veriler: ${rec.missingParameters.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun StrategyComparisonSection(
    comparison: DebtStrategyComparisonResult,
    onCardClick: (Long) -> Unit,
    onLoanClick: (Long) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.TrendingUp, contentDescription = null)
                    Text(comparison.scenarioMode.labelTr(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
                Text(comparison.precision.labelTr(), style = MaterialTheme.typography.labelSmall)
            }

            comparison.financingCostSavedAvalancheVsSnowballKurus?.let { saved ->
                val text = when {
                    saved > 0L -> "Çığ stratejisi Kartopu'na göre ${saved.toMoneyText()} daha az finansman maliyeti üretir."
                    saved < 0L -> "Kartopu stratejisi bu borç yapısında ${kotlin.math.abs(saved).toMoneyText()} fark üretir."
                    else -> "İki strateji de aynı toplam finansman maliyetini üretiyor."
                }
                Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StrategyOutcomeBox(
                    title = "Çığ (Yüksek Maliyet)",
                    outcome = comparison.avalancheSimulation,
                    orderedTop = comparison.avalancheOrder.firstOrNull()?.let {
                        "${it.name} (${it.effectiveMonthlyRateBps?.let(::formatBpsAsPercent).orEmpty()})"
                    },
                    modifier = Modifier.weight(1f),
                )
                StrategyOutcomeBox(
                    title = "Kartopu (Küçük Borç)",
                    outcome = comparison.snowballSimulation,
                    orderedTop = comparison.snowballOrder.firstOrNull()?.let {
                        "${it.name} (${it.balanceKurus?.toMoneyText().orEmpty()})"
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            if (comparison.excludedIncompleteDebts.isNotEmpty()) {
                HorizontalDivider()
                comparison.excludedIncompleteDebts.forEach { d ->
                    Card(
                        onClick = {
                            if (d.kind == DebtItemKind.CREDIT_CARD) onCardClick(d.entityId)
                            else if (d.kind == DebtItemKind.LOAN) onLoanClick(d.entityId)
                        },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                        modifier = Modifier.padding(vertical = 4.dp).fillMaxWidth()
                    ) {
                        Text(
                            "• ${d.name} simülasyon dışı (eksik: ${d.missingParameters.joinToString(", ")})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
            }

            comparison.warnings.forEach { w ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                    Text(w, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                }
            }
        }
    }
}

@Composable
private fun StrategyOutcomeBox(
    title: String,
    outcome: StrategySimulationOutcome?,
    orderedTop: String?,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            if (outcome == null) {
                Text("Tam parametreli borç yok.", style = MaterialTheme.typography.bodySmall)
            } else {
                Text("Süre: ${outcome.monthsToPayoff} ay" + if (outcome.reachedHorizonCap) "+" else "", style = MaterialTheme.typography.bodySmall)
                Text("Maliyet: ${outcome.totalFinancingCostKurus.toMoneyText()}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                orderedTop?.let {
                    Text("Öncelik 1: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ForecastSectionHeader(
    horizon: Int,
    onSelectHorizon: (Int) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Gelecek Ay Nakit Tahmini", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(3, 6, 12).forEach { m ->
                FilterChip(
                    selected = horizon == m,
                    onClick = { onSelectHorizon(m) },
                    label = { Text("${m}A") },
                )
            }
        }
    }
}

@Composable
private fun ForecastSummaryCard(forecast: CashFlowForecastResult) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(forecast.scenarioMode.labelTr(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                Text(forecast.precision.labelTr(), style = MaterialTheme.typography.labelSmall)
            }
            Text("Dönem Sonu Tahmini Nakit: ${forecast.endingLiquidCashKurus.toMoneyText()}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Toplam Gelir: +${forecast.totalProjectedIncomeKurus.toMoneyText()} • Toplam Nakit Çıkışı: -${forecast.totalProjectedCashOutflowKurus.toMoneyText()}",
                style = MaterialTheme.typography.bodySmall,
            )
            forecast.warnings.forEach { w ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Outlined.Info, contentDescription = null)
                    Text(w, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun AddRecurringRuleDialog(
    accounts: List<Account>,
    cards: List<CreditCard>,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (String, TransactionType, String, String, String, Long?, Long?) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf(TransactionType.INCOME) }
    var category by rememberSaveable { mutableStateOf("Düzenli") }
    var amount by rememberSaveable { mutableStateOf("") }
    var dayOfMonth by rememberSaveable { mutableStateOf("1") }
    var selectedAccountId by rememberSaveable { mutableStateOf(accounts.firstOrNull()?.id) }
    var selectedCardId by rememberSaveable { mutableStateOf(cards.firstOrNull()?.id) }

    val selectableTypes = listOf(
        TransactionType.INCOME,
        TransactionType.CASH_EXPENSE,
        TransactionType.CARD_PURCHASE,
        TransactionType.CARD_PAYMENT,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Yeni Düzenli Gelir/Gider") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(selectableTypes) { t ->
                        FilterChip(
                            selected = type == t,
                            onClick = { type = t },
                            label = { Text(t.label()) },
                        )
                    }
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Başlık") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = category, onValueChange = { category = it }, label = { Text("Kategori") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = amount,
                        onValueChange = { amount = it },
                        label = { Text("Aylık tutar (₺)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = dayOfMonth,
                        onValueChange = { dayOfMonth = it },
                        label = { Text("Gün (1-31)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (type != TransactionType.CARD_PURCHASE) {
                    Text("Hesap seç:", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(accounts, key = { it.id }) { a ->
                            FilterChip(
                                selected = selectedAccountId == a.id,
                                onClick = { selectedAccountId = a.id },
                                label = { Text(a.name) },
                            )
                        }
                    }
                }
                if (type == TransactionType.CARD_PURCHASE || type == TransactionType.CARD_PAYMENT) {
                    Text("Kart seç:", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(cards, key = { it.id }) { c ->
                            FilterChip(
                                selected = selectedCardId == c.id,
                                onClick = { selectedCardId = c.id },
                                label = { Text(c.bankName) },
                            )
                        }
                    }
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(title, type, category, amount, dayOfMonth, selectedAccountId, selectedCardId) }) {
                Text("Kaydet")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}
