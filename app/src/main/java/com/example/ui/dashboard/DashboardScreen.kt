package com.example.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.common.formatEpochDay
import com.example.ui.common.rememberAppWindowSizeClass
import com.example.ui.common.isExpanded
import com.example.ui.common.isMedium
import com.example.ui.common.toMoneyText

@Composable
fun DashboardScreen(viewModel: DashboardViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val windowSize = rememberAppWindowSizeClass()
    val isTablet = windowSize.isMedium() || windowSize.isExpanded()

    if (state.isLoading) {
        Column(
            modifier = modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) { CircularProgressIndicator() }
        return
    }

    if (isTablet) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 900.dp)
                    .fillMaxHeight()
            ) {
                DashboardContent(state = state)
            }
        }
    } else {
        Column(modifier = modifier.fillMaxSize()) {
            DashboardContent(state = state)
        }
    }
}

@Composable
private fun DashboardContent(state: DashboardUiState) {
    val windowSize = rememberAppWindowSizeClass()
    val isTablet = windowSize.isMedium() || windowSize.isExpanded()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("Özet", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }

        state.error?.let { err ->
            item {
                Text("Veriler okunamadı: $err", color = MaterialTheme.colorScheme.error)
            }
        }

        if (isTablet) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SummaryCard(
                        title = "Toplam bakiye",
                        value = state.totalBalanceKurus.toMoneyText(),
                        emphasized = true,
                        modifier = Modifier.weight(1f),
                    )
                    SummaryCard(
                        title = "Kalan kredi borcu",
                        value = state.totalLoanRemainingKurus.toMoneyText(),
                        modifier = Modifier.weight(1f),
                    )
                    SummaryCard(
                        title = "Kart borcu",
                        value = state.totalCardDebtKurus.toMoneyText(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            item {
                SummaryCard(
                    title = "Toplam bakiye",
                    value = state.totalBalanceKurus.toMoneyText(),
                    emphasized = true,
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SummaryCard(
                        title = "Kalan kredi borcu",
                        value = state.totalLoanRemainingKurus.toMoneyText(),
                        modifier = Modifier.weight(1f),
                    )
                    SummaryCard(
                        title = "Kart borcu",
                        value = state.totalCardDebtKurus.toMoneyText(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Bu ay • ${state.monthLabel}", style = MaterialTheme.typography.titleMedium)
                    AmountRow("Giren", state.monthInflowKurus.toMoneyText())
                    AmountRow("Çıkan (nakit)", state.monthOutflowKurus.toMoneyText())
                    AmountRow("Net nakit akışı", state.monthNetKurus.toMoneyText(), bold = true)
                    AmountRow("Kartla harcama", state.monthCardPurchasesKurus.toMoneyText())
                    if (state.hasUnclassifiedLoanPayments) {
                        Text(
                            "Bazı kredi ödemelerinin anapara/faiz dağılımı henüz doğrulanmadı.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
            }
        }
        item { Text("Yaklaşan ödemeler", style = MaterialTheme.typography.titleMedium) }
        if (state.upcoming.isEmpty()) {
            item {
                Text(
                    "Ödeme günü tanımlı kredi veya kart yok.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(state.upcoming.size) { index ->
                val p = state.upcoming[index]
                Card(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(16.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(p.title, style = MaterialTheme.typography.titleSmall)
                            p.detail?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(formatEpochDay(p.dueEpochDay), style = MaterialTheme.typography.bodyMedium)
                            p.amountKurus?.let {
                                Text(it.toMoneyText(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = if (emphasized) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        } else {
            CardDefaults.cardColors()
        },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(
                value,
                style = if (emphasized) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun AmountRow(label: String, value: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
