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
    /** Minimum text size is page width divided by this. */
    var textDivisor: Int
        get() = prefs.getInt("textDivisor", 34)
        set(value) = prefs.edit().putInt("textDivisor", value).apply()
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
    var divisor by remember { mutableIntStateOf(settings.textDivisor) }
    val files = LocalContext.current.filesDir
    // Rendered pages are rebuilt from the cached translation, without new API requests.
    fun discardRendered() = files.walk().filter { it.name.endsWith(".translated.jpg") }.forEach { it.delete() }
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
        TextButton({
            divisor = when (divisor) { 45 -> 34; 34 -> 26; else -> 45 }
            settings.textDivisor = divisor
            discardRendered()
        }) { Text("Teks minimum: ${when (divisor) { 45 -> "Kecil"; 34 -> "Sedang"; else -> "Besar" }}") }
        if (provider != "gtx") {
            OutlinedTextField(key, { key = it; saved = "" }, Modifier.fillMaxWidth(), label = { Text("API key ${providers[provider]}") },
                singleLine = true, visualTransformation = PasswordVisualTransformation())
            OutlinedTextField(model, { model = it; saved = "" }, Modifier.fillMaxWidth(), label = { Text("Model ID") }, singleLine = true)
            Button({ settings.apiKey = key.trim(); settings.model = model.trim(); saved = "Tersimpan" }) { Text("Simpan") }
            Text(saved)
        } else Text("Endpoint GTX tidak resmi. Bisa dibatasi atau berubah sewaktu-waktu.")
        Text("Rust core: ${if (coreOk) "aktif" else "gagal dimuat"}")
    }
}
