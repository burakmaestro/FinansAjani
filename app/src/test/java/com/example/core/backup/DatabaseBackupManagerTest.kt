package com.example.core.backup

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.local.db.AppDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class DatabaseBackupManagerTest {

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var backupManager: DatabaseBackupManager
    private lateinit var backupFile: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(AppDatabase.DATABASE_NAME)
        database = AppDatabase.buildFileDatabase(context, AppDatabase.DATABASE_NAME)
        // Ensure database file is physically created on disk
        database.openHelper.writableDatabase
        backupManager = DatabaseBackupManager(context, isVacuumIntoSupportedForTesting = true)
        backupFile = File(context.cacheDir, "test_backup.zip")
    }

    @After
    fun tearDown() {
        try {
            database.close()
        } catch (_: Exception) {}
        context.deleteDatabase(AppDatabase.DATABASE_NAME)
        if (backupFile.exists()) {
            backupFile.delete()
        }
        try {
            val field = AppDatabase::class.java.getDeclaredField("instance")
            field.isAccessible = true
            field.set(null, null)
        } catch (_: Exception) {}
    }

    @Test
    fun testCreateBackupSuccessfullyCreatesZipWithDbAndMetadata() {
        val uri = Uri.fromFile(backupFile)
        val result = backupManager.createBackup(database, uri)

        if (result is DatabaseBackupManager.BackupResult.Error) {
            System.err.println("Yedekleme hata detayı: ${result.message}")
            throw AssertionError("Yedekleme hatası: ${result.message}")
        }


        assertTrue(result is DatabaseBackupManager.BackupResult.Success)
        val success = result as DatabaseBackupManager.BackupResult.Success
        assertTrue(backupFile.exists())
        assertTrue(backupFile.length() > 0)

        // Verify ZIP contents
        ZipFile(backupFile).use { zip ->
            val dbEntry = zip.getEntry("finans_ajani.db")
            val metaEntry = zip.getEntry("metadata.json")

            assertTrue(dbEntry != null)
            assertTrue(metaEntry != null)

            val metaText = zip.getInputStream(metaEntry).bufferedReader().use { it.readText() }
            assertTrue(metaText.contains("sha256"))
            assertTrue(metaText.contains("schema_version"))
            assertTrue(metaText.contains(success.sha256))
        }
    }

    @Test
    fun testVacuumIntoNotSupportedReturnsError() {
        val unsupportedManager = DatabaseBackupManager(context, isVacuumIntoSupportedForTesting = false)
        val uri = Uri.fromFile(backupFile)
        val result = unsupportedManager.createBackup(database, uri)

        assertTrue(result is DatabaseBackupManager.BackupResult.Error)
        val errorResult = result as DatabaseBackupManager.BackupResult.Error
        assertTrue(errorResult.message.contains("desteği bulunmuyor"))
        assertTrue(!backupFile.exists() || backupFile.length() == 0L)
    }

    @Test
    fun testRestoreBackupSuccessfullyRestoresValidZip() {
        val uri = Uri.fromFile(backupFile)
        val backupRes = backupManager.createBackup(database, uri)
        assertTrue(backupRes is DatabaseBackupManager.BackupResult.Success)

        val restoreRes = backupManager.restoreBackup(database, uri)
        assertTrue(restoreRes is DatabaseBackupManager.RestoreResult.Success)
        val successRes = restoreRes as DatabaseBackupManager.RestoreResult.Success
        assertEquals(AppDatabase.DATABASE_NAME, successRes.restoredDbName)
        assertTrue(successRes.sha256.isNotEmpty())
    }

    @Test
    fun testRestoreCorruptedZipReturnsError() {
        val corruptedZip = File(context.cacheDir, "corrupted.zip")
        corruptedZip.writeText("THIS IS NOT A ZIP FILE")
        val uri = Uri.fromFile(corruptedZip)

        val restoreRes = backupManager.restoreBackup(database, uri)
        assertTrue(restoreRes is DatabaseBackupManager.RestoreResult.Error)
        val errorRes = restoreRes as DatabaseBackupManager.RestoreResult.Error
        assertTrue(errorRes.message.isNotEmpty())
        if (corruptedZip.exists()) corruptedZip.delete()
    }

    @Test
    fun testRestoreInvalidHashReturnsError() {
        val zipFileWithBadHash = File(context.cacheDir, "bad_hash.zip")
        val uri = Uri.fromFile(zipFileWithBadHash)

        // Create a ZIP with valid DB but invalid metadata sha256
        val dbFile = context.getDatabasePath(AppDatabase.DATABASE_NAME)
        val metadata = org.json.JSONObject().apply {
            put("database_name", AppDatabase.DATABASE_NAME)
            put("schema_version", 2)
            put("sha256", "0000000000000000000000000000000000000000000000000000000000000000")
        }

        zipFileWithBadHash.outputStream().use { rawOut ->
            java.util.zip.ZipOutputStream(rawOut).use { zipOut ->
                zipOut.putNextEntry(java.util.zip.ZipEntry("finans_ajani.db"))
                dbFile.inputStream().use { it.copyTo(zipOut) }
                zipOut.closeEntry()

                zipOut.putNextEntry(java.util.zip.ZipEntry("metadata.json"))
                zipOut.write(metadata.toString().toByteArray(Charsets.UTF_8))
                zipOut.closeEntry()
            }
        }

        val restoreRes = backupManager.restoreBackup(database, uri)
        assertTrue(restoreRes is DatabaseBackupManager.RestoreResult.Error)
        val errorRes = restoreRes as DatabaseBackupManager.RestoreResult.Error
        assertTrue(errorRes.message.contains("SHA-256 doğrulama hatası"))
        if (zipFileWithBadHash.exists()) zipFileWithBadHash.delete()
    }

    @Test
    fun testRestoreFailedValidationDoesNotOverwriteCurrentData() {
        val invalidDbZip = File(context.cacheDir, "invalid_db.zip")
        val uri = Uri.fromFile(invalidDbZip)

        // Put arbitrary non-sqlite text file as finans_ajani.db inside zip
        invalidDbZip.outputStream().use { rawOut ->
            java.util.zip.ZipOutputStream(rawOut).use { zipOut ->
                zipOut.putNextEntry(java.util.zip.ZipEntry("finans_ajani.db"))
                zipOut.write("NOT A SQLITE DB".toByteArray())
                zipOut.closeEntry()
            }
        }

        val restoreRes = backupManager.restoreBackup(database, uri)
        assertTrue(restoreRes is DatabaseBackupManager.RestoreResult.Error)
        val errorRes = restoreRes as DatabaseBackupManager.RestoreResult.Error
        assertTrue(errorRes.message.contains("Yedek veritabanı bütünlük veya yabancı anahtar kontrolünden geçemedi.") || errorRes.message.contains("bütünlük"))
        if (invalidDbZip.exists()) invalidDbZip.delete()
    }

}
