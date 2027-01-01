# Connect Taskly to ChatGPT

Taskly exposes a scoped integration API so ChatGPT can read and manage the authenticated user's tasks and goals.

## 1. Create an integration key

1. Open Taskly and go to **Profile → Settings**.
2. Sign in to your Taskly account (cloud sync is optional for normal local use).
3. Under **ChatGPT connection**, select **Create ChatGPT API key**.
4. Copy the key immediately and store it securely. Taskly does not display the full key again.
5. Revoke the key from the same screen if it is lost or no longer needed.

The key is generated with `read` and `write` scopes. The backend stores only a SHA-256 hash of the high-entropy key. Read-only keys cannot create, update or delete records.

## 2. Add the API to a ChatGPT Action

Use the deployed API's OpenAPI document as the Action schema:

```text
https://taskly-api-a89c.onrender.com/v1/integrations/chatgpt/openapi.json
```

Configure Authentication as **API Key**, with:

- Auth type: Bearer
- Token: the `tly_live_...` key created in Taskly

The API provides operations to:

- Read active tasks and goals.
- Create tasks and goals.
- Update tasks and goals by their stable `client_id`.
- Delete tasks and goals (soft deletion, retained as sync tombstones).
- Read the recent integration audit trail.

ChatGPT Actions are configured by the user in ChatGPT's GPT/Action editor. Creating the Taskly key does not automatically register an Action in ChatGPT.

## 3. Permissions and safety

- Keep the key private. Anyone holding it can perform the operations allowed by its scopes.
- Use read-only scope unless write access is needed.
- Revoke keys from Taskly settings when access should end.
- The backend validates inputs and scopes every request to the Taskly account that owns the key.
- Integration mutations are written to the audit log.
- Taskly does not expose account passwords or session tokens to ChatGPT Actions.

## 4. API endpoints

| Method | Path | Scope | Purpose |
|---|---|---|---|
| GET | `/v1/integrations/chatgpt/tasks` | read | List active tasks |
| POST | `/v1/integrations/chatgpt/tasks` | write | Create task |
| PUT | `/v1/integrations/chatgpt/tasks/{client_id}` | write | Update task |
| DELETE | `/v1/integrations/chatgpt/tasks/{client_id}` | write | Delete task |
| GET | `/v1/integrations/chatgpt/goals` | read | List active goals |
| POST | `/v1/integrations/chatgpt/goals` | write | Create goal |
| PUT | `/v1/integrations/chatgpt/goals/{client_id}` | write | Update goal |
| DELETE | `/v1/integrations/chatgpt/goals/{client_id}` | write | Delete goal |
| GET | `/v1/integrations/chatgpt/audit` | read | Recent integration changes |

Task and goal create/update requests require `client_id` and `title`. Dates use Unix milliseconds. Task priority accepts `LOW`, `NORMAL` or `HIGH`; goal status accepts `ACTIVE`, `COMPLETED` or `PAUSED`.
