package ru.daliar26.berezhnydialog

import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTest {
    @Test fun rewritesAbsoluteLanguage() {
        assertTrue(Engine.rewrite("Ты всегда меня перебиваешь").contains("мне часто кажется"))
    }
    @Test fun preservesNeutralMessage() {
        assertTrue(Engine.rewrite("Мне важно обсудить планы").contains("Мне важно обсудить планы"))
    }
    @Test fun handlesEmptyConversation() {
        val result = Engine.analyze(emptyList())
        assertTrue(result.summary.contains("нет сообщений"))
        assertTrue(result.steps.isNotEmpty())
    }
    @Test fun analyzesSeveralMessagesAndSuggestsActions() {
        val result = Engine.analyze(listOf("А" to "Ты всегда меня перебиваешь", "Б" to "Это твоя вина"))
        assertTrue(result.patterns.isNotEmpty())
        assertTrue(result.steps.size >= 2)
    }
}
