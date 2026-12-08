package ru.daliar26.berezhnydialog

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import java.util.UUID

/** Локальная SQLite-база истории диалогов с одноразовой миграцией старой истории. */
internal object DialogDatabase {
    private const val DB_NAME = "berezhny_dialog.db"
    private const val DB_VERSION = 1

    private class Helper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE messages (
                    id TEXT PRIMARY KEY NOT NULL,
                    author TEXT NOT NULL,
                    body TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    member_id TEXT NOT NULL DEFAULT ''
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX messages_created_at_idx ON messages(created_at)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // Версионирование схемы предусмотрено для будущих обновлений.
        }
    }

    @Synchronized fun load(context: Context): List<Msg> {
        val helper = Helper(context.applicationContext)
        migrateLegacyIfNeeded(context, helper)
        val result = mutableListOf<Msg>()
        helper.readableDatabase.query(
            "messages",
            arrayOf("id", "author", "body", "created_at", "member_id"),
            null, null, null, null, "created_at ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += Msg(
                    cursor.getString(0), cursor.getString(1), cursor.getString(2),
                    cursor.getLong(3), cursor.getString(4)
                )
            }
        }
        helper.close()
        return result
    }

    @Synchronized fun save(context: Context, messages: List<Msg>) {
        val helper = Helper(context.applicationContext)
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("messages", null, null)
            messages.forEach { message ->
                val values = ContentValues().apply {
                    put("id", message.id)
                    put("author", message.author)
                    put("body", message.text)
                    put("created_at", message.time)
                    put("member_id", message.memberId)
                }
                db.insertOrThrow("messages", null, values)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            helper.close()
        }
        // Удаляем старую копию, чтобы очищенная история не восстановилась при следующем запуске.
        context.getSharedPreferences("dialog", Context.MODE_PRIVATE).edit().remove("messages").apply()
    }

    private fun migrateLegacyIfNeeded(context: Context, helper: Helper) {
        val db = helper.writableDatabase
        val count = db.rawQuery("SELECT COUNT(*) FROM messages", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        if (count != 0) return
        val prefs = context.getSharedPreferences("dialog", Context.MODE_PRIVATE)
        val legacy = prefs.getString("messages", "[]") ?: "[]"
        try {
            val array = JSONArray(legacy)
            if (array.length() == 0) return
            db.beginTransaction()
            try {
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    val values = ContentValues().apply {
                        put("id", item.optString("id").ifBlank { UUID.randomUUID().toString() })
                        put("author", item.optString("author"))
                        put("body", item.optString("text"))
                        put("created_at", item.optLong("time"))
                        put("member_id", item.optString("memberId"))
                    }
                    db.insertWithOnConflict("messages", null, values, SQLiteDatabase.CONFLICT_IGNORE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (_: Exception) {
            // Повреждённая старая запись не должна блокировать запуск приложения.
        }
    }
}
