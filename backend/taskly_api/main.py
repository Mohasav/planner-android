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
        created_at BIGINT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS user_sessions (
        token_hash TEXT PRIMARY KEY,
        user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        expires_at BIGINT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS tasks (
        id TEXT PRIMARY KEY,
        user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        client_id TEXT NOT NULL,
        title TEXT NOT NULL,
        description TEXT NOT NULL DEFAULT '',
        due_date BIGINT,
        scheduled_time TEXT,
        priority TEXT NOT NULL DEFAULT 'NORMAL',
        is_completed INTEGER NOT NULL DEFAULT 0,
        goal_id TEXT,
        created_at BIGINT NOT NULL,
        updated_at BIGINT NOT NULL,
        deleted_at BIGINT,
        completed_at BIGINT,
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
        target_date BIGINT,
        status TEXT NOT NULL DEFAULT 'ACTIVE',
        created_at BIGINT NOT NULL,
        updated_at BIGINT NOT NULL,
        deleted_at BIGINT,
        completed_at BIGINT,
        version INTEGER NOT NULL DEFAULT 1,
        UNIQUE(user_id, client_id)
    );

    CREATE TABLE IF NOT EXISTS integration_keys (
        id TEXT PRIMARY KEY,
        user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
        name TEXT NOT NULL,
        token_hash TEXT NOT NULL UNIQUE,
        token_prefix TEXT NOT NULL,
        scopes TEXT NOT NULL,
        created_at BIGINT NOT NULL,
        last_used_at BIGINT,
        revoked_at BIGINT
    );

    CREATE INDEX IF NOT EXISTS idx_tasks_user ON tasks(user_id);
    CREATE INDEX IF NOT EXISTS idx_goals_user ON goals(user_id);
    CREATE INDEX IF NOT EXISTS idx_sessions_user ON user_sessions(user_id);

    CREATE INDEX IF NOT EXISTS idx_integration_keys_user ON integration_keys(user_id);
    """)
    # Safe, idempotent upgrades for existing Taskly databases.
    if DATABASE_URL:
        db.execute("ALTER TABLE tasks ADD COLUMN IF NOT EXISTS completed_at BIGINT")
        db.execute("ALTER TABLE goals ADD COLUMN IF NOT EXISTS completed_at BIGINT")
        db.execute("ALTER TABLE users ALTER COLUMN created_at TYPE BIGINT")
        db.execute("ALTER TABLE user_sessions ALTER COLUMN expires_at TYPE BIGINT")

        # Upgrade legacy integration key schemas without dropping old columns.
        for statement in (
            "ALTER TABLE integration_keys ADD COLUMN IF NOT EXISTS id TEXT",
            "ALTER TABLE integration_keys ADD COLUMN IF NOT EXISTS name TEXT",
            "ALTER TABLE integration_keys ADD COLUMN IF NOT EXISTS token_hash TEXT",
            "ALTER TABLE integration_keys ADD COLUMN IF NOT EXISTS token_prefix TEXT",
            "ALTER TABLE integration_keys ADD COLUMN IF NOT EXISTS scopes TEXT",
            "ALTER TABLE integration_keys ADD COLUMN IF NOT EXISTS revoked_at BIGINT",
            "ALTER TABLE integration_keys ADD COLUMN IF NOT EXISTS key_hash TEXT",
            "ALTER TABLE integration_keys ADD COLUMN IF NOT EXISTS label TEXT",
        ):
            db.execute(statement)

        db.execute("""
            UPDATE integration_keys
            SET id = COALESCE(NULLIF(id, ''), md5(COALESCE(key_hash, token_hash, '') || ':' || user_id)),
                token_hash = COALESCE(NULLIF(token_hash, ''), key_hash),
                key_hash = COALESCE(NULLIF(key_hash, ''), token_hash),
                name = COALESCE(NULLIF(name, ''), NULLIF(label, ''), 'ChatGPT'),
                label = COALESCE(NULLIF(label, ''), NULLIF(name, ''), 'ChatGPT'),
                token_prefix = COALESCE(NULLIF(token_prefix, ''), left(COALESCE(token_hash, key_hash, ''), 16)),
                scopes = COALESCE(NULLIF(scopes, ''), '["read","write"]')
        """)

        db.execute("ALTER TABLE integration_keys ALTER COLUMN id SET NOT NULL")
        db.execute("ALTER TABLE integration_keys ALTER COLUMN name SET DEFAULT 'ChatGPT'")
        db.execute("ALTER TABLE integration_keys ALTER COLUMN name SET NOT NULL")
        db.execute("ALTER TABLE integration_keys ALTER COLUMN token_hash SET NOT NULL")
        db.execute("ALTER TABLE integration_keys ALTER COLUMN token_prefix SET DEFAULT ''")
        db.execute("ALTER TABLE integration_keys ALTER COLUMN token_prefix SET NOT NULL")
        db.execute("""ALTER TABLE integration_keys ALTER COLUMN scopes SET DEFAULT '["read","write"]'""")
        db.execute("ALTER TABLE integration_keys ALTER COLUMN scopes SET NOT NULL")

        db.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_integration_keys_id ON integration_keys(id)")
        db.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_integration_keys_token_hash ON integration_keys(token_hash)")

        for table, columns in {
            "tasks": ("due_date", "created_at", "updated_at", "deleted_at", "completed_at"),
            "goals": ("target_date", "created_at", "updated_at", "deleted_at", "completed_at"),
            "integration_keys": ("created_at", "last_used_at", "revoked_at"),
        }.items():
            for column in columns:
                db.execute(f"ALTER TABLE {table} ALTER COLUMN {column} TYPE BIGINT")

    else:
        # SQLite upgrades, including databases with the older key_hash schema.
        for table in ("tasks", "goals"):
            columns = db.execute(f"PRAGMA table_info({table})").fetchall()
            if columns and "completed_at" not in {row["name"] for row in columns}:
                db.execute(f"ALTER TABLE {table} ADD COLUMN completed_at BIGINT")

        columns = {
            row["name"]
            for row in db.execute("PRAGMA table_info(integration_keys)").fetchall()
        }

        additions = {
            "id": "TEXT",
            "name": "TEXT",
            "token_hash": "TEXT",
            "token_prefix": "TEXT",
            "scopes": "TEXT",
            "revoked_at": "BIGINT",
            "key_hash": "TEXT",
            "label": "TEXT",
        }

        for column, sql_type in additions.items():
            if column not in columns:
                db.execute(f"ALTER TABLE integration_keys ADD COLUMN {column} {sql_type}")

        rows = db.execute("SELECT rowid AS _rowid_, * FROM integration_keys").fetchall()
        for row in rows:
            token_hash = row["token_hash"] or row["key_hash"]
            key_hash = row["key_hash"] or token_hash
            db.execute("""
                UPDATE integration_keys
                SET id = ?, name = ?, token_hash = ?, token_prefix = ?,
                    scopes = ?, key_hash = ?, label = ?
                WHERE rowid = ?
            """, (
                row["id"] or str(uuid4()),
                row["name"] or row["label"] or "ChatGPT",
                token_hash,
                row["token_prefix"] or (token_hash or "")[:16],
                row["scopes"] or '["read","write"]',
                key_hash,
                row["label"] or row["name"] or "ChatGPT",
                row["_rowid_"],
            ))

        db.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_integration_keys_id ON integration_keys(id)")
        db.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_integration_keys_token_hash ON integration_keys(token_hash)")

    # Create the audit table only after integration_keys.id is available.
    db.execute("""
        CREATE TABLE IF NOT EXISTS integration_audit (
            id TEXT PRIMARY KEY,
            user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            key_id TEXT REFERENCES integration_keys(id) ON DELETE SET NULL,
            action TEXT NOT NULL,
            resource_type TEXT NOT NULL,
            resource_client_id TEXT,
            occurred_at BIGINT NOT NULL
        )
    """)

    db.execute("CREATE INDEX IF NOT EXISTS idx_integration_keys_user ON integration_keys(user_id)")
    db.execute("CREATE INDEX IF NOT EXISTS idx_integration_audit_user ON integration_audit(user_id, occurred_at)")

    if DATABASE_URL:
        db.execute("ALTER TABLE integration_audit ALTER COLUMN occurred_at TYPE BIGINT")

    db.commit()
    db.close()


initialize()
    if DATABASE_URL:
        # Existing Postgres installations may have used 32-bit INTEGER for
        # Unix-millisecond timestamps. Widen every timestamp/date column safely.
        db.execute("ALTER TABLE tasks ADD COLUMN IF NOT EXISTS completed_at BIGINT")
        db.execute("ALTER TABLE goals ADD COLUMN IF NOT EXISTS completed_at BIGINT")
        db.execute("ALTER TABLE users ALTER COLUMN created_at TYPE BIGINT")
        db.execute("ALTER TABLE user_sessions ALTER COLUMN expires_at TYPE BIGINT")
        for table, columns in {
            "tasks": ("due_date", "created_at", "updated_at", "deleted_at", "completed_at"),
            "goals": ("target_date", "created_at", "updated_at", "deleted_at", "completed_at"),
            "integration_keys": ("created_at", "last_used_at", "revoked_at"),
            "integration_audit": ("occurred_at",),
        }.items():
            for column in columns:
                db.execute(f"ALTER TABLE {table} ALTER COLUMN {column} TYPE BIGINT")
    else:
        for table in ("tasks", "goals"):
            columns = db.execute(f"PRAGMA table_info({table})").fetchall()
            if columns and "completed_at" not in {row["name"] for row in columns}:
                db.execute(f"ALTER TABLE {table} ADD COLUMN completed_at BIGINT")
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
        if key == "goal_id":
            if value is not None and not isinstance(value, (str, int)):
                return None
        elif value is not None and (not isinstance(value, int) or isinstance(value, bool)):
            return None
        result[key] = value

    if is_task:
        completed = data.get("is_completed", False)
        if not isinstance(completed, bool):
            return None
        result["is_completed"] = int(completed)
        result["priority"] = result["priority"] or "NORMAL"
        if result["priority"] not in ("LOW", "NORMAL", "HIGH"):
            return None
    else:
        result["category"] = result["category"] or "PERSONAL"
        result["status"] = result["status"] or "ACTIVE"
        if result["status"] not in ("ACTIVE", "COMPLETED", "PAUSED"):
            return None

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


@app.post("/v1/sync/push")
@require_auth
def sync_push():
    data = body()
    if not data:
        return error("JSON body required", 400)
    incoming_tasks = data.get("tasks", [])
    incoming_goals = data.get("goals", [])
    if not isinstance(incoming_tasks, list) or not isinstance(incoming_goals, list):
        return error("tasks and goals must be arrays", 422)
    if len(incoming_tasks) > 100 or len(incoming_goals) > 100:
        return error("A sync batch may contain at most 100 tasks and 100 goals", 422)

    db = connect()
    accepted_tasks, accepted_goals = [], []
    conflicts = {"tasks": [], "goals": []}
    timestamp = epoch()

    for item in incoming_tasks:
        values = validate_record(item, TASK_FIELDS, True)
        if not values:
            db.close()
            return error("Invalid task in sync batch", 422)
        created_at = item.get("created_at") if isinstance(item.get("created_at"), int) else timestamp
        updated_at = item.get("updated_at") if isinstance(item.get("updated_at"), int) else timestamp
        deleted_at = item.get("deleted_at") if isinstance(item.get("deleted_at"), int) else None
        completed_at = item.get("completed_at") if isinstance(item.get("completed_at"), int) else None
        existing = db.execute("SELECT * FROM tasks WHERE user_id=? AND client_id=?", (g.user["id"], values["client_id"])).fetchone()
        if existing and int(existing["updated_at"] or 0) > updated_at:
            conflicts["tasks"].append(values["client_id"])
            continue
        if existing:
            db.execute("""UPDATE tasks SET title=?,description=?,due_date=?,scheduled_time=?,priority=?,is_completed=?,goal_id=?,created_at=?,updated_at=?,deleted_at=?,completed_at=?,version=version+1 WHERE id=? AND user_id=?""", (
                values["title"], values["description"], values["due_date"], values["scheduled_time"], values["priority"], values["is_completed"], values["goal_id"], created_at, updated_at, deleted_at, completed_at, existing["id"], g.user["id"]))
        else:
            db.execute("""INSERT INTO tasks(id,user_id,client_id,title,description,due_date,scheduled_time,priority,is_completed,goal_id,created_at,updated_at,deleted_at,completed_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)""", (
                str(uuid4()), g.user["id"], values["client_id"], values["title"], values["description"], values["due_date"], values["scheduled_time"], values["priority"], values["is_completed"], values["goal_id"], created_at, updated_at, deleted_at, completed_at))
        accepted_tasks.append(values["client_id"])

    for item in incoming_goals:
        values = validate_record(item, GOAL_FIELDS)
        if not values:
            db.close()
            return error("Invalid goal in sync batch", 422)
        created_at = item.get("created_at") if isinstance(item.get("created_at"), int) else timestamp
        updated_at = item.get("updated_at") if isinstance(item.get("updated_at"), int) else timestamp
        deleted_at = item.get("deleted_at") if isinstance(item.get("deleted_at"), int) else None
        completed_at = item.get("completed_at") if isinstance(item.get("completed_at"), int) else None
        existing = db.execute("SELECT * FROM goals WHERE user_id=? AND client_id=?", (g.user["id"], values["client_id"])).fetchone()
        if existing and int(existing["updated_at"] or 0) > updated_at:
            conflicts["goals"].append(values["client_id"])
            continue
        if existing:
            db.execute("""UPDATE goals SET title=?,description=?,category=?,target_date=?,status=?,created_at=?,updated_at=?,deleted_at=?,completed_at=?,version=version+1 WHERE id=? AND user_id=?""", (
                values["title"], values["description"], values["category"], values["target_date"], values["status"], created_at, updated_at, deleted_at, completed_at, existing["id"], g.user["id"]))
        else:
            db.execute("""INSERT INTO goals(id,user_id,client_id,title,description,category,target_date,status,created_at,updated_at,deleted_at,completed_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)""", (
                str(uuid4()), g.user["id"], values["client_id"], values["title"], values["description"], values["category"], values["target_date"], values["status"], created_at, updated_at, deleted_at, completed_at))
        accepted_goals.append(values["client_id"])

    db.commit()
    db.close()
    return jsonify({"server_time": timestamp, "accepted": {"tasks": accepted_tasks, "goals": accepted_goals}, "conflicts": conflicts})


def integration_key_auth(required_scope):
    def decorator(fn):
        @wraps(fn)
        def wrapped(*args, **kwargs):
            header = request.headers.get("Authorization", "")
            if not header.startswith("Bearer tly_live_"):
                return error("A Taskly integration API key is required", 401)
            token = header[7:].strip()
            digest = hashlib.sha256(token.encode()).hexdigest()
            db = connect()
            row = db.execute("""SELECT k.id,k.user_id,k.scopes,k.revoked_at,u.email FROM integration_keys k JOIN users u ON u.id=k.user_id WHERE k.token_hash=?""", (digest,)).fetchone()
            if not row or row["revoked_at"] is not None:
                db.close()
                return error("Invalid or revoked integration key", 401)
            import json
            try:
                scopes = json.loads(row["scopes"])
            except (TypeError, ValueError):
                scopes = []
            if required_scope not in scopes:
                db.close()
                return error("This integration key does not have the required scope", 403)
            db.execute("UPDATE integration_keys SET last_used_at=? WHERE id=?", (epoch(), row["id"]))
            db.commit()
            db.close()
            g.user = {"id": row["user_id"], "email": row["email"]}
            g.integration_key_id = row["id"]
            return fn(*args, **kwargs)
        return wrapped
    return decorator


def record_integration_audit(user_id, action, resource_type, client_id=None):
    db = connect()
    db.execute(
        "INSERT INTO integration_audit(id,user_id,key_id,action,resource_type,resource_client_id,occurred_at) VALUES(?,?,?,?,?,?,?)",
        (str(uuid4()), user_id, getattr(g, "integration_key_id", None), action, resource_type, client_id, epoch())
    )
    db.commit()
    db.close()


@app.post("/v1/integrations/chatgpt/keys")
@require_auth
def create_chatgpt_key():
    import json
    data = body() or {}
    name = valid_text(data, "name", 80, True)
    scopes = data.get("scopes", ["read"])
    if not name or not isinstance(scopes, list) or not scopes or any(x not in ("read", "write") for x in scopes):
        return error("Provide a key name and valid read/write scopes", 422)
    scopes = sorted(set(scopes))
    raw = "tly_live_" + secrets.token_urlsafe(36)
    key_id = str(uuid4())
    timestamp = epoch()
    db = connect()
    db.execute("INSERT INTO integration_keys(id,user_id,name,token_hash,token_prefix,scopes,created_at) VALUES(?,?,?,?,?,?,?)", (
        key_id, g.user["id"], name, hashlib.sha256(raw.encode()).hexdigest(), raw[:16], json.dumps(scopes), timestamp))
    db.commit()
    db.close()
    return jsonify({"id": key_id, "name": name, "api_key": raw, "prefix": raw[:16], "scopes": scopes, "created_at": timestamp, "warning": "Copy this key now. It cannot be retrieved again."}), 201


@app.get("/v1/integrations/chatgpt/keys")
@require_auth
def list_chatgpt_keys():
    import json
    db = connect()
    rows = db.execute("SELECT id,name,token_prefix,scopes,created_at,last_used_at,revoked_at FROM integration_keys WHERE user_id=? ORDER BY created_at DESC", (g.user["id"],)).fetchall()
    db.close()
    result = []
    for row in rows:
        item = dict(row)
        try: item["scopes"] = json.loads(item["scopes"])
        except (TypeError, ValueError): item["scopes"] = []
        item["prefix"] = item.pop("token_prefix")
        result.append(item)
    return jsonify(result)


@app.delete("/v1/integrations/chatgpt/keys/<key_id>")
@require_auth
def revoke_chatgpt_key(key_id):
    db = connect()
    result = db.execute("UPDATE integration_keys SET revoked_at=? WHERE id=? AND user_id=? AND revoked_at IS NULL", (epoch(), key_id, g.user["id"]))
    db.commit()
    db.close()
    if result.rowcount == 0:
        return error("Integration key not found or already revoked", 404)
    return jsonify({"success": True, "id": key_id})


@app.get("/v1/integrations/chatgpt/tasks")
@integration_key_auth("read")
def chatgpt_tasks():
    db = connect()
    rows = db.execute("SELECT * FROM tasks WHERE user_id=? AND deleted_at IS NULL ORDER BY updated_at DESC", (g.user["id"],)).fetchall()
    db.close()
    return jsonify([task_dict(row) for row in rows])


@app.get("/v1/integrations/chatgpt/goals")
@integration_key_auth("read")
def chatgpt_goals():
    db = connect()
    rows = db.execute("SELECT * FROM goals WHERE user_id=? AND deleted_at IS NULL ORDER BY updated_at DESC", (g.user["id"],)).fetchall()
    db.close()
    return jsonify([goal_dict(row) for row in rows])


@app.post("/v1/integrations/chatgpt/tasks")
@integration_key_auth("write")
def chatgpt_create_task():
    data = body()
    values = validate_record(data, TASK_FIELDS, True)
    if not values:
        return error("Invalid task data", 422)
    timestamp = epoch()
    db = connect()
    existing = db.execute("SELECT * FROM tasks WHERE user_id=? AND client_id=?", (g.user["id"], values["client_id"])).fetchone()
    if existing:
        db.close()
        return error("A task with this client_id already exists; use PUT to update it", 409)
    item_id = str(uuid4())
    db.execute("INSERT INTO tasks(id,user_id,client_id,title,description,due_date,scheduled_time,priority,is_completed,goal_id,created_at,updated_at,completed_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)", (
        item_id, g.user["id"], values["client_id"], values["title"], values["description"], values["due_date"], values["scheduled_time"], values["priority"], values["is_completed"], values["goal_id"], timestamp, timestamp, timestamp if values["is_completed"] else None))
    db.commit()
    row = db.execute("SELECT * FROM tasks WHERE id=?", (item_id,)).fetchone()
    db.close()
    record_integration_audit(g.user["id"], "create", "task", values["client_id"])
    return jsonify(task_dict(row)), 201


@app.put("/v1/integrations/chatgpt/tasks/<client_id>")
@integration_key_auth("write")
def chatgpt_update_task(client_id):
    data = body()
    values = validate_record(data, TASK_FIELDS, True)
    if not values or values["client_id"] != client_id:
        return error("Invalid task data or client_id mismatch", 422)
    db = connect()
    result = db.execute("UPDATE tasks SET title=?,description=?,due_date=?,scheduled_time=?,priority=?,is_completed=?,goal_id=?,updated_at=?,completed_at=?,version=version+1 WHERE user_id=? AND client_id=? AND deleted_at IS NULL", (
        values["title"], values["description"], values["due_date"], values["scheduled_time"], values["priority"], values["is_completed"], values["goal_id"], epoch(), epoch() if values["is_completed"] else None, g.user["id"], client_id))
    if result.rowcount == 0:
        db.close()
        return error("Task not found", 404)
    row = db.execute("SELECT * FROM tasks WHERE user_id=? AND client_id=?", (g.user["id"], client_id)).fetchone()
    db.commit()
    db.close()
    record_integration_audit(g.user["id"], "update", "task", client_id)
    return jsonify(task_dict(row))


@app.post("/v1/integrations/chatgpt/goals")
@integration_key_auth("write")
def chatgpt_create_goal():
    data = body()
    values = validate_record(data, GOAL_FIELDS)
    if not values:
        return error("Invalid goal data", 422)
    timestamp = epoch()
    db = connect()
    existing = db.execute("SELECT id FROM goals WHERE user_id=? AND client_id=?", (g.user["id"], values["client_id"])).fetchone()
    if existing:
        db.close()
        return error("A goal with this client_id already exists; use PUT to update it", 409)
    item_id = str(uuid4())
    db.execute("INSERT INTO goals(id,user_id,client_id,title,description,category,target_date,status,created_at,updated_at,completed_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)", (
        item_id, g.user["id"], values["client_id"], values["title"], values["description"], values["category"], values["target_date"], values["status"], timestamp, timestamp, timestamp if values["status"] == "COMPLETED" else None))
    db.commit()
    row = db.execute("SELECT * FROM goals WHERE id=?", (item_id,)).fetchone()
    db.close()
    record_integration_audit(g.user["id"], "create", "goal", values["client_id"])
    return jsonify(goal_dict(row)), 201


@app.put("/v1/integrations/chatgpt/goals/<client_id>")
@integration_key_auth("write")
def chatgpt_update_goal(client_id):
    data = body()
    values = validate_record(data, GOAL_FIELDS)
    if not values or values["client_id"] != client_id:
        return error("Invalid goal data or client_id mismatch", 422)
    db = connect()
    result = db.execute("UPDATE goals SET title=?,description=?,category=?,target_date=?,status=?,updated_at=?,completed_at=?,version=version+1 WHERE user_id=? AND client_id=? AND deleted_at IS NULL", (
        values["title"], values["description"], values["category"], values["target_date"], values["status"], epoch(), epoch() if values["status"] == "COMPLETED" else None, g.user["id"], client_id))
    if result.rowcount == 0:
        db.close()
        return error("Goal not found", 404)
    row = db.execute("SELECT * FROM goals WHERE user_id=? AND client_id=?", (g.user["id"], client_id)).fetchone()
    db.commit()
    db.close()
    record_integration_audit(g.user["id"], "update", "goal", client_id)
    return jsonify(goal_dict(row))


@app.delete("/v1/integrations/chatgpt/tasks/<client_id>")
@integration_key_auth("write")
def chatgpt_delete_task(client_id):
    timestamp = epoch()
    db = connect()
    result = db.execute("UPDATE tasks SET deleted_at=?,updated_at=?,version=version+1 WHERE user_id=? AND client_id=? AND deleted_at IS NULL", (timestamp, timestamp, g.user["id"], client_id))
    db.commit()
    db.close()
    if result.rowcount == 0:
        return error("Task not found", 404)
    record_integration_audit(g.user["id"], "delete", "task", client_id)
    return jsonify({"success": True, "client_id": client_id})


@app.delete("/v1/integrations/chatgpt/goals/<client_id>")
@integration_key_auth("write")
def chatgpt_delete_goal(client_id):
    timestamp = epoch()
    db = connect()
    result = db.execute("UPDATE goals SET deleted_at=?,updated_at=?,version=version+1 WHERE user_id=? AND client_id=? AND deleted_at IS NULL", (timestamp, timestamp, g.user["id"], client_id))
    db.commit()
    db.close()
    if result.rowcount == 0:
        return error("Goal not found", 404)
    record_integration_audit(g.user["id"], "delete", "goal", client_id)
    return jsonify({"success": True, "client_id": client_id})


@app.get("/v1/integrations/chatgpt/audit")
@integration_key_auth("read")
def chatgpt_audit():
    db = connect()
    rows = db.execute("SELECT action,resource_type,resource_client_id,occurred_at FROM integration_audit WHERE user_id=? ORDER BY occurred_at DESC LIMIT 100", (g.user["id"],)).fetchall()
    db.close()
    return jsonify([dict(row) for row in rows])


@app.get("/v1/integrations/chatgpt/openapi.json")
def chatgpt_openapi():
    spec = {
        "openapi": "3.1.0",
        "info": {"title": "Taskly Personal Planner API", "version": "1.0.0", "description": "Read and manage the authenticated user's Taskly tasks and goals. Use a Taskly integration API key with explicit read and/or write scopes."},
        "servers": [{"url": os.getenv("TASKLY_PUBLIC_URL", request.url_root.rstrip("/"))}],
        "security": [{"TasklyBearer": []}],
        "paths": {
            "/v1/integrations/chatgpt/tasks": {
                "get": {"operationId": "listTasks", "summary": "Read active Taskly tasks", "responses": {"200": {"description": "Tasks"}}},
                "post": {"operationId": "createTask", "summary": "Create a Taskly task", "requestBody": {"required": True, "content": {"application/json": {"schema": {"$ref": "#/components/schemas/TaskInput"}}}}, "responses": {"201": {"description": "Created task"}}}
            },
            "/v1/integrations/chatgpt/tasks/{client_id}": {
                "put": {"operationId": "updateTask", "summary": "Update a Taskly task", "parameters": [{"name": "client_id", "in": "path", "required": True, "schema": {"type": "string"}}], "requestBody": {"required": True, "content": {"application/json": {"schema": {"$ref": "#/components/schemas/TaskInput"}}}}, "responses": {"200": {"description": "Updated task"}}},
                "delete": {"operationId": "deleteTask", "summary": "Delete a Taskly task", "parameters": [{"name": "client_id", "in": "path", "required": True, "schema": {"type": "string"}}], "responses": {"200": {"description": "Deleted task"}}}
            },
            "/v1/integrations/chatgpt/goals": {
                "get": {"operationId": "listGoals", "summary": "Read active Taskly goals", "responses": {"200": {"description": "Goals"}}},
                "post": {"operationId": "createGoal", "summary": "Create a Taskly goal", "requestBody": {"required": True, "content": {"application/json": {"schema": {"$ref": "#/components/schemas/GoalInput"}}}}, "responses": {"201": {"description": "Created goal"}}}
            },
            "/v1/integrations/chatgpt/goals/{client_id}": {
                "put": {"operationId": "updateGoal", "summary": "Update a Taskly goal", "parameters": [{"name": "client_id", "in": "path", "required": True, "schema": {"type": "string"}}], "requestBody": {"required": True, "content": {"application/json": {"schema": {"$ref": "#/components/schemas/GoalInput"}}}}, "responses": {"200": {"description": "Updated goal"}}},
                "delete": {"operationId": "deleteGoal", "summary": "Delete a Taskly goal", "parameters": [{"name": "client_id", "in": "path", "required": True, "schema": {"type": "string"}}], "responses": {"200": {"description": "Deleted goal"}}}
            },
            "/v1/integrations/chatgpt/audit": {"get": {"operationId": "listIntegrationAudit", "summary": "Read recent changes made through the ChatGPT integration", "responses": {"200": {"description": "Recent integration activity"}}}}
        },
        "components": {"securitySchemes": {"TasklyBearer": {"type": "http", "scheme": "bearer"}}, "schemas": {
            "TaskInput": {"type": "object", "required": ["client_id", "title"], "properties": {"client_id": {"type": "string"}, "title": {"type": "string"}, "description": {"type": "string"}, "due_date": {"type": ["integer", "null"]}, "scheduled_time": {"type": ["string", "null"]}, "priority": {"type": "string", "enum": ["LOW", "NORMAL", "HIGH"]}, "is_completed": {"type": "boolean"}, "goal_id": {"type": ["string", "null"]}}},
            "GoalInput": {"type": "object", "required": ["client_id", "title"], "properties": {"client_id": {"type": "string"}, "title": {"type": "string"}, "description": {"type": "string"}, "category": {"type": "string"}, "target_date": {"type": ["integer", "null"]}, "status": {"type": "string", "enum": ["ACTIVE", "COMPLETED", "PAUSED"]}}}
        }}
    }
    return jsonify(spec)


if __name__ == "__main__":
    app.run(host="127.0.0.1", port=8000)
