package com.mangatranslator.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RetryTest {
    @Test
    fun retries() {
        runBlocking {
            var calls = 0
            val waits = mutableListOf<Long>()
            assertEquals("ok", withRetry(wait = { waits += it }) { if (++calls < 3) throw HttpError(429); "ok" })
            assertEquals(listOf(2000L, 4000L), waits)
            calls = 0
            runCatching { withRetry<Unit>(wait = {}) { calls++; throw HttpError(403) } }
            assertEquals(1, calls)
        }
    }
}
