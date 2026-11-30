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
        require(base.startsWith("https://", ignoreCase = true)) {
            "Адрес сервера должен начинаться с https://"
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
        request(session.baseUrl, "/api/messages/" + messageId, "PATCH", session.token,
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
