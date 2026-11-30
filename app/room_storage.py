"""Private two-person rooms backed by PostgreSQL.

Only opaque member tokens are stored (as SHA-256 hashes). Room codes are
single-use for joining the second member; message access requires a member token.
"""
import hashlib
import os
import secrets
import string
import uuid
from datetime import datetime, timezone


DATABASE_URL = os.environ.get("DATABASE_URL", "")
ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

def _db():
    if not DATABASE_URL:
        raise RuntimeError("Удалённое хранилище ещё не настроено.")
    import psycopg
    from psycopg.rows import dict_row
    return psycopg.connect(DATABASE_URL, row_factory=dict_row, connect_timeout=8)

def init_remote_db():
    statements = [
        """CREATE TABLE IF NOT EXISTS dialog_rooms (
          id UUID PRIMARY KEY,
          invite_code VARCHAR(8) UNIQUE NOT NULL,
          created_at TIMESTAMPTZ NOT NULL DEFAULT now()
        )""",
        """CREATE TABLE IF NOT EXISTS dialog_members (
          id UUID PRIMARY KEY,
          room_id UUID NOT NULL REFERENCES dialog_rooms(id) ON DELETE CASCADE,
          display_name VARCHAR(40) NOT NULL,
          role VARCHAR(8) NOT NULL CHECK (role IN ('host','guest')),
          token_hash CHAR(64) UNIQUE NOT NULL,
          created_at TIMESTAMPTZ NOT NULL DEFAULT now()
        )""",
        "CREATE INDEX IF NOT EXISTS dialog_members_room_idx ON dialog_members(room_id)",
        """CREATE TABLE IF NOT EXISTS dialog_messages (
          id UUID PRIMARY KEY,
          room_id UUID NOT NULL REFERENCES dialog_rooms(id) ON DELETE CASCADE,
          member_id UUID NOT NULL REFERENCES dialog_members(id) ON DELETE CASCADE,
          body VARCHAR(5000) NOT NULL,
          created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
          updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
        )""",
        "CREATE INDEX IF NOT EXISTS dialog_messages_room_idx ON dialog_messages(room_id, created_at)",
    ]
    with _db() as conn:
        for statement in statements:
            conn.execute(statement)

def _hash(token):
    return hashlib.sha256(token.encode("utf-8")).hexdigest()

def _new_token():
    return secrets.token_urlsafe(32)

def _new_code():
    return "".join(secrets.choice(ALPHABET) for _ in range(8))

def create_room(display_name):
    name = str(display_name).strip()[:40]
    if not name:
        raise ValueError("Укажите имя участника.")
    token = _new_token()
    room_id = uuid.uuid4()
    member_id = uuid.uuid4()
    with _db() as conn:
        for _ in range(8):
            code = _new_code()
            inserted = conn.execute(
                "INSERT INTO dialog_rooms(id,invite_code) VALUES (%s,%s) ON CONFLICT(invite_code) DO NOTHING RETURNING id",
                (room_id, code),
            ).fetchone()
            if inserted:
                break
            room_id = uuid.uuid4()
        else:
            raise RuntimeError("Не удалось создать код комнаты. Повторите попытку.")
        conn.execute(
            "INSERT INTO dialog_members(id,room_id,display_name,role,token_hash) VALUES (%s,%s,%s,'host',%s)",
            (member_id, room_id, name, _hash(token)),
        )
    return {"room_id": str(room_id), "invite_code": code, "member_id": str(member_id),
            "display_name": name, "token": token, "role": "host"}

def join_room(invite_code, display_name):
    code = str(invite_code).strip().upper()
    name = str(display_name).strip()[:40]
    if len(code) != 8 or any(ch not in ALPHABET for ch in code):
        raise ValueError("Проверьте код приглашения.")
    if not name:
        raise ValueError("Укажите своё имя.")
    token = _new_token()
    member_id = uuid.uuid4()
    with _db() as conn:
        room = conn.execute("SELECT id FROM dialog_rooms WHERE invite_code=%s FOR UPDATE", (code,)).fetchone()
        if not room:
            raise ValueError("Комната не найдена. Проверьте код.")
        count = conn.execute("SELECT count(*) AS n FROM dialog_members WHERE room_id=%s", (room["id"],)).fetchone()["n"]
        if count >= 2:
            raise ValueError("В этой беседе уже есть два участника.")
        conn.execute(
            "INSERT INTO dialog_members(id,room_id,display_name,role,token_hash) VALUES (%s,%s,%s,'guest',%s)",
            (member_id, room["id"], name, _hash(token)),
        )
    return {"room_id": str(room["id"]), "member_id": str(member_id),
            "display_name": name, "token": token, "role": "guest"}

def _member(conn, room_id, token):
    if not token:
        raise PermissionError("Требуется подключение к комнате.")
    row = conn.execute(
        "SELECT id,room_id,display_name,role FROM dialog_members WHERE room_id=%s AND token_hash=%s",
        (room_id, _hash(token)),
    ).fetchone()
    if not row:
        raise PermissionError("Доступ к комнате не подтверждён.")
    return row

def list_messages(room_id, token):
    with _db() as conn:
        member = _member(conn, room_id, token)
        rows = conn.execute("""
          SELECT m.id,m.body,m.created_at,m.updated_at,u.id AS member_id,u.display_name AS author
          FROM dialog_messages m JOIN dialog_members u ON u.id=m.member_id
          WHERE m.room_id=%s ORDER BY m.created_at DESC,m.id DESC LIMIT 500
        """, (room_id,)).fetchall()
        participants = conn.execute(
            "SELECT id,display_name,role FROM dialog_members WHERE room_id=%s ORDER BY created_at",
            (room_id,),
        ).fetchall()
    return {"messages": [_message_json(row) for row in reversed(rows)],
            "participants": [dict(p) | {"id": str(p["id"])} for p in participants],
            "self_member_id": str(member["id"])}

def _message_json(row):
    return {"id": str(row["id"]), "body": row["body"], "author": row["author"],
            "member_id": str(row["member_id"]),
            "created_at": row["created_at"].isoformat(),
            "updated_at": row["updated_at"].isoformat()}

def add_message(room_id, token, body):
    text = str(body).strip()
    if not text or len(text) > 5000:
        raise ValueError("Сообщение должно содержать от 1 до 5000 символов.")
    message_id = uuid.uuid4()
    with _db() as conn:
        member = _member(conn, room_id, token)
        row = conn.execute("""
          INSERT INTO dialog_messages(id,room_id,member_id,body)
          VALUES (%s,%s,%s,%s)
          RETURNING id,body,created_at,updated_at
        """, (message_id, room_id, member["id"], text)).fetchone()
    return {"id": str(row["id"]), "body": row["body"], "author": member["display_name"],
            "member_id": str(member["id"]), "created_at": row["created_at"].isoformat(),
            "updated_at": row["updated_at"].isoformat()}

def edit_message(message_id, token, body):
    text = str(body).strip()
    if not text or len(text) > 5000:
        raise ValueError("Сообщение должно содержать от 1 до 5000 символов.")
    with _db() as conn:
        row = conn.execute("""
          UPDATE dialog_messages SET body=%s,updated_at=now()
          WHERE id=%s AND member_id=(SELECT id FROM dialog_members WHERE token_hash=%s)
          RETURNING id
        """, (text, message_id, _hash(token))).fetchone()
        if not row:
            raise PermissionError("Сообщение не найдено или принадлежит другому участнику.")
    return {"ok": True}

def delete_message(message_id, token):
    with _db() as conn:
        row = conn.execute("""
          DELETE FROM dialog_messages
          WHERE id=%s AND member_id=(SELECT id FROM dialog_members WHERE token_hash=%s)
          RETURNING id
        """, (message_id, _hash(token))).fetchone()
        if not row:
            raise PermissionError("Сообщение не найдено или принадлежит другому участнику.")
    return {"ok": True}
