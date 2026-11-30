"""Небольшие локальные подсказки по более нейтральным формулировкам."""
import re

_REPLACEMENTS = [
    (r"\bты всегда\b", "мне часто кажется, что"),
    (r"\bты никогда\b", "мне не хватает ситуаций, когда ты"),
    (r"\bты обязан(а)?\b", "мне было бы важно, если бы ты смог(ла)"),
    (r"\bэто твоя вина\b", "мне тяжело из-за того, как сложилась ситуация"),
    (r"\bуспокойся\b", "давай попробуем немного замедлиться"),
    (r"\bзаткнись\b", "мне нужна пауза, чтобы спокойно продолжить"),
]

def rewrite_text(text):
    result = str(text)
    for pattern, replacement in _REPLACEMENTS:
        result = re.sub(pattern, replacement, result, flags=re.IGNORECASE)
    result = re.sub(r"!{2,}", "!", result)
    result = re.sub(r"\?{2,}", "?", result)
    return result.strip()

def rewrite_with_notes(text):
    rewritten = rewrite_text(text)
    changed = rewritten != str(text).strip()
    return {
        "original": str(text),
        "rewritten": rewritten,
        "changed": changed,
        "note": "Это только редакторская подсказка. Проверьте, что новый текст точно передаёт вашу мысль." if changed else "Явных шаблонных формулировок для смягчения не найдено."
    }
