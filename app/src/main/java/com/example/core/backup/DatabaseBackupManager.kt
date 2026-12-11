package com.example.core.backup

import android.content.Context
import android.net.Uri
import com.example.data.local.db.AppDatabase
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DatabaseBackupManager(
    private val context: Context,
    private val isVacuumIntoSupportedForTesting: Boolean? = null
) {

    sealed class BackupResult {
        data class Success(val backupUri: Uri, val sha256: String) : BackupResult()
        data class Error(val message: String) : BackupResult()
    }

    sealed class RestoreResult {
        data class Success(val restoredDbName: String, val sha256: String) : RestoreResult()
        data class Error(val message: String) : RestoreResult()
    }

    fun createBackup(database: AppDatabase, destinationUri: Uri): BackupResult {
        val tempSnapshotFile = File(context.cacheDir, "backup_snapshot_${System.currentTimeMillis()}.db")
        try {
            val dbFile = context.getDatabasePath(AppDatabase.DATABASE_NAME)
            // Ensure database is created/opened
            database.openHelper.writableDatabase

            if (!dbFile.exists()) {
                return BackupResult.Error("Yedeklenecek veritabanı dosyası bulunamadı.")
            }

            val hasVacuumInto = checkVacuumIntoSupport(database)
            if (!hasVacuumInto) {
                return BackupResult.Error("VACUUM INTO desteği bulunmuyor.")
            }

            try {
                val escapedPath = tempSnapshotFile.absolutePath.replace("'", "''")
                database.openHelper.writableDatabase.execSQL("VACUUM INTO '$escapedPath'")
            } catch (e: Exception) {
                return BackupResult.Error("VACUUM INTO komutu çalıştırılamadı: ${e.localizedMessage ?: e.message}")
            }

            if (!tempSnapshotFile.exists() || tempSnapshotFile.length() == 0L) {
                return BackupResult.Error("Veritabanı anlık görüntüsü oluşturulamadı.")
            }

            if (!validateSnapshot(tempSnapshotFile)) {
                return BackupResult.Error("Veritabanı anlık görüntüsü bütünlük kontrolünden geçemedi.")
            }

            val sha256 = calculateSha256(tempSnapshotFile)

            val metadata = JSONObject().apply {
                put("database_name", AppDatabase.DATABASE_NAME)
                put("schema_version", database.openHelper.writableDatabase.version)
                put("created_at_millis", System.currentTimeMillis())
                put("sha256", sha256)
            }

            context.contentResolver.openOutputStream(destinationUri)?.use { rawOut ->
                ZipOutputStream(rawOut).use { zipOut ->
                    zipOut.putNextEntry(ZipEntry("finans_ajani.db"))
                    tempSnapshotFile.inputStream().use { it.copyTo(zipOut) }
                    zipOut.closeEntry()

                    zipOut.putNextEntry(ZipEntry("metadata.json"))
                    zipOut.write(metadata.toString().toByteArray(Charsets.UTF_8))
                    zipOut.closeEntry()
                }
            } ?: return BackupResult.Error("Hedef URI için yazma akışı açılamadı.")

            return BackupResult.Success(destinationUri, sha256)
        } catch (e: Exception) {
            return BackupResult.Error("Yedekleme sırasında beklenmeyen bir hata oluştu: ${e.localizedMessage ?: e.message}")
        } finally {
            if (tempSnapshotFile.exists()) tempSnapshotFile.delete()
        }
    }

    private fun checkVacuumIntoSupport(database: AppDatabase): Boolean {
        if (isVacuumIntoSupportedForTesting != null) {
            return isVacuumIntoSupportedForTesting
        }
        return try {
            database.openHelper.writableDatabase.query("PRAGMA sqlite_version").use { cursor ->
                if (cursor.moveToFirst()) {
                    val versionStr = cursor.getString(0) ?: ""
                    compareSqliteVersions(versionStr, "3.27.0") >= 0
                } else {
                    false
                }
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun compareSqliteVersions(v1: String, v2: String): Int {
        val parts1 = v1.split('.').map { it.toIntOrNull() ?: 0 }
        val parts2 = v2.split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(parts1.size, parts2.size)
        for (i in 0 until maxLen) {
            val p1 = parts1.getOrElse(i) { 0 }
            val p2 = parts2.getOrElse(i) { 0 }
            if (p1 != p2) return p1.compareTo(p2)
        }
        return 0
    }

    private fun validateSnapshot(file: File): Boolean {
        return try {
            val sqliteDb = android.database.sqlite.SQLiteDatabase.openDatabase(
                file.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY
            )
            sqliteDb.use { db ->
                val integrityOk = db.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                    if (cursor.moveToFirst()) {
                        cursor.getString(0).equals("ok", ignoreCase = true)
                    } else {
                        false
                    }
                }
                val fkOk = db.rawQuery("PRAGMA foreign_key_check", null).use { cursor ->
                    !cursor.moveToFirst()
                }
                integrityOk && fkOk
            }
        } catch (e: Exception) {
            false
        }
    }

    fun restoreBackup(database: AppDatabase, sourceUri: Uri): RestoreResult {
        val tempZipFile = File(context.cacheDir, "restore_upload_${System.currentTimeMillis()}.zip")
        val tempExtractedDb = File(context.cacheDir, "restore_extracted_${System.currentTimeMillis()}.db")
        try {
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                tempZipFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: return RestoreResult.Error("Kaynak URI için okuma akışı açılamadı.")

            if (!tempZipFile.exists() || tempZipFile.length() == 0L) {
                return RestoreResult.Error("Yedek ZIP dosyası boş veya okunamadı.")
            }

            var extractedDbFound = false
            var metadataJsonStr: String? = null

            java.util.zip.ZipFile(tempZipFile).use { zip ->
                val dbEntry = zip.getEntry(AppDatabase.DATABASE_NAME)
                val metaEntry = zip.getEntry("metadata.json")

                if (dbEntry == null) {
                    return RestoreResult.Error("Yedek arşivinde geçerli veritabanı dosyası (${AppDatabase.DATABASE_NAME}) bulunamadı.")
                }

                zip.getInputStream(dbEntry).use { input ->
                    tempExtractedDb.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                extractedDbFound = tempExtractedDb.exists() && tempExtractedDb.length() > 0L

                if (metaEntry != null) {
                    metadataJsonStr = zip.getInputStream(metaEntry).bufferedReader().use { it.readText() }
                }
            }

            if (!extractedDbFound) {
                return RestoreResult.Error("Veritabanı dosyası ZIP arşivinden çıkarılamadı.")
            }

            if (!validateSnapshot(tempExtractedDb)) {
                return RestoreResult.Error("Yedek veritabanı bütünlük veya yabancı anahtar kontrolünden geçemedi.")
            }

            val calculatedSha256 = calculateSha256(tempExtractedDb)
            if (!metadataJsonStr.isNullOrBlank()) {
                val metaObj = JSONObject(metadataJsonStr!!)
                val expectedSha256 = metaObj.optString("sha256", "")
                if (expectedSha256.isNotEmpty() && !expectedSha256.equals(calculatedSha256, ignoreCase = true)) {
                    return RestoreResult.Error("SHA-256 doğrulama hatası: Beklenen hash ile arşivdeki hash eşleşmiyor.")
                }
            }
            try {
                database.close()
            } catch (_: Exception) {}

            val targetDbFile = context.getDatabasePath(AppDatabase.DATABASE_NAME)
            val targetWalFile = File(targetDbFile.absolutePath + "-wal")
            val targetShmFile = File(targetDbFile.absolutePath + "-shm")

            val backupExistingDb = File(context.cacheDir, "pre_restore_backup_${System.currentTimeMillis()}.db")
            val backupExistingWal = File(backupExistingDb.absolutePath + "-wal")
            val backupExistingShm = File(backupExistingDb.absolutePath + "-shm")

            var hasExisting = targetDbFile.exists()
            if (hasExisting) {
                try {
                    targetDbFile.renameTo(backupExistingDb)
                    if (targetWalFile.exists()) targetWalFile.renameTo(backupExistingWal)
                    if (targetShmFile.exists()) targetShmFile.renameTo(backupExistingShm)
                } catch (e: Exception) {
                    return RestoreResult.Error("Mevcut veritabanı güvenli yedeklenemedi: ${e.localizedMessage ?: e.message}")
                }
            }

            try {
                tempExtractedDb.copyTo(targetDbFile, overwrite = true)
                if (targetWalFile.exists()) targetWalFile.delete()
                if (targetShmFile.exists()) targetShmFile.delete()

                if (!validateSnapshot(targetDbFile)) {
                    throw IllegalStateException("Geri yüklenen veritabanı hedef konumda doğrulanamadı.")
                }

                if (backupExistingDb.exists()) backupExistingDb.delete()
                if (backupExistingWal.exists()) backupExistingWal.delete()
                if (backupExistingShm.exists()) backupExistingShm.delete()

                return RestoreResult.Success(AppDatabase.DATABASE_NAME, calculatedSha256)
            } catch (restoreEx: Exception) {
                if (hasExisting) {
                    try {
                        if (targetDbFile.exists()) targetDbFile.delete()
                        if (targetWalFile.exists()) targetWalFile.delete()
                        if (targetShmFile.exists()) targetShmFile.delete()

                        backupExistingDb.renameTo(targetDbFile)
                        if (backupExistingWal.exists()) backupExistingWal.renameTo(targetWalFile)
                        if (backupExistingShm.exists()) backupExistingShm.renameTo(targetShmFile)
                    } catch (_: Exception) {}
                }
                return RestoreResult.Error("Geri yükleme başarısız oldu, veritabanı değiştirilmedi: ${restoreEx.localizedMessage ?: restoreEx.message}")
            }
        } catch (e: Exception) {
            return RestoreResult.Error("Geri yükleme sırasında beklenmeyen bir hata oluştu: ${e.localizedMessage ?: e.message}")
        } finally {
            if (tempZipFile.exists()) tempZipFile.delete()
            if (tempExtractedDb.exists()) tempExtractedDb.delete()
        }
    }
    private fun calculateSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            var bytesRead: Int
            while (input.read(buffer).also { bytesRead = it } != -1) {
                digest.update(buffer, 0, bytesRead)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
