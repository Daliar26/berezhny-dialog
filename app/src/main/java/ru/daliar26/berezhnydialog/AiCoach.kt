package ru.daliar26.berezhnydialog

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Не хранит API-ключ открытым текстом: Android Keystore + AES/GCM. */
internal object AiKeyStore {
    private const val ALIAS = "berezhny_dialog_ai_key"
    private fun key(): SecretKey {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return gen.generateKey()
    }

    fun save(prefs: SharedPreferences, value: String) {
        val clean = value.trim()
        if (clean.isBlank()) {
            prefs.edit().remove("ai_key_iv").remove("ai_key_cipher").apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString("ai_key_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("ai_key_cipher", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .apply()
    }

    fun load(prefs: SharedPreferences): String = try {
        val iv = Base64.decode(prefs.getString("ai_key_iv", null), Base64.NO_WRAP)
        val data = Base64.decode(prefs.getString("ai_key_cipher", null), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(data), Charsets.UTF_8)
    } catch (_: Exception) { "" }
}

internal object AiCoach {
    fun analyze(apiKey: String, messages: List<Pair<String, String>>): String {
        require(apiKey.startsWith("sk-") && apiKey.length > 20) {
            "Сначала сохраните действующий API-ключ ИИ в настройках."
        }
        require(messages.isNotEmpty()) { "В диалоге пока нет сообщений." }
        val transcript = messages.takeLast(80).joinToString("\n") { (author, text) ->
            author.take(40) + ": " + text.take(5000)
        }.take(24000)
        val system = """
Ты — бережный помощник по коммуникации. Отвечай по-русски, кратко и уважительно.
Не ставь диагнозов, не определяй виноватого, не делай выводов о личности и намерениях.
Не принимай сторону участника. Отделяй наблюдаемые факты от предположений.
Укажи: 1) что каждый, возможно, пытается донести; 2) где возникло недопонимание;
3) какие потребности прямо выражены или требуют уточнения; 4) предложи 2-3 нейтральные фразы
для продолжения разговора. Если контекста мало — прямо скажи об этом.
""".trimIndent()
        val payload = JSONObject()
            .put("model", "gpt-4o-mini")
            .put("temperature", 0.3)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", "Проанализируй этот диалог:\n\n$transcript")))
        val connection = (URL("https://api.openai.com/v1/chat/completions").openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.readTimeout = 45000
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer $apiKey")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = JSONObject(raw.ifBlank { "{}" })
            if (status !in 200..299) {
                val detail = json.optJSONObject("error")?.optString("message").orEmpty()
                throw IllegalStateException(detail.ifBlank { "Сервис ИИ вернул ошибку ($status)." })
            }
            return json.getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content").trim()
        } finally {
            connection.disconnect()
        }
    }
}
