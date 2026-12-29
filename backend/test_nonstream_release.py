"""Synthetic actual loopback regression for nonstream compute lease release."""
from contextlib import closing
from http.client import HTTPConnection
from http.server import ThreadingHTTPServer
import json
from pathlib import Path
import tempfile
import threading
import unittest
from uuid import uuid4

from provider_protocol import ProviderError
from server import Budget, handler_for
from session_store import SessionStore

ROUTE = "/v1/ai/respond"
TOKEN = "synthetic-fixture-only-token"


class GatedProvider:
    def __init__(self, fail_first=False):
        self.fail_first = fail_first
        self.started = threading.Event()
        self.finish = threading.Event()
        self.lock = threading.Lock()
        self.calls = self.active = self.max_active = 0

    def complete(self, role, text, language):
        with self.lock:
            self.calls += 1
            call = self.calls
            self.active += 1
            self.max_active = max(self.max_active,self.active)
        try:
            if call == 1:
                self.started.set()
                if not self.finish.wait(5):
                    raise ProviderError(kind="timeout")
                if self.fail_first:
                    raise ProviderError(kind="timeout")
            return "synthetic response"
        finally:
            with self.lock:
                self.active -= 1


class NonstreamReleaseTest(unittest.TestCase):
    def run_case(self, *, durable, fail_first):
        provider = GatedProvider(fail_first)
        budget = None
        store = None
        token = TOKEN
        if durable:
            temp = tempfile.TemporaryDirectory(prefix="phonei-release-race-")
            self.addCleanup(temp.cleanup)
            store = SessionStore(Path(temp.name)/"gateway.sqlite",
                                 daily_calls=10,install_daily_calls=10,parallel=1)
            _,token = store.issue()
        else:
            budget = Budget(10,parallel=1)
        first_status = 504 if fail_first else 200
        parent = handler_for(token if not durable else None,provider,budget,sessions=store)
        writing = threading.Event()
        allow_write = threading.Event()
        write_lock = threading.Lock()

        class HeldResponse(parent):
            def reply_bytes(self,status,data):
                hold = False
                with write_lock:
                    if status == first_status and not writing.is_set():
                        writing.set()
                        hold = True
                if hold and not allow_write.wait(5):
                    raise AssertionError("fixture downstream gate timed out")
                super().reply_bytes(status,data)

        server = ThreadingHTTPServer(("127.0.0.1",0),HeldResponse)
        thread = threading.Thread(target=server.serve_forever,daemon=True)
        thread.start()
        self.addCleanup(thread.join,5)
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        first_id = str(uuid4())
        second_id = str(uuid4())

        def request(request_id):
            body = json.dumps({"text":"Explain rain","language":"Auto","request_id":request_id})
            with closing(HTTPConnection("127.0.0.1",server.server_port,timeout=6)) as connection:
                connection.request("POST",ROUTE,body,{
                    "Content-Type":"application/json","Authorization":"Bearer "+token})
                response = connection.getresponse()
                return response.status, json.loads(response.read())

        result = []
        failures = []
        def first():
            try:
                result.append(request(first_id))
            except Exception as error:
                failures.append(error)
        client = threading.Thread(target=first,daemon=True)
        client.start()
        try:
            # Still doing actual provider work: one slot must not admit another call.
            self.assertTrue(provider.started.wait(2))
            self.assertEqual(request(second_id)[0],429)
            self.assertEqual(provider.calls,1)
            if durable:
                self.assertEqual(store.status("Bearer "+token)["remaining_calls"],9)
            else:
                self.assertEqual(budget.ids,{first_id})
            provider.finish.set()
            self.assertTrue(writing.wait(2))
            self.assertEqual(provider.active,0)

            # The first response socket is deliberately held. Provider work is
            # complete, so slot must be free before any response bytes are exposed.
            # A duplicate remains a duplicate; a new UUID is admitted once.
            self.assertEqual(request(first_id)[0],409)
            self.assertEqual(request(second_id)[0],200)
            self.assertEqual(provider.calls,2)
            self.assertEqual(provider.max_active,1)
            if durable:
                self.assertEqual(store.status("Bearer "+token)["remaining_calls"],8)
            else:
                self.assertEqual(budget.ids,{first_id,second_id})
            self.assertFalse(result, "first client still waits for actual response")
        finally:
            provider.finish.set()
            allow_write.set()
            client.join(7)
        self.assertFalse(client.is_alive())
        self.assertFalse(failures)
        self.assertEqual(result[0][0],first_status)
        if fail_first:
            self.assertEqual(set(result[0][1]),{"error"})
        else:
            self.assertEqual(result[0][1]["request_id"],first_id)

    def test_shared_success_releases_before_socket_write(self):
        self.run_case(durable=False,fail_first=False)

    def test_shared_error_releases_before_socket_write(self):
        self.run_case(durable=False,fail_first=True)

    def test_durable_success_releases_before_socket_write(self):
        self.run_case(durable=True,fail_first=False)

    def test_durable_error_releases_before_socket_write(self):
        self.run_case(durable=True,fail_first=True)


if __name__=="__main__":
    unittest.main()
