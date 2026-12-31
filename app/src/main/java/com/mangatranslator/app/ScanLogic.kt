package com.mangatranslator.app

data class TextBox(val x1: Int, val y1: Int, val x2: Int, val y2: Int) {
    val area get() = maxOf(0, x2 - x1) * maxOf(0, y2 - y1)
    /** Intersection over the smaller box, so a box cut by a tile edge counts as the same box. */
    fun overlap(o: TextBox): Float {
        val inter = TextBox(maxOf(x1, o.x1), maxOf(y1, o.y1), minOf(x2, o.x2), minOf(y2, o.y2)).area
        return inter.toFloat() / maxOf(1, minOf(area, o.area))
    }
}

/** Keeps the first of overlapping items, so sort by preference before calling. */
fun <T> suppress(items: List<T>, box: (T) -> TextBox): List<T> {
    val kept = mutableListOf<T>()
    for (item in items) if (kept.none { box(it).overlap(box(item)) > 0.5f }) kept += item
    return kept
}

/** (top, height) slices; long webtoon strips would be unreadable if scaled to the model size at once. */
fun tiles(width: Int, height: Int): List<Pair<Int, Int>> {
    if (height <= width * 3 / 2) return listOf(0 to height)
    val tops = (0 until height - width step maxOf(1, width * 3 / 4)).toList() + (height - width)
    return tops.map { it to width }
}

fun detectLanguage(text: String): String {
    val hangul = text.count { it in '\uac00'..'\ud7a3' }
    val kana = text.count { it in '\u3041'..'\u30fa' }
    val han = text.count { it in '\u4e00'..'\u9fff' }
    return when {
        hangul >= 2 && hangul > kana && hangul * 2 > han -> "ko"
        kana >= 2 -> "ja"
        han >= 2 -> "zh"
        else -> "en"
    }
}

fun <T> readingOrder(items: List<T>, rightToLeft: Boolean, band: Int, box: (T) -> TextBox): List<T> =
    items.sortedWith(compareBy<T> { box(it).y1 / maxOf(1, band) }
        .thenBy { if (rightToLeft) -box(it).x2 else box(it).x1 })

/** Groups consecutive items so one request carries at most [max] lines; a bigger item goes alone. */
fun <T> batches(items: List<T>, max: Int, size: (T) -> Int): List<List<T>> {
    val result = mutableListOf<MutableList<T>>()
    var total = 0
    for (item in items) {
        if (result.isEmpty() || total + size(item) > max) {
            result += mutableListOf<T>()
            total = 0
        }
        result.last() += item
        total += size(item)
    }
    return result
}

/** Size of the original lettering in pixels (75th percentile of ink runs), or 0 if unclear. */
fun glyphSize(pixels: IntArray, width: Int, height: Int): Int {
    if (width < 3 || height < 3) return 0
    fun lum(p: Int) = (((p shr 16) and 255) * 299 + ((p shr 8) and 255) * 587 + (p and 255) * 114) / 1000
    val edge = pixels.indices
        .filter { it < width || it >= pixels.size - width || it % width == 0 || it % width == width - 1 }
        .map { lum(pixels[it]) }.sorted()
    val background = edge[edge.size / 2]
    fun typical(outer: Int, inner: Int, at: (Int, Int) -> Int): Int {
        val runs = mutableListOf<Int>()
        var run = 0
        for (i in 0..outer) {
            if (i < outer && (0 until inner).any { kotlin.math.abs(lum(at(i, it)) - background) > 80 }) run++
            else {
                if (run >= 5) runs += run
                run = 0
            }
        }
        runs.sort()
        return if (runs.isEmpty()) 0 else runs[runs.size * 3 / 4]
    }
    // Horizontal text shows its size in the rows, vertical text in the columns: take the smaller.
    val rows = typical(height, width) { y, x -> pixels[y * width + x] }
    val columns = typical(width, height) { x, y -> pixels[y * width + x] }
    return listOf(rows, columns).filter { it > 0 }.minOrNull() ?: 0
}
