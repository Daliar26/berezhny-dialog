"""SQLite-хранилище сообщений."""
import os
import sqlite3
import threading
from pathlib import Path

_LOCK = threading.RLock()
_DEFAULT = Path(__file__).resolve().parent.parent / "data" / "dialogue.sqlite3"

def _connect():
    path = Path(os.environ.get("DATABASE_PATH", str(_DEFAULT)))
    path.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(path, timeout=10)
    conn.row_factory = sqlite3.Row
    return conn

def init_db():
    with _LOCK, _connect() as conn:
        conn.execute("""CREATE TABLE IF NOT EXISTS messages (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            participant TEXT NOT NULL,
            body TEXT NOT NULL,
            created_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%SZ','now'))
        )""")

def add_message(participant, body):
    participant = str(participant).strip()[:40]
    body = str(body).strip()[:5000]
    if not participant or not body:
        raise ValueError("Укажите участника и текст сообщения.")
    with _LOCK, _connect() as conn:
        cur = conn.execute("INSERT INTO messages(participant, body) VALUES (?, ?)", (participant, body))
        row = conn.execute("SELECT id, participant, body, created_at FROM messages WHERE id=?", (cur.lastrowid,)).fetchone()
        return dict(row)

def get_messages(limit=200):
    with _LOCK, _connect() as conn:
        rows = conn.execute("SELECT id, participant, body, created_at FROM messages ORDER BY id DESC LIMIT ?", (max(1, min(int(limit), 500)),)).fetchall()
        return [dict(row) for row in reversed(rows)]

def clear_messages():
    with _LOCK, _connect() as conn:
        conn.execute("DELETE FROM messages")
