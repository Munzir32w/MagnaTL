package com.mangatranslator.app

import kotlinx.coroutines.delay
import java.io.IOException

class HttpError(val code: Int) : IOException("HTTP $code")

/** Exponential backoff for network errors, 429 and 5xx. Other HTTP errors fail at once. */
suspend fun <T> withRetry(attempts: Int = 4, wait: suspend (Long) -> Unit = { delay(it) }, block: () -> T): T {
    var pause = 2000L
    repeat(attempts - 1) {
        try {
            return block()
        } catch (e: IOException) {
            if (e is HttpError && e.code != 429 && e.code < 500) throw e
        }
        wait(pause)
        pause *= 2
    }
    return block()
}
