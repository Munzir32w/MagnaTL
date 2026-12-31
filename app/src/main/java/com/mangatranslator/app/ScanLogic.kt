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
