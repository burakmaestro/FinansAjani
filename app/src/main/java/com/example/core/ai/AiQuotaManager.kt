package com.example.core.ai

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId

private val Context.aiQuotaStore by preferencesDataStore(name = "ai_quota")
private val Context.aiResponseCacheStore by preferencesDataStore(name = "ai_response_cache")

/**
 * Local-only quota and response cache for the read-only financial assistant.
 *
 * Check [getCachedResponse] before [tryAcquireRequest] so cache hits never consume quota.
 * A successful quota acquisition must happen immediately before the remote API request.
 */
class AiQuotaManager(
    private val context: Context,
    private val limit: Int = DEFAULT_DAILY_LIMIT,
    private val cacheTtlMillis: Long = DEFAULT_CACHE_TTL_MILLIS,
    private val maxCacheEntries: Int = DEFAULT_MAX_CACHE_ENTRIES,
    private val clock: () -> Long = System::currentTimeMillis,
    private val today: () -> String = { LocalDate.now(TURKEY_ZONE).toString() },
) {
    init {
        require(limit > 0) { "Daily AI request limit must be positive." }
        require(cacheTtlMillis > 0) { "Cache TTL must be positive." }
        require(maxCacheEntries > 0) { "Cache capacity must be positive." }
    }

    private object Keys {
        val DAILY_COUNT = intPreferencesKey("daily_count")
        val LAST_RESET_DATE = stringPreferencesKey("last_reset_date")
        const val CACHE_PREFIX = "response_"
    }

    /**
     * Atomically reserves one daily request. Concurrent callers and multiple manager
     * instances share the same DataStore transaction and cannot exceed the configured cap.
     */
    suspend fun tryAcquireRequest(): Boolean = acquireRequestReservation() != null

    /**
     * Reserves a request and returns the exact quota date associated with that reservation.
     * The date token is required when releasing it, so an old in-flight request cannot
     * decrement a newer day's quota after midnight.
     */
    suspend fun acquireRequestReservation(): String? {
        var reservationDate: String? = null
        context.aiQuotaStore.edit { prefs ->
            val currentDate = today()
            val decision = AiQuotaPolicy.reserve(
                today = currentDate,
                storedDate = prefs[Keys.LAST_RESET_DATE],
                storedCount = prefs[Keys.DAILY_COUNT] ?: 0,
                limit = limit,
            )
            prefs[Keys.LAST_RESET_DATE] = currentDate
            prefs[Keys.DAILY_COUNT] = decision.count
            if (decision.allowed) reservationDate = currentDate
        }
        return reservationDate
    }

    /**
     * Releases one previously reserved request after a failed remote call.
     * The date guard prevents a late failure from decrementing the next day's quota.
     */
    suspend fun releaseRequest(reservationDate: String) {
        context.aiQuotaStore.edit { prefs ->
            val currentDate = today()
            val decision = AiQuotaPolicy.release(
                today = currentDate,
                reservationDate = reservationDate,
                storedDate = prefs[Keys.LAST_RESET_DATE],
                storedCount = prefs[Keys.DAILY_COUNT] ?: 0,
            )
            if (decision != null) prefs[Keys.DAILY_COUNT] = decision
        }
    }

    suspend fun remainingRequestsToday(): Int {
        var remaining = limit
        context.aiQuotaStore.edit { prefs ->
            val currentDate = today()
            remaining = AiQuotaPolicy.remaining(
                today = currentDate,
                storedDate = prefs[Keys.LAST_RESET_DATE],
                storedCount = prefs[Keys.DAILY_COUNT] ?: 0,
                limit = limit,
            )
            if (prefs[Keys.LAST_RESET_DATE] != currentDate) {
                prefs[Keys.LAST_RESET_DATE] = currentDate
                prefs[Keys.DAILY_COUNT] = 0
            }
        }
        return remaining
    }

    /** Stable SHA-256 fingerprint; raw prompts and financial summaries are not used as keys. */
    fun generateCacheKey(model: String, prompt: String, data: String): String {
        return AiCacheKey.generate(model, prompt, data)
    }

    /** Returns a fresh cached answer, or null when missing/expired. */
    suspend fun getCachedResponse(cacheKey: String): String? {
        requireValidCacheKey(cacheKey)
        val preferenceKey = stringPreferencesKey(Keys.CACHE_PREFIX + cacheKey)
        val encoded = context.aiResponseCacheStore.data.first()[preferenceKey] ?: return null
        val separator = encoded.indexOf('\n')
        if (separator <= 0) {
            context.aiResponseCacheStore.edit { it.remove(preferenceKey) }
            return null
        }

        val savedAt = encoded.substring(0, separator).toLongOrNull()
        if (savedAt == null || !AiQuotaPolicy.isCacheFresh(clock(), savedAt, cacheTtlMillis)) {
            context.aiResponseCacheStore.edit { it.remove(preferenceKey) }
            return null
        }
        return encoded.substring(separator + 1)
    }

    /** Stores only the response; callers should pass a fingerprint, never raw financial data. */
    suspend fun cacheResponse(cacheKey: String, response: String) {
        requireValidCacheKey(cacheKey)
        require(response.isNotBlank()) { "Cached AI response cannot be blank." }
        require(response.length <= MAX_CACHED_RESPONSE_CHARS) { "AI response exceeds cache size limit." }

        val now = clock()
        context.aiResponseCacheStore.edit { prefs ->
            val entries = prefs.asMap()
                .filterKeys { it.name.startsWith(Keys.CACHE_PREFIX) }
                .mapNotNull { (key, value) ->
                    val encoded = value as? String ?: return@mapNotNull null
                    val timestamp = encoded.substringBefore('\n').toLongOrNull()
                        ?: return@mapNotNull null
                    Triple(key, timestamp, encoded)
                }

            entries.filter { now - it.second !in 0..cacheTtlMillis }
                .forEach { (key, _, _) -> prefs.remove(key) }

            prefs[stringPreferencesKey(Keys.CACHE_PREFIX + cacheKey)] = "$now\n$response"

            val remaining = prefs.asMap()
                .filterKeys { it.name.startsWith(Keys.CACHE_PREFIX) }
                .mapNotNull { (key, value) ->
                    val encoded = value as? String ?: return@mapNotNull null
                    val timestamp = encoded.substringBefore('\n').toLongOrNull()
                        ?: return@mapNotNull null
                    key to timestamp
                }
                .sortedByDescending { it.second }

            remaining.drop(maxCacheEntries).forEach { (key, _) -> prefs.remove(key) }
        }
    }

    suspend fun clearCache() {
        context.aiResponseCacheStore.edit { prefs ->
            prefs.asMap().keys
                .filter { it.name.startsWith(Keys.CACHE_PREFIX) }
                .forEach { prefs.remove(it) }
        }
    }

    private fun requireValidCacheKey(cacheKey: String) {
        require(cacheKey.matches(Regex("[a-f0-9]{64}"))) { "Cache key must be a SHA-256 hex digest." }
    }

    companion object {
        const val DEFAULT_DAILY_LIMIT = 10
        const val DEFAULT_CACHE_TTL_MILLIS = 24L * 60L * 60L * 1000L
        const val DEFAULT_MAX_CACHE_ENTRIES = 40
        const val MAX_CACHED_RESPONSE_CHARS = 20_000
        private val TURKEY_ZONE: ZoneId = ZoneId.of("Europe/Istanbul")
    }
}


internal data class QuotaDecision(val allowed: Boolean, val count: Int)

internal object AiQuotaPolicy {
    fun reserve(today: String, storedDate: String?, storedCount: Int, limit: Int): QuotaDecision {
        val count = if (storedDate == today) storedCount.coerceAtLeast(0) else 0
        return if (count < limit) QuotaDecision(allowed = true, count = count + 1)
        else QuotaDecision(allowed = false, count = count)
    }

    /** Returns null when the reservation belongs to another day or no count can be released. */
    fun release(
        today: String,
        reservationDate: String,
        storedDate: String?,
        storedCount: Int,
    ): Int? {
        if (today != reservationDate || storedDate != reservationDate || storedCount <= 0) return null
        return storedCount - 1
    }

    fun remaining(today: String, storedDate: String?, storedCount: Int, limit: Int): Int {
        val count = if (storedDate == today) storedCount.coerceAtLeast(0) else 0
        return (limit - count).coerceAtLeast(0)
    }

    fun isCacheFresh(now: Long, savedAt: Long, ttlMillis: Long): Boolean =
        now >= savedAt && now - savedAt <= ttlMillis
}

internal object AiCacheKey {
    fun generate(model: String, prompt: String, data: String): String {
        val input = listOf(model, prompt, data).joinToString(separator = "\u0000")
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }
}
