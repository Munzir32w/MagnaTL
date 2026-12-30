package com.mangatranslator.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.*
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.Closeable
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.security.MessageDigest

private const val MODEL_URL =
    "https://github.com/zyddnys/manga-image-translator/releases/download/beta-0.3/comictextdetector.pt.onnx"
private const val MODEL_SHA = "1a86ace74961413cbd650002e7bb4dcec4980ffa21b2f19b86933372071d718f"
private const val MODEL_BYTES = 94669756L
private const val SIDE = 1024

// shortcut: an interrupted download restarts from zero; add HTTP Range resume if that hurts.
fun downloadModel(target: File, progress: (Long) -> Unit, checkCancel: () -> Unit) {
    target.parentFile?.mkdirs()
    val part = File(target.path + ".part")
    val connection = URL(MODEL_URL).openConnection() as HttpURLConnection
    connection.connectTimeout = 15_000
    connection.readTimeout = 30_000
    try {
        check(connection.responseCode == 200) { "Unduhan gagal: HTTP ${connection.responseCode}" }
        val digest = MessageDigest.getInstance("SHA-256")
        connection.inputStream.use { input ->
            part.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    checkCancel()
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    total += n
                    progress(total * 100 / MODEL_BYTES)
                }
            }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == MODEL_SHA) { "File model rusak, coba lagi" }
        check(part.renameTo(target)) { "Gagal menyimpan model" }
    } finally {
        part.delete()
        connection.disconnect()
    }
}

class Scanner(model: File, var lang: String) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = env.createSession(model.path, OrtSession.SessionOptions())
    private val recognizers = mutableMapOf<String, TextRecognizer>()

    fun scan(path: String, checkCancel: () -> Unit): List<Pair<TextBox, String>> {
        @Suppress("DEPRECATION")
        val decoder = checkNotNull(BitmapRegionDecoder.newInstance(path, false)) { "Gambar tidak terbaca" }
        val found = mutableListOf<Pair<TextBox, String>>()
        try {
            val options = BitmapFactory.Options().apply {
                inSampleSize = 1
                while (decoder.width / inSampleSize > 2048) inSampleSize *= 2
            }
            val s = options.inSampleSize
            for ((top, height) in tiles(decoder.width, decoder.height)) {
                checkCancel()
                val tile = decoder.decodeRegion(Rect(0, top, decoder.width, top + height), options) ?: continue
                val boxes = detect(tile)
                if (lang == "auto" && boxes.isNotEmpty()) {
                    lang = detectLanguage(boxes.sortedByDescending { it.area }.take(3).joinToString(" ") { box ->
                        listOf("ja", "zh", "ko", "en").joinToString(" ") { read(tile, box, it) }
                    })
                }
                for (box in boxes) {
                    checkCancel()
                    val text = read(tile, box, lang).trim()
                    if (text.isNotEmpty()) {
                        found += TextBox(box.x1 * s, box.y1 * s + top, box.x2 * s, box.y2 * s + top) to text
                    }
                }
                tile.recycle()
            }
            val unique = suppress(found.sortedByDescending { it.first.area }) { it.first }
            return readingOrder(unique, lang == "ja", decoder.width / 4) { it.first }
        } finally {
            decoder.recycle()
        }
    }

    private fun detect(tile: Bitmap): List<TextBox> {
        val scale = SIDE.toFloat() / maxOf(tile.width, tile.height)
        val input = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        Canvas(input).drawBitmap(tile, null, RectF(0f, 0f, tile.width * scale, tile.height * scale), Paint(Paint.FILTER_BITMAP_FLAG))
        val pixels = IntArray(SIDE * SIDE)
        input.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        input.recycle()
        val data = FloatArray(3 * pixels.size)
        pixels.forEachIndexed { i, p ->
            data[i] = Color.red(p) / 255f
            data[pixels.size + i] = Color.green(p) / 255f
            data[2 * pixels.size + i] = Color.blue(p) / 255f
        }
        val shape = longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong())
        @Suppress("UNCHECKED_CAST")
        val rows = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { tensor ->
            session.run(mapOf("images" to tensor), setOf("blk")).use { (it[0].value as Array<Array<FloatArray>>)[0] }
        }
        val hits = rows.mapNotNull { r ->
            val score = r[4] * maxOf(r[5], r[6])
            if (score < 0.4f) null else score to TextBox(
                ((r[0] - r[2] / 2) / scale).toInt().coerceIn(0, tile.width),
                ((r[1] - r[3] / 2) / scale).toInt().coerceIn(0, tile.height),
                ((r[0] + r[2] / 2) / scale).toInt().coerceIn(0, tile.width),
                ((r[1] + r[3] / 2) / scale).toInt().coerceIn(0, tile.height),
            )
        }
        return suppress(hits.sortedByDescending { it.first }) { it.second }.map { it.second }.filter { it.area > 0 }
    }

    private fun read(tile: Bitmap, box: TextBox, language: String): String {
        val crop = Bitmap.createBitmap(tile, box.x1, box.y1, box.x2 - box.x1, box.y2 - box.y1)
        val zoom = maxOf(1f, 64f / minOf(crop.width, crop.height))
        val image = Bitmap.createScaledBitmap(crop, (crop.width * zoom).toInt(), (crop.height * zoom).toInt(), true)
        val recognizer = recognizers.getOrPut(language) {
            TextRecognition.getClient(when (language) {
                "ja" -> JapaneseTextRecognizerOptions.Builder().build()
                "zh" -> ChineseTextRecognizerOptions.Builder().build()
                "ko" -> KoreanTextRecognizerOptions.Builder().build()
                else -> TextRecognizerOptions.DEFAULT_OPTIONS
            })
        }
        return Tasks.await(recognizer.process(InputImage.fromBitmap(image, 0))).text
    }

    override fun close() {
        recognizers.values.forEach { it.close() }
        session.close()
    }
}
