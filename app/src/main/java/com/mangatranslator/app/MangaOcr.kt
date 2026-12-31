package com.mangatranslator.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Color
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** manga-ocr (vertical and horizontal Japanese), greedy decoding. */
class MangaOcr(private val env: OrtEnvironment, dir: File) : Closeable {
    private val encoder = env.createSession(File(dir, "encoder.onnx").path, OrtSession.SessionOptions())
    private val decoder = env.createSession(File(dir, "decoder.onnx").path, OrtSession.SessionOptions())
    private val vocab = File(dir, "vocab.txt").readLines()

    fun read(crop: Bitmap, checkCancel: () -> Unit): String {
        val pixels = IntArray(224 * 224)
        Bitmap.createScaledBitmap(crop, 224, 224, true).getPixels(pixels, 0, 224, 0, 0, 224, 224)
        val data = FloatArray(3 * pixels.size)
        pixels.forEachIndexed { i, p ->
            val v = (0.299f * Color.red(p) + 0.587f * Color.green(p) + 0.114f * Color.blue(p)) / 127.5f - 1f
            for (channel in 0..2) data[channel * pixels.size + i] = v
        }
        val ids = mutableListOf(2L) // [CLS]
        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, 224, 224)).use { image ->
            encoder.run(mapOf("pixel_values" to image)).use { encoded ->
                val hidden = encoded[0] as OnnxTensor
                while (ids.size < 128) {
                    checkCancel()
                    val shape = longArrayOf(1, ids.size.toLong())
                    val next = OnnxTensor.createTensor(env, LongBuffer.wrap(ids.toLongArray()), shape).use { input ->
                        decoder.run(mapOf("input_ids" to input, "encoder_hidden_states" to hidden)).use { out ->
                            val logits = (out[0] as OnnxTensor).floatBuffer
                            val size = logits.limit() / ids.size
                            val start = (ids.size - 1) * size
                            (0 until size).maxBy { logits.get(start + it) }
                        }
                    }
                    if (next == 3) break // [SEP]
                    ids += next.toLong()
                }
            }
        }
        return ids.drop(1).filter { it >= 5 }.joinToString("") { vocab[it.toInt()].removePrefix("##") }
    }

    override fun close() {
        encoder.close()
        decoder.close()
    }
}
