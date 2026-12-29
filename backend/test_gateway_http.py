"""Synthetic actual loopback pre-auth admission/header deadline regressions."""
from contextlib import closing
from http.client import HTTPConnection
import json
from pathlib import Path
import socket
import tempfile
import threading
import time
import unittest
from uuid import uuid4

from gateway_http import BoundedGatewayServer
from server import handler_for
from session_store import SessionStore

ROUTE="/v1/ai/respond"


class Provider:
    def __init__(self):
        self.calls=0

    def complete(self,*_):
        self.calls+=1
        return "synthetic reply"


class GatewayHeaderTest(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory(prefix="phonei-preauth-header-")
        self.addCleanup(temp.cleanup)
        self.store=SessionStore(Path(temp.name)/"test.sqlite",daily_calls=10,install_daily_calls=10)
        _,self.token=self.store.issue()
        self.provider=Provider()
        self.parent=handler_for(None,self.provider,None,sessions=self.store)

    def start(self,*,connections=4,header_timeout=1,line_limit=8192,total_limit=16384):
        setup=threading.Event()
        parent=self.parent
        class Handler(parent):
            header_timeout_seconds=header_timeout
            max_header_line_bytes=line_limit
            max_header_bytes=total_limit
            def setup(self):
                super().setup()
                setup.set()
        server=BoundedGatewayServer(("127.0.0.1",0),Handler,max_connections=connections)
        thread=threading.Thread(target=server.serve_forever,daemon=True)
        thread.start()
        self.addCleanup(thread.join,5)
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return server,setup

    def body(self):
        return json.dumps({"text":"Explain rain","language":"Auto","request_id":str(uuid4())}).encode()

    def headers(self,body):
        return (f"POST {ROUTE} HTTP/1.1\r\nHost: 127.0.0.1\r\n"
                f"Authorization: Bearer {self.token}\r\nContent-Type: application/json\r\n"
                f"Content-Length: {len(body)}\r\n\r\n").encode()

    def valid(self,server):
        with closing(HTTPConnection("127.0.0.1",server.server_port,timeout=3)) as client:
            client.request("POST",ROUTE,self.body(),{
                "Authorization":"Bearer "+self.token,"Content-Type":"application/json"})
            response=client.getresponse()
            self.assertEqual(response.status,200)
            self.assertEqual(json.loads(response.read())["text"],"synthetic reply")

    def assert_closed(self,connection):
        connection.settimeout(2)
        try:
            self.assertEqual(connection.recv(1),b"")
        except ConnectionResetError:
            pass

    def assert_no_work(self):
        self.assertEqual(self.provider.calls,0)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],10)

    def wait_slot(self,server):
        deadline=time.monotonic()+2
        while time.monotonic()<deadline:
            if server._slots.acquire(blocking=False):
                server._slots.release()
                return
            time.sleep(0.02)
        self.fail("Gateway worker slot not released")

    def test_invalid_worker_configuration_fails_before_listen(self):
        for address,limit in ((("0.0.0.0",0),2),(("::",0),2),(("127.0.0.1",0),0),
                              (("127.0.0.1",0),129),(("127.0.0.1",0),True)):
            with self.assertRaises(ValueError):
                BoundedGatewayServer(address,self.parent,max_connections=limit)

    def test_pre_auth_overload_closes_without_provider_and_recovers(self):
        server,setup=self.start(connections=1,header_timeout=2)
        with socket.create_connection(("127.0.0.1",server.server_port),timeout=2) as held:
            self.assertTrue(setup.wait(1))
            held.sendall(b"POST ")
            with socket.create_connection(("127.0.0.1",server.server_port),timeout=2) as excess:
                try:
                    payload=self.body()
                    excess.sendall(self.headers(payload)+payload)
                except (BrokenPipeError,ConnectionResetError):
                    pass
                self.assert_closed(excess)
            self.assert_no_work()
        self.wait_slot(server)
        self.valid(server)
        self.assertEqual(self.provider.calls,1)

    def test_total_header_deadline_even_when_partials_keep_arriving(self):
        server,_=self.start(connections=1,header_timeout=0.3)
        start=time.monotonic()
        with socket.create_connection(("127.0.0.1",server.server_port),timeout=2) as client:
            client.sendall(b"POST /v1/ai/respond HTTP/1.1\r\nX-")
            for _ in range(12):
                try:
                    client.sendall(b"a")
                except (BrokenPipeError,ConnectionResetError):
                    break
                time.sleep(0.06)
            self.assert_closed(client)
        self.assertLess(time.monotonic()-start,2)
        self.wait_slot(server)
        self.assert_no_work()
        self.valid(server)

    def test_header_line_and_total_bytes_fail_closed(self):
        server,_=self.start(connections=1,line_limit=128,total_limit=512)
        payload=self.body()
        request=self.headers(payload)
        for bad in (b"X-Long: "+b"x"*180+b"\r\n",
                    b"".join(b"X-Tiny: "+b"x"*80+b"\r\n" for _ in range(8))):
            with socket.create_connection(("127.0.0.1",server.server_port),timeout=2) as client:
                try:
                    client.sendall(request[:-2]+bad+b"\r\n"+payload)
                except (BrokenPipeError,ConnectionResetError):
                    pass
                self.assert_closed(client)
            self.wait_slot(server)
        with socket.create_connection(("127.0.0.1",server.server_port),timeout=2) as client:
            try:
                client.sendall(b"POST /"+b"x"*180+b" HTTP/1.1\r\n\r\n")
            except (BrokenPipeError,ConnectionResetError):
                pass
            self.assert_closed(client)
        self.wait_slot(server)
        self.assert_no_work()
        self.valid(server)

    def test_header_deadline_is_not_body_deadline(self):
        server,_=self.start(connections=1,header_timeout=0.3)
        body=self.body()
        with socket.create_connection(("127.0.0.1",server.server_port),timeout=3) as client:
            client.sendall(self.headers(body))
            time.sleep(0.65)  # header deadline elapsed, valid body budget remains.
            client.sendall(body)
            chunks=[]
            while True:
                part=client.recv(8192)
                if not part:
                    break
                chunks.append(part)
        response=b"".join(chunks)
        self.assertTrue(response.startswith(b"HTTP/1.0 200"))
        self.assertIn(b"synthetic reply",response)
        self.assertEqual(self.provider.calls,1)

    def test_duplicate_auth_rejected_within_bounds_before_quota(self):
        server,_=self.start()
        body=self.body()
        extra=("Authorization: Bearer "+self.token+"\r\n").encode()
        with socket.create_connection(("127.0.0.1",server.server_port),timeout=3) as client:
            client.sendall(self.headers(body)[:-2]+extra+b"\r\n"+body)
            response=client.recv(8192)
        self.assertIn(b"401",response)
        self.assert_no_work()


if __name__=="__main__":
    unittest.main()
