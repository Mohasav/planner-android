"""Taskly remote MCP tools.

All tool calls authenticate with a Taskly integration key and scope every query
to the account that owns that key. Never trust user IDs supplied by an MCP client.
"""
from __future__ import annotations

import hashlib
import json
from typing import Any
from uuid import uuid4

from mcp.server import MCPServer
from mcp.server.mcpserver import Context

from . import main as api

mcp = MCPServer(
    "Taskly",
    instructions=(
        "Manage only the authenticated user's Taskly tasks and goals. "
        "Use list_tasks/list_goals before changing existing records. "
        "Never claim a change succeeded unless the tool returns success."
    ),
)


def authenticate_headers(headers: dict[str, str] | Any, required_scope: str) -> dict[str, str]:
    """Validate a Taskly integration key and return its server-side identity."""
    normalized = {str(k).lower(): str(v) for k, v in (headers or {}).items()}
    authorization = normalized.get("authorization", "")
    if not authorization.startswith("Bearer tly_live_"):
        raise PermissionError("A Taskly integration API key is required.")

    token = authorization[7:].strip()
    if not token or len(token) > 500:
        raise PermissionError("Invalid Taskly integration API key.")

    digest = hashlib.sha256(token.encode()).hexdigest()
    db = api.connect()
    try:
        row = db.execute(
            """SELECT k.id, k.user_id, k.scopes, k.revoked_at, u.email
               FROM integration_keys k
               JOIN users u ON u.id = k.user_id
               WHERE k.token_hash = ?""",
            (digest,),
        ).fetchone()
        if not row or row["revoked_at"] is not None:
            raise PermissionError("Invalid or revoked Taskly integration key.")

        try:
            scopes = json.loads(row["scopes"])
        except (TypeError, ValueError):
            scopes = []

        if required_scope not in scopes:
            raise PermissionError(
                f"This Taskly key does not have the required '{required_scope}' scope."
            )

        db.execute(
            "UPDATE integration_keys SET last_used_at=? WHERE id=?",
            (api.epoch(), row["id"]),
        )
        db.commit()
        return {"user_id": row["user_id"], "key_id": row["id"], "email": row["email"]}
    finally:
        db.close()


def _identity(ctx: Context, scope: str) -> dict[str, str]:
    return authenticate_headers(ctx.headers or {}, scope)


def _audit(identity: dict[str, str], action: str, resource: str, client_id: str | None = None) -> None:
    db = api.connect()
    try:
        db.execute(
            """INSERT INTO integration_audit
               (id,user_id,key_id,action,resource_type,resource_client_id,occurred_at)
               VALUES(?,?,?,?,?,?,?)""",
            (
                str(uuid4()), identity["user_id"], identity["key_id"],
                action, resource, client_id, api.epoch(),
            ),
        )
        db.commit()
    finally:
        db.close()


def _as_task(row: Any) -> dict[str, Any]:
    item = dict(row)
    item["is_completed"] = bool(item["is_completed"])
    return item


@mcp.tool()
def list_tasks(ctx: Context, include_completed: bool = True, limit: int = 50) -> list[dict[str, Any]]:
    """List the authenticated user's active tasks, newest updated first."""
    identity = _identity(ctx, "read")
    limit = max(1, min(int(limit), 100))
    query = "SELECT * FROM tasks WHERE user_id=? AND deleted_at IS NULL"
    params: list[Any] = [identity["user_id"]]
    if not include_completed:
        query += " AND is_completed=0"
    query += " ORDER BY updated_at DESC LIMIT ?"
    params.append(limit)
    db = api.connect()
    try:
        return [_as_task(row) for row in db.execute(query, params).fetchall()]
    finally:
        db.close()


@mcp.tool()
def list_goals(ctx: Context, include_completed: bool = True, limit: int = 50) -> list[dict[str, Any]]:
    """List the authenticated user's active goals."""
    identity = _identity(ctx, "read")
    limit = max(1, min(int(limit), 100))
    query = "SELECT * FROM goals WHERE user_id=? AND deleted_at IS NULL"
    params: list[Any] = [identity["user_id"]]
    if not include_completed:
        query += " AND status!='COMPLETED'"
    query += " ORDER BY updated_at DESC LIMIT ?"
    params.append(limit)
    db = api.connect()
    try:
        return [dict(row) for row in db.execute(query, params).fetchall()]
    finally:
        db.close()


@mcp.tool()
def create_task(
    ctx: Context,
    title: str,
    description: str = "",
    priority: str = "NORMAL",
    due_date: int | None = None,
    scheduled_time: str = "",
    goal_id: str | None = None,
) -> dict[str, Any]:
    """Create a task in the authenticated user's Taskly account."""
    identity = _identity(ctx, "write")
    title = title.strip()
    description = description.strip()
    priority = priority.upper().strip()
    scheduled_time = scheduled_time.strip()
    if not title or len(title) > 300 or len(description) > 10000:
        raise ValueError("Title is required (maximum 300 characters); description maximum is 10,000.")
    if priority not in {"LOW", "NORMAL", "HIGH"}:
        raise ValueError("Priority must be LOW, NORMAL or HIGH.")
    if due_date is not None and (not isinstance(due_date, int) or isinstance(due_date, bool)):
        raise ValueError("due_date must be a Unix timestamp in milliseconds or null.")
    if len(scheduled_time) > 20:
        raise ValueError("scheduled_time must be 20 characters or fewer.")

    timestamp = api.epoch()
    client_id = str(uuid4())
    item_id = str(uuid4())
    db = api.connect()
    try:
        if goal_id is not None:
            goal = db.execute(
                "SELECT id FROM goals WHERE id=? AND user_id=? AND deleted_at IS NULL",
                (goal_id, identity["user_id"]),
            ).fetchone()
            if not goal:
                raise ValueError("goal_id must identify an active goal owned by this account.")
        db.execute(
            """INSERT INTO tasks
               (id,user_id,client_id,title,description,due_date,scheduled_time,
                priority,is_completed,goal_id,created_at,updated_at)
               VALUES(?,?,?,?,?,?,?,?,?,?,?,?)""",
            (
                item_id, identity["user_id"], client_id, title, description,
                due_date, scheduled_time, priority, 0, goal_id, timestamp, timestamp,
            ),
        )
        db.commit()
        row = db.execute("SELECT * FROM tasks WHERE id=? AND user_id=?", (item_id, identity["user_id"])).fetchone()
        result = _as_task(row)
    finally:
        db.close()
    _audit(identity, "create", "task", client_id)
    return result


@mcp.tool()
def update_task(
    ctx: Context,
    client_id: str,
    title: str | None = None,
    description: str | None = None,
    priority: str | None = None,
    due_date: int | None = None,
    scheduled_time: str | None = None,
) -> dict[str, Any]:
    """Update the supplied fields on one of the user's tasks."""
    identity = _identity(ctx, "write")
    if not client_id or len(client_id) > 100:
        raise ValueError("A valid client_id is required.")
    updates: dict[str, Any] = {}
    if title is not None:
        if not title.strip() or len(title.strip()) > 300:
            raise ValueError("Title must contain 1 to 300 characters.")
        updates["title"] = title.strip()
    if description is not None:
        if len(description) > 10000:
            raise ValueError("Description must be 10,000 characters or fewer.")
        updates["description"] = description.strip()
    if priority is not None:
        priority = priority.upper().strip()
        if priority not in {"LOW", "NORMAL", "HIGH"}:
            raise ValueError("Priority must be LOW, NORMAL or HIGH.")
        updates["priority"] = priority
    if due_date is not None:
        if not isinstance(due_date, int) or isinstance(due_date, bool):
            raise ValueError("due_date must be a Unix timestamp in milliseconds.")
        updates["due_date"] = due_date
    if scheduled_time is not None:
        if len(scheduled_time) > 20:
            raise ValueError("scheduled_time must be 20 characters or fewer.")
        updates["scheduled_time"] = scheduled_time.strip()
    if not updates:
        raise ValueError("Provide at least one field to update.")

    updates["updated_at"] = api.epoch()
    assignments = [f"{key}=?" for key, value in updates.items() if key != "version"]
    values = [value for key, value in updates.items() if key != "version"]
    assignments.append("version=version+1")
    db = api.connect()
    try:
        result = db.execute(
            f"UPDATE tasks SET {','.join(assignments)} WHERE user_id=? AND client_id=? AND deleted_at IS NULL",
            values + [identity["user_id"], client_id],
        )
        if result.rowcount == 0:
            raise LookupError("Task not found.")
        db.commit()
        row = db.execute(
            "SELECT * FROM tasks WHERE user_id=? AND client_id=?",
            (identity["user_id"], client_id),
        ).fetchone()
        item = _as_task(row)
    finally:
        db.close()
    _audit(identity, "update", "task", client_id)
    return item


@mcp.tool()
def complete_task(ctx: Context, client_id: str) -> dict[str, Any]:
    """Mark one of the user's tasks complete."""
    identity = _identity(ctx, "write")
    timestamp = api.epoch()
    db = api.connect()
    try:
        result = db.execute(
            """UPDATE tasks SET is_completed=1,completed_at=?,updated_at=?,version=version+1
               WHERE user_id=? AND client_id=? AND deleted_at IS NULL""",
            (timestamp, timestamp, identity["user_id"], client_id),
        )
        if result.rowcount == 0:
            raise LookupError("Task not found.")
        db.commit()
        row = db.execute(
            "SELECT * FROM tasks WHERE user_id=? AND client_id=?",
            (identity["user_id"], client_id),
        ).fetchone()
        item = _as_task(row)
    finally:
        db.close()
    _audit(identity, "complete", "task", client_id)
    return item


@mcp.tool()
def create_goal(
    ctx: Context,
    title: str,
    description: str = "",
    category: str = "PERSONAL",
    target_date: int | None = None,
) -> dict[str, Any]:
    """Create a goal in the authenticated user's Taskly account."""
    identity = _identity(ctx, "write")
    title = title.strip()
    if not title or len(title) > 300 or len(description) > 10000:
        raise ValueError("Title is required (maximum 300 characters); description maximum is 10,000.")
    if target_date is not None and (not isinstance(target_date, int) or isinstance(target_date, bool)):
        raise ValueError("target_date must be a Unix timestamp in milliseconds or null.")
    timestamp = api.epoch()
    client_id = str(uuid4())
    item_id = str(uuid4())
    db = api.connect()
    try:
        db.execute(
            """INSERT INTO goals
               (id,user_id,client_id,title,description,category,target_date,status,created_at,updated_at)
               VALUES(?,?,?,?,?,?,?,'ACTIVE',?,?)""",
            (item_id, identity["user_id"], client_id, title, description.strip(), category[:50], target_date, timestamp, timestamp),
        )
        db.commit()
        row = db.execute("SELECT * FROM goals WHERE id=? AND user_id=?", (item_id, identity["user_id"])).fetchone()
        item = dict(row)
    finally:
        db.close()
    _audit(identity, "create", "goal", client_id)
    return item


@mcp.tool()
def update_goal(
    ctx: Context,
    client_id: str,
    title: str | None = None,
    description: str | None = None,
    category: str | None = None,
    target_date: int | None = None,
    status: str | None = None,
) -> dict[str, Any]:
    """Update one of the user's goals."""
    identity = _identity(ctx, "write")
    if not client_id or len(client_id) > 100:
        raise ValueError("A valid client_id is required.")
    updates: dict[str, Any] = {}
    if title is not None:
        if not title.strip() or len(title.strip()) > 300:
            raise ValueError("Title must contain 1 to 300 characters.")
        updates["title"] = title.strip()
    if description is not None:
        if len(description) > 10000:
            raise ValueError("Description must be 10,000 characters or fewer.")
        updates["description"] = description.strip()
    if category is not None:
        updates["category"] = category[:50]
    if target_date is not None:
        if not isinstance(target_date, int) or isinstance(target_date, bool):
            raise ValueError("target_date must be a Unix timestamp in milliseconds.")
        updates["target_date"] = target_date
    if status is not None:
        status = status.upper().strip()
        if status not in {"ACTIVE", "COMPLETED", "PAUSED"}:
            raise ValueError("Status must be ACTIVE, COMPLETED or PAUSED.")
        updates["status"] = status
        updates["completed_at"] = api.epoch() if status == "COMPLETED" else None
    if not updates:
        raise ValueError("Provide at least one field to update.")
    updates["updated_at"] = api.epoch()
    assignments = [f"{key}=?" for key in updates]
    assignments.append("version=version+1")
    db = api.connect()
    try:
        result = db.execute(
            f"UPDATE goals SET {','.join(assignments)} WHERE user_id=? AND client_id=? AND deleted_at IS NULL",
            list(updates.values()) + [identity["user_id"], client_id],
        )
        if result.rowcount == 0:
            raise LookupError("Goal not found.")
        db.commit()
        row = db.execute("SELECT * FROM goals WHERE user_id=? AND client_id=?", (identity["user_id"], client_id)).fetchone()
        item = dict(row)
    finally:
        db.close()
    _audit(identity, "update", "goal", client_id)
    return item


@mcp.tool()
def complete_goal(ctx: Context, client_id: str) -> dict[str, Any]:
    """Mark one of the user's goals completed."""
    return update_goal(ctx, client_id, status="COMPLETED")


@mcp.tool()
def delete_task(ctx: Context, client_id: str) -> dict[str, Any]:
    """Soft-delete one of the user's tasks, preserving its sync tombstone."""
    identity = _identity(ctx, "write")
    timestamp = api.epoch()
    db = api.connect()
    try:
        result = db.execute(
            """UPDATE tasks SET deleted_at=?,updated_at=?,version=version+1
               WHERE user_id=? AND client_id=? AND deleted_at IS NULL""",
            (timestamp, timestamp, identity["user_id"], client_id),
        )
        db.commit()
    finally:
        db.close()
    if result.rowcount == 0:
        raise LookupError("Task not found.")
    _audit(identity, "delete", "task", client_id)
    return {"success": True, "client_id": client_id}


@mcp.tool()
def delete_goal(ctx: Context, client_id: str) -> dict[str, Any]:
    """Soft-delete one of the user's goals, preserving its sync tombstone."""
    identity = _identity(ctx, "write")
    timestamp = api.epoch()
    db = api.connect()
    try:
        result = db.execute(
            """UPDATE goals SET deleted_at=?,updated_at=?,version=version+1
               WHERE user_id=? AND client_id=? AND deleted_at IS NULL""",
            (timestamp, timestamp, identity["user_id"], client_id),
        )
        db.commit()
    finally:
        db.close()
    if result.rowcount == 0:
        raise LookupError("Goal not found.")
    _audit(identity, "delete", "goal", client_id)
    return {"success": True, "client_id": client_id}


@mcp.tool()
def get_productivity_summary(ctx: Context) -> dict[str, int]:
    """Summarise the authenticated user's tasks and goals without exposing other accounts."""
    identity = _identity(ctx, "read")
    timestamp = api.epoch()
    db = api.connect()
    try:
        task_counts = db.execute(
            """SELECT COUNT(*) AS total,
                      SUM(CASE WHEN is_completed=1 THEN 1 ELSE 0 END) AS completed,
                      SUM(CASE WHEN is_completed=0 THEN 1 ELSE 0 END) AS pending,
                      SUM(CASE WHEN is_completed=0 AND due_date IS NOT NULL AND due_date<? THEN 1 ELSE 0 END) AS overdue
               FROM tasks WHERE user_id=? AND deleted_at IS NULL""",
            (timestamp, identity["user_id"]),
        ).fetchone()
        goal_counts = db.execute(
            """SELECT COUNT(*) AS total,
                      SUM(CASE WHEN status='COMPLETED' THEN 1 ELSE 0 END) AS completed,
                      SUM(CASE WHEN status='ACTIVE' THEN 1 ELSE 0 END) AS active
               FROM goals WHERE user_id=? AND deleted_at IS NULL""",
            (identity["user_id"],),
        ).fetchone()
        return {
            "tasks_total": int(task_counts["total"] or 0),
            "tasks_completed": int(task_counts["completed"] or 0),
            "tasks_pending": int(task_counts["pending"] or 0),
            "tasks_overdue": int(task_counts["overdue"] or 0),
            "goals_total": int(goal_counts["total"] or 0),
            "goals_completed": int(goal_counts["completed"] or 0),
            "goals_active": int(goal_counts["active"] or 0),
        }
    finally:
        db.close()
