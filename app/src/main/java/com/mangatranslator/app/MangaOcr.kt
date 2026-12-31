package com.mangatranslator.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import android.graphics.Color
import org.json.JSONArray
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

private const val TINY = "https://huggingface.co/tinylens/tiny-manga-ocr-base/resolve/94ce52f117a0d0426005cc66dc32c15b3e45070a/onnx/"
private const val LARGE = "https://huggingface.co/yifever/manga-ocr/resolve/b541bb94703ffc760c8590dece985fd1c0aeb750/onnx/"

/** Local file name to download URL for each Japanese OCR model. */
fun mangaOcrFiles(tiny: Boolean): List<Pair<String, String>> = if (tiny) listOf(
    "encoder.onnx" to TINY + "encoder_quantized.onnx",
    "decoder.onnx" to TINY + "decoder_quantized.onnx",
    "vocab.json" to TINY + "vocab.json",
) else listOf(
    "encoder.onnx" to LARGE + "encoder_model_quantized.onnx",
    "decoder.onnx" to LARGE + "decoder_model_quantized.onnx",
    "vocab.txt" to "https://huggingface.co/kha-white/manga-ocr-base/resolve/main/vocab.txt",
)

/** Japanese OCR for vertical and horizontal text, greedy decoding. */
class MangaOcr(private val env: OrtEnvironment, dir: File, private val tiny: Boolean) : Closeable {
    private val encoder = env.createSession(File(dir, "encoder.onnx").path, sessionOptions())
    private val decoder = env.createSession(File(dir, "decoder.onnx").path, sessionOptions())
    private val vocab: List<String> = if (tiny) {
        val array = JSONArray(File(dir, "vocab.json").readText())
        List(array.length()) { array.getString(it) }
    } else File(dir, "vocab.txt").readLines()

    fun read(crop: Bitmap, checkCancel: () -> Unit): String {
        // Halve large crops first: one big bilinear downscale loses thin strokes.
        var source = crop
        while (source.width >= 448 || source.height >= 448) {
            source = Bitmap.createScaledBitmap(source, maxOf(224, source.width / 2), maxOf(224, source.height / 2), true)
        }
        val pixels = IntArray(224 * 224)
        Bitmap.createScaledBitmap(source, 224, 224, true).getPixels(pixels, 0, 224, 0, 0, 224, 224)
        val data = FloatArray(3 * pixels.size)
        pixels.forEachIndexed { i, p ->
            val v = (0.299f * Color.red(p) + 0.587f * Color.green(p) + 0.114f * Color.blue(p)) / 127.5f - 1f
            for (channel in 0..2) data[channel * pixels.size + i] = v
        }
        val ids = mutableListOf(2L) // start token
        val memoryName = if (tiny) "memory" else "encoder_hidden_states"
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, 224, 224)).use { image ->
            encoder.run(mapOf("pixel_values" to image)).use { encoded ->
                val memory = encoded[0] as OnnxTensor
                while (ids.size < if (tiny) 63 else 128) {
                    checkCancel()
                    val shape = longArrayOf(1, ids.size.toLong())
                    val next = OnnxTensor.createTensor(env, LongBuffer.wrap(ids.toLongArray()), shape).use { input ->
                        decoder.run(mapOf("input_ids" to input, memoryName to memory)).use { out ->
                            val tensor = out[0] as OnnxTensor
                            val size = (tensor.info as TensorInfo).shape.last().toInt()
                            val logits = tensor.floatBuffer
                            // The scores for the next token are the last row, whatever the output rank.
                            val start = logits.limit() - size
                            (0 until size).maxBy { logits.get(start + it) }
                        }
                    }
                    if (next == 3) break // end token
                    ids += next.toLong()
                }
            }
        }
        val firstReal = if (tiny) 15 else 5
        return ids.drop(1).filter { it >= firstReal }.joinToString("") { vocab[it.toInt()].removePrefix("##") }
    }

    override fun close() {
        encoder.close()
        decoder.close()
    }
}
