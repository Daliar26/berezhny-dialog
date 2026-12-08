package ru.daliar26.berezhnydialog

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** Локальный HTTP API комнаты. Доступен только в пределах локальной сети. */
internal object LocalRoomServer {
    private const val PORT = 8765
    @Volatile private var server: ServerSocket? = null
    private val workers = Executors.newCachedThreadPool()
    @Volatile private var context: Context? = null

    @Synchronized fun start(ctx: Context): String {
        if (server?.isClosed == false) return "http://${localAddress()}:$PORT"
        val socket = ServerSocket(PORT, 20, java.net.InetAddress.getByName("0.0.0.0"))
        server = socket
        context = ctx.applicationContext
        thread(name = "berezhny-local-api", isDaemon = true) {
            while (!socket.isClosed) {
                try {
                    val client = socket.accept()
                    workers.execute { handle(client) }
                } catch (_: Exception) { if (!socket.isClosed) stop() }
            }
        }
        return "http://${localAddress()}:$PORT"
    }

    @Synchronized fun stop() {
        try { server?.close() } catch (_: Exception) {}
        server = null
    }

    /** Завершает текущую комнату и отзывает приглашение и токены обоих участников. */
    @Synchronized fun resetRoom() {
        val ctx = context ?: return
        ctx.getSharedPreferences("local_room_server", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    fun isRunning() = server?.isClosed == false

    private fun localAddress(): String {
        val wlan = try { NetworkInterface.getByName("wlan0") } catch (_: Exception) { null }
        val wlanAddresses = wlan?.let { java.util.Collections.list(it.inetAddresses) }.orEmpty()
        val allInterfaces = try { java.util.Collections.list(NetworkInterface.getNetworkInterfaces()) } catch (_: Exception) { emptyList() }
        val candidates = wlanAddresses + allInterfaces.flatMap { java.util.Collections.list(it.inetAddresses) }
        return candidates.filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }?.hostAddress
            ?: throw IllegalStateException("Подключите телефон-хозяин к Wi-Fi и повторите.")
    }

    private fun prefs() = requireNotNull(context).getSharedPreferences("local_room_server", Context.MODE_PRIVATE)
    private fun hash(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun code(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..8).map { alphabet.random() }.joinToString("")
    }

    private fun handle(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 10000
            try {
                val input = s.getInputStream()
                val header = ByteArrayOutputStream()
                var matched = 0
                while (header.size() < 8192 && matched < 4) {
                    val b = input.read()
                    if (b < 0) return
                    header.write(b)
                    matched = when {
                        matched == 0 && b == 13 -> 1
                        matched == 1 && b == 10 -> 2
                        matched == 2 && b == 13 -> 3
                        matched == 3 && b == 10 -> 4
                        b == 13 -> 1
                        else -> 0
                    }
                }
                val headerText = header.toString(Charsets.ISO_8859_1.name())
                val lines = headerText.split("\r\n")
                val request = lines.firstOrNull()?.split(" ") ?: return
                if (request.size < 2) return
                val method = request[0]
                val path = request[1].substringBefore("?")
                val length = lines.drop(1).firstOrNull { it.startsWith("Content-Length:", true) }
                    ?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0
                if (length !in 0..20000) { respond(s, 413, JSONObject().put("error", "Слишком большой запрос")); return }
                val bodyBytes = ByteArray(length)
                var offset = 0
                while (offset < length) {
                    val n = input.read(bodyBytes, offset, length - offset)
                    if (n < 0) break
                    offset += n
                }
                if (offset != length) { respond(s, 400, JSONObject().put("error", "Неполный запрос")); return }
                val body = if (length == 0) JSONObject() else JSONObject(String(bodyBytes, Charsets.UTF_8))
                val token = lines.firstOrNull { it.startsWith("Authorization:", true) }
                    ?.substringAfter("Bearer ", "")?.trim().orEmpty()
                val result = route(method, path, token, body)
                respond(s, result.first, result.second)
            } catch (e: Exception) {
                try { respond(s, 400, JSONObject().put("error", e.message ?: "Ошибка локального сервера")) } catch (_: Exception) {}
            }
        }
    }

    @Synchronized private fun route(method: String, path: String, token: String, body: JSONObject): Pair<Int, JSONObject> {
        val p = prefs()
        if (method == "GET" && path == "/health") return 200 to JSONObject().put("status", "ok").put("mode", "local")
        if (method == "POST" && path == "/api/rooms") {
            val existingRoom = p.getString("room_id", null)
            val existingMembers = JSONArray(p.getString("members", "[]"))
            require(existingRoom.isNullOrBlank() || existingMembers.length() == 0) {
                "На этом телефоне уже есть активная комната. Сначала отключите её."
            }
            val name = body.optString("display_name").trim().take(40)
            require(name.isNotBlank()) { "Укажите имя участника." }
            val room = UUID.randomUUID().toString()
            val member = UUID.randomUUID().toString()
            val secret = UUID.randomUUID().toString() + UUID.randomUUID().toString()
            val invite = code()
            val members = JSONArray().put(JSONObject().put("id", member).put("name", name)
                .put("role", "host").put("token_hash", hash(secret)))
            p.edit().putString("room_id", room).putString("invite", invite)
                .putString("members", members.toString()).putString("messages", "[]").apply()
            return 201 to JSONObject().put("room_id", room).put("member_id", member)
                .put("display_name", name).put("token", secret).put("role", "host").put("invite_code", invite)
        }
        if (method == "POST" && path == "/api/rooms/join") {
            val invite = body.optString("invite_code").trim().uppercase()
            val name = body.optString("display_name").trim().take(40)
            require(name.isNotBlank()) { "Укажите имя участника." }
            require(invite == p.getString("invite", null)) { "Комната не найдена. Проверьте код и адрес." }
            val members = JSONArray(p.getString("members", "[]"))
            require(members.length() == 1) { "В беседе уже два участника." }
            val member = UUID.randomUUID().toString()
            val secret = UUID.randomUUID().toString() + UUID.randomUUID().toString()
            members.put(JSONObject().put("id", member).put("name", name).put("role", "guest").put("token_hash", hash(secret)))
            p.edit().putString("members", members.toString()).apply()
            return 200 to JSONObject().put("room_id", p.getString("room_id", ""))
                .put("member_id", member).put("display_name", name).put("token", secret).put("role", "guest")
        }
        val roomMatch = Regex("^/api/rooms/([0-9a-fA-F-]{36})/messages$").matchEntire(path)
        if (roomMatch != null) {
            require(roomMatch.groupValues[1] == p.getString("room_id", "")) { "Комната не найдена." }
            val members = JSONArray(p.getString("members", "[]"))
            var self: JSONObject? = null
            for (i in 0 until members.length()) {
                val item = members.getJSONObject(i)
                if (item.optString("token_hash") == hash(token) && token.isNotBlank()) self = item
            }
            requireNotNull(self) { "Доступ к комнате не подтверждён." }
            val messages = JSONArray(p.getString("messages", "[]"))
            if (method == "GET") {
                val publicMembers = JSONArray()
                for (i in 0 until members.length()) {
                    val m = members.getJSONObject(i)
                    publicMembers.put(JSONObject().put("id", m.optString("id"))
                        .put("display_name", m.optString("name")).put("role", m.optString("role")))
                }
                return 200 to JSONObject().put("messages", messages)
                    .put("participants", publicMembers).put("self_member_id", self!!.getString("id"))
            }
            if (method == "POST") {
                val text = body.optString("body").trim()
                require(text.isNotBlank() && text.length <= 5000) { "Сообщение должно содержать от 1 до 5000 символов." }
                val item = JSONObject().put("id", UUID.randomUUID().toString()).put("body", text)
                    .put("author", self!!.getString("name")).put("member_id", self!!.getString("id"))
                    .put("created_at", java.time.Instant.now().toString()).put("updated_at", java.time.Instant.now().toString())
                messages.put(item)
                p.edit().putString("messages", messages.toString()).apply()
                return 201 to JSONObject().put("message", item)
            }
        }
        val messageId = Regex("^/api/messages/([0-9a-fA-F-]{36})(?:/edit)?$").matchEntire(path)?.groupValues?.get(1)
        if (messageId != null) {
            val members = JSONArray(p.getString("members", "[]"))
            val ownerIds = (0 until members.length()).map { members.getJSONObject(it) }
                .filter { it.optString("token_hash") == hash(token) && token.isNotBlank() }
                .map { it.optString("id") }
            require(ownerIds.isNotEmpty()) { "Доступ не подтверждён." }
            val messages = JSONArray(p.getString("messages", "[]"))
            for (i in 0 until messages.length()) {
                val item = messages.getJSONObject(i)
                if (item.optString("id") == messageId && item.optString("member_id") in ownerIds) {
                    if (method == "DELETE") {
                        val kept = JSONArray()
                        for (j in 0 until messages.length()) if (j != i) kept.put(messages.get(j))
                        p.edit().putString("messages", kept.toString()).apply()
                        return 200 to JSONObject().put("ok", true)
                    }
                    if (method == "POST" && path.endsWith("/edit")) {
                        val text = body.optString("body").trim()
                        require(text.isNotBlank() && text.length <= 5000) { "Некорректный текст." }
                        item.put("body", text).put("updated_at", java.time.Instant.now().toString())
                        p.edit().putString("messages", messages.toString()).apply()
                        return 200 to JSONObject().put("ok", true)
                    }
                }
            }
            throw IllegalArgumentException("Сообщение не найдено или принадлежит другому участнику.")
        }
        return 404 to JSONObject().put("error", "Не найдено.")
    }

    private fun respond(socket: Socket, status: Int, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        val reason = if (status in 200..299) "OK" else "Error"
        val head = "HTTP/1.1 $status $reason\r\nContent-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n"
        socket.getOutputStream().apply { write(head.toByteArray(Charsets.US_ASCII)); write(bytes); flush() }
    }
}
