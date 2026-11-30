"""HTTP-сервер приложения без внешних runtime-зависимостей."""
import json
import os
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlparse

from . import analyzer, ai_engine, rewriter, storage

def template_path():
    root = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent.parent))
    candidates = [root / "app" / "templates" / "index.html", Path(__file__).resolve().parent / "templates" / "index.html"]
    for path in candidates:
        if path.is_file():
            return path
    raise FileNotFoundError("Не найден app/templates/index.html")

class Handler(BaseHTTPRequestHandler):
    server_version = "BereznyDialog/1.0"

    def _send(self, status, body, content_type="application/json; charset=utf-8"):
        raw = body if isinstance(body, bytes) else body.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(raw)

    def _json(self, status, data):
        self._send(status, json.dumps(data, ensure_ascii=False))

    def _read_json(self):
        length = int(self.headers.get("Content-Length", "0"))
        if length < 1 or length > 20000:
            raise ValueError("Некорректный размер запроса.")
        data = json.loads(self.rfile.read(length).decode("utf-8"))
        if not isinstance(data, dict):
            raise ValueError("Ожидается JSON-объект.")
        return data

    def do_GET(self):
        path = urlparse(self.path).path
        if path == "/":
            try:
                self._send(200, template_path().read_bytes(), "text/html; charset=utf-8")
            except OSError as exc:
                self._json(500, {"error": str(exc)})
        elif path == "/api/messages":
            self._json(200, {"messages": storage.get_messages()})
        elif path == "/health":
            self._json(200, {"status": "ok"})
        else:
            self._json(404, {"error": "Не найдено."})

    def do_POST(self):
        path = urlparse(self.path).path
        try:
            data = self._read_json()
            if path == "/api/messages":
                message = storage.add_message(data.get("participant", ""), data.get("body", ""))
                self._json(201, {"message": message})
            elif path == "/api/rewrite":
                self._json(200, rewriter.rewrite_with_notes(data.get("text", "")))
            elif path == "/api/analyze":
                messages = storage.get_messages()
                local = analyzer.analyze_dialogue(messages)
                ai_result = ai_engine.analyze_with_ai(messages)
                self._json(200, {"local": local, "ai": ai_result})
            else:
                self._json(404, {"error": "Не найдено."})
        except (ValueError, json.JSONDecodeError, UnicodeDecodeError) as exc:
            self._json(400, {"error": str(exc) or "Некорректный запрос."})
        except Exception as exc:
            print("Request error:", repr(exc), file=sys.stderr)
            self._json(500, {"error": "Внутренняя ошибка сервера."})

    def log_message(self, fmt, *args):
        print("%s - %s" % (self.address_string(), fmt % args), file=sys.stderr)

def main():
    storage.init_db()
    host = os.environ.get("HOST", "127.0.0.1")
    port = int(os.environ.get("PORT", "8000"))
    server = ThreadingHTTPServer((host, port), Handler)
    print(f"Бережный диалог запущен: http://{host}:{port}")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nОстановка сервера.")
    finally:
        server.server_close()

if __name__ == "__main__":
    main()
