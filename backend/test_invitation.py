"""Synthetic private-staging invitation tests; never print a real credential."""
import io
import json
import sqlite3
import tempfile
import threading
import unittest
from concurrent.futures import ThreadPoolExecutor
from contextlib import closing, redirect_stderr, redirect_stdout
from datetime import datetime, timedelta, timezone
from http.client import HTTPConnection
from http.server import ThreadingHTTPServer
from pathlib import Path

from server import Budget, handler_for
from session_store import SessionStore


class InvitationStoreTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "sessions.sqlite3"
        self.now = datetime(2026, 1, 1, 12, tzinfo=timezone.utc)
        self.store = SessionStore(self.path, now=lambda: self.now)

    def test_concurrent_single_consume_and_no_plaintext_at_rest(self):
        invite_id, installation, token = self.store.issue_invitation(15, 2)
        other = SessionStore(self.path, now=lambda: self.now)
        barrier = threading.Barrier(2)

        def activate(store):
            barrier.wait(timeout=3)
            return store.redeem_invitation(token)

        with ThreadPoolExecutor(max_workers=2) as pool:
            results = list(pool.map(activate, (self.store, other)))
        self.assertEqual(sorted(status for status, _ in results), [200, 401])
        issued = next(body for status, body in results if status == 200)
        self.assertEqual(set(issued), {"access_token", "expires_at"})
        self.assertEqual(issued["expires_at"], "2026-01-01T14:00:00Z")
        self.assertTrue(other.authorized("Bearer " + issued["access_token"]))
        self.assertFalse(self.store.revoke_invitation(invite_id))
        with closing(sqlite3.connect(self.path)) as db:
            self.assertEqual(db.execute("SELECT installation_id FROM sessions").fetchall(), [(installation,)])
            self.assertEqual(db.execute("SELECT COUNT(*) FROM invitations").fetchone(), (0,))
            self.assertEqual(db.execute("SELECT COUNT(*) FROM reservations").fetchone(), (0,))
        raw = self.path.read_bytes()
        self.assertNotIn(token.encode(), raw)
        self.assertNotIn(issued["access_token"].encode(), raw)
        self.assertTrue(self.store.revoke(installation))
        self.assertFalse(self.store.authorized("Bearer " + issued["access_token"]))

    def test_expired_revoked_malformed_and_rate_limit_survive_reopen(self):
        _, _, expired = self.store.issue_invitation(1)
        self.now += timedelta(minutes=1)
        self.assertEqual(self.store.redeem_invitation(expired, 3), (401, None))
        invite_id, _, revoked = self.store.issue_invitation()
        self.assertTrue(self.store.revoke_invitation(invite_id))
        self.assertEqual(self.store.redeem_invitation(revoked, 3), (401, None))
        self.assertEqual(self.store.redeem_invitation({"unexpected": "object"}, 3), (401, None))
        _, _, valid = self.store.issue_invitation()
        reopened = SessionStore(self.path, now=lambda: self.now)
        self.assertEqual(reopened.redeem_invitation(valid, 3), (429, None))
        self.now += timedelta(seconds=60)
        status, body = reopened.redeem_invitation(valid, 3)
        self.assertEqual(status, 200)
        self.assertTrue(self.store.authorized("Bearer " + body["access_token"]))

    def test_session_insert_failure_rolls_back_invite_consume(self):
        _, _, token = self.store.issue_invitation()
        with closing(sqlite3.connect(self.path)) as db, db:
            db.execute("CREATE TRIGGER fail_session BEFORE INSERT ON sessions "
                       "BEGIN SELECT RAISE(ABORT, 'synthetic failure'); END")
        with self.assertRaises(sqlite3.Error):
            self.store.redeem_invitation(token)
        with closing(sqlite3.connect(self.path)) as db, db:
            self.assertEqual(db.execute("SELECT COUNT(*) FROM invitations").fetchone(), (1,))
            self.assertEqual(db.execute("SELECT COUNT(*) FROM sessions").fetchone(), (0,))
            db.execute("DROP TRIGGER fail_session")
        self.assertEqual(self.store.redeem_invitation(token)[0], 200)

    def test_operator_input_validation(self):
        for ttl, hours in ((0, 24), (61, 24), (15, 0), (15, 721)):
            with self.assertRaises(ValueError):
                self.store.issue_invitation(ttl, hours)


class FakeProvider:
    def __init__(self):
        self.calls = 0

    def complete(self, *_args):
        self.calls += 1
        return "Example"


class InvitationGatewayTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "sessions.sqlite3"
        self.now = datetime(2026, 1, 1, 12, tzinfo=timezone.utc)
        self.store = SessionStore(self.path, now=lambda: self.now)
        self.provider = FakeProvider()

    def start(self, *, enabled=False, limit=12, sessions=True):
        handler = handler_for(
            None if sessions else "test-only-long-staging-token",
            self.provider, None if sessions else Budget(),
            sessions=self.store if sessions else None,
            invite_activation=enabled, invite_attempts=limit,
        )
        server = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(thread.join)
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return server

    def request(self, server, *, path="/v1/session/activate", method="POST",
                token=None, raw=None, authorization=None):
        headers = {"Content-Type": "application/json"}
        if authorization is not None:
            headers["Authorization"] = authorization
        if raw is None:
            raw = json.dumps({"invitation": token})
        with closing(HTTPConnection("127.0.0.1", server.server_port, timeout=4)) as con:
            con.request(method, path, raw if method == "POST" else None, headers)
            response = con.getresponse()
            return response.status, json.loads(response.read()), response.getheader("Cache-Control")

    def test_disabled_by_default_and_not_supported_with_shared_staging(self):
        _, _, token = self.store.issue_invitation()
        for sessions in (True, False):
            server = self.start(sessions=sessions)
            self.assertEqual(self.request(server, token=token), (404, {"error":"Unknown endpoint"}, "no-store"))
        with self.assertRaises(ValueError):
            self.start(enabled=True, sessions=False)
        self.assertEqual(self.provider.calls, 0)
        self.assertEqual(self.store.redeem_invitation(token)[0], 200)

    def test_opt_in_activation_failed_inputs_count_and_no_plaintext_logs(self):
        server = self.start(enabled=True, limit=4)
        _, installation, token = self.store.issue_invitation()
        with redirect_stderr(io.StringIO()) as errors, redirect_stdout(io.StringIO()) as logs:
            denied = (401, {"error":"Activation denied"}, "no-store")
            self.assertEqual(self.request(server, token="wrong"), denied)
            self.assertEqual(self.request(server, raw='{"invitation":"x","invitation":"y"}'), denied)
            self.assertEqual(self.request(server, token=token, authorization="Bearer unrelated"), denied)
            status, body, cache = self.request(server, token=token)
            self.assertEqual((status, cache), (200, "no-store"))
            self.assertEqual(set(body), {"access_token", "expires_at"})
            self.assertTrue(self.store.authorized("Bearer " + body["access_token"]))
            self.assertEqual(self.request(server, token=token),
                             (429, {"error":"Activation temporarily unavailable"}, "no-store"))
            self.now += timedelta(seconds=60)
            self.assertEqual(self.request(server, token=token), denied)
            self.assertEqual(self.request(server, method="GET", token=token)[0], 404)
        for secret in (token, body["access_token"]):
            self.assertNotIn(secret, errors.getvalue() + logs.getvalue())
            self.assertNotIn(secret.encode(), self.path.read_bytes())
        self.assertEqual(self.provider.calls, 0)
        self.assertEqual(self.store.status("Bearer " + body["access_token"])["remaining_calls"], 20)
        self.assertTrue(self.store.revoke(installation))

    def test_concurrent_http_activation_only_one_receives_bearer(self):
        server = self.start(enabled=True)
        _, _, token = self.store.issue_invitation()
        barrier = threading.Barrier(2)
        def activate(_):
            barrier.wait(timeout=3)
            return self.request(server, token=token)
        with ThreadPoolExecutor(max_workers=2) as pool:
            results = list(pool.map(activate, range(2)))
        self.assertEqual(sorted(result[0] for result in results), [200, 401])
        self.assertEqual([result[1] for result in results if result[0] == 401],
                         [{"error": "Activation denied"}])
        self.assertEqual(self.provider.calls, 0)

    def test_expired_revoked_and_database_failure_are_safe(self):
        server = self.start(enabled=True)
        _, _, expired = self.store.issue_invitation(1)
        self.now += timedelta(minutes=1)
        invite_id, _, revoked = self.store.issue_invitation()
        self.assertTrue(self.store.revoke_invitation(invite_id))
        for token in (expired, revoked, None):
            self.assertEqual(self.request(server, token=token), (401, {"error":"Activation denied"}, "no-store"))
        _, _, valid = self.store.issue_invitation()
        self.path.rename(self.path.with_suffix(".saved"))
        self.assertEqual(self.request(server, token=valid), (503, {"error":"Activation unavailable"}, "no-store"))
        self.assertFalse(self.path.exists())
        self.assertEqual(self.provider.calls, 0)


if __name__ == "__main__":
    unittest.main()
