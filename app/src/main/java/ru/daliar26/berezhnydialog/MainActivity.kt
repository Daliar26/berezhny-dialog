package ru.daliar26.berezhnydialog

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

private data class DialogMessage(val author: String, val text: String, val time: Long)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { BerezhnyDialogApp() }
    }
}

@Composable
private fun BerezhnyDialogApp() {
    val context = LocalContext.current
    val messages = remember { mutableStateListOf<DialogMessage>().apply { addAll(loadMessages(context)) } }
    var draft by remember { mutableStateOf("") }
    var author by remember { mutableStateOf("Участник 1") }
    var suggestion by remember { mutableStateOf<String?>(null) }
    var analysis by remember { mutableStateOf<String?>(null) }

    MaterialTheme(colorScheme = lightColorScheme(
        primary = Color(0xFF426B62), secondary = Color(0xFFB77D62),
        background = Color(0xFFF6F5F0), surface = Color(0xFFFFFEFA)
    )) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Text("Бережный диалог", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color(0xFF294B43))
                Text("Пространство, где важно услышать друг друга", fontSize = 13.sp, color = Color.Gray)
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Говорит:", fontSize = 14.sp)
                    FilterChip(selected = author == "Участник 1", onClick = { author = "Участник 1" }, label = { Text("Участник 1") })
                    FilterChip(selected = author == "Участник 2", onClick = { author = "Участник 2" }, label = { Text("Участник 2") })
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    if (messages.isEmpty()) item {
                        Text("Начните с того, что хотите сказать. Здесь можно спокойно сформулировать мысль и посмотреть, как она может прозвучать.",
                            color = Color.Gray, fontSize = 14.sp, modifier = Modifier.padding(vertical = 24.dp))
                    }
                    items(messages) { message ->
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = if (message.author == author) Alignment.End else Alignment.Start) {
                            Text(message.author, fontSize = 11.sp, color = Color.Gray)
                            Box(Modifier.widthIn(max = 320.dp)
                                .background(if (message.author == "Участник 1") Color(0xFFE2EEE8) else Color(0xFFF1E7DE), RoundedCornerShape(16.dp))
                                .padding(12.dp)) { Text(message.text, color = Color(0xFF26332F), fontSize = 15.sp) }
                        }
                    }
                }
                suggestion?.let {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFE8EFEA))) {
                        Column(Modifier.padding(12.dp)) {
                            Text("Более бережная формулировка", fontWeight = FontWeight.SemiBold)
                            Text(it, Modifier.padding(top = 6.dp))
                            Row {
                                TextButton(onClick = { draft = it; suggestion = null }) { Text("Использовать") }
                                TextButton(onClick = { suggestion = null }) { Text("Закрыть") }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                analysis?.let { Text(it, color = Color(0xFF76513F), fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp)) }
                OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(),
                    placeholder = { Text("Напишите, что хотите сказать…") }, minLines = 2, maxLines = 5)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { if (draft.isNotBlank()) { suggestion = makeGentler(draft); analysis = null } }, modifier = Modifier.weight(1f)) { Text("Смягчить") }
                    OutlinedButton(onClick = { if (draft.isNotBlank()) analysis = analyzeTone(draft) }, modifier = Modifier.weight(1f)) { Text("Проверить тон") }
                }
                Button(onClick = {
                    if (draft.isNotBlank()) {
                        messages.add(DialogMessage(author, draft.trim(), System.currentTimeMillis()))
                        saveMessages(context, messages)
                        draft = ""; suggestion = null; analysis = null
                    }
                }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Добавить в диалог") }
                TextButton(onClick = { messages.clear(); saveMessages(context, messages); suggestion = null; analysis = null },
                    modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Очистить историю", color = Color.Gray) }
            }
        }
    }
}

private fun makeGentler(input: String): String {
    var result = input.trim()
    val replacements = listOf(
        Regex("(?i)\\bты всегда\\b") to "мне часто кажется, что",
        Regex("(?i)\\bты никогда\\b") to "мне не хватает",
        Regex("(?i)\\bуспокойся\\b") to "давай попробуем немного замедлиться",
        Regex("(?i)\\bсам(а)? виноват(а)?\\b") to "мне важно разобраться, что произошло",
        Regex("(?i)\\bты должен(на)?\\b") to "мне было бы важно, если бы ты смог(ла)"
    )
    replacements.forEach { (pattern, replacement) -> result = pattern.replace(result, replacement) }
    if (result == input.trim()) result = "Мне важно поделиться тем, что я чувствую: $result"
    if (result.isNotEmpty()) result = result.replaceFirstChar { it.uppercase() }
    return result
}

private fun analyzeTone(input: String): String {
    val text = input.lowercase()
    val markers = listOf("всегда", "никогда", "ты должен", "ты обязана", "заткнись", "ненавижу", "бесполез")
    val found = markers.filter { text.contains(it) }
    return if (found.isEmpty()) {
        "Явных резких формулировок не найдено. Это не психологическая оценка — перечитайте сообщение и проверьте, отражает ли оно вашу мысль."
    } else {
        "В сообщении есть категоричные или резкие слова: ${found.joinToString(", ")}. Попробуйте описать конкретную ситуацию и свои чувства вместо обвинения."
    }
}

private fun loadMessages(context: Context): List<DialogMessage> = try {
    val raw = context.getSharedPreferences("dialog", Context.MODE_PRIVATE).getString("messages", "[]") ?: "[]"
    val array = JSONArray(raw)
    (0 until array.length()).map { i ->
        val item = array.getJSONObject(i)
        DialogMessage(item.optString("author"), item.optString("text"), item.optLong("time"))
    }
} catch (_: Exception) { emptyList() }

private fun saveMessages(context: Context, messages: List<DialogMessage>) {
    val array = JSONArray()
    messages.forEach { array.put(JSONObject().put("author", it.author).put("text", it.text).put("time", it.time)) }
    context.getSharedPreferences("dialog", Context.MODE_PRIVATE).edit().putString("messages", array.toString()).apply()
}
