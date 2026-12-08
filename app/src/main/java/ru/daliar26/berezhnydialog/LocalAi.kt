package ru.daliar26.berezhnydialog

import android.content.Context
import android.os.StatFs
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext as switchContext
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

internal object LocalModelInstaller {
    const val MODEL_BYTES_APPROX = 647
    private const val MIN_MODEL_BYTES = 500_000_000L
    private const val MODEL_NAME = "Qwen2_0.5B_Instruct.litertlm"
    private const val MODEL_URL =
        "https://huggingface.co/litert-community/Qwen2-0.5B-Instruct/resolve/main/Qwen2_0.5B_Instruct.litertlm"

    fun modelFile(context: Context): File =
        File(File(context.filesDir, "local-models"), MODEL_NAME)

    fun isInstalled(context: Context): Boolean {
        val file = modelFile(context)
        return file.isFile && file.length() >= MIN_MODEL_BYTES
    }

    suspend fun download(context: Context, onProgress: suspend (Int) -> Unit): File =
        withContext(Dispatchers.IO) {
            val target = modelFile(context)
            if (isInstalled(context)) return@withContext target

            val folder = target.parentFile ?: error("Не удалось создать папку модели")
            if (!folder.exists() && !folder.mkdirs()) error("Нет места для сохранения модели")

            val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "BerezhnyDialog-Android/1.5")
            }
            val temporary = File(folder, "$MODEL_NAME.part")
            try {
                connection.connect()
                val code = connection.responseCode
                if (code !in 200..299) error("Сервер модели ответил: HTTP $code")
                val expected = connection.contentLengthLong
                if (expected > 0) {
                    val free = StatFs(context.filesDir.absolutePath).availableBytes
                    if (free < expected + 80_000_000L) {
                        error("Недостаточно свободной памяти. Нужно около 750 МБ.")
                    }
                }
                var received = 0L
                connection.inputStream.use { input ->
                    FileOutputStream(temporary).use { output ->
                        val buffer = ByteArray(1024 * 1024)
                        var lastPercent = -1
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            received += count
                            val percent = if (expected > 0) {
                                ((received * 100L) / expected).toInt().coerceIn(0, 100)
                            } else {
                                ((received * 100L) / MIN_MODEL_BYTES).toInt().coerceIn(0, 99)
                            }
                            if (percent != lastPercent) {
                                lastPercent = percent
                                switchContext(Dispatchers.Main) { onProgress(percent) }
                            }
                        }
                        output.fd.sync()
                    }
                }
                if (received < MIN_MODEL_BYTES || (expected > 0 && received != expected)) {
                    error("Файл модели скачан не полностью. Попробуйте ещё раз.")
                }
                if (target.exists()) target.delete()
                if (!temporary.renameTo(target)) error("Не удалось сохранить файл модели")
                switchContext(Dispatchers.Main) { onProgress(100) }
                target
            } catch (e: Exception) {
                temporary.delete()
                throw e
            } finally {
                connection.disconnect()
            }
        }
}

internal object LocalAi {
    private val dispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Berezhny-Local-LLM")
    }.asCoroutineDispatcher()

    private var engine: Engine? = null

    private const val SYSTEM_INSTRUCTION = """
Ты — бережный помощник по коммуникации. Отвечай только на русском языке.
Сохраняй смысл исходного сообщения. Не придумывай факты и не приписывай людям мотивы.
Не ставь диагнозы, не определяй виноватых и не делай категоричных выводов о чувствах.
Предлагай варианты, а не указания. Уважай границы обоих участников.
Если контекста недостаточно, прямо скажи об этом.
"""

    private fun loadEngine(context: Context) {
        if (engine != null) return
        val file = LocalModelInstaller.modelFile(context)
        check(file.isFile && file.length() >= 500_000_000L) {
            "Сначала загрузите локальную ИИ-модель в настройках."
        }
        val created = Engine(
            EngineConfig(
                modelPath = file.absolutePath,
                backend = Backend.CPU(),
                cacheDir = context.cacheDir.absolutePath
            )
        )
        try {
            created.initialize()
            engine = created
        } catch (e: Exception) {
            runCatching { created.close() }
            throw e
        }
    }

    suspend fun initialize(context: Context) {
        withContext(dispatcher) { loadEngine(context.applicationContext) }
    }

    private suspend fun generate(context: Context, prompt: String): String =
        withContext(dispatcher) {
            loadEngine(context.applicationContext)
            val config = ConversationConfig(
                systemInstruction = Contents.of(SYSTEM_INSTRUCTION),
                samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.25)
            )
            engine!!.createConversation(config).use { conversation ->
                conversation.sendMessage(prompt).toString().trim()
            }
        }

    suspend fun rewrite(context: Context, original: String): String {
        val prompt = """
Переформулируй сообщение в виде спокойного «Я-высказывания».
Сохрани все факты, просьбу, смысл и эмоциональную правду автора.
Убери оскорбления и обвинения, но не обесценивай переживания.
Не добавляй извинения, обещания или уступки, которых не было в оригинале.
Верни только один вариант текста, без пояснений и кавычек.

Исходное сообщение:
${original.take(3500)}
""".trimIndent()
        return generate(context, prompt).ifBlank { error("Модель не вернула вариант текста") }
    }

    suspend fun analyze(context: Context, transcript: String): String {
        val prompt = """
Проанализируй переписку двух участников как помощник по бережной коммуникации.
Не ставь психологических диагнозов и не определяй, кто прав или виноват.
Не считай догадки фактами. Отмечай возможные чувства только как гипотезы.
Ответь кратко по разделам:
1. О чём разговор — только темы, подтверждённые текстом.
2. Что каждый участник, возможно, пытается донести.
3. Какие потребности или просьбы прямо названы, а какие остаются неясными.
4. Где формулировки могут усиливать напряжение.
5. Три нейтральных вопроса, которые помогут лучше понять друг друга.
6. Один небольшой следующий шаг, на который участники могут добровольно согласиться.
Если данных недостаточно, укажи это. Не выдумывай реплики.

Переписка:
${transcript.take(6500)}
""".trimIndent()
        return generate(context, prompt).ifBlank { error("Модель не вернула анализ") }
    }
}
