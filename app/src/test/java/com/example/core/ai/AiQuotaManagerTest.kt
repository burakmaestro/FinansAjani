package com.example.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiQuotaManagerTest {

    @Test
    fun dailyQuotaStopsAtLimitAndResetsOnNewDay() {
        val first = AiQuotaPolicy.reserve("2026-12-13", null, 0, 2)
        assertTrue(first.allowed)
        assertEquals(1, first.count)

        val second = AiQuotaPolicy.reserve("2026-12-13", "2026-12-13", first.count, 2)
        assertTrue(second.allowed)
        assertEquals(2, second.count)

        val blocked = AiQuotaPolicy.reserve("2026-12-13", "2026-12-13", second.count, 2)
        assertFalse(blocked.allowed)
        assertEquals(2, blocked.count)
        assertEquals(0, AiQuotaPolicy.remaining("2026-12-13", "2026-12-13", blocked.count, 2))

        val nextDay = AiQuotaPolicy.reserve("2026-12-14", "2026-12-13", blocked.count, 2)
        assertTrue(nextDay.allowed)
        assertEquals(1, nextDay.count)
        assertEquals(2, AiQuotaPolicy.remaining("2026-12-14", "2026-12-13", blocked.count, 2))
    }

    @Test
    fun failedRequestReservationCanBeReleasedOnlyForItsOriginalDay() {
        assertEquals(1, AiQuotaPolicy.release("2026-12-13", "2026-12-13", "2026-12-13", 2))
        assertEquals(0, AiQuotaPolicy.release("2026-12-13", "2026-12-13", "2026-12-13", 1))
        assertEquals(null, AiQuotaPolicy.release("2026-12-13", "2026-12-13", "2026-12-13", 0))

        // A request that fails after midnight must not decrement the new day's quota.
        assertEquals(null, AiQuotaPolicy.release("2026-12-14", "2026-12-13", "2026-12-13", 2))
        // Even if a new-day request has already updated the stored date/count,
        // the old reservation token must not decrement that new request.
        assertEquals(null, AiQuotaPolicy.release("2026-12-14", "2026-12-13", "2026-12-14", 1))
        assertEquals(10, AiQuotaPolicy.remaining("2026-12-14", "2026-12-13", 2, 10))
    }

    @Test
    fun cacheExpiryUsesConfiguredTtl() {
        assertTrue(AiQuotaPolicy.isCacheFresh(now = 2_000L, savedAt = 1_000L, ttlMillis = 1_000L))
        assertFalse(AiQuotaPolicy.isCacheFresh(now = 2_001L, savedAt = 1_000L, ttlMillis = 1_000L))
        assertFalse(AiQuotaPolicy.isCacheFresh(now = 999L, savedAt = 1_000L, ttlMillis = 1_000L))
    }

    @Test
    fun cacheFingerprintIsStableAndChangesWithInputs() {
        val key = AiCacheKey.generate("model-a", "question", "financial-summary")
        assertEquals(64, key.length)
        assertEquals(key, AiCacheKey.generate("model-a", "question", "financial-summary"))
        assertNotEquals(key, AiCacheKey.generate("model-a", "other-question", "financial-summary"))
        assertNotEquals(key, AiCacheKey.generate("model-b", "question", "financial-summary"))
    }
}
