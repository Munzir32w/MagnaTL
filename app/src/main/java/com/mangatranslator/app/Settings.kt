package com.mangatranslator.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.security.KeyStore
import kotlin.reflect.KProperty
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var provider: String
        get() = prefs.getString("provider", "gemini")!!
        set(value) = prefs.edit().putString("provider", value).apply()
    // Gemini keeps the original names so an already saved key stays.
    private val suffix get() = if (provider == "gemini") "" else "_$provider"
    private val defaultModel get() = when (provider) {
        "groq" -> "openai/gpt-oss-120b"
        "openrouter" -> "openrouter/free"
        else -> "gemini-3.5-flash-lite"
    }
    var target: String
        get() = prefs.getString("target", "id")!!
        set(value) = prefs.edit().putString("target", value).apply()
    var font: String
        get() = prefs.getString("font", "casual")!!
        set(value) = prefs.edit().putString("font", value).apply()
    var fastJapanese: Boolean
        get() = prefs.getBoolean("fastJa", true)
        set(value) = prefs.edit().putBoolean("fastJa", value).apply()
    var autoTranslate: Boolean
        get() = prefs.getBoolean("auto", true)
        set(value) = prefs.edit().putBoolean("auto", value).apply()
    var textScale by FloatPref("textScale", 1f)
    var minSize by FloatPref("minSize", 1.2f)
    var maxSize by FloatPref("maxSize", 2.2f)
    var lineSpacing by FloatPref("lineSpacing", 0.9f)
    var letterSpacing by FloatPref("letterSpacing", 0f)
    val textStyle get() = TextStyle(font, textScale, minSize, maxOf(minSize, maxSize), lineSpacing, letterSpacing)

    private inner class FloatPref(private val name: String, private val default: Float) {
        operator fun getValue(owner: Any?, property: KProperty<*>) = prefs.getFloat(name, default)
        operator fun setValue(owner: Any?, property: KProperty<*>, value: Float) = prefs.edit().putFloat(name, value).apply()
    }

    fun resetText() = prefs.edit().apply {
        listOf("textScale", "minSize", "maxSize", "lineSpacing", "letterSpacing").forEach { remove(it) }
    }.apply()

    var model: String
        get() = prefs.getString("model$suffix", defaultModel)!!
        set(value) = prefs.edit().putString("model$suffix", value).apply()

    /** Encrypted with an AES key that never leaves the Android Keystore. */
    var apiKey: String
        get() = runCatching {
            val data = Base64.decode(prefs.getString("apiKey$suffix", null)!!, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, data, 0, 12))
            String(cipher.doFinal(data, 12, data.size - 12))
        }.getOrDefault("")
        set(value) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secret())
            val data = cipher.iv + cipher.doFinal(value.toByteArray())
            prefs.edit().putString("apiKey$suffix", Base64.encodeToString(data, Base64.NO_WRAP)).apply()
        }

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("api", null) as SecretKey?)?.let { return it }
        val spec = KeyGenParameterSpec.Builder("api", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }
}

@Composable
fun SettingsScreen(settings: Settings, coreOk: Boolean) {
    var provider by remember { mutableStateOf(settings.provider) }
    var target by remember { mutableStateOf(settings.target) }
    var model by remember { mutableStateOf(settings.model) }
    var key by remember { mutableStateOf(settings.apiKey) }
    var saved by remember { mutableStateOf("") }
    var resets by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val files = context.filesDir
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    // Rendered pages are rebuilt from the cached translation, without new API requests.
    fun discardRendered() = files.walk().filter { it.name.endsWith(".v3.jpg") }.forEach { it.delete() }
    var fast by remember { mutableStateOf(settings.fastJapanese) }
    var font by remember { mutableStateOf(settings.font) }
    val fonts = listOf("casual", "sans-serif-condensed", "sans-serif")
    val names = listOf("Komik", "Ramping", "Biasa")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(8.dp)) {
        val providers = mapOf("gemini" to "Gemini", "groq" to "Groq", "openrouter" to "OpenRouter", "gtx" to "Google GTX")
        TextButton({
            val ids = providers.keys.toList()
            provider = ids[(ids.indexOf(provider) + 1) % ids.size]
            settings.provider = provider
            key = settings.apiKey
            model = settings.model
            saved = ""
        }) { Text("Provider: ${providers[provider]}") }
        TextButton({ target = if (target == "id") "en" else "id"; settings.target = target }) { Text("Bahasa tujuan: $target") }
        TextButton({ font = fonts[(fonts.indexOf(font) + 1) % fonts.size]; settings.font = font; discardRendered() }) {
            Text("Font: ${names[maxOf(0, fonts.indexOf(font))]}")
        }
        TextButton({ fast = !fast; settings.fastJapanese = fast }) {
            Text("OCR Jepang: ${if (fast) "Cepat (33 MB)" else "manga-ocr (112 MB)"}")
        }
        androidx.compose.runtime.key(resets) {
            Adjust("Ukuran teks", settings.textScale, 0.6f..1.4f, { "${(it * 100).toInt()}%" }) { settings.textScale = it; discardRendered() }
            Adjust("Ukuran minimum", settings.minSize, 0.6f..2.5f, { "%.1f".format(it) }) { settings.minSize = it; discardRendered() }
            Adjust("Ukuran maksimum", settings.maxSize, 1.2f..5f, { "%.1f".format(it) }) { settings.maxSize = it; discardRendered() }
            Adjust("Jarak baris", settings.lineSpacing, 0.7f..1.4f, { "%.2f".format(it) }) { settings.lineSpacing = it; discardRendered() }
            Adjust("Jarak huruf", settings.letterSpacing, -0.05f..0.15f, { "%.2f".format(it) }) { settings.letterSpacing = it; discardRendered() }
        }
        TextButton({ settings.resetText(); discardRendered(); resets++ }) { Text("Kembalikan pengaturan teks") }
        if (provider != "gtx") {
            OutlinedTextField(key, { key = it; saved = "" }, Modifier.fillMaxWidth(), label = { Text("API key ${providers[provider]}") },
                singleLine = true, visualTransformation = PasswordVisualTransformation())
            OutlinedTextField(model, { model = it; saved = "" }, Modifier.fillMaxWidth(), label = { Text("Model ID") }, singleLine = true)
            Button({ settings.apiKey = key.trim(); settings.model = model.trim(); saved = "Tersimpan" }) { Text("Simpan") }
            Text(saved)
        } else Text("Endpoint GTX tidak resmi. Bisa dibatasi atau berubah sewaktu-waktu.")
        Text("Versi $version")
        Text("Rust core: ${if (coreOk) "aktif" else "gagal dimuat"}")
    }
}

@Composable
private fun Adjust(label: String, initial: Float, range: ClosedFloatingPointRange<Float>, shown: (Float) -> String, save: (Float) -> Unit) {
    var value by remember { mutableFloatStateOf(initial) }
    Text("$label: ${shown(value)}")
    Slider(value, { value = it }, valueRange = range, onValueChangeFinished = { save(value) })
}
