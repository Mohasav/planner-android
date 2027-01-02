# Taskly remote MCP integration

Taskly exposes a remote Model Context Protocol (MCP) Streamable HTTP endpoint at:

`https://taskly-api-a89c.onrender.com/mcp`

## Access and permissions

Create an integration key in Taskly under **Profile → Settings → ChatGPT connection**. Use a `read`-only key unless write access is needed. The MCP server accepts the same `tly_live_...` keys as the existing REST integration. It checks the key on every tool call, enforces the requested scope, and derives the account identity from the key. A client cannot select another account by supplying a user ID. Revoke the key in Taskly settings to end access.

## Tools

| Tool | Scope | Purpose |
|---|---|---|
| `list_tasks` | read | List active tasks |
| `list_goals` | read | List active goals |
| `get_productivity_summary` | read | Summarize tasks and goals |
| `create_task` | write | Create a task |
| `update_task` | write | Update a task by stable client ID |
| `complete_task` | write | Complete a task |
| `delete_task` | write | Soft-delete a task and preserve its sync tombstone |
| `create_goal` | write | Create a goal |
| `update_goal` | write | Update a goal |
| `complete_goal` | write | Complete a goal |
| `delete_goal` | write | Soft-delete a goal and preserve its sync tombstone |

All mutations are recorded in Taskly's existing integration audit table. Dates use Unix milliseconds. The existing Flask REST API and Android offline-first database remain in place.

## Deployment

The combined ASGI entry point serves the existing Flask API and mounts MCP at `/mcp`. Render starts it with Uvicorn. Keep the existing `DATABASE_URL` configured; both SQLite and PostgreSQL are supported by the existing database adapter.

## Local run

```bash
cd backend
python -m pip install -r requirements.txt
PYTHONPATH=. python -m unittest discover -s tests -v
uvicorn taskly_api.asgi:app --host 127.0.0.1 --port 8000
```
