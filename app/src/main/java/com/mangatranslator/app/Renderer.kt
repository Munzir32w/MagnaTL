package com.mangatranslator.app

import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File

fun translatedFile(page: Page) = File(page.path + ".v3.jpg")

/** Sizes are percent of the page width; scale is relative to the original lettering. */
data class TextStyle(
    val font: String, val scale: Float, val minSize: Float, val maxSize: Float, val lineSpacing: Float, val letterSpacing: Float,
)

private class DrawJob(val text: String, val area: Rect, val maxWidth: Int, val dark: Boolean, val size: Float)

/** Removes the original text and writes the translation into a new image next to the page. */
fun renderPage(page: Page, blocks: List<TextBlock>, style: TextStyle) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(page.path, bounds)
    var sample = 1
    while (bounds.outWidth.toLong() * bounds.outHeight / (sample * sample) > 16_000_000) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample; inMutable = true }
    var bitmap = checkNotNull(BitmapFactory.decodeFile(page.path, options)) { "Gambar tidak terbaca" }
    if (bitmap.config != Bitmap.Config.ARGB_8888 || !bitmap.isMutable) {
        bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, true)
    }
    val k = bitmap.width.toFloat() / bounds.outWidth
    fun scaled(x1: Int, y1: Int, x2: Int, y2: Int) = Rect((x1 * k).toInt(), (y1 * k).toInt(), (x2 * k).toInt(), (y2 * k).toInt())
    val canvas = Canvas(bitmap)

    // Clean every region before drawing, so one cleanup never erases another block's new text.
    val jobs = blocks.filter { it.translation.isNotBlank() }.mapNotNull { block ->
        val box = scaled(block.x1, block.y1, block.x2, block.y2)
        val region = Rect(box).apply { inset(-4, -4) }
        if (!region.intersect(0, 0, bitmap.width, bitmap.height) || region.width() < 3 || region.height() < 3) return@mapNotNull null
        val pixels = IntArray(region.width() * region.height())
        bitmap.getPixels(pixels, 0, region.width(), region.left, region.top, region.width(), region.height())
        // Measure the lettering before it is erased. Latin capitals are about 0.72 of the font size.
        val factor = if (block.text.any { it.code >= 0x3000 }) 1f else 1.38f
        val glyph = glyphSize(pixels, region.width(), region.height())
        var dark = false
        if (NativeCore.cleanRegion(pixels, region.width(), region.height())) {
            bitmap.setPixels(pixels, 0, region.width(), region.left, region.top, region.width(), region.height())
            dark = Color.red(pixels[0]) + Color.green(pixels[0]) + Color.blue(pixels[0]) < 384
        } else {
            // Background too busy to reconstruct: cover it with a plain panel.
            canvas.drawRoundRect(RectF(region), 8f, 8f, Paint().apply { color = Color.WHITE })
        }
        val shared = blocks.count { it.bx1 == block.bx1 && it.by1 == block.by1 && it.bx2 == block.bx2 && it.by2 == block.by2 } > 1
        val bubble = if (shared) Rect() else scaled(block.bx1, block.by1, block.bx2, block.by2)
        // Centred where the original text was; the bubble only gives extra room for longer sentences.
        val halfWidth = maxOf(box.width() * 6 / 5, bubble.width() * 3 / 4) / 2
        val halfHeight = maxOf(box.height() * 6 / 5, bubble.height() * 3 / 4) / 2
        val area = Rect(box.centerX() - halfWidth, box.centerY() - halfHeight, box.centerX() + halfWidth, box.centerY() + halfHeight)
        val minimum = bitmap.width * style.minSize / 100
        val original = if (glyph > 0) glyph * factor else bitmap.width * 0.018f
        val size = (original * style.scale).coerceIn(minimum, maxOf(minimum, bitmap.width * style.maxSize / 100))
        // Widening stays within the bubble, or close to the original box when there is none.
        val maxWidth = maxOf(area.width(), if (bubble.isEmpty) box.width() * 3 / 2 else bubble.width() * 4 / 5)
        DrawJob(block.translation, area, maxWidth, dark, size)
    }
    for (job in jobs) drawText(canvas, job, style, bitmap.width * style.minSize / 100)

    val target = translatedFile(page)
    val part = File(target.path + ".part")
    part.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) { "Gagal menyimpan halaman" } }
    bitmap.recycle()
    check(part.renameTo(target)) { "Gagal menyimpan halaman" }
}

private fun drawText(canvas: Canvas, job: DrawJob, style: TextStyle, minSize: Float) {
    val text = job.text
    val dark = job.dark
    val size = job.size
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(style.font, Typeface.BOLD)
        letterSpacing = style.letterSpacing
    }
    val area = Rect(job.area)
    val words = text.split(Regex("\\s+"))
    fun layout(size: Float): StaticLayout {
        paint.textSize = size
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, maxOf(1, area.width()))
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, style.lineSpacing)
            .setIncludePad(false)
            .build()
    }
    fun fits(size: Float) = layout(size).height <= area.height() && words.all { paint.measureText(it) <= area.width() }
    while (!fits(size) && area.width() < job.maxWidth) {
        area.inset(-maxOf(1, area.width() / 20), 0)
    }
    area.offset(maxOf(0, -area.left) - maxOf(0, area.right - canvas.width), 0)
    // Keep the original size; shrink only when the sentence does not fit, never below the minimum.
    var low = minSize
    var high = size
    if (fits(size)) low = size else repeat(8) {
        val mid = (low + high) / 2
        if (fits(mid)) low = mid else high = mid
    }
    val result = layout(low)
    canvas.save()
    val top = (area.exactCenterY() - result.height / 2f).coerceIn(0f, maxOf(0f, (canvas.height - result.height).toFloat()))
    canvas.translate(area.left.toFloat(), top)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = low / 6
    paint.color = if (dark) Color.BLACK else Color.WHITE
    result.draw(canvas)
    paint.style = Paint.Style.FILL
    paint.color = if (dark) Color.WHITE else Color.BLACK
    result.draw(canvas)
    canvas.restore()
}
