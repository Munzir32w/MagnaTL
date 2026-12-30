package com.mangatranslator.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImporterTest {
    @Test
    fun sortsDedupesAndIgnores() {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, body) in listOf("p10.jpg" to "b", "../p2.jpg" to "a", "z.png" to "a", "n.txt" to "x")) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
            }
        }
        val dir = File.createTempFile("imp", "").apply { delete(); mkdirs() }
        val result = extractPages(bytes.toByteArray().inputStream(), dir, { true }, {})
        assertEquals(listOf("a", "b"), result.pages.map { it.readText() })
        assertEquals(1, result.duplicates)
        assertEquals(2, dir.list()!!.size)
        dir.deleteRecursively()
    }
}
