"""Synthetic combined provider admission caps and exact opaque lease release."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import closing
from http.client import HTTPConnection, HTTPSConnection
import json
from pathlib import Path
import sqlite3
import ssl
import tempfile
import threading
import time
import unittest
from uuid import uuid4

from admin.test_admin_transport import _ca, _leaf
from server import CompatibleProvider, handler_for
from session_store import SessionStore
from test_stream_transport import Scenario, start_server, upstream_handler


class AdmissionTest(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory(prefix="phonei-admission-")
        self.addCleanup(temp.cleanup)
        self.root=Path(temp.name)
        self.store=SessionStore(self.root/"synthetic.sqlite",daily_calls=100,
                                install_daily_calls=10,parallel=4)
        self.a,self.token_a=self.store.issue()
        self.b,self.token_b=self.store.issue()
        self.c,self.token_c=self.store.issue()
        self.d,self.token_d=self.store.issue()

    @staticmethod
    def auth(token):
        return "Bearer "+token

    def remaining(self,token):
        return self.store.status(self.auth(token))["remaining_calls"]

    def request(self,token,request_id=None):
        return self.store.reserve_request(self.auth(token),request_id or str(uuid4()))

    def stream(self,token,request_id=None):
        return self.store.reserve_stream(self.auth(token),request_id or str(uuid4()))

    def assert_released(self):
        self.assertFalse(self.store._leases)
        self.assertFalse(self.store._active_counts)
        self.assertFalse(self.store._stream_leases)

    def test_combined_per_install_stream_and_global_caps_exact_leases(self):
        a_id=str(uuid4())
        status,a=self.request(self.token_a,a_id)
        self.assertEqual(status,200)
        status,a_stream=self.stream(self.token_a)
        self.assertEqual(status,200)
        self.assertEqual(self.request(self.token_a),(429,None))
        self.assertEqual(self.stream(self.token_a),(429,None))
        self.assertEqual(self.request(self.token_a,a_id),(409,None))
        status,b_stream=self.stream(self.token_b)
        self.assertEqual(status,200)
        self.assertEqual(self.stream(self.token_b),(429,None))  # per-install stream cap
        status,b=self.request(self.token_b)
        self.assertEqual(status,200)
        self.assertEqual(self.request(self.token_c),(429,None))  # global cap
        self.assertEqual((self.remaining(self.token_a),self.remaining(self.token_b),
                          self.remaining(self.token_c)),(8,8,10))
        for release,wrong in ((self.store.release_stream,a),(self.store.release_request,a_stream),
                              (self.store.release_request,object())):
            with self.assertRaises(ValueError):
                release(wrong)
        self.assertEqual(self.request(self.token_c),(429,None))
        self.store.release_request(a)
        with self.assertRaises(ValueError):
            self.store.release_request(a)
        status,c=self.request(self.token_c)
        self.assertEqual(status,200)
        self.store.release_stream(a_stream)
        self.store.release_stream(b_stream)
        self.store.release_request(b)
        self.store.release_request(c)
        self.assert_released()
        self.assertEqual(self.remaining(self.token_c),9)

    def test_concurrent_same_install_is_capped_without_quota_or_global_starvation(self):
        barrier=threading.Barrier(6)
        def contender(_):
            barrier.wait(timeout=3)
            return self.request(self.token_a)
        with ThreadPoolExecutor(max_workers=6) as pool:
            results=list(pool.map(contender,range(6)))
        self.assertEqual(sorted(status for status,_ in results),[200,200,429,429,429,429])
        self.assertEqual(self.remaining(self.token_a),8)
        # Different installations can still acquire the two remaining global slots.
        status,b=self.request(self.token_b)
        self.assertEqual(status,200)
        status,c=self.request(self.token_c)
        self.assertEqual(status,200)
        self.assertEqual(self.request(self.token_d),(429,None))
        self.assertEqual(self.remaining(self.token_d),10)
        for status,lease in results:
            if status==200:
                self.store.release_request(lease)
        self.store.release_request(b)
        self.store.release_request(c)
        self.assert_released()

    def test_legacy_same_thread_release_keeps_cap_and_rejects_wrong_thread(self):
        self.assertEqual(self.store.reserve(self.auth(self.token_a),str(uuid4())),200)
        self.assertEqual(self.store.reserve(self.auth(self.token_a),str(uuid4())),200)
        self.assertEqual(self.store.reserve(self.auth(self.token_a),str(uuid4())),429)
        def wrong_thread():
            with self.assertRaises(ValueError):
                self.store.release()
        with ThreadPoolExecutor(max_workers=1) as pool:
            pool.submit(wrong_thread).result()
        self.assertEqual(self.request(self.token_a),(429,None))
        self.store.release()
        self.store.release()
        with self.assertRaises(ValueError):
            self.store.release()
        self.assert_released()
        self.assertEqual(self.remaining(self.token_a),8)

    def test_rotation_keeps_installation_cap_and_old_opaque_lease_releases(self):
        status,first=self.request(self.token_a)
        self.assertEqual(status,200)
        _,rotated=self.store.issue(self.a)
        self.assertEqual(self.request(self.token_a),(401,None))
        status,second=self.stream(rotated)
        self.assertEqual(status,200)
        self.assertEqual(self.request(rotated),(429,None))
        self.store.release_request(first)
        status,third=self.request(rotated)
        self.assertEqual(status,200)
        self.assertEqual(self.remaining(rotated),7)
        self.store.revoke(self.a)
        self.assertEqual(self.request(rotated),(401,None))
        self.store.release_stream(second)
        self.store.release_request(third)
        self.assert_released()
        _,replacement=self.store.issue(self.a)
        self.assertEqual(self.remaining(replacement),7)

    def test_failed_durable_reservation_rolls_back_combined_lease(self):
        with closing(sqlite3.connect(self.store.path)) as db,db:
            db.execute("CREATE TRIGGER fixture_failure BEFORE INSERT ON reservations "
                       "BEGIN SELECT RAISE(FAIL,'synthetic'); END")
        with self.assertRaises(sqlite3.Error):
            self.request(self.token_a)
        self.assert_released()
        self.assertEqual(self.remaining(self.token_a),10)
        with closing(sqlite3.connect(self.store.path)) as db,db:
            db.execute("DROP TRIGGER fixture_failure")
        status,lease=self.request(self.token_a)
        self.assertEqual(status,200)
        self.store.release_request(lease)
        self.assert_released()

    def test_actual_http_mixed_stream_nonstream_installation_cap(self):
        ca=_ca(self.root,"admission-ca")
        key,cert=_leaf(self.root,"admission-server",ca,server=True)
        trust=ssl.create_default_context(cafile=str(ca[1]))
        tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.load_cert_chain(str(cert),str(key))
        scenario=Scenario()
        scenario.mode="stall"
        upstream=start_server(upstream_handler(scenario),self.addCleanup,tls)
        provider=CompatibleProvider(f"https://127.0.0.1:{upstream.server_port}/v1",
            "fixture-provider-key","fixture-model",main_stream_profile="openai_chat",
            fast_stream_profile="openai_chat",stream_tls_context=trust)
        provider_gate=threading.Event()
        entered=[threading.Event(),threading.Event()]
        lock=threading.Lock()
        calls=[]
        def completed(role,text,language):
            with lock:
                index=len(calls)
                calls.append(text)
                if index<len(entered):
                    entered[index].set()
            if not provider_gate.wait(10):
                raise AssertionError("synthetic provider gate timeout")
            return "synthetic completed"
        provider.complete=completed
        gateway=start_server(handler_for(None,provider,None,sessions=self.store,stream_enabled=True),
                             self.addCleanup)

        def begin(token,path):
            conn=HTTPConnection("127.0.0.1",gateway.server_port,timeout=8)
            payload={"text":"Explain rain","language":"Auto","request_id":str(uuid4())}
            conn.request("POST",path,json.dumps(payload),{"Content-Type":"application/json",
                         "Authorization":self.auth(token)})
            return conn,conn.getresponse()
        def start_stream(token):
            conn,response=begin(token,"/v1/ai/respond/stream")
            self.addCleanup(conn.close)
            self.addCleanup(response.close)
            self.assertEqual(response.status,200)
            self.assertEqual(json.loads(response.readline())["type"],"start")
            self.assertEqual(json.loads(response.readline())["type"],"delta")
            return conn,response
        results=[]
        errors=[]
        def completed_request():
            try:
                connection,response=begin(self.token_a,"/v1/ai/respond")
                with closing(connection),closing(response):
                    results.append((response.status,json.loads(response.read())))
            except Exception as exc:
                errors.append(exc)
        active=[]
        try:
            a_conn,a_reply=start_stream(self.token_a)
            first=threading.Thread(target=completed_request,daemon=True)
            active.append(first);first.start()
            self.assertTrue(entered[0].wait(2))
            rejected,response=begin(self.token_a,"/v1/ai/respond")
            with closing(rejected),closing(response):
                self.assertEqual(response.status,429)
                response.read()
            self.assertEqual(len(calls),1)
            self.assertEqual(self.remaining(self.token_a),8)
            b_conn,b_reply=start_stream(self.token_b)
            self.assertEqual(scenario.calls,2)
            a_reply.close()
            a_conn.close()
            self.assertTrue(scenario.closed.wait(3))
            deadline=time.monotonic()+2
            while self.a in self.store._stream_leases and time.monotonic()<deadline:
                time.sleep(0.02)
            self.assertNotIn(self.a,self.store._stream_leases)
            second=threading.Thread(target=completed_request,daemon=True)
            active.append(second);second.start()
            self.assertTrue(entered[1].wait(2))
            self.assertEqual(self.remaining(self.token_a),7)
            provider_gate.set()
            scenario.gate.set()
            with closing(b_conn),closing(b_reply):
                self.assertEqual([json.loads(line)["type"] for line in b_reply],["delta","done"])
        finally:
            provider_gate.set()
            scenario.gate.set()
            for thread in active:
                thread.join(6)
        self.assertFalse(errors)
        self.assertEqual(sorted(status for status,_ in results),[200,200])
        self.assertEqual(len(calls),2)
        self.assertEqual(self.remaining(self.token_b),9)
        self.assert_released()


if __name__=="__main__":
    unittest.main()
