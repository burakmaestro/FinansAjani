package com.example.ui.analysis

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.engine.CashFlowSummary
import com.example.domain.model.DataPrecision
import com.example.ui.common.toMoneyText

@Composable
fun AnalysisScreen(
    viewModel: AnalysisViewModel,
    onOpenTools: () -> Unit,
    onOpenAdvisor: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    if (state.isLoading) {
        Column(
            modifier = modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) { CircularProgressIndicator() }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Analiz",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                OutlinedButton(
                    onClick = onOpenTools,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("open_import_audit_button"),
                ) {
                    Icon(
                        Icons.Outlined.FileUpload,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 6.dp),
                    )
                    Text("CSV & Denetim")
                }
            }
        }

        item {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Borç Stratejisi & Nakit Tahmini", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "Çığ/Kartopu analizi, avantajlı ödeme önerileri ve düzenli nakit projeksiyonu",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Button(
                        onClick = onOpenAdvisor,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("open_debt_advisor_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.TrendingUp, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                        Text("Aç")
                    }
                }
            }
        }

        state.error?.let { err ->
            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Text(
                        "Analiz hesaplanamadı: $err",
                        modifier = Modifier.padding(14.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = state.periodMode == AnalysisPeriodMode.CURRENT_MONTH,
                        onClick = { viewModel.selectPeriodMode(AnalysisPeriodMode.CURRENT_MONTH) },
                        label = { Text("Bu Ay (${state.currentYearMonth})") },
                        modifier = Modifier.testTag("period_current_month"),
                    )
                }
                item {
                    FilterChip(
                        selected = state.periodMode == AnalysisPeriodMode.ALL_TIME,
                        onClick = { viewModel.selectPeriodMode(AnalysisPeriodMode.ALL_TIME) },
                        label = { Text("Tüm Zamanlar") },
                        modifier = Modifier.testTag("period_all_time"),
                    )
                }
                items(state.availableMonths, key = { "ym_$it" }) { ym ->
                    FilterChip(
                        selected = state.periodMode == AnalysisPeriodMode.SELECTED_MONTH && state.selectedYearMonth == ym,
                        onClick = { viewModel.selectMonth(ym) },
                        label = { Text(ym) },
                    )
                }
            }
        }

        state.summary?.let { summary ->
            item { CashFlowAndExpenseCard(summary = summary) }
        }

        item {
            CategoryBreakdownSection(items = state.categoryBreakdown)
        }

        item {
            ProjectionHeaderRow(
                horizonMonths = state.projectionHorizonMonths,
                onSelectHorizon = viewModel::setProjectionHorizon,
            )
        }

        item {
            ProjectionOverviewCard(state = state)
        }

        if (state.projections.isEmpty()) {
            item {
                Text(
                    "Planlı gelecek dönem taksiti bulunmuyor.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            items(state.projections, key = { "proj_${it.yearMonth}" }) { row ->
                ProjectionMonthRow(row = row)
            }
        }

        if (state.monthlyBuckets.isNotEmpty()) {
            item {
                Text(
                    "Aylık Nakit Geçmişi",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(state.monthlyBuckets, key = { "hist_${it.yearMonth}" }) { bucket ->
                Card(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier
                            .padding(14.dp)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(bucket.yearMonth, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Gelir: ${bucket.summary.cashInflowKurus.toMoneyText()} • Kesin Gider: ${bucket.summary.confirmedTotalExpenseKurus.toMoneyText()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "Kredi kesinlik: ${bucket.summary.loanExpensePrecision.labelTr()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (bucket.summary.loanExpensePrecision == DataPrecision.VERIFIED_EXACT) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.tertiary
                                },
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Net Nakit", style = MaterialTheme.typography.labelSmall)
                            Text(
                                bucket.summary.netCashFlowKurus.toMoneyText(),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CashFlowAndExpenseCard(summary: CashFlowSummary) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Nakit Akışı ve Muhasebe Özeti", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                PrecisionBadge(precision = summary.loanExpensePrecision)
            }
            MetricRow("Nakit girişi (Onaylı gelir)", summary.cashInflowKurus.toMoneyText())
            MetricRow("Nakit harcama çıkışı", summary.cashExpenseOutflowKurus.toMoneyText())
            MetricRow("Kart borcu ödemesi (Transfer)", summary.cardPaymentTransferOutflowKurus.toMoneyText())
            MetricRow("Kredi ödemesi (Nakit çıkış)", summary.loanPaymentCashOutflowKurus.toMoneyText())
            MetricRow("Net nakit akışı", summary.netCashFlowKurus.toMoneyText(), bold = true)
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            MetricRow("Kartla yapılan harcama (Gider)", summary.cardPurchaseExpenseKurus.toMoneyText())
            MetricRow("Doğrudan gider (Nakit + Kart)", summary.confirmedDirectExpenseKurus.toMoneyText())
            MetricRow("Doğrulanmış kredi finansman gideri", summary.verifiedLoanFinancingExpenseKurus.toMoneyText())
            MetricRow("Doğrulanmış kredi anapara azalımı", summary.verifiedLoanPrincipalReductionKurus.toMoneyText())
            MetricRow("Kesin toplam gider", summary.confirmedTotalExpenseKurus.toMoneyText(), bold = true)
            MetricRow("Kesin net faaliyet fazlası", summary.confirmedNetOperatingSurplusKurus.toMoneyText(), bold = true)
            MetricRow("Net kart borcu değişimi", summary.netCardDebtDeltaKurus.toMoneyText())

            if (summary.hasUnclassifiedLoanPayments) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(
                                Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                            Text(
                                "Doğrulanmamış kredi ödemesi: ${summary.unclassifiedLoanPaymentOutflowKurus.toMoneyText()}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                        Text(
                            "Anapara/faiz dağılımı doğrulanmadığı için kesin gidere dahil edilmedi. İşlemler ekranından doğrulayabilirsiniz.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        if (summary.estimatedLoanPrincipalReductionKurus != null || summary.estimatedLoanFinancingExpenseKurus != null) {
                            Text(
                                "Tahmini (ESTIMATED) anapara: ${(summary.estimatedLoanPrincipalReductionKurus ?: 0L).toMoneyText()} • finansman: ${(summary.estimatedLoanFinancingExpenseKurus ?: 0L).toMoneyText()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryBreakdownSection(items: List<CategorySpendItem>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Kategori Bazlı Harcama (Nakit + Kart)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (items.isEmpty()) {
                Text(
                    "Seçili dönemde harcama kaydı yok.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                items.forEach { item ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                "${item.category} (${formatBpsAsPercent(item.shareBps)})",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(item.totalKurus.toMoneyText(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        }
                        LinearProgressIndicator(
                            progress = { item.shareBps.toFloat() / 10_000f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "Nakit: ${item.cashKurus.toMoneyText()} • Kart: ${item.cardKurus.toMoneyText()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectionHeaderRow(
    horizonMonths: Int,
    onSelectHorizon: (Int) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Gelecek Taksit Yükü", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(3, 6, 12).forEach { m ->
                FilterChip(
                    selected = horizonMonths == m,
                    onClick = { onSelectHorizon(m) },
                    label = { Text("${m}A") },
                    modifier = Modifier.testTag("horizon_${m}m"),
                )
            }
        }
    }
}

@Composable
private fun ProjectionOverviewCard(state: AnalysisUiState) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Önümüzdeki ${state.projectionHorizonMonths} Ay Planlı Taksit Toplamı",
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                state.totalProjectedObligationKurus.toMoneyText(),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            MetricRow("Mevcut likit hesap bakiyesi", state.liquidCashBalanceKurus.toMoneyText())
            MetricRow("Güncel toplam kredi kartı borcu", state.activeCardDebtKurus.toMoneyText())
            val coverageGap = state.liquidCashBalanceKurus - state.totalProjectedObligationKurus
            MetricRow(
                if (coverageGap >= 0L) "Planlı taksit sonrası nakit fazlası" else "Planlı taksit için ek nakit ihtiyacı",
                kotlin.math.abs(coverageGap).toMoneyText(),
                bold = true,
            )
            if (state.hasLoansWithoutInstallmentSchedule) {
                Text(
                    "Uyarı: Taksit takvimi girilmemiş aktif krediler projeksiyonda tahmini olarak üretilmez.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun ProjectionMonthRow(row: ProjectedMonthlyObligation) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .padding(14.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.yearMonth, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "Kredi (${row.loanInstallmentCount}): ${row.loanInstallmentsKurus.toMoneyText()} • Kart taksit (${row.cardInstallmentCount}): ${row.cardInstallmentsKurus.toMoneyText()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                row.totalObligationKurus.toMoneyText(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun PrecisionBadge(precision: DataPrecision) {
    val container = when (precision) {
        DataPrecision.VERIFIED_EXACT -> MaterialTheme.colorScheme.primaryContainer
        DataPrecision.ESTIMATED -> MaterialTheme.colorScheme.tertiaryContainer
        DataPrecision.NONE -> MaterialTheme.colorScheme.surfaceContainer
    }
    Surface(color = container, shape = MaterialTheme.shapes.small) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(Icons.Outlined.Security, contentDescription = null)
            Text(precision.labelTr(), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
