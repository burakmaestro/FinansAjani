package com.example.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.Account
import com.example.domain.model.AccountType
import com.example.ui.common.label
import com.example.ui.common.toMoneyText

@Composable
fun AccountsScreen(viewModel: AccountsViewModel, modifier: Modifier = Modifier) {
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val formError by viewModel.formError.collectAsStateWithLifecycle()
    var showDialog by rememberSaveable { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<Account?>(null) }
    var deletingAccount by remember { mutableStateOf<Account?>(null) }
    var archivingAccount by remember { mutableStateOf<Account?>(null) }
    var archiveReason by rememberSaveable { mutableStateOf("") }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text("Hesaplar", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }
            if (accounts.isEmpty()) {
                item {
                    Text(
                        "Henüz hesap yok. Sağ alttaki + ile ilk hesabını ekle.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(accounts, key = { it.id }) { account ->
                Card(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(16.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(account.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                buildString {
                                    append(account.accountType.label())
                                    if (account.isPrimary) append(" • Ana hesap")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                account.currentBalanceKurus.toMoneyText(),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { viewModel.clearError(); editingAccount = account }) { Text("Düzenle") }
                                TextButton(onClick = { viewModel.clearError(); deletingAccount = account }) { Text("Sil") }
                                TextButton(onClick = { viewModel.clearError(); archiveReason = ""; archivingAccount = account }) { Text("Arşivle") }
                            }
                        }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = { viewModel.clearError(); showDialog = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) { Icon(Icons.Filled.Add, contentDescription = "Hesap ekle") }
    }

    if (showDialog) {
        AddAccountDialog(
            error = formError,
            onDismiss = { showDialog = false },
            onSave = { name, type, balance, primary ->
                viewModel.createAccount(name, type, balance, primary) { showDialog = false }
            },
        )
    }

    editingAccount?.let { account ->
        EditAccountDialog(
            account = account,
            error = formError,
            onDismiss = { editingAccount = null },
            onSave = { name, type, primary ->
                viewModel.updateAccount(account.id, name, type, primary) { editingAccount = null }
            },
        )
    }

    archivingAccount?.let { account ->
        AlertDialog(
            onDismissRequest = { archivingAccount = null },
            title = { Text("Hesabı arşivle") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${account.name} hesabı listeden kaldırılır; geçmiş finansal kayıtları korunur.")
                    OutlinedTextField(
                        value = archiveReason,
                        onValueChange = { archiveReason = it },
                        label = { Text("Arşivleme nedeni") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    formError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.archiveAccount(account.id, archiveReason) { archivingAccount = null }
                }) { Text("Arşivle") }
            },
            dismissButton = { TextButton(onClick = { archivingAccount = null }) { Text("Vazgeç") } },
        )
    }

    deletingAccount?.let { account ->
        AlertDialog(
            onDismissRequest = { deletingAccount = null },
            title = { Text("Hesap silinsin mi?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${account.name} hesabı yalnızca bağlı işlem veya tekrarlayan kural yoksa silinebilir. Finansal geçmiş varsa silme engellenir.")
                    formError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteAccount(account.id) { deletingAccount = null }
                }) { Text("Sil") }
            },
            dismissButton = { TextButton(onClick = { deletingAccount = null }) { Text("Vazgeç") } },
        )
    }

}

@Composable
private fun EditAccountDialog(
    account: Account,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (String, AccountType, Boolean) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(account.name) }
    var typeName by rememberSaveable { mutableStateOf(account.accountType.name) }
    var primary by rememberSaveable { mutableStateOf(account.isPrimary) }
    val type = AccountType.valueOf(typeName)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Hesabı düzenle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Hesap adı") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AccountType.values().forEach { t ->
                        FilterChip(
                            selected = t == type,
                            onClick = { typeName = t.name },
                            label = { Text(t.label()) },
                        )
                    }
                }
                Text("Açılış bakiyesi ve mevcut bakiye korunur.", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = primary, onCheckedChange = { primary = it })
                    Text("Ana hesap")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name, type, primary) }) { Text("Kaydet") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}

@Composable
private fun AddAccountDialog(
    error: String?,
    onDismiss: () -> Unit,
    onSave: (String, AccountType, String, Boolean) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var typeName by rememberSaveable { mutableStateOf(AccountType.BANK_CHECKING.name) }
    var balance by rememberSaveable { mutableStateOf("") }
    var primary by rememberSaveable { mutableStateOf(false) }
    val type = AccountType.valueOf(typeName)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Yeni hesap") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Hesap adı") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AccountType.values().forEach { t ->
                        FilterChip(
                            selected = t == type,
                            onClick = { typeName = t.name },
                            label = { Text(t.label()) },
                        )
                    }
                }
                OutlinedTextField(
                    value = balance,
                    onValueChange = { balance = it },
                    label = { Text("Açılış bakiyesi (₺)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = primary, onCheckedChange = { primary = it })
                    Text("Ana hesap")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name, type, balance, primary) }) { Text("Kaydet") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Vazgeç") } },
    )
}
