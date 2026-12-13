package com.example.core.ai

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId

private val Context.dataStore by preferencesDataStore(name = "ai_quota")

class AiQuotaManager(private val context: Context, private val limit: Int = 10) {
    private val mutex = Mutex()
    private val turkeyZone = ZoneId.of("Europe/Istanbul")

    private object Keys {
        val DAILY_COUNT = intPreferencesKey("daily_count")
        val LAST_RESET_DATE = stringPreferencesKey("last_reset_date")
    }

    suspend fun tryAcquireRequest(): Boolean = mutex.withLock {
        resetIfNewDay()
        val prefs = context.dataStore.data.first()
        val count = prefs[Keys.DAILY_COUNT] ?: 0
        if (count < limit) {
            context.dataStore.edit { it[Keys.DAILY_COUNT] = count + 1 }
            return true
        }
        return false
    }

    fun generateCacheKey(model: String, prompt: String, data: String): String {
        val input = "$model|$prompt|$data"
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(input.toByteArray())
        return hash.joinToString("") { "%02x".format(it) }
    }

    private suspend fun resetIfNewDay() {
        val today = LocalDate.now(turkeyZone).toString()
        context.dataStore.edit { prefs ->
            if (prefs[Keys.LAST_RESET_DATE] != today) {
                prefs[Keys.DAILY_COUNT] = 0
                prefs[Keys.LAST_RESET_DATE] = today
            }
        }
    }
}