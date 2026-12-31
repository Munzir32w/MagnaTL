package com.mangatranslator.app

import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File

fun translatedFile(page: Page) = File(page.path + ".translated.jpg")

/** Removes the original text and writes the translation into a new image next to the page. */
fun renderPage(page: Page, blocks: List<TextBlock>, font: String, minDivisor: Int) {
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
        var dark = false
        if (NativeCore.cleanRegion(pixels, region.width(), region.height())) {
            bitmap.setPixels(pixels, 0, region.width(), region.left, region.top, region.width(), region.height())
            dark = Color.red(pixels[0]) + Color.green(pixels[0]) + Color.blue(pixels[0]) < 384
        } else {
            // Background too busy to reconstruct: cover it with a plain panel.
            canvas.drawRoundRect(RectF(region), 8f, 8f, Paint().apply { color = Color.WHITE })
        }
        val bubble = scaled(block.bx1, block.by1, block.bx2, block.by2)
        bubble.inset(bubble.width() * 3 / 20, bubble.height() * 3 / 20)
        val area = if (bubble.width().toLong() * bubble.height() > box.width().toLong() * box.height()) bubble else box
        Triple(block.translation, area, dark)
    }
    for ((text, area, dark) in jobs) drawText(canvas, text, area, font, dark, bitmap.width.toFloat() / minDivisor, bitmap.width / 18f)

    val target = translatedFile(page)
    val part = File(target.path + ".part")
    part.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) { "Gagal menyimpan halaman" } }
    bitmap.recycle()
    check(part.renameTo(target)) { "Gagal menyimpan halaman" }
}

private fun drawText(
    canvas: Canvas, text: String, original: Rect, font: String, dark: Boolean, minSize: Float, maxSize: Float,
) {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(font, Typeface.BOLD) }
    val area = Rect(original)
    val words = text.split(Regex("\\s+"))
    fun layout(size: Float): StaticLayout {
        paint.textSize = size
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, maxOf(1, area.width()))
            .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
    }
    fun fits(size: Float) = layout(size).height <= area.height() && words.all { paint.measureText(it) <= area.width() }
    // Narrow boxes (vertical source text) cannot hold words at a readable size: widen around the centre.
    while (!fits(minSize) && area.width() < canvas.width / 2) {
        area.inset(-maxOf(1, area.width() / 10), 0)
    }
    area.offset(maxOf(0, -area.left) - maxOf(0, area.right - canvas.width), 0)
    // Largest size where the text fits, never below the minimum.
    var low = minSize
    var high = maxOf(minSize, minOf(maxSize, area.height().toFloat()))
    repeat(8) {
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
