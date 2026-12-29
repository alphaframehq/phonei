"""Actual private loopback gateway + synthetic TLS SSE upstream (no external calls)."""
from contextlib import closing
from datetime import datetime, timedelta, timezone
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import select
import socket
import ssl
import sys
import sqlite3
import tempfile
import threading
import time
import unittest
from unittest.mock import patch
from uuid import uuid4

from admin.test_admin_transport import _ca, _leaf
from server import CompatibleProvider, handler_for
from session_store import SessionStore
from stream_protocol import StreamControl
from stream_connect import BoundedResolver
from test_stream_protocol import chunk, event

ROUTE="/v1/ai/respond/stream"


class Scenario:
    def __init__(self):
        self.mode="normal"
        self.calls=0
        self.lock=threading.Lock()
        self.gate=threading.Event()
        self.started=threading.Event()
        self.closed=threading.Event()
        self.completed=threading.Event()
        self.requests=[]


def upstream_handler(scenario):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self,*args):
            pass

        def do_POST(self):
            payload=json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            with scenario.lock:
                scenario.calls+=1
                scenario.requests.append((self.path,payload,self.headers.get("Accept"),
                                          self.headers.get("Accept-Encoding")))
                mode=scenario.mode
            scenario.started.set()
            try:
                if mode=="preheader_stall":
                    deadline=time.monotonic()+5
                    while time.monotonic()<deadline:
                        if select.select([self.connection],[],[],0.05)[0] and not self.connection.recv(1):
                            scenario.closed.set()
                            return
                    return
                if mode=="redirect":
                    self.send_response(302)
                    self.send_header("Location","https://unused.invalid/")
                    self.send_header("Content-Length","0")
                    self.end_headers()
                    return
                if mode=="rate":
                    self.send_response(429)
                    self.send_header("Content-Length","0")
                    self.end_headers()
                    return
                self.send_response(200)
                self.send_header("Content-Type","application/json" if mode in ("wrong_type","wrong_type_stall") else "text/event-stream")
                if mode=="encoding":
                    self.send_header("Content-Encoding","gzip")
                if mode=="length":
                    self.send_header("Content-Length","999999")
                self.send_header("Connection","close")
                self.end_headers()
                if mode=="wrong_type_stall":
                    deadline=time.monotonic()+5
                    while time.monotonic()<deadline:
                        if select.select([self.connection],[],[],0.05)[0] and not self.connection.recv(1):
                            scenario.closed.set()
                            return
                    return
                if mode in ("wrong_type","encoding","length"):
                    return
                self.wfile.write(event(chunk("नमस्ते")))
                self.wfile.flush()
                if mode=="flood":
                    for _ in range(990):
                        self.wfile.write(event(chunk("x")))
                    self.wfile.write(event(chunk(finish="stop"))+event("[DONE]"))
                    self.wfile.flush()
                    scenario.completed.set()
                    return
                if mode=="error":
                    self.wfile.write(event({"error":{"message":"SYNTHETIC_SECRET_ERROR"}}))
                    self.wfile.flush()
                    return
                if mode=="truncated":
                    return
                if mode=="stall":
                    # Wait for the test to release generation or for gateway
                    # cancellation to close the actual upstream TLS connection.
                    deadline=time.monotonic()+5
                    while not scenario.gate.is_set() and time.monotonic()<deadline:
                        ready,_,_=select.select([self.connection],[],[],0.05)
                        if ready:
                            if not self.connection.recv(1):
                                scenario.closed.set()
                                return
                    if not scenario.gate.is_set():
                        return
                self.wfile.write(event(chunk(" दुनिया"))+event(chunk(finish="stop"))+event("[DONE]"))
                self.wfile.flush()
                scenario.completed.set()
            except OSError:
                scenario.closed.set()
    return Handler


def start_server(handler, cleanup, tls=None):
    class FixtureServer(ThreadingHTTPServer):
        def handle_error(self,request,client_address):
            # Expected synthetic TLS/link aborts must not dump socket tracebacks.
            # Unexpected fixture programming errors still surface normally.
            if isinstance(sys.exc_info()[1],(BrokenPipeError,ConnectionResetError,ssl.SSLError)):
                return
            super().handle_error(request,client_address)
    server=FixtureServer(("127.0.0.1",0),handler)
    if tls is not None:
        server.socket=tls.wrap_socket(server.socket,server_side=True)
    thread=threading.Thread(target=server.serve_forever,daemon=True)
    thread.start()
    cleanup(thread.join,5)
    cleanup(server.server_close)
    cleanup(server.shutdown)
    return server


class StreamRuntimeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp=tempfile.TemporaryDirectory(prefix="phonei-stream-tls-")
        cls.addClassCleanup(temp.cleanup)
        root=Path(temp.name)
        ca=_ca(root,"synthetic-stream-ca")
        key,cert=_leaf(root,"synthetic-stream-server",ca,server=True)
        cls.tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        cls.tls.load_cert_chain(str(cert),str(key))
        cls.trust=ssl.create_default_context(cafile=str(ca[1]))

    def setUp(self):
        temp=tempfile.TemporaryDirectory(prefix="phonei-stream-db-")
        self.addCleanup(temp.cleanup)
        self.store=SessionStore(Path(temp.name)/"sessions.sqlite",daily_calls=20,install_daily_calls=10,parallel=2)
        self.install,self.token=self.store.issue()
        self.install2,self.token2=self.store.issue()
        self.install3,self.token3=self.store.issue()
        self.scenario=Scenario()
        upstream=start_server(upstream_handler(self.scenario),self.addCleanup,self.tls)
        self.base=f"https://127.0.0.1:{upstream.server_port}/v1"
        self.provider=self.make_provider()
        self.gateway=self.gateway_for(self.provider)

    def make_provider(self, **profiles):
        defaults={"main_stream_profile":"openai_chat","fast_stream_profile":"openai_chat",
                  "analysis_stream_profile":"openai_chat"}
        defaults.update(profiles)
        return CompatibleProvider(self.base,"fixture-provider-key","fixture-model",
                                  stream_tls_context=self.trust,**defaults)

    def gateway_for(self,provider,enabled=True,control=StreamControl):
        handler=handler_for(None,provider,None,sessions=self.store,stream_enabled=enabled,
                            stream_control_factory=control)
        return start_server(handler,self.addCleanup)

    @staticmethod
    def payload(text="Explain rain",request_id=None):
        return {"text":text,"language":"Auto","request_id":request_id or str(uuid4())}

    def request(self,*,gateway=None,token=None,payload=None,raw=None,headers=None,path=ROUTE):
        gateway=gateway or self.gateway
        connection=HTTPConnection("127.0.0.1",gateway.server_port,timeout=4)
        fields={"Content-Type":"application/json","Authorization":"Bearer "+(token or self.token)}
        if headers:
            fields.update(headers)
        body=raw if raw is not None else json.dumps(payload or self.payload()).encode()
        connection.request("POST",path,body,fields)
        response=connection.getresponse()
        return connection,response

    def error(self,status,**kwargs):
        connection,response=self.request(**kwargs)
        with closing(connection),closing(response):
            self.assertEqual(response.status,status)
            self.assertEqual(response.getheader("Content-Type"),"application/json; charset=utf-8")
            data=json.loads(response.read())
            self.assertEqual(set(data),{"error"})
            self.assertNotIn("fixture-provider-key",json.dumps(data))

    def live(self,**kwargs):
        connection,response=self.request(**kwargs)
        self.addCleanup(connection.close)
        self.addCleanup(response.close)
        self.assertEqual(response.status,200)
        self.assertEqual(response.getheader("Content-Type"),"application/x-ndjson; charset=utf-8")
        self.assertEqual(response.getheader("Cache-Control"),"no-store")
        self.assertEqual(response.getheader("X-Accel-Buffering"),"no")
        return connection,response

    def records(self,response):
        return [json.loads(line) for line in response.readlines()]

    def test_real_incremental_response_before_provider_completion(self):
        self.scenario.mode="stall"
        payload=self.payload()
        connection,response=self.live(payload=payload)
        with closing(connection),closing(response):
            start,first=json.loads(response.readline()),json.loads(response.readline())
            self.assertEqual(start,{"v":1,"request_id":payload["request_id"],"seq":0,"type":"start"})
            self.assertEqual(first["text"],"नमस्ते")
            self.assertFalse(self.scenario.completed.is_set())
            self.assertFalse(self.scenario.gate.is_set())
            self.error(429,payload=self.payload())
            self.error(409,payload=payload)
            self.assertEqual(self.scenario.calls,1)
            self.scenario.gate.set()
            rest=self.records(response)
            self.assertEqual([r["type"] for r in rest],["delta","done"])
            self.assertEqual([start["seq"],first["seq"],*[r["seq"] for r in rest]],list(range(4)))
        self.assertEqual(self.scenario.calls,1)
        path,body,accept,encoding=self.scenario.requests[0]
        self.assertEqual(path,"/v1/chat/completions")
        self.assertIs(body["stream"],True)
        self.assertEqual(body["model"],"fixture-model")
        self.assertEqual((accept,encoding),("text/event-stream","identity"))
        self.error(409,payload=payload)
        self.assertEqual(self.scenario.calls,1)

    def test_disconnect_cancels_stalled_actual_tls_upstream_and_releases_lease(self):
        self.scenario.mode="stall"
        connection,response=self.live()
        self.assertEqual(json.loads(response.readline())["type"],"start")
        self.assertEqual(json.loads(response.readline())["type"],"delta")
        # Close the actual receiving socket before the upstream sends another event.
        connection.sock.shutdown(socket.SHUT_RDWR) if connection.sock is not None else response.fp.raw._sock.shutdown(socket.SHUT_RDWR)
        response.close()
        connection.close()
        self.assertTrue(self.scenario.closed.wait(3))
        self.assertFalse(self.scenario.completed.is_set())
        self.scenario.mode="normal"
        # Exactly one prior provider attempt counted; wait for finally release.
        deadline=time.monotonic()+2
        while self.store._stream_leases and time.monotonic()<deadline:
            time.sleep(0.02)
        self.assertFalse(self.store._stream_leases)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],9)
        connection,response=self.live()
        with closing(connection),closing(response):
            self.assertEqual(self.records(response)[-1]["type"],"done")
        self.assertEqual(self.scenario.calls,2)

    def test_disconnect_before_upstream_headers_interrupts_provider(self):
        self.scenario.mode="preheader_stall"
        body=json.dumps(self.payload()).encode()
        with socket.create_connection(("127.0.0.1",self.gateway.server_port),timeout=3) as connection:
            request=(f"POST {ROUTE} HTTP/1.1\r\nHost: 127.0.0.1\r\n"
                     f"Authorization: Bearer {self.token}\r\nContent-Type: application/json\r\n"
                     f"Content-Length: {len(body)}\r\n\r\n").encode()+body
            connection.sendall(request)
            self.assertTrue(self.scenario.started.wait(2))
            connection.shutdown(socket.SHUT_RDWR)
        self.assertTrue(self.scenario.closed.wait(3))
        deadline=time.monotonic()+2
        while self.store._stream_leases and time.monotonic()<deadline:
            time.sleep(0.02)
        self.assertFalse(self.store._stream_leases)
        self.assertEqual(self.scenario.calls,1)

    def test_slow_downstream_bounded_write_stops_without_false_done(self):
        self.scenario.mode="flood"
        parent=handler_for(None,self.provider,None,sessions=self.store,stream_enabled=True)
        class SmallSend(parent):
            def setup(self):
                super().setup()
                self.connection.setsockopt(socket.SOL_SOCKET,socket.SO_SNDBUF,1024)
        gateway=start_server(SmallSend,self.addCleanup)
        class SmallReceive(HTTPConnection):
            def connect(self):
                self.sock=socket.socket(socket.AF_INET,socket.SOCK_STREAM)
                self.sock.setsockopt(socket.SOL_SOCKET,socket.SO_RCVBUF,1024)
                self.sock.settimeout(4)
                self.sock.connect((self.host,self.port))
        with closing(SmallReceive("127.0.0.1",gateway.server_port,timeout=4)) as connection:
            connection.request("POST",ROUTE,json.dumps(self.payload()),{
                "Authorization":"Bearer "+self.token,"Content-Type":"application/json"})
            response=connection.getresponse()
            with closing(response):
                self.assertEqual(response.status,200)
                # Hold reads while the tiny kernel buffers fill; bounded write
                # must close and release rather than wait or accumulate frames.
                deadline=time.monotonic()+5
                while self.store._stream_leases and time.monotonic()<deadline:
                    time.sleep(0.05)
                self.assertFalse(self.store._stream_leases)
                raw=response.read()
                # The last line may have been partially written; never count it.
                records=[json.loads(line) for line in raw.split(b"\n")[:-1] if line]
                self.assertTrue(records)
                self.assertFalse(any(r["type"]=="done" for r in records))
                self.assertLess(len(records),993)
        self.assertEqual(self.scenario.calls,1)

    def test_wire_idle_timeout_stalled_stream_safe_terminal(self):
        def control(**kwargs):
            return StreamControl(**kwargs,total_seconds=3,wire_idle_seconds=0.5,text_idle_seconds=2)
        gateway=self.gateway_for(self.provider,control=control)
        self.scenario.mode="stall"
        connection,response=self.live(gateway=gateway)
        with closing(connection),closing(response):
            result=self.records(response)
        self.assertEqual([r["type"] for r in result],["start","delta","error"])
        self.assertEqual(result[-1]["code"],"timeout")
        self.assertTrue(self.scenario.closed.wait(2))
        self.assertEqual(self.scenario.calls,1)

    def test_preflight_and_unsupported_model_before_quota_or_provider(self):
        disabled=self.gateway_for(self.provider,enabled=False)
        self.error(404,gateway=disabled)
        self.error(401,token="synthetic-invalid")
        self.error(400,payload=self.payload("OTP TEST_ONLY"))
        self.error(400,raw=b'{"text":"a","text":"b","language":"Auto","request_id":"'+str(uuid4()).encode()+b'"}')
        self.error(400,raw=b"\xff")
        self.error(415,headers={"Transfer-Encoding":"chunked"})
        self.error(415,headers={"Content-Type":"text/plain"})
        self.error(415,headers={"Content-Encoding":"gzip"})
        partial=self.make_provider(fast_stream_profile=None)
        self.error(422,gateway=self.gateway_for(partial))
        self.assertEqual(self.scenario.calls,0)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],10)
        with self.assertRaises(ValueError):
            handler_for("fixture-staging-token-long-enough",self.provider,None,stream_enabled=True)
        with self.assertRaises(ValueError):
            self.make_provider(main_stream_profile="unknown")
        with self.assertRaises(ValueError):
            self.make_provider(main_stream_profile="openrouter_chat")
        for base in ("https://OPENROUTER.AI/api/v1","https://openrouter.ai./api/v1","https://www.openrouter.ai/api/v1"):
            with self.assertRaises(ValueError):
                CompatibleProvider(base,"fixture-provider-key","fixture-model",main_stream_profile="openai_chat")

    def test_preheader_error_releases_before_completed_reply_write(self):
        self.scenario.mode="wrong_type_stall"
        first_payload=self.payload()
        writing=threading.Event()
        release=threading.Event()
        parent=handler_for(None,self.provider,None,sessions=self.store,stream_enabled=True)
        class HeldError(parent):
            def reply_bytes(self,status,data):
                if status==502 and not writing.is_set():
                    writing.set()
                    if not release.wait(5):
                        raise AssertionError("synthetic error write gate timed out")
                super().reply_bytes(status,data)
        gateway=start_server(HeldError,self.addCleanup)
        result=[]
        failures=[]
        def first():
            try:
                connection,response=self.request(gateway=gateway,payload=first_payload)
                with closing(connection),closing(response):
                    result.append((response.status,json.loads(response.read())))
            except Exception as exc:
                failures.append(exc)
        thread=threading.Thread(target=first,daemon=True)
        thread.start()
        try:
            self.assertTrue(writing.wait(2))
            self.assertTrue(self.scenario.closed.wait(2))
            self.assertEqual(self.scenario.calls,1)
            self.scenario.mode="normal"
            self.error(409,gateway=gateway,payload=first_payload)
            connection,response=self.live(gateway=gateway)
            with closing(connection),closing(response):
                self.assertEqual(self.records(response)[-1]["type"],"done")
            self.assertEqual(self.scenario.calls,2)
            self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],8)
            self.assertFalse(result)
        finally:
            release.set()
            thread.join(6)
        self.assertFalse(thread.is_alive())
        self.assertFalse(failures)
        self.assertEqual(result,[(502,{"error":"AI provider streaming unavailable"})])

    def test_validated_terminal_releases_before_done_or_error_socket_write(self):
        for index, mode in enumerate(("normal","error")):
            with self.subTest(mode=mode):
                self.scenario.mode=mode
                first_payload=self.payload()
                writing=threading.Event()
                release=threading.Event()
                parent=handler_for(None,self.provider,None,sessions=self.store,stream_enabled=True)
                class HeldTerminal(parent):
                    def setup(self):
                        super().setup()
                        delegate=self.wfile
                        class GateWriter:
                            def write(self,data):
                                if data.startswith(b'{"v":'):
                                    frame=json.loads(data)
                                    if frame["type"] in ("done","error") and not writing.is_set():
                                        writing.set()
                                        if not release.wait(5):
                                            raise AssertionError("synthetic terminal write gate timed out")
                                return delegate.write(data)
                            def __getattr__(self,name):
                                return getattr(delegate,name)
                        self.wfile=GateWriter()
                gateway=start_server(HeldTerminal,self.addCleanup)
                conn,reply=self.live(gateway=gateway,payload=first_payload)
                try:
                    self.assertEqual(json.loads(reply.readline())["type"],"start")
                    self.assertEqual(json.loads(reply.readline())["type"],"delta")
                    self.assertTrue(writing.wait(2))
                    self.scenario.mode="normal"
                    before=self.scenario.calls
                    self.error(409,gateway=gateway,payload=first_payload)
                    other,response=self.live(gateway=gateway)
                    with closing(other),closing(response):
                        self.assertEqual(self.records(response)[-1]["type"],"done")
                    self.assertEqual(self.scenario.calls,before+1)
                    self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],8-2*index)
                finally:
                    release.set()
                    try:
                        result=self.records(reply)
                    finally:
                        reply.close()
                        conn.close()
                self.assertEqual(result[-1]["type"],"done" if mode=="normal" else "error")

    def test_pre_stream_http_type_encoding_length_and_no_redirect(self):
        for mode,status in (("wrong_type",502),("encoding",502),("length",502),("redirect",502),("rate",503)):
            self.scenario.mode=mode
            self.error(status)
        self.assertEqual(self.scenario.calls,5)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],5)

    def test_midstream_error_or_eof_never_completed_and_no_raw_error(self):
        for mode,code in (("error","unavailable"),("truncated","incomplete")):
            self.scenario.mode=mode
            connection,response=self.live()
            with closing(connection),closing(response):
                result=self.records(response)
            self.assertEqual([r["type"] for r in result],["start","delta","error"])
            self.assertEqual(result[-1]["code"],code)
            self.assertNotIn("SYNTHETIC_SECRET_ERROR",json.dumps(result))
        self.assertEqual(self.scenario.calls,2)

    def test_per_install_rotation_duplicate_and_global_admission(self):
        first_id=str(uuid4())
        status,lease=self.store.reserve_stream("Bearer "+self.token,first_id)
        self.assertEqual(status,200)
        self.addCleanup(lambda: self.store.release_stream(lease) if self.store._stream_leases.get(self.install) is lease else None)
        self.assertEqual(self.store.reserve_stream("Bearer "+self.token,first_id),(409,None))
        self.assertEqual(self.store.reserve_stream("Bearer "+self.token,str(uuid4())),(429,None))
        _,rotated=self.store.issue(self.install)
        self.assertEqual(self.store.reserve_stream("Bearer "+self.token,str(uuid4())),(401,None))
        self.assertEqual(self.store.reserve_stream("Bearer "+rotated,str(uuid4())),(429,None))
        self.assertEqual(self.store.status("Bearer "+rotated)["remaining_calls"],9)
        status,other=self.store.reserve_stream("Bearer "+self.token2,str(uuid4()))
        self.assertEqual(status,200)
        self.addCleanup(lambda: self.store.release_stream(other) if self.store._stream_leases.get(self.install2) is other else None)
        self.error(429,token=self.token3)
        self.assertEqual(self.scenario.calls,0)
        self.store.release_stream(lease)
        with self.assertRaises(ValueError):
            self.store.release_stream(lease)
        self.store.revoke(self.install)
        self.assertEqual(self.store.reserve_stream("Bearer "+rotated,str(uuid4())),(401,None))
        self.store.release_stream(other)

    def test_failed_reservation_transaction_releases_opaque_lease(self):
        with closing(sqlite3.connect(self.store.path)) as db, db:
            db.execute("CREATE TRIGGER fixture_failure BEFORE INSERT ON reservations "
                       "BEGIN SELECT RAISE(FAIL,'synthetic'); END")
        with self.assertRaises(sqlite3.Error):
            self.store.reserve_stream("Bearer "+self.token,str(uuid4()))
        self.assertFalse(self.store._stream_leases)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],10)
        with closing(sqlite3.connect(self.store.path)) as db, db:
            db.execute("DROP TRIGGER fixture_failure")
        status,lease=self.store.reserve_stream("Bearer "+self.token,str(uuid4()))
        self.assertEqual(status,200)
        self.store.release_stream(lease)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],9)

    def test_active_revocation_closes_stalled_upstream_without_rebill(self):
        self.scenario.mode="stall"
        conn,reply=self.live()
        with closing(conn),closing(reply):
            self.assertEqual(json.loads(reply.readline())["type"],"start")
            self.assertEqual(json.loads(reply.readline())["type"],"delta")
            self.store.revoke(self.install)
            records=self.records(reply)
            self.assertEqual([r["type"] for r in records],["error"])
            self.assertEqual(records[-1]["code"],"cancelled")
        self.assertTrue(self.scenario.closed.wait(2))
        self.assertFalse(self.scenario.completed.is_set())
        self.assertFalse(self.store._stream_leases)
        self.error(401)
        self.assertEqual(self.scenario.calls,1)
        # Reissuing the same installation cannot refund the admitted request.
        _,replacement=self.store.issue(self.install)
        self.assertEqual(self.store.status("Bearer "+replacement)["remaining_calls"],9)

    def test_revocation_isolated_to_its_installation_and_other_stream_completes(self):
        self.scenario.mode="stall"
        first,one=self.live()
        second,two=self.live(token=self.token2)
        with closing(first),closing(one),closing(second),closing(two):
            for response in (one,two):
                self.assertEqual(json.loads(response.readline())["type"],"start")
                self.assertEqual(json.loads(response.readline())["type"],"delta")
            self.store.revoke(self.install)
            self.assertEqual(self.records(one)[-1]["code"],"cancelled")
            self.assertTrue(self.scenario.closed.wait(2))
            self.assertFalse(self.scenario.completed.is_set())
            self.assertNotIn(self.install,self.store._stream_leases)
            self.assertIn(self.install2,self.store._stream_leases)
            self.scenario.gate.set()
            self.assertEqual([r["type"] for r in self.records(two)],["delta","done"])
        self.assertFalse(self.store._stream_leases)
        self.assertEqual(self.scenario.calls,2)
        self.assertEqual(self.store.status("Bearer "+self.token2)["remaining_calls"],9)
        _,replacement=self.store.issue(self.install)
        self.assertEqual(self.store.status("Bearer "+replacement)["remaining_calls"],9)

    def test_active_rotation_cancels_old_bearer_and_releases_capacity(self):
        self.scenario.mode="stall"
        conn,reply=self.live()
        with closing(conn),closing(reply):
            self.assertEqual(json.loads(reply.readline())["type"],"start")
            self.assertEqual(json.loads(reply.readline())["type"],"delta")
            _,replacement=self.store.issue(self.install)
            self.assertEqual(self.records(reply)[-1]["code"],"cancelled")
        self.assertTrue(self.scenario.closed.wait(2))
        self.assertFalse(self.store._stream_leases)
        self.error(401)
        self.assertEqual(self.store.status("Bearer "+replacement)["remaining_calls"],9)
        self.scenario.mode="normal"
        conn,reply=self.live(token=replacement)
        with closing(conn),closing(reply):
            self.assertEqual(self.records(reply)[-1]["type"],"done")
        self.assertEqual(self.scenario.calls,2)
        self.assertEqual(self.store.status("Bearer "+replacement)["remaining_calls"],8)

    def test_active_expiry_cancels_stalled_stream_and_denies_new_work(self):
        self.scenario.mode="stall"
        conn,reply=self.live()
        with closing(conn),closing(reply):
            self.assertEqual(json.loads(reply.readline())["type"],"start")
            self.assertEqual(json.loads(reply.readline())["type"],"delta")
            self.store.now=lambda: datetime.now(timezone.utc)+timedelta(hours=48)
            self.assertEqual(self.records(reply)[-1]["code"],"cancelled")
        self.assertTrue(self.scenario.closed.wait(2))
        self.assertFalse(self.store._stream_leases)
        self.error(401)
        self.assertEqual(self.scenario.calls,1)

    def test_active_storage_lock_fails_closed_with_safe_terminal(self):
        self.scenario.mode="stall"
        conn,reply=self.live()
        with closing(conn),closing(reply),closing(sqlite3.connect(self.store.path)) as db:
            self.assertEqual(json.loads(reply.readline())["type"],"start")
            self.assertEqual(json.loads(reply.readline())["type"],"delta")
            db.execute("BEGIN EXCLUSIVE")
            try:
                records=self.records(reply)
                self.assertEqual([r["type"] for r in records],["error"])
                self.assertEqual(records[-1]["code"],"cancelled")
            finally:
                db.rollback()
        self.assertTrue(self.scenario.closed.wait(2))
        self.assertFalse(self.store._stream_leases)
        self.assertEqual(self.scenario.calls,1)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],9)

    def test_active_refresh_connection_is_read_only(self):
        def attempt_write(db,digest,now):
            db.execute("DELETE FROM sessions")
        with patch.object(self.store,"_active_session",side_effect=attempt_write):
            with self.assertRaises(sqlite3.OperationalError):
                self.store.authorized_active_stream("Bearer "+self.token)
        self.assertTrue(self.store.authorized("Bearer "+self.token))
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],10)

    def test_active_access_refresh_is_at_most_once_per_second(self):
        self.scenario.mode="stall"
        original=self.store.authorized_active_stream
        times=[]
        refreshed=threading.Event()
        lock=threading.Lock()
        def checked(authorization):
            with lock:
                times.append(time.monotonic())
                if len(times)==2:
                    refreshed.set()
            return original(authorization)
        self.store.authorized_active_stream=checked
        conn,reply=self.live()
        with closing(conn),closing(reply):
            self.assertEqual(json.loads(reply.readline())["type"],"start")
            self.assertEqual(json.loads(reply.readline())["type"],"delta")
            self.assertTrue(refreshed.wait(3))
            self.scenario.gate.set()
            self.assertEqual(self.records(reply)[-1]["type"],"done")
        self.assertGreaterEqual(len(times),2)
        self.assertTrue(all(later-earlier>=0.95 for earlier,later in zip(times,times[1:])))
        self.assertEqual(self.scenario.calls,1)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],9)

    def test_preopen_access_recheck_never_transmits_revoked_or_unavailable(self):
        self.store.authorized_active_stream=lambda _:False
        self.error(401)
        def fail(_):
            raise sqlite3.OperationalError("SYNTHETIC_STORAGE_DETAIL")
        self.store.authorized_active_stream=fail
        self.error(503)
        self.assertEqual(self.scenario.calls,0)
        self.assertFalse(self.store._stream_leases)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],8)

    def test_revoked_during_upstream_header_stall_returns_generic_denial(self):
        self.scenario.mode="preheader_stall"
        result=[]
        errors=[]
        def request():
            try:
                conn,reply=self.request()
                with closing(conn),closing(reply):
                    result.append((reply.status,json.loads(reply.read())))
            except Exception as exc:
                errors.append(exc)
        thread=threading.Thread(target=request,daemon=True)
        thread.start()
        try:
            self.assertTrue(self.scenario.started.wait(2))
            self.store.revoke(self.install)
            self.assertTrue(self.scenario.closed.wait(3))
        finally:
            thread.join(5)
        self.assertFalse(thread.is_alive())
        self.assertFalse(errors)
        self.assertEqual(result,[(401,{"error":"Access denied"})])
        self.assertFalse(self.store._stream_leases)
        self.assertEqual(self.scenario.calls,1)

    def test_revocation_during_abandoned_dns_lookup_never_opens_upstream(self):
        started=threading.Event()
        release_lookup=threading.Event()
        calls=[]
        def lookup(host,port,*_):
            calls.append((host,port))
            started.set()
            release_lookup.wait(5)
            return [(socket.AF_INET,socket.SOCK_STREAM,socket.IPPROTO_TCP,"",("127.0.0.1",port))]
        resolver=BoundedResolver(max_workers=1,lookup=lookup)
        provider=self.make_provider(stream_resolver=resolver)
        gateway=self.gateway_for(provider)
        result=[]
        errors=[]
        def first():
            try:
                conn,reply=self.request(gateway=gateway)
                with closing(conn),closing(reply):
                    result.append((reply.status,json.loads(reply.read())))
            except Exception as exc:
                errors.append(exc)
        thread=threading.Thread(target=first,daemon=True)
        thread.start()
        try:
            self.assertTrue(started.wait(2))
            self.store.revoke(self.install)
            thread.join(3)
            self.assertFalse(thread.is_alive())
            self.assertFalse(errors)
            self.assertEqual(result,[(401,{"error":"Access denied"})])
            self.assertEqual(self.scenario.calls,0)
            self.assertEqual(len(calls),1)
            self.assertFalse(self.store._stream_leases)
            self.assertFalse(resolver._slots.acquire(blocking=False))
        finally:
            release_lookup.set()
            thread.join(5)
        deadline=time.monotonic()+2
        while time.monotonic()<deadline:
            if resolver._slots.acquire(blocking=False):
                resolver._slots.release()
                break
            time.sleep(0.02)
        else:
            self.fail("Bounded resolver slot did not recover")
        _,replacement=self.store.issue(self.install)
        self.assertEqual(self.store.status("Bearer "+replacement)["remaining_calls"],9)

    def test_nonstream_route_unchanged_and_shared_dedupe(self):
        self.provider.complete=lambda role,text,language:"completed nonstream"
        payload=self.payload()
        connection,response=self.request(path="/v1/ai/respond",payload=payload)
        with closing(connection),closing(response):
            self.assertEqual(response.status,200)
            self.assertEqual(json.loads(response.read())["text"],"completed nonstream")
        self.error(409,payload=payload)
        self.assertEqual(self.scenario.calls,0)


if __name__=="__main__":
    unittest.main()
