package com.example.core.ai

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AiQuotaManagerTest {

    @Test
    fun quotaCacheAndFingerprintRespectLimitsAndExpiry() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.preferencesDataStoreFile("ai_quota").delete()
        context.preferencesDataStoreFile("ai_response_cache").delete()
        var now = 1_800_000_000_000L
        var day = "2026-12-13"
        val manager = AiQuotaManager(
            context = context,
            limit = 2,
            cacheTtlMillis = 1_000L,
            maxCacheEntries = 2,
            clock = { now },
            today = { day },
        )

        assertEquals("Initial daily quota", 2, manager.remainingRequestsToday())
        assertTrue("First request should be allowed", manager.tryAcquireRequest())
        assertTrue("Second request should be allowed", manager.tryAcquireRequest())
        assertFalse("Daily limit must block the next remote request", manager.tryAcquireRequest())
        assertEquals("Quota should be exhausted", 0, manager.remainingRequestsToday())

        day = "2026-12-14"
        assertEquals("A new Turkey-local day resets the daily quota", 2, manager.remainingRequestsToday())
        assertTrue(manager.tryAcquireRequest())

        val key = manager.generateCacheKey("model-a", "question", "financial-summary")
        assertEquals(64, key.length)
        assertEquals(key, manager.generateCacheKey("model-a", "question", "financial-summary"))
        assertNotEquals(key, manager.generateCacheKey("model-a", "different-question", "financial-summary"))

        manager.cacheResponse(key, "Önbellekteki yanıt")
        assertEquals("Önbellekteki yanıt", manager.getCachedResponse(key))

        now += 1_001L
        assertNull("Expired cache entries must not be reused", manager.getCachedResponse(key))

        manager.cacheResponse(key, "Yeni yanıt")
        manager.clearCache()
        assertNull(manager.getCachedResponse(key))
    }
}
