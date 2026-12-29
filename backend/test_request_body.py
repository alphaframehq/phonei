"""Synthetic total-body deadline checks; no external provider or live traffic."""
import io
import json
import socket
import tempfile
import threading
import time
import unittest
from contextlib import closing
from datetime import datetime, timedelta, timezone
from http.client import HTTPConnection, HTTPResponse
from http.server import ThreadingHTTPServer
from pathlib import Path
from uuid import uuid4

from server import (Budget, InputError, REQUEST_BODY_TIMEOUT_SECONDS, handler_for,
                    read_request_body)
from session_store import SessionStore


TOKEN = "synthetic-only-request-body-test-token"


class FakeProvider:
    def __init__(self):
        self.calls = 0

    def complete(self, *_args):
        self.calls += 1
        return "Mock result"


class BodyDeadlineTest(unittest.TestCase):
    def start(self, handler):
        # Scale only the body budget, not the real server's 10s header/socket
        # inactivity timeout. Real loopback requests should finish promptly.
        handler.body_timeout = 0.8
        server = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(thread.join)
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return server

    @staticmethod
    def payload(request_id=None):
        return json.dumps({"text":"Explain the moon","language":"Auto",
                           "request_id":request_id or str(uuid4())}).encode("utf-8")

    def slow(self, server, path, raw, *, token=None):
        headers = ["POST " + path + " HTTP/1.1", "Host: localhost",
                   "Content-Type: application/json", "Content-Length: " + str(len(raw))]
        if token is not None:
            headers.append("Authorization: Bearer " + token)
        head = ("\r\n".join(headers) + "\r\n\r\n").encode("ascii")
        start = time.monotonic()
        with socket.create_connection(("127.0.0.1", server.server_port), timeout=3) as con:
            con.sendall(head + raw[:1])
            # Progress every 150ms, all well within the normal socket inactivity
            # timeout. Deliberately never send the rest of the body.
            time.sleep(0.15)
            con.sendall(raw[1:2])
            time.sleep(0.15)
            con.sendall(raw[2:3])
            time.sleep(0.15)
            con.sendall(raw[3:4])
            response = HTTPResponse(con)
            try:
                response.begin()
                data = json.loads(response.read())
                elapsed = time.monotonic() - start
                return response.status, data, elapsed
            finally:
                response.close()

    @staticmethod
    def complete(server, path, raw, token=None):
        headers = {"Content-Type":"application/json"}
        if token is not None:
            headers["Authorization"] = "Bearer " + token
        with closing(HTTPConnection("127.0.0.1", server.server_port, timeout=3)) as con:
            con.request("POST", path, raw, headers)
            response = con.getresponse()
            return response.status, json.loads(response.read())

    def test_ai_trickle_times_out_before_provider_and_quota(self):
        fake = FakeProvider()
        server = self.start(handler_for(TOKEN, fake, Budget(1)))
        request_id = str(uuid4())
        payload = self.payload(request_id)
        status, data, elapsed = self.slow(server, "/v1/ai/respond", payload, token=TOKEN)
        self.assertEqual((status, data), (400, {"error":"Invalid JSON"}))
        self.assertLess(elapsed, 2.5)
        self.assertEqual(fake.calls, 0)
        # The same ID and its full quota remain available after an incomplete
        # admission timed out; a later complete request still succeeds.
        status, result = self.complete(server, "/v1/ai/respond", payload, TOKEN)
        self.assertEqual(status, 200)
        self.assertEqual(result["request_id"], request_id)
        self.assertEqual(fake.calls, 1)
        self.assertEqual(self.complete(server, "/v1/ai/respond", self.payload(), TOKEN)[0], 429)

    def test_invitation_trickle_denied_and_rate_limited_without_consuming_invite(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        now = datetime(2026, 1, 1, 12, tzinfo=timezone.utc)
        store = SessionStore(Path(folder.name)/"sessions.sqlite3", now=lambda: now)
        _, _, invite = store.issue_invitation()
        fake = FakeProvider()
        server = self.start(handler_for(None, fake, None, sessions=store,
                                        invite_activation=True, invite_attempts=1))
        payload = json.dumps({"invitation":invite}).encode("utf-8")
        status, result, elapsed = self.slow(server, "/v1/session/activate", payload)
        self.assertEqual((status, result), (401, {"error":"Activation denied"}))
        self.assertLess(elapsed, 2.5)
        self.assertEqual(self.complete(server, "/v1/session/activate", payload),
                         (429, {"error":"Activation temporarily unavailable"}))
        now += timedelta(seconds=61)
        status, result = self.complete(server, "/v1/session/activate", payload)
        self.assertEqual(status, 200)
        self.assertTrue(store.authorized("Bearer " + result["access_token"]))
        self.assertEqual(fake.calls, 0)

    def test_helper_preserves_socket_timeout_and_rejects_incomplete_or_oversize(self):
        class SocketFixture:
            def __init__(self):
                self.value = 7.0
                self.settings = []
            def gettimeout(self):
                return self.value
            def settimeout(self, value):
                self.settings.append(value)
                self.value = value

        connection = SocketFixture()
        self.assertEqual(REQUEST_BODY_TIMEOUT_SECONDS, 10)
        self.assertEqual(read_request_body(io.BytesIO(b"abc"), connection, 3, 3), b"abc")
        self.assertEqual(connection.value, 7.0)
        with self.assertRaises(InputError):
            read_request_body(io.BytesIO(b"a"), connection, 2, 3)
        self.assertEqual(connection.value, 7.0)
        with self.assertRaises(InputError):
            read_request_body(io.BytesIO(b"abc"), connection, 3, 2)
        self.assertEqual(connection.value, 7.0)


if __name__ == "__main__":
    unittest.main()
