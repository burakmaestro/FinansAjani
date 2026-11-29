package com.example

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.db.AppDatabase
import com.example.data.local.db.SqliteIntegrityTriggers
import com.example.data.local.entity.LoanInstallmentEntity
import com.example.data.local.entity.TransactionEntity
import com.example.domain.model.TransactionType
import com.example.ui.startup.DatabaseCheckUiState
import com.example.ui.startup.PhaseOneStatusViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ForeignKeyEnforcementTest {

    private val openedDatabases = mutableListOf<AppDatabase>()
    private val dbFilesToDelete = mutableListOf<File>()
    private lateinit var context: Context

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        openedDatabases.forEach { db ->
            runCatching { db.close() }
        }
        openedDatabases.clear()
        dbFilesToDelete.forEach { file ->
            file.delete()
            File("${file.path}-wal").delete()
            File("${file.path}-shm").delete()
        }
        dbFilesToDelete.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `file-backed Room database enables PRAGMA foreign_keys on both read and write connections`() = runBlocking {
        val dbName = "fk_verify_${System.nanoTime()}.db"
        context.getDatabasePath(dbName).parentFile?.mkdirs()
        dbFilesToDelete += context.getDatabasePath(dbName)
        val db = AppDatabase.buildFileDatabase(context, dbName).also { openedDatabases += it }

        val writable = db.openHelper.writableDatabase
        assertTrue(writable.isOpen)

        val readFk = db.openHelper.readableDatabase.query("PRAGMA foreign_keys").use { cursor ->
            cursor.moveToFirst() && cursor.getInt(0) == 1
        }
        val writeFk = db.withTransaction {
            db.openHelper.writableDatabase.query("PRAGMA foreign_keys").use { cursor ->
                cursor.moveToFirst() && cursor.getInt(0) == 1
            }
        }

        assertTrue("PRAGMA foreign_keys must be 1 on readable connection", readFk)
        assertTrue("PRAGMA foreign_keys must be 1 on writable transaction connection", writeFk)
    }

    @Test
    fun `file-backed Room database rejects invalid foreign key inserts`() = runBlocking {
        val dbName = "fk_reject_${System.nanoTime()}.db"
        context.getDatabasePath(dbName).parentFile?.mkdirs()
        dbFilesToDelete += context.getDatabasePath(dbName)
        val db = AppDatabase.buildFileDatabase(context, dbName).also { openedDatabases += it }

        var invalidAccountRejected = false
        try {
            db.transactionDao().insert(
                TransactionEntity(
                    syncId = "fk-bad-tx",
                    accountId = 999_999L,
                    type = TransactionType.INCOME,
                    category = "Maas",
                    title = "Gecersiz Hesap FK",
                    amountKurus = 50_000L,
                    effectiveDateEpochDay = 20_001L,
                    recordedAtMillis = 1_000L,
                )
            )
        } catch (_: SQLiteConstraintException) {
            invalidAccountRejected = true
        }
        assertTrue("Insert with missing accountId foreign key must fail", invalidAccountRejected)

        var invalidLoanRejected = false
        try {
            db.loanInstallmentDao().insertAll(
                listOf(
                    LoanInstallmentEntity(
                        loanId = 999_999L,
                        yearMonth = "2026-12",
                        installmentAmountKurus = 100_000L,
                        updatedAtMillis = 1_000L,
                    )
                )
            )
        } catch (_: SQLiteConstraintException) {
            invalidLoanRejected = true
        }
        assertTrue("Insert with missing loanId foreign key must fail", invalidLoanRejected)
    }

    @Test
    fun `PhaseOneStatusViewModel reports Ready only after verifying foreign_keys and fails when disabled`() = runBlocking {
        val goodDbName = "vm_good_${System.nanoTime()}.db"
        context.getDatabasePath(goodDbName).parentFile?.mkdirs()
        dbFilesToDelete += context.getDatabasePath(goodDbName)
        val goodDb = AppDatabase.buildFileDatabase(context, goodDbName).also { openedDatabases += it }

        val goodVm = PhaseOneStatusViewModel(goodDb)
        val readyState = withTimeout(10_000L) {
            goodVm.uiState.first { it !is DatabaseCheckUiState.Checking }
        }
        assertTrue("Expected Ready state, got $readyState", readyState is DatabaseCheckUiState.Ready)
        val ready = readyState as DatabaseCheckUiState.Ready
        assertTrue(ready.foreignKeysEnabled)
        assertEquals(11, ready.verifiedTableCount)

        // Control check: a Room DB with triggers installed but without foreign_keys enabled must fail with Error.
        val noFkDbName = "vm_nofk_${System.nanoTime()}.db"
        context.getDatabasePath(noFkDbName).parentFile?.mkdirs()
        dbFilesToDelete += context.getDatabasePath(noFkDbName)
        val noFkDb =
            Room.databaseBuilder(context, AppDatabase::class.java, noFkDbName)
                .addCallback(
                    object : RoomDatabase.Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            super.onCreate(db)
                            SqliteIntegrityTriggers.installAll(db)
                        }

                        override fun onOpen(db: SupportSQLiteDatabase) {
                            super.onOpen(db)
                            SqliteIntegrityTriggers.installAll(db)
                        }
                    }
                )
                .build()
                .also { openedDatabases += it }

        val noFkVm = PhaseOneStatusViewModel(noFkDb)
        val errorState = withTimeout(10_000L) {
            noFkVm.uiState.first { it !is DatabaseCheckUiState.Checking }
        }
        assertTrue("Expected Error state when foreign_keys is disabled, got $errorState", errorState is DatabaseCheckUiState.Error)
        assertTrue((errorState as DatabaseCheckUiState.Error).message.contains("foreign_keys"))
    }
}
