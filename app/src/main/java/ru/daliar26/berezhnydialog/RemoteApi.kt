package ru.daliar26.berezhnydialog

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

internal data class RemoteSession(
    val baseUrl: String,
    val roomId: String,
    val memberId: String,
    val displayName: String,
    val token: String,
    val role: String,
    val inviteCode: String = ""
)

internal data class RemoteMessage(
    val id: String,
    val memberId: String,
    val author: String,
    val body: String,
    val createdAt: Long
)

internal object RemoteApi {
    private fun normalize(value: String): String {
        val base = value.trim().trimEnd('/')
        val secure = base.startsWith("https://", ignoreCase = true)
        val localHttp = base.startsWith("http://", ignoreCase = true) && try {
            val host = URL(base).host
            val address = java.net.InetAddress.getByName(host)
            address.isLoopbackAddress || address.isSiteLocalAddress || host == "localhost"
        } catch (_: Exception) { false }
        require(secure || localHttp) {
            "Для локальной комнаты укажите адрес телефона-хозяина в Wi-Fi, например http://192.168.1.20:8765"
        }
        require(base.length <= 240) { "Слишком длинный адрес сервера." }
        return base
    }

    private fun request(
        baseUrl: String,
        path: String,
        method: String = "GET",
        token: String? = null,
        body: JSONObject? = null
    ): JSONObject {
        val url = URL(normalize(baseUrl) + path)
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10000
            readTimeout = 12000
            setRequestProperty("Accept", "application/json")
            if (!token.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) {
                connection.outputStream.use {
                    it.write(body.toString().toByteArray(StandardCharsets.UTF_8))
                }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = if (response.isBlank()) JSONObject() else JSONObject(response)
            if (status !in 200..299) {
                throw IllegalStateException(json.optString("error").ifBlank { "Ошибка сервера ($status)." })
            }
            return json
        } finally {
            connection.disconnect()
        }
    }

    fun createRoom(baseUrl: String, displayName: String): RemoteSession {
        val result = request(baseUrl, "/api/rooms", "POST",
            body = JSONObject().put("display_name", displayName))
        return RemoteSession(normalize(baseUrl), result.getString("room_id"),
            result.getString("member_id"), result.getString("display_name"),
            result.getString("token"), result.optString("role", "host"),
            result.getString("invite_code"))
    }

    fun joinRoom(baseUrl: String, inviteCode: String, displayName: String): RemoteSession {
        val result = request(baseUrl, "/api/rooms/join", "POST",
            body = JSONObject().put("invite_code", inviteCode.trim().uppercase())
                .put("display_name", displayName))
        return RemoteSession(normalize(baseUrl), result.getString("room_id"),
            result.getString("member_id"), result.getString("display_name"),
            result.getString("token"), result.optString("role", "guest"))
    }

    fun loadMessages(session: RemoteSession): List<RemoteMessage> {
        val result = request(session.baseUrl, "/api/rooms/" + session.roomId + "/messages",
            token = session.token)
        val array = result.optJSONArray("messages") ?: JSONArray()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            RemoteMessage(item.optString("id"), item.optString("member_id"),
                item.optString("author"), item.optString("body"),
                parseTime(item.optString("created_at")))
        }
    }

    fun sendMessage(session: RemoteSession, body: String): RemoteMessage {
        val result = request(session.baseUrl, "/api/rooms/" + session.roomId + "/messages",
            "POST", session.token, JSONObject().put("body", body)).getJSONObject("message")
        return RemoteMessage(result.getString("id"), result.getString("member_id"),
            result.getString("author"), result.getString("body"),
            parseTime(result.optString("created_at")))
    }

    fun editMessage(session: RemoteSession, messageId: String, body: String) {
        request(session.baseUrl, "/api/messages/" + messageId + "/edit", "POST", session.token,
            JSONObject().put("body", body))
    }

    fun deleteMessage(session: RemoteSession, messageId: String) {
        request(session.baseUrl, "/api/messages/" + messageId, "DELETE", session.token)
    }

    private fun parseTime(value: String): Long = try {
        java.time.Instant.parse(value).toEpochMilli()
    } catch (_: Exception) {
        System.currentTimeMillis()
    }
}


internal object RemoteSessionStore {
    private const val ALIAS = "berezhny_dialog_room_token"

    private fun secretKey(): javax.crypto.SecretKey {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(ALIAS, null) as? javax.crypto.SecretKey
        if (existing != null) return existing
        val generator = javax.crypto.KeyGenerator.getInstance(
            android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        )
        val spec = android.security.keystore.KeyGenParameterSpec.Builder(
            ALIAS,
            android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                android.security.keystore.KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build()
        generator.init(spec)
        return generator.generateKey()
    }

    fun save(prefs: android.content.SharedPreferences, session: RemoteSession) {
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(session.token.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString("remote_url", session.baseUrl)
            .putString("remote_room", session.roomId)
            .putString("remote_member", session.memberId)
            .putString("remote_name", session.displayName)
            .putString("remote_role", session.role)
            .putString("remote_invite", session.inviteCode)
            .putString("remote_iv", android.util.Base64.encodeToString(cipher.iv, android.util.Base64.NO_WRAP))
            .putString("remote_cipher", android.util.Base64.encodeToString(encrypted, android.util.Base64.NO_WRAP))
            .apply()
    }

    fun load(prefs: android.content.SharedPreferences): RemoteSession? {
        return try {
            val url = prefs.getString("remote_url", null) ?: return null
            val room = prefs.getString("remote_room", null) ?: return null
            val member = prefs.getString("remote_member", null) ?: return null
            val iv = android.util.Base64.decode(prefs.getString("remote_iv", null), android.util.Base64.NO_WRAP)
            val data = android.util.Base64.decode(prefs.getString("remote_cipher", null), android.util.Base64.NO_WRAP)
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secretKey(),
                javax.crypto.spec.GCMParameterSpec(128, iv))
            val token = String(cipher.doFinal(data), Charsets.UTF_8)
            RemoteSession(url, room, member, prefs.getString("remote_name", "") ?: "",
                token, prefs.getString("remote_role", "guest") ?: "guest",
                prefs.getString("remote_invite", "") ?: "")
        } catch (_: Exception) {
            null
        }
    }

    fun clear(prefs: android.content.SharedPreferences) {
        prefs.edit().remove("remote_url").remove("remote_room").remove("remote_member")
            .remove("remote_name").remove("remote_role").remove("remote_invite")
            .remove("remote_iv").remove("remote_cipher").apply()
    }
}
