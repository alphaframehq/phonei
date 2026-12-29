import json
import sqlite3
import tempfile
import threading
import unittest
from concurrent.futures import ThreadPoolExecutor
from contextlib import closing
from datetime import datetime, timedelta, timezone
from http.client import HTTPConnection
from http.server import ThreadingHTTPServer
from pathlib import Path
from uuid import uuid4

from server import CATALOG, ProviderError, handler_for
from session_store import SessionStore


class SessionStoreTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "sessions.sqlite3"
        self.now = datetime(2026, 1, 1, 23, tzinfo=timezone.utc)
        self.sessions = SessionStore(self.path, 3, 2, now=lambda: self.now)

    @staticmethod
    def auth(token):
        return "Bearer " + token

    def reserve(self, token, request_id=None, sessions=None):
        sessions = self.sessions if sessions is None else sessions
        status = sessions.reserve(self.auth(token), request_id or str(uuid4()))
        if status == 200:
            sessions.release()
        return status

    def test_session_expiry_rotation_and_revocation_persist(self):
        installation, first = self.sessions.issue(ttl_hours=1)
        self.assertTrue(self.sessions.authorized(self.auth(first)))
        restarted = SessionStore(self.path, now=lambda: self.now)
        self.assertTrue(restarted.authorized(self.auth(first)))
        self.now += timedelta(hours=1)
        self.assertFalse(restarted.authorized(self.auth(first)))
        self.assertEqual(self.reserve(first), 401)
        _, second = restarted.issue(installation)
        self.assertTrue(self.sessions.authorized(self.auth(second)))
        self.assertTrue(restarted.revoke(installation))
        self.assertEqual(self.reserve(second), 401)
        self.assertFalse(self.sessions.revoke(installation))

    def test_quota_and_duplicate_persist_and_rotation_does_not_reset_usage(self):
        request_id = str(uuid4())
        install, first = self.sessions.issue()
        _, other = self.sessions.issue()
        self.assertEqual(self.reserve(first, request_id), 200)
        restarted = SessionStore(self.path, 3, 2, now=lambda: self.now)
        _, new = restarted.issue(install)
        self.assertFalse(self.sessions.authorized(self.auth(first)))
        self.assertEqual(self.reserve(new, request_id, restarted), 409)
        self.assertEqual(self.reserve(other, request_id, restarted), 200)
        self.assertEqual(self.reserve(new, sessions=restarted), 200)
        self.assertEqual(self.reserve(new), 429)
        self.assertEqual(self.reserve(other), 429)
        self.now += timedelta(hours=1)
        self.assertEqual(self.reserve(new, request_id), 200)
        with closing(sqlite3.connect(self.path)) as db:
            self.assertEqual(db.execute("SELECT day FROM reservations").fetchall(), [("2026-01-02",)])

    def test_per_install_limit_does_not_block_another_install(self):
        _, first = self.sessions.issue()
        _, second = self.sessions.issue()
        self.assertEqual(self.reserve(first), 200)
        self.assertEqual(self.reserve(first), 200)
        self.assertEqual(self.reserve(first), 429)
        self.assertEqual(self.reserve(second), 200)

    def test_concurrent_duplicate_is_reserved_only_once(self):
        _, token = self.sessions.issue()
        other = SessionStore(self.path, 3, 2, now=lambda: self.now)
        barrier = threading.Barrier(2)
        request_id = str(uuid4())

        def compete(sessions):
            barrier.wait(timeout=3)
            return self.reserve(token, request_id, sessions)

        with ThreadPoolExecutor(max_workers=2) as pool:
            self.assertEqual(sorted(pool.map(compete, [self.sessions, other])), [200, 409])

    def test_database_never_stores_bearer_and_requires_private_file(self):
        _, token = self.sessions.issue()
        self.assertEqual(self.path.stat().st_mode & 0o777, 0o600)
        self.assertNotIn(token.encode(), self.path.read_bytes())
        self.path.chmod(0o644)
        with self.assertRaises(ValueError):
            SessionStore(self.path)

    def test_invalid_operator_inputs(self):
        with self.assertRaises(ValueError):
            self.sessions.issue("not an installation")
        for hours in (0, 721):
            with self.assertRaises(ValueError):
                self.sessions.issue(ttl_hours=hours)


class SessionGatewayTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "sessions.sqlite3"
        self.sessions = SessionStore(self.path, 4, 3)
        self.install, self.token = self.sessions.issue()
        self.calls = []
        self.staging_token = "unused-test-only-shared-staging-token"
        handler = handler_for(self.staging_token, self, None, sessions=self.sessions)
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(thread.join)
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)

    def complete(self, role, text, language):
        self.calls.append((role, text, language))
        if text == "provider fail":
            raise ProviderError()
        return "Example response"

    def localize(self, chunk, language):
        self.calls.append(("localize", chunk, language))
        return json.dumps(chunk)

    def request(self, text="Explain the moon", token=None, request_id=None, role="respond", language="Auto"):
        with closing(HTTPConnection("127.0.0.1", self.server.server_port, timeout=4)) as con:
            con.request(
                "POST", "/v1/ai/" + role,
                json.dumps({"text": text, "language": language, "request_id": request_id or str(uuid4())}),
                {"Authorization": "Bearer " + (self.token if token is None else token),
                 "Content-Type": "application/json"},
            )
            response = con.getresponse()
            return response.status, json.loads(response.read())

    def test_gateway_blocks_shared_revoked_and_sensitive_requests(self):
        self.assertEqual(self.request(token=self.staging_token)[0], 401)
        self.assertEqual(self.request("My OTP is 123456")[0], 400)
        self.assertEqual(self.request(role="analyze")[0], 200)
        self.assertTrue(self.sessions.revoke(self.install))
        self.assertEqual(self.request()[0], 401)
        self.assertEqual(self.calls, [("analyze", "Explain the moon", "Auto")])

    def test_privacy_guard_rejects_before_session_reservation(self):
        from test_privacy_guard import SENSITIVE_FIXTURES, UNSAFE_FORMAT_FIXTURES
        request_id = str(uuid4())
        for text in SENSITIVE_FIXTURES + UNSAFE_FORMAT_FIXTURES:
            with self.subTest(text=repr(text)):
                status, body = self.request(text, request_id=request_id, role="analyze")
                self.assertEqual(status, 400)
                self.assertEqual(body, {"error": "Potentially sensitive text. Remove it before sending."})
        self.assertEqual(self.calls, [])
        safe = "A \u2067עברית\u2069 phrase, क्\u200dषेत्र"
        self.assertEqual(self.request(safe, request_id=request_id, role="analyze")[0], 200)
        self.assertEqual(self.calls, [("analyze", safe, "Auto")])
        self.assertEqual(self.request()[0], 200)
        self.assertEqual(self.request()[0], 200)
        self.assertEqual(self.request()[0], 429)

    def test_provider_failure_and_localization_count_toward_quota(self):
        request_id = str(uuid4())
        self.assertEqual(self.request("provider fail", request_id=request_id)[0], 502)
        self.assertEqual(self.request("provider fail", request_id=request_id)[0], 409)
        self.assertEqual(self.request(CATALOG["version"] + ":0", role="localize", language="es")[0], 200)
        self.assertEqual(self.request(role="route")[0], 200)
        self.assertEqual(self.request()[0], 429)
        self.assertEqual(len(self.calls), 3)

    def test_store_failure_never_admits_requests(self):
        self.path.rename(self.path.with_suffix(".saved"))
        self.assertEqual(self.request(), (503, {"error": "Session storage unavailable"}))
        self.assertEqual(self.calls, [])
        self.assertFalse(self.path.exists())


if __name__ == "__main__":
    unittest.main()
