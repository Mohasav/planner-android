# Taskly API

Cloud backend for Taskly Android.

## Production

- Platform: Render
- Runtime: Python 3.12
- Framework: Flask
- Server: Gunicorn
- Database: SQLite on persistent Render disk

## Health

GET /health

## Authentication

POST /v1/auth/register
POST /v1/auth/login
POST /v1/auth/logout

## User data

GET /v1/me
GET /v1/tasks
POST /v1/tasks
PUT /v1/tasks/{task_id}
DELETE /v1/tasks/{task_id}

GET /v1/goals
POST /v1/goals
PUT /v1/goals/{goal_id}
DELETE /v1/goals/{goal_id}

GET /v1/sync/snapshot

All user data endpoints require a Bearer access token.
