import hashlib
import json
import os
import tempfile
import unittest

DB = tempfile.NamedTemporaryFile(prefix="taskly-mcp-test-", suffix=".db", delete=False)
DB.close()
os.environ["TASKLY_DB_PATH"] = DB.name
os.environ.pop("DATABASE_URL", None)

from taskly_api.main import app as flask_app  # noqa: E402
from taskly_api.mcp_server import authenticate_headers  # noqa: E402


class TasklyMcpAuthTests(unittest.TestCase):
    def setUp(self):
        self.client = flask_app.test_client()
        response = self.client.post("/v1/auth/register", json={
            "email": f"mcp-{os.urandom(5).hex()}@example.com",
            "password": "correct-horse-battery-77",
        })
        self.assertEqual(response.status_code, 201)
        self.session = response.get_json()["access_token"]
        key = self.client.post("/v1/integrations/chatgpt/keys", json={
            "name": "Taskly MCP",
            "scopes": ["read", "write"],
        }, headers={"Authorization": f"Bearer {self.session}"})
        self.assertEqual(key.status_code, 201)
        self.key = key.get_json()["api_key"]

    def test_mcp_auth_accepts_valid_scoped_key(self):
        identity = authenticate_headers({"Authorization": f"Bearer {self.key}"}, "read")
        self.assertTrue(identity["user_id"])
        self.assertTrue(identity["key_id"])

    def test_mcp_auth_rejects_missing_key(self):
        with self.assertRaises(PermissionError):
            authenticate_headers({}, "read")

    def test_mcp_auth_enforces_scope(self):
        created = self.client.post("/v1/integrations/chatgpt/keys", json={
            "name": "Read only",
            "scopes": ["read"],
        }, headers={"Authorization": f"Bearer {self.session}"})
        with self.assertRaises(PermissionError):
            authenticate_headers({"authorization": f"Bearer {created.get_json()['api_key']}"}, "write")

    def test_mcp_auth_rejects_revoked_key(self):
        listed = self.client.get("/v1/integrations/chatgpt/keys", headers={
            "Authorization": f"Bearer {self.session}"
        }).get_json()
        key_id = next(item["id"] for item in listed if item["name"] == "Taskly MCP")
        revoked = self.client.delete(f"/v1/integrations/chatgpt/keys/{key_id}", headers={
            "Authorization": f"Bearer {self.session}"
        })
        self.assertEqual(revoked.status_code, 200)
        with self.assertRaises(PermissionError):
            authenticate_headers({"Authorization": f"Bearer {self.key}"}, "read")


if __name__ == "__main__":
    unittest.main()
