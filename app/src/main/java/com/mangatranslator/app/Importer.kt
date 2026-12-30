package com.mangatranslator.app

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

val naturalOrder = Comparator<String> { a, b ->
    val token = Regex("[0-9]+|[^0-9]+")
    val x = token.findAll(a.lowercase()).map { it.value }.toList()
    val y = token.findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(x.size, y.size)) {
        val numbers = x[i][0] in '0'..'9' && y[i][0] in '0'..'9'
        val c = if (numbers) x[i].toBigInteger().compareTo(y[i].toBigInteger()) else x[i].compareTo(y[i])
        if (c != 0) return@Comparator c
    }
    x.size - y.size
}

class Extracted(val pages: List<File>, val duplicates: Int)

private class Entry(val name: String, val file: File, val hash: String)

/** Entry names are only used for sorting, never as paths, so Zip Slip cannot happen. */
fun extractPages(
    input: InputStream, dir: File, isImage: (File) -> Boolean, checkCancel: () -> Unit,
    maxEntries: Int = 5000, maxBytes: Long = 2L shl 30, maxEntry: Long = 100L shl 20,
): Extracted {
    val found = mutableListOf<Entry>()
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    var count = 0
    ZipInputStream(input.buffered()).use { zip ->
        while (true) {
            checkCancel()
            val e = zip.nextEntry ?: break
            if (++count > maxEntries) throw IOException("Terlalu banyak file di ZIP")
            val ext = e.name.substringAfterLast('.', "").lowercase()
            val wanted = !e.isDirectory && ext in setOf("jpg", "jpeg", "png", "webp") &&
                !e.name.startsWith("__MACOSX") && !e.name.substringAfterLast('/').startsWith("._")
            val file = File(dir, "tmp$count.$ext")
            val digest = MessageDigest.getInstance("SHA-256")
            val out = if (wanted) file.outputStream() else null
            out.use {
                var size = 0L
                while (true) {
                    checkCancel()
                    val n = zip.read(buffer)
                    if (n < 0) break
                    size += n
                    total += n
                    if (size > maxEntry || total > maxBytes) throw IOException("Isi ZIP terlalu besar")
                    it?.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                }
            }
            if (wanted) {
                if (isImage(file)) found += Entry(e.name, file, digest.digest().joinToString("") { "%02x".format(it) })
                else file.delete()
            }
        }
    }
    val sorted = found.sortedWith(compareBy(naturalOrder) { it.name })
    val unique = sorted.distinctBy { it.hash }
    (sorted - unique.toSet()).forEach { it.file.delete() }
    val pages = unique.mapIndexed { i, entry ->
        val target = File(dir, "%05d.%s".format(i + 1, entry.file.extension))
        if (!entry.file.renameTo(target)) throw IOException("Gagal menyimpan halaman")
        target
    }
    return Extracted(pages, sorted.size - unique.size)
}
