package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiQuotaManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiQuotaManagerTest {

    private lateinit var context: Context
    private lateinit var quotaManager: AiQuotaManager

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        context = ApplicationProvider.getApplicationContext()
        quotaManager = AiQuotaManager(context, limit = 2)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `quota limits requests and increments correctly`() = runTest {
        assertTrue(quotaManager.tryAcquireRequest())
        assertTrue(quotaManager.tryAcquireRequest())
        assertFalse(quotaManager.tryAcquireRequest())
    }

    @Test
    fun `cache key generates consistent sha256 hash`() {
        val key1 = quotaManager.generateCacheKey("gemini-1.5", "v1", "data")
        val key2 = quotaManager.generateCacheKey("gemini-1.5", "v1", "data")
        val key3 = quotaManager.generateCacheKey("gemini-1.5", "v1", "other")

        assertEquals(key1, key2)
        assertNotEquals(key1, key3)
        assertEquals(64, key1.length) // SHA-256 hex length
    }

    @Test
    fun `concurrent requests respect limit`() = runBlocking {
        val jobs = (1..10).map {
            async(Dispatchers.Default) {
                quotaManager.tryAcquireRequest()
            }
        }
        val results = jobs.awaitAll()
        val successful = results.count { it }
        assertTrue(successful <= 2)
    }
}
