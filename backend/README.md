# Taskly API

Flask API for Taskly accounts, task/goal synchronization and scoped ChatGPT Actions.

## Local setup

```bash
cd backend
python -m venv .venv
. .venv/bin/activate
pip install -r requirements.txt
TASKLY_DB_PATH=taskly.db python -m taskly_api.main
```

The development server listens on `127.0.0.1:8000`. For production use Gunicorn and a managed PostgreSQL database through `DATABASE_URL`. Do not rely on ephemeral container storage for production SQLite data.

## Production

Render configuration is in `render.yaml`. Configure `DATABASE_URL` as a private secret pointing to the production PostgreSQL database. Keep database credentials out of Git. The API uses `TASKLY_SESSION_DAYS` to configure session lifetime.

## Routes

### Authentication
- `POST /v1/auth/register`
- `POST /v1/auth/login`
- `POST /v1/auth/logout`
- `GET /v1/me`

### Task and goal data (session bearer token)
- `GET|POST /v1/tasks`
- `PUT|DELETE /v1/tasks/{task_id}`
- `GET|POST /v1/goals`
- `PUT|DELETE /v1/goals/{goal_id}`
- `POST /v1/sync/push`
- `GET /v1/sync/snapshot`

Sync pushes are idempotent by `(user_id, client_id)`. Server timestamps prevent stale client updates from replacing newer server data. Deleted records remain as tombstones so other devices can receive deletions.

### ChatGPT integration
- `POST /v1/integrations/chatgpt/keys` (session token; create scoped key)
- `GET /v1/integrations/chatgpt/keys` (session token; list metadata only)
- `DELETE /v1/integrations/chatgpt/keys/{key_id}` (session token; revoke)
- `GET|POST /v1/integrations/chatgpt/tasks`
- `PUT|DELETE /v1/integrations/chatgpt/tasks/{client_id}`
- `GET|POST /v1/integrations/chatgpt/goals`
- `PUT|DELETE /v1/integrations/chatgpt/goals/{client_id}`
- `GET /v1/integrations/chatgpt/audit`
- `GET /v1/integrations/chatgpt/openapi.json`

Integration API keys use `tly_live_` prefixes, are stored as SHA-256 hashes, and are returned only once. `read` and `write` scopes are enforced server-side. Integration changes are recorded in `integration_audit`.

## Tests

```bash
PYTHONPATH=. python -m unittest discover -s tests -v
```

Tests cover registration, idempotent sync, tombstones, stale-update conflicts, API key scope enforcement, revocation, ChatGPT task operations, audit history and OpenAPI output.
