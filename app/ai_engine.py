"""Необязательная интеграция с OpenAI через стандартный urllib."""
import json
import os
import urllib.error
import urllib.request

def analyze_with_ai(messages):
    api_key = os.environ.get("OPENAI_API_KEY")
    if not api_key:
        return None
    model = os.environ.get("OPENAI_MODEL", "gpt-4o-mini")
    transcript = "\n".join(f"{m.get('participant', 'Участник')}: {m.get('body', '')}" for m in messages[-80:])
    payload = {
        "model": model,
        "messages": [
            {"role": "system", "content": "Ты помогаешь бережно анализировать коммуникацию. Не ставь диагнозов, не определяй виноватого, не делай выводов о личности. Отмечай только наблюдаемые особенности текста и предлагай конкретные нейтральные фразы. Отвечай кратко на русском языке."},
            {"role": "user", "content": "Проанализируй диалог и верни краткий структурированный ответ с наблюдениями и практическими предложениями.\n\n" + transcript}
        ],
        "temperature": 0.3
    }
    request = urllib.request.Request(
        "https://api.openai.com/v1/chat/completions",
        data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers={"Authorization": "Bearer " + api_key, "Content-Type": "application/json"},
        method="POST"
    )
    try:
        with urllib.request.urlopen(request, timeout=25) as response:
            data = json.loads(response.read().decode("utf-8"))
        return data["choices"][0]["message"]["content"]
    except (urllib.error.URLError, TimeoutError, ValueError, KeyError, IndexError):
        return None
