"""Локальный, недиагностический анализ тона беседы."""
import re

_KEYWORDS = {
    "обобщения": [r"\bвсегда\b", r"\bникогда\b", r"\bвсе\b", r"\bникто\b"],
    "обвинения": [r"\bтвоя вина\b", r"\bиз-за тебя\b", r"\bты виноват"],
    "эскалация": [r"!{2,}", r"\bзаткнись\b", r"\bненавижу\b", r"\bидиот\b"],
}

def analyze_dialogue(messages):
    messages = list(messages or [])
    text = " ".join(str(m.get("body", "")) for m in messages)
    findings = []
    for label, patterns in _KEYWORDS.items():
        count = sum(len(re.findall(p, text, flags=re.IGNORECASE)) for p in patterns)
        if count:
            findings.append({"type": label, "count": count})
    suggestions = []
    if any(x["type"] == "обобщения" for x in findings):
        suggestions.append("Заменяйте «всегда» и «никогда» на описание конкретного случая.")
    if any(x["type"] == "обвинения" for x in findings):
        suggestions.append("Попробуйте говорить о своём переживании и потребности, а не назначать виноватого.")
    if any(x["type"] == "эскалация" for x in findings):
        suggestions.append("Если напряжение растёт, договоритесь о короткой паузе и времени возвращения к разговору.")
    if not suggestions:
        suggestions.append("Попробуйте по очереди пересказать, как каждый понял слова другого, не перебивая.")
    return {
        "message_count": len(messages),
        "findings": findings,
        "suggestions": suggestions,
        "summary": "Есть маркеры напряжённой коммуникации." if findings else "Явных маркеров эскалации по простым правилам не найдено.",
        "disclaimer": "Это ориентировочная подсказка по тексту, а не оценка личности, отношений или психического здоровья."
    }
