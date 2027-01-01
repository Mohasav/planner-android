import os
import re
import sqlite3
import hashlib
import secrets
from datetime import datetime, timedelta, timezone
from functools import wraps
from uuid import uuid4

from flask import Flask, request, jsonify, g

DATABASE_URL = os.getenv("DATABASE_URL", "").strip()
if DATABASE_URL.startswith("postgres://"):
    DATABASE_URL = DATABASE_URL.replace("postgres://", "postgresql://", 1)

if DATABASE_URL:
    import pg8000.dbapi
    INTEGRITY_ERRORS = (sqlite3.IntegrityError, pg8000.dbapi.IntegrityError)
else:
    INTEGRITY_ERRORS = (sqlite3.IntegrityError,)


app = Flask(__name__)

DB_PATH = os.getenv("TASKLY_DB_PATH", "taskly.db")
SESSION_DAYS = int(os.getenv("TASKLY_SESSION_DAYS", "30"))


def now():
    return datetime.now(timezone.utc)


def epoch():
    return int(now().timestamp() * 1000)


class QueryResult:
    def __init__(self, cursor, postgres=False):
        self.cursor = cursor
        self.postgres = postgres

    @property
    def rowcount(self):
        return self.cursor.rowcount

    def fetchone(self):
        row = self.cursor.fetchone()
        if row is None or not self.postgres:
            return row
        return dict(zip([c[0] for c in self.cursor.description], row))

    def fetchall(self):
        rows = self.cursor.fetchall()
        if not self.postgres:
            return rows
        names = [c[0] for c in self.cursor.description]
        return [dict(zip(names, row)) for row in rows]


class Database:
    def __init__(self, connection, postgres=False):
        self.connection = connection
        self.postgres = postgres

    def execute(self, sql, params=()):
        if self.postgres:
            sql = sql.replace("?", "%s")
            cursor = self.connection.cursor()
            cursor.execute(sql, params)
            return QueryResult(cursor, True)

        return QueryResult(self.connection.execute(sql, params))

    def executescript(self, script):
        if self.postgres:
            script = script.replace(" COLLATE NOCASE", "")
            for statement in script.split(";"):
                if statement.strip():
                    self.execute(statement)
        else:
            self.connection.executescript(script)

    def commit(self):
        self.connection.commit()

    def close(self):
        self.connection.close()


def connect():
    if DATABASE_URL:
        from urllib.parse import urlparse, unquote

        parsed = urlparse(DATABASE_URL)
        connection = pg8000.dbapi.connect(
            user=unquote(parsed.username or ""),
            password=unquote(parsed.password or ""),
            host=parsed.hostname,
            port=parsed.port or 5432,
            database=(parsed.path or "/").lstrip("/"),
            ssl_context=True,
            timeout=15
        )
        return Database(connection, postgres=True)

    connection = sqlite3.connect(DB_PATH, timeout=30)
    connection.row_factory = sqlite3.Row
    connection.execute("PRAGMA foreign_keys=ON")
    return Database(connection)


def initialize():
    db = connect()
    db.executescript("""
    CREATE TABLE IF NOT EXISTS users (
        id TEXT PRIMARY KEY,
        email TEXT NOT NULL UNIQUE COLLATE NOCASE,
        password_hash TEXT NOT NULL,
        created_at INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS user_sessions (
        token_hash TEXT PRIMARY KEY,
        user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        expires_at INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS tasks (
        id TEXT PRIMARY KEY,
        user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        client_id TEXT NOT NULL,
        title TEXT NOT NULL,
        description TEXT NOT NULL DEFAULT '',
        due_date INTEGER,
        scheduled_time TEXT,
        priority TEXT NOT NULL DEFAULT 'NORMAL',
        is_completed INTEGER NOT NULL DEFAULT 0,
        goal_id TEXT,
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL,
        deleted_at INTEGER,
        version INTEGER NOT NULL DEFAULT 1,
        UNIQUE(user_id, client_id)
    );

    CREATE TABLE IF NOT EXISTS goals (
        id TEXT PRIMARY KEY,
        user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        client_id TEXT NOT NULL,
        title TEXT NOT NULL,
        description TEXT NOT NULL DEFAULT '',
        category TEXT NOT NULL DEFAULT 'PERSONAL',
        target_date INTEGER,
        status TEXT NOT NULL DEFAULT 'ACTIVE',
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL,
        deleted_at INTEGER,
        version INTEGER NOT NULL DEFAULT 1,
        UNIQUE(user_id, client_id)
    );

    CREATE INDEX IF NOT EXISTS idx_tasks_user ON tasks(user_id);
    CREATE INDEX IF NOT EXISTS idx_goals_user ON goals(user_id);
    CREATE INDEX IF NOT EXISTS idx_sessions_user ON user_sessions(user_id);
    """)
    db.commit()
    db.close()


initialize()


def error(message, status):
    return jsonify({"detail": message}), status


def password_hash(password):
    salt = secrets.token_bytes(16)
    result = hashlib.scrypt(
        password.encode(), salt=salt,
        n=2**14, r=8, p=1, dklen=64
    )
    return salt.hex() + ":" + result.hex()


def verify_password(password, stored):
    try:
        salt, expected = stored.split(":", 1)
        actual = hashlib.scrypt(
            password.encode(),
            salt=bytes.fromhex(salt),
            n=2**14, r=8, p=1, dklen=64
        )
        return secrets.compare_digest(actual.hex(), expected)
    except (ValueError, TypeError):
        return False


def body():
    data = request.get_json(silent=True)
    return data if isinstance(data, dict) else None


def valid_text(data, key, maximum, required=False):
    value = data.get(key)
    if value is None:
        value = ""
    if not isinstance(value, str):
        return None
    value = value.strip()
    if required and not value:
        return None
    if len(value) > maximum:
        return None
    return value


def authenticate():
    header = request.headers.get("Authorization", "")
    if not header.startswith("Bearer "):
        return None

    token = header[7:].strip()
    if not token or len(token) > 500:
        return None

    digest = hashlib.sha256(token.encode()).hexdigest()
    db = connect()
    record = db.execute("""
        SELECT u.id, u.email, s.expires_at
        FROM user_sessions s
        JOIN users u ON u.id = s.user_id
        WHERE s.token_hash = ?
    """, (digest,)).fetchone()

    if not record:
        db.close()
        return None

    if record["expires_at"] <= epoch():
        db.execute("DELETE FROM user_sessions WHERE token_hash=?", (digest,))
        db.commit()
        db.close()
        return None

    db.close()
    return {"id": record["id"], "email": record["email"]}


def require_auth(fn):
    @wraps(fn)
    def wrapped(*args, **kwargs):
        user = authenticate()
        if not user:
            return error("Authentication required or session expired", 401)
        g.user = user
        return fn(*args, **kwargs)
    return wrapped


def issue_session(user):
    token = secrets.token_urlsafe(48)
    digest = hashlib.sha256(token.encode()).hexdigest()
    expires = epoch() + SESSION_DAYS * 86400000

    db = connect()
    db.execute(
        "INSERT INTO user_sessions(token_hash,user_id,expires_at) VALUES(?,?,?)",
        (digest, user["id"], expires)
    )
    db.commit()
    db.close()

    return jsonify({
        "access_token": token,
        "token_type": "bearer",
        "expires_in": SESSION_DAYS * 86400,
        "user": {"id": user["id"], "email": user["email"]}
    })


def task_dict(row):
    item = dict(row)
    item["is_completed"] = bool(item["is_completed"])
    return item


def goal_dict(row):
    return dict(row)


TASK_FIELDS = {
    "title": (300, True),
    "description": (10000, False),
    "scheduled_time": (20, False),
    "priority": (20, False),
}

GOAL_FIELDS = {
    "title": (300, True),
    "description": (10000, False),
    "category": (50, False),
    "status": (30, False),
}


def validate_record(data, fields, is_task=False):
    if not isinstance(data, dict):
        return None

    result = {}
    for key, (maximum, required) in fields.items():
        value = valid_text(data, key, maximum, required)
        if value is None:
            return None
        result[key] = value

    for key in (["due_date", "goal_id"] if is_task else ["target_date"]):
        value = data.get(key)
        if value is not None and not isinstance(value, (str, int)):
            return None
        result[key] = value

    if is_task:
        completed = data.get("is_completed", False)
        if not isinstance(completed, bool):
            return None
        result["is_completed"] = int(completed)
        result["priority"] = result["priority"] or "NORMAL"
    else:
        result["category"] = result["category"] or "PERSONAL"
        result["status"] = result["status"] or "ACTIVE"

    client_id = valid_text(data, "client_id", 100, True)
    if not client_id:
        return None

    result["client_id"] = client_id
    return result


@app.get("/health")
def health():
    return jsonify({
        "status": "ok",
        "service": "taskly-api",
        "time": epoch()
    })


@app.post("/v1/auth/register")
def register():
    data = body()
    if not data:
        return error("JSON body required", 400)

    email = valid_text(data, "email", 320, True)
    password = data.get("password")

    if not email or not re.fullmatch(r"[^@\s]+@[^@\s]+\.[^@\s]+", email):
        return error("Valid email required", 422)

    if not isinstance(password, str) or not 12 <= len(password) <= 128:
        return error("Password must contain 12 to 128 characters", 422)

    user = {
        "id": str(uuid4()),
        "email": email.lower()
    }

    db = connect()
    try:
        db.execute(
            "INSERT INTO users(id,email,password_hash,created_at) VALUES(?,?,?,?)",
            (user["id"], user["email"], password_hash(password), epoch())
        )
        db.commit()
    except INTEGRITY_ERRORS:
        db.close()
        return error("An account with this email already exists", 409)

    db.close()
    return issue_session(user), 201


@app.post("/v1/auth/login")
def login():
    data = body()
    if not data:
        return error("JSON body required", 400)

    email = valid_text(data, "email", 320, True)
    password = data.get("password")

    if not email or not isinstance(password, str):
        return error("Email and password required", 422)

    db = connect()
    row = db.execute(
        "SELECT id,email,password_hash FROM users WHERE email=?",
        (email.lower(),)
    ).fetchone()
    db.close()

    if not row or not verify_password(password, row["password_hash"]):
        return error("Invalid email or password", 401)

    return issue_session({"id": row["id"], "email": row["email"]})


@app.post("/v1/auth/logout")
@require_auth
def logout():
    token = request.headers["Authorization"][7:].strip()
    digest = hashlib.sha256(token.encode()).hexdigest()

    db = connect()
    db.execute("DELETE FROM user_sessions WHERE token_hash=?", (digest,))
    db.commit()
    db.close()

    return jsonify({"success": True})


@app.get("/v1/me")
@require_auth
def me():
    return jsonify(g.user)


@app.get("/v1/tasks")
@require_auth
def list_tasks():
    include_deleted = request.args.get("include_deleted", "false").lower() == "true"
    db = connect()

    query = "SELECT * FROM tasks WHERE user_id=?"
    params = [g.user["id"]]

    if not include_deleted:
        query += " AND deleted_at IS NULL"

    query += " ORDER BY updated_at DESC"
    rows = db.execute(query, params).fetchall()
    db.close()

    return jsonify([task_dict(x) for x in rows])


@app.post("/v1/tasks")
@require_auth
def create_task():
    data = body()
    values = validate_record(data, TASK_FIELDS, True)
    if not values:
        return error("Invalid task data", 422)

    db = connect()
    item = db.execute(
        "SELECT * FROM tasks WHERE user_id=? AND client_id=?",
        (g.user["id"], values["client_id"])
    ).fetchone()

    timestamp = epoch()

    if item:
        db.execute("""
            UPDATE tasks SET title=?,description=?,due_date=?,scheduled_time=?,
            priority=?,is_completed=?,goal_id=?,updated_at=?,deleted_at=NULL,
            version=version+1 WHERE id=? AND user_id=?
        """, (
            values["title"], values["description"], values["due_date"],
            values["scheduled_time"], values["priority"],
            values["is_completed"], values["goal_id"],
            timestamp, item["id"], g.user["id"]
        ))
        item_id = item["id"]
    else:
        item_id = str(uuid4())
        created_at = data.get("created_at") or timestamp
        if not isinstance(created_at, int):
            created_at = timestamp

        db.execute("""
            INSERT INTO tasks(
                id,user_id,client_id,title,description,due_date,
                scheduled_time,priority,is_completed,goal_id,
                created_at,updated_at
            ) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
        """, (
            item_id, g.user["id"], values["client_id"],
            values["title"], values["description"], values["due_date"],
            values["scheduled_time"], values["priority"],
            values["is_completed"], values["goal_id"],
            created_at, timestamp
        ))

    db.commit()
    row = db.execute("SELECT * FROM tasks WHERE id=?", (item_id,)).fetchone()
    db.close()
    return jsonify(task_dict(row))


@app.put("/v1/tasks/<task_id>")
@require_auth
def update_task(task_id):
    data = body()
    values = validate_record(data, TASK_FIELDS, True)
    if not values:
        return error("Invalid task data", 422)

    db = connect()
    item = db.execute(
        "SELECT id FROM tasks WHERE id=? AND user_id=?",
        (task_id, g.user["id"])
    ).fetchone()

    if not item:
        db.close()
        return error("Task not found", 404)

    db.execute("""
        UPDATE tasks SET client_id=?,title=?,description=?,due_date=?,
        scheduled_time=?,priority=?,is_completed=?,goal_id=?,
        updated_at=?,deleted_at=NULL,version=version+1
        WHERE id=? AND user_id=?
    """, (
        values["client_id"], values["title"], values["description"],
        values["due_date"], values["scheduled_time"], values["priority"],
        values["is_completed"], values["goal_id"], epoch(),
        task_id, g.user["id"]
    ))

    db.commit()
    row = db.execute("SELECT * FROM tasks WHERE id=?", (task_id,)).fetchone()
    db.close()
    return jsonify(task_dict(row))


@app.delete("/v1/tasks/<task_id>")
@require_auth
def delete_task(task_id):
    db = connect()
    timestamp = epoch()

    result = db.execute("""
        UPDATE tasks SET deleted_at=?,updated_at=?,version=version+1
        WHERE id=? AND user_id=?
    """, (timestamp, timestamp, task_id, g.user["id"]))

    db.commit()
    db.close()

    if result.rowcount == 0:
        return error("Task not found", 404)

    return jsonify({"success": True, "id": task_id})


@app.get("/v1/goals")
@require_auth
def list_goals():
    include_deleted = request.args.get("include_deleted", "false").lower() == "true"
    db = connect()

    query = "SELECT * FROM goals WHERE user_id=?"
    if not include_deleted:
        query += " AND deleted_at IS NULL"

    rows = db.execute(query + " ORDER BY updated_at DESC", (g.user["id"],)).fetchall()
    db.close()
    return jsonify([goal_dict(x) for x in rows])


@app.post("/v1/goals")
@require_auth
def create_goal():
    data = body()
    values = validate_record(data, GOAL_FIELDS)
    if not values:
        return error("Invalid goal data", 422)

    db = connect()
    item = db.execute(
        "SELECT * FROM goals WHERE user_id=? AND client_id=?",
        (g.user["id"], values["client_id"])
    ).fetchone()

    timestamp = epoch()

    if item:
        db.execute("""
            UPDATE goals SET title=?,description=?,category=?,target_date=?,
            status=?,updated_at=?,deleted_at=NULL,version=version+1
            WHERE id=? AND user_id=?
        """, (
            values["title"], values["description"], values["category"],
            values["target_date"], values["status"], timestamp,
            item["id"], g.user["id"]
        ))
        item_id = item["id"]
    else:
        item_id = str(uuid4())
        created_at = data.get("created_at") or timestamp
        if not isinstance(created_at, int):
            created_at = timestamp

        db.execute("""
            INSERT INTO goals(
                id,user_id,client_id,title,description,category,
                target_date,status,created_at,updated_at
            ) VALUES(?,?,?,?,?,?,?,?,?,?)
        """, (
            item_id, g.user["id"], values["client_id"],
            values["title"], values["description"], values["category"],
            values["target_date"], values["status"], created_at, timestamp
        ))

    db.commit()
    row = db.execute("SELECT * FROM goals WHERE id=?", (item_id,)).fetchone()
    db.close()
    return jsonify(goal_dict(row))


@app.put("/v1/goals/<goal_id>")
@require_auth
def update_goal(goal_id):
    data = body()
    values = validate_record(data, GOAL_FIELDS)
    if not values:
        return error("Invalid goal data", 422)

    db = connect()
    item = db.execute(
        "SELECT id FROM goals WHERE id=? AND user_id=?",
        (goal_id, g.user["id"])
    ).fetchone()

    if not item:
        db.close()
        return error("Goal not found", 404)

    db.execute("""
        UPDATE goals SET client_id=?,title=?,description=?,category=?,
        target_date=?,status=?,updated_at=?,deleted_at=NULL,
        version=version+1 WHERE id=? AND user_id=?
    """, (
        values["client_id"], values["title"], values["description"],
        values["category"], values["target_date"], values["status"],
        epoch(), goal_id, g.user["id"]
    ))

    db.commit()
    row = db.execute("SELECT * FROM goals WHERE id=?", (goal_id,)).fetchone()
    db.close()
    return jsonify(goal_dict(row))


@app.delete("/v1/goals/<goal_id>")
@require_auth
def delete_goal(goal_id):
    db = connect()
    timestamp = epoch()

    result = db.execute("""
        UPDATE goals SET deleted_at=?,updated_at=?,version=version+1
        WHERE id=? AND user_id=?
    """, (timestamp, timestamp, goal_id, g.user["id"]))

    db.commit()
    db.close()

    if result.rowcount == 0:
        return error("Goal not found", 404)

    return jsonify({"success": True, "id": goal_id})


@app.get("/v1/sync/snapshot")
@require_auth
def sync_snapshot():
    db = connect()
    tasks = db.execute(
        "SELECT * FROM tasks WHERE user_id=?", (g.user["id"],)
    ).fetchall()
    goals = db.execute(
        "SELECT * FROM goals WHERE user_id=?", (g.user["id"],)
    ).fetchall()
    db.close()

    return jsonify({
        "server_time": epoch(),
        "tasks": [task_dict(x) for x in tasks],
        "goals": [goal_dict(x) for x in goals]
    })


if __name__ == "__main__":
    app.run(host="127.0.0.1", port=8000)
