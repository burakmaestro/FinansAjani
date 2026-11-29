package com.example.ui.startup

import androidx.room.withTransaction
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.db.AppDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface DatabaseCheckUiState {
    data object Checking : DatabaseCheckUiState

    data class Ready(
        val databaseName: String,
        val verifiedTableCount: Int,
        val expectedTableCount: Int,
        val triggerCount: Int,
        val foreignKeysEnabled: Boolean,
    ) : DatabaseCheckUiState

    data class Error(val message: String) : DatabaseCheckUiState
}

class PhaseOneStatusViewModel(
    private val database: AppDatabase,
) : ViewModel() {

    private val _uiState = MutableStateFlow<DatabaseCheckUiState>(DatabaseCheckUiState.Checking)
    val uiState: StateFlow<DatabaseCheckUiState> = _uiState.asStateFlow()

    init {
        verifyDatabaseConnection()
    }

    fun verifyDatabaseConnection() {
        viewModelScope.launch {
            _uiState.value = DatabaseCheckUiState.Checking
            try {
                val result = withContext(Dispatchers.IO) { inspectRealDatabase() }
                _uiState.value = result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _uiState.value =
                    DatabaseCheckUiState.Error(
                        message = t.message?.takeIf { it.isNotBlank() }
                            ?: t::class.java.simpleName
                    )
            }
        }
    }

    private suspend fun inspectRealDatabase(): DatabaseCheckUiState.Ready {
        val sqliteDb = database.openHelper.writableDatabase
        check(sqliteDb.isOpen) { "SQLite bağlantısı açılamadı." }

        val existingTables = buildSet {
            sqliteDb.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
                while (cursor.moveToNext()) {
                    add(cursor.getString(0))
                }
            }
        }

        val missingTables = EXPECTED_PHASE1_TABLES.filterNot { it in existingTables }
        check(missingTables.isEmpty()) {
            "Eksik tablolar tespit edildi: ${missingTables.joinToString(", ")}"
        }

        val triggerCount =
            sqliteDb.query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger'").use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 0
            }
        check(triggerCount > 0) { "SQLite bütünlük tetikleyicileri yüklenemedi." }

        val readForeignKeysEnabled =
            database.openHelper.readableDatabase.query("PRAGMA foreign_keys").use { cursor ->
                cursor.moveToFirst() && cursor.getInt(0) == 1
            }
        val writeForeignKeysEnabled =
            database.withTransaction {
                database.openHelper.writableDatabase.query("PRAGMA foreign_keys").use { cursor ->
                    cursor.moveToFirst() && cursor.getInt(0) == 1
                }
            }
        val foreignKeysEnabled = readForeignKeysEnabled && writeForeignKeysEnabled
        check(foreignKeysEnabled) { "SQLite foreign_keys koruması etkin değil." }

        // Exercise actual Room DAOs to verify KSP-generated queries execute cleanly on the open DB.
        database.accountDao().getById(-1L)
        database.financialAuditLogDao().getLatestEntrySha256()

        return DatabaseCheckUiState.Ready(
            databaseName = AppDatabase.DATABASE_NAME,
            verifiedTableCount = EXPECTED_PHASE1_TABLES.size,
            expectedTableCount = EXPECTED_PHASE1_TABLES.size,
            triggerCount = triggerCount,
            foreignKeysEnabled = foreignKeysEnabled,
        )
    }

    companion object {
        val EXPECTED_PHASE1_TABLES =
            listOf(
                "accounts",
                "transactions",
                "recurring_rules",
                "loans",
                "loan_installments",
                "credit_cards",
                "credit_card_statements",
                "card_payment_allocations",
                "card_installments",
                "import_batches",
                "financial_audit_logs",
            )

        fun factory(database: AppDatabase): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return PhaseOneStatusViewModel(database) as T
                }
            }
    }
}
