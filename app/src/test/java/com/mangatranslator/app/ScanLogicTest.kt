package com.mangatranslator.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ScanLogicTest {
    @Test
    fun logic() {
        assertEquals(listOf("ja", "zh", "ko", "en"), listOf("これは本", "你好世界", "안녕하세요", "HELLO").map(::detectLanguage))
        assertEquals(listOf(0 to 100, 75 to 100, 150 to 100, 200 to 100), tiles(100, 300))
        assertEquals(listOf(listOf(30, 10), listOf(50), listOf(5)), batches(listOf(30, 10, 50, 5), 40) { it })
        val ink = IntArray(1600) { if (it % 40 in 2..37 && (it / 40 in 5..12 || it / 40 in 20..27)) 0 else 0xFFFFFF }
        assertEquals(8, glyphSize(ink, 40, 40))
        val a = TextBox(0, 0, 10, 10)
        val b = TextBox(50, 0, 60, 10)
        assertEquals(listOf(a, b), suppress(listOf(a, TextBox(1, 1, 9, 9), b)) { it })
        assertEquals(listOf(b, a), readingOrder(listOf(a, b), true, 25) { it })
    }
}
