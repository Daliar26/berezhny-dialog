"""HTTP-сервер приложения."""
import json
import os
import re
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlparse
from . import analyzer, ai_engine, rewriter, storage, room_storage

_JOIN_ATTEMPTS = {}
_JOIN_LOCK = threading.Lock()

def template_path():
    root = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent.parent))
    candidates = [root / "app" / "templates" / "index.html", Path(__file__).resolve().parent / "templates" / "index.html"]
    for path in candidates:
        if path.is_file():
            return path
    raise FileNotFoundError("Не найден app/templates/index.html")

class Handler(BaseHTTPRequestHandler):
    server_version = "BereznyDialog/1.1"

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

    def _bearer(self):
        value = self.headers.get("Authorization", "")
        return value[7:].strip() if value.startswith("Bearer ") else ""

    def do_GET(self):
        path = urlparse(self.path).path
        if path == "/":
            try:
                self._send(200, template_path().read_bytes(), "text/html; charset=utf-8")
            except OSError:
                self._json(500, {"error": "Не удалось открыть страницу."})
        elif path == "/api/messages" and not os.environ.get("DATABASE_URL"):
            self._json(200, {"messages": storage.get_messages()})
        elif path == "/health":
            self._json(200, {"status": "ok"})
        elif re.fullmatch(r"/api/rooms/[0-9a-fA-F-]{36}/messages", path):
            try:
                self._json(200, room_storage.list_messages(path.split("/")[3], self._bearer()))
            except PermissionError as exc:
                self._json(401, {"error": str(exc)})
            except Exception:
                self._json(400, {"error": "Не удалось получить сообщения комнаты."})
        else:
            self._json(404, {"error": "Не найдено."})

    def do_POST(self):
        path = urlparse(self.path).path
        if path == "/api/rooms/join":
            ip = self.headers.get("X-Forwarded-For", self.client_address[0]).split(",")[0].strip()
            now = time.monotonic()
            with _JOIN_LOCK:
                attempts = [stamp for stamp in _JOIN_ATTEMPTS.get(ip, []) if now - stamp < 600]
                if len(attempts) >= 25:
                    self._json(429, {"error": "Слишком много попыток. Подождите 10 минут."})
                    return
                attempts.append(now)
                _JOIN_ATTEMPTS[ip] = attempts
        try:
            data = self._read_json()
            if path == "/api/rooms":
                self._json(201, room_storage.create_room(data.get("display_name", "")))
            elif path == "/api/rooms/join":
                self._json(200, room_storage.join_room(data.get("invite_code", ""), data.get("display_name", "")))
            elif re.fullmatch(r"/api/rooms/[0-9a-fA-F-]{36}/messages", path):
                message = room_storage.add_message(path.split("/")[3], self._bearer(), data.get("body", ""))
                self._json(201, {"message": message})
            elif re.fullmatch(r"/api/messages/[0-9a-fA-F-]{36}/edit", path):
                result = room_storage.edit_message(path.split("/")[3], self._bearer(), data.get("body", ""))
                self._json(200, result)
            elif path == "/api/messages" and not os.environ.get("DATABASE_URL"):
                self._json(201, {"message": storage.add_message(data.get("participant", ""), data.get("body", ""))})
            elif path == "/api/rewrite":
                self._json(200, rewriter.rewrite_with_notes(data.get("text", "")))
            elif path == "/api/analyze" and not os.environ.get("DATABASE_URL"):
                messages = storage.get_messages()
                self._json(200, {"local": analyzer.analyze_dialogue(messages), "ai": ai_engine.analyze_with_ai(messages)})
            else:
                self._json(404, {"error": "Не найдено."})
        except PermissionError as exc:
            self._json(401, {"error": str(exc)})
        except (ValueError, json.JSONDecodeError, UnicodeDecodeError) as exc:
            self._json(400, {"error": str(exc) or "Некорректный запрос."})
        except Exception as exc:
            print("Request error:", repr(exc), file=sys.stderr)
            self._json(500, {"error": "Внутренняя ошибка сервера."})

    def do_PATCH(self):
        path = urlparse(self.path).path
        if not re.fullmatch(r"/api/messages/[0-9a-fA-F-]{36}", path):
            self._json(404, {"error": "Не найдено."})
            return
        try:
            data = self._read_json()
            self._json(200, room_storage.edit_message(path.rsplit("/", 1)[1], self._bearer(), data.get("body", "")))
        except PermissionError as exc:
            self._json(403, {"error": str(exc)})
        except (ValueError, json.JSONDecodeError, UnicodeDecodeError) as exc:
            self._json(400, {"error": str(exc) or "Некорректный запрос."})
        except Exception:
            self._json(500, {"error": "Не удалось изменить сообщение."})

    def do_DELETE(self):
        path = urlparse(self.path).path
        if not re.fullmatch(r"/api/messages/[0-9a-fA-F-]{36}", path):
            self._json(404, {"error": "Не найдено."})
            return
        try:
            self._json(200, room_storage.delete_message(path.rsplit("/", 1)[1], self._bearer()))
        except PermissionError as exc:
            self._json(403, {"error": str(exc)})
        except Exception:
            self._json(500, {"error": "Не удалось удалить сообщение."})

    def log_message(self, fmt, *args):
        print("%s - %s" % (self.address_string(), fmt % args), file=sys.stderr)

def main():
    if os.environ.get("DATABASE_URL"):
        room_storage.init_remote_db()
    else:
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
