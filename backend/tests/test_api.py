import os
import tempfile
import unittest

DB = tempfile.NamedTemporaryFile(prefix="taskly-test-", suffix=".db", delete=False)
DB.close()
os.environ["TASKLY_DB_PATH"] = DB.name
os.environ.pop("DATABASE_URL", None)

from taskly_api.main import app  # noqa: E402


class TasklyApiTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()
        self.email = f"user-{os.urandom(5).hex()}@example.com"
        response = self.client.post("/v1/auth/register", json={
            "email": self.email,
            "password": "correct-horse-battery-77",
        })
        self.assertEqual(response.status_code, 201, response.get_json())
        self.session = response.get_json()["access_token"]
        self.auth = {"Authorization": f"Bearer {self.session}"}

    def test_sync_push_is_idempotent_and_snapshot_returns_tombstones(self):
        payload = {
            "tasks": [{
                "client_id": "task-client-1", "title": "Build Taskly",
                "description": "Cloud sync", "priority": "HIGH",
                "is_completed": False, "created_at": 1000,
                "updated_at": 2000, "deleted_at": None,
            }],
            "goals": [{
                "client_id": "goal-client-1", "title": "Launch Taskly",
                "category": "PRODUCT", "status": "ACTIVE",
                "created_at": 1000, "updated_at": 2000,
            }],
        }
        first = self.client.post("/v1/sync/push", json=payload, headers=self.auth)
        second = self.client.post("/v1/sync/push", json=payload, headers=self.auth)
        self.assertEqual(first.status_code, 200, first.get_json())
        self.assertEqual(second.status_code, 200, second.get_json())
        snapshot = self.client.get("/v1/sync/snapshot", headers=self.auth).get_json()
        self.assertEqual(len(snapshot["tasks"]), 1)
        self.assertEqual(len(snapshot["goals"]), 1)
        self.assertEqual(snapshot["tasks"][0]["client_id"], "task-client-1")

        payload["tasks"][0]["deleted_at"] = 3000
        payload["tasks"][0]["updated_at"] = 3000
        self.client.post("/v1/sync/push", json=payload, headers=self.auth)
        snapshot = self.client.get("/v1/sync/snapshot", headers=self.auth).get_json()
        self.assertIsNotNone(snapshot["tasks"][0]["deleted_at"])

    def test_older_sync_update_is_reported_as_conflict(self):
        base = {"client_id": "stable-task", "title": "New title", "priority": "NORMAL", "is_completed": False, "updated_at": 9000}
        self.client.post("/v1/sync/push", json={"tasks": [base], "goals": []}, headers=self.auth)
        older = dict(base, title="Stale title", updated_at=1000)
        response = self.client.post("/v1/sync/push", json={"tasks": [older], "goals": []}, headers=self.auth)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.get_json()["conflicts"]["tasks"], ["stable-task"])
        task = self.client.get("/v1/tasks", headers=self.auth).get_json()[0]
        self.assertEqual(task["title"], "New title")

    def test_chatgpt_key_scopes_and_revocation(self):
        created = self.client.post("/v1/integrations/chatgpt/keys", json={
            "name": "ChatGPT Taskly", "scopes": ["read", "write"]
        }, headers=self.auth)
        self.assertEqual(created.status_code, 201, created.get_json())
        key = created.get_json()["api_key"]
        listed_keys = self.client.get("/v1/integrations/chatgpt/keys", headers=self.auth)
        self.assertEqual(listed_keys.status_code, 200)
        self.assertEqual(listed_keys.get_json()[0]["prefix"], created.get_json()["prefix"])
        integration_auth = {"Authorization": f"Bearer {key}"}
        created_task = self.client.post("/v1/integrations/chatgpt/tasks", json={
            "client_id": "chatgpt-task-1", "title": "Review my week",
            "priority": "NORMAL", "is_completed": False
        }, headers=integration_auth)
        self.assertEqual(created_task.status_code, 201, created_task.get_json())
        listed = self.client.get("/v1/integrations/chatgpt/tasks", headers=integration_auth)
        self.assertEqual(listed.status_code, 200)
        self.assertEqual(listed.get_json()[0]["title"], "Review my week")
        revoked = self.client.delete(f"/v1/integrations/chatgpt/keys/{created.get_json()['id']}", headers=self.auth)
        self.assertEqual(revoked.status_code, 200)
        denied = self.client.get("/v1/integrations/chatgpt/tasks", headers=integration_auth)
        self.assertEqual(denied.status_code, 401)

    def test_integration_key_cannot_read_another_account(self):
        created = self.client.post("/v1/integrations/chatgpt/keys", json={
            "name": "Private Taskly", "scopes": ["read"]
        }, headers=self.auth)
        key_auth = {"Authorization": f"Bearer {created.get_json()['api_key']}"}
        other = self.client.post("/v1/auth/register", json={
            "email": f"other-{os.urandom(5).hex()}@example.com",
            "password": "correct-horse-battery-88",
        })
        other_auth = {"Authorization": f"Bearer {other.get_json()['access_token']}"}
        self.client.post("/v1/tasks", json={
            "client_id": "other-account-task", "title": "Private task"
        }, headers=other_auth)
        result = self.client.get("/v1/integrations/chatgpt/tasks", headers=key_auth)
        self.assertEqual(result.status_code, 200)
        self.assertEqual(result.get_json(), [])

    def test_read_only_key_cannot_write(self):
        created = self.client.post("/v1/integrations/chatgpt/keys", json={
            "name": "Read-only", "scopes": ["read"]
        }, headers=self.auth)
        auth = {"Authorization": f"Bearer {created.get_json()['api_key']}"}
        denied = self.client.post("/v1/integrations/chatgpt/goals", json={
            "client_id": "goal-1", "title": "Should be denied"
        }, headers=auth)
        self.assertEqual(denied.status_code, 403)

    def test_chatgpt_updates_deletes_and_audits_records(self):
        created = self.client.post("/v1/integrations/chatgpt/keys", json={
            "name": "Taskly Action", "scopes": ["read", "write"]
        }, headers=self.auth)
        key_auth = {"Authorization": f"Bearer {created.get_json()['api_key']}"}
        task = self.client.post("/v1/integrations/chatgpt/tasks", json={
            "client_id": "managed-task", "title": "Initial title", "priority": "NORMAL"
        }, headers=key_auth)
        self.assertEqual(task.status_code, 201)
        updated = self.client.put("/v1/integrations/chatgpt/tasks/managed-task", json={
            "client_id": "managed-task", "title": "Updated title", "priority": "HIGH"
        }, headers=key_auth)
        self.assertEqual(updated.status_code, 200)
        deleted = self.client.delete("/v1/integrations/chatgpt/tasks/managed-task", headers=key_auth)
        self.assertEqual(deleted.status_code, 200)
        audit = self.client.get("/v1/integrations/chatgpt/audit", headers=key_auth)
        self.assertEqual(audit.status_code, 200)
        self.assertEqual({entry["action"] for entry in audit.get_json()}, {"create", "update", "delete"})
        goal = self.client.post("/v1/integrations/chatgpt/goals", json={
            "client_id": "managed-goal", "title": "Initial goal", "category": "PERSONAL"
        }, headers=key_auth)
        self.assertEqual(goal.status_code, 201)
        goal_update = self.client.put("/v1/integrations/chatgpt/goals/managed-goal", json={
            "client_id": "managed-goal", "title": "Updated goal", "category": "PERSONAL"
        }, headers=key_auth)
        self.assertEqual(goal_update.status_code, 200)
        goal_delete = self.client.delete("/v1/integrations/chatgpt/goals/managed-goal", headers=key_auth)
        self.assertEqual(goal_delete.status_code, 200)

    def test_openapi_document_is_available(self):
        response = self.client.get("/v1/integrations/chatgpt/openapi.json")
        self.assertEqual(response.status_code, 200)
        spec = response.get_json()
        self.assertIn("/v1/integrations/chatgpt/tasks", spec["paths"])
        self.assertIn("TaskInput", spec["components"]["schemas"])


if __name__ == "__main__":
    unittest.main()
