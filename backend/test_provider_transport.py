"""Actual synthetic TLS JSON transport, no external provider or paid calls."""
from contextlib import closing
from http.server import BaseHTTPRequestHandler
import json
import os
from pathlib import Path
import select
import socket
import ssl
import tempfile
import threading
import time
import unittest
from unittest.mock import patch

from admin.test_admin_transport import _ca, _leaf
from provider_protocol import ProviderError
from server import CompatibleProvider
from stream_connect import BoundedResolver
from test_stream_transport import start_server


class Scenario:
    def __init__(self):
        self.mode="normal"
        self.calls=0
        self.requests=[]
        self.closed=threading.Event()
        self.started=threading.Event()


def upstream(scenario):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self,*args):
            pass

        def do_POST(self):
            payload=json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            scenario.calls+=1
            scenario.requests.append((self.path,payload,self.headers.get("Accept-Encoding")))
            mode=scenario.mode
            scenario.started.set()
            try:
                if mode in ("redirect","rate","timeout"):
                    self.send_response({"redirect":307,"rate":429,"timeout":504}[mode])
                    if mode=="redirect":
                        self.send_header("Location","https://unused.invalid/")
                    self.send_header("Content-Length","0")
                    self.end_headers()
                    return
                if mode=="header_stall":
                    deadline=time.monotonic()+5
                    while time.monotonic()<deadline:
                        if select.select([self.connection],[],[],0.05)[0] and not self.connection.recv(1):
                            scenario.closed.set()
                            return
                    return
                if mode=="header_trickle":
                    self.wfile.write(b"HTTP/1.0 200 OK\r\nContent-Type: application/json\r\nX-Slow: ")
                    self.wfile.flush()
                    for _ in range(50):
                        self.wfile.write(b"x")
                        self.wfile.flush()
                        time.sleep(0.08)
                    return
                if mode=="body_trickle":
                    self.send_response(200)
                    self.send_header("Content-Type","application/json")
                    self.send_header("Content-Length","100")
                    self.send_header("Connection","close")
                    self.end_headers()
                    self.wfile.write(b'{"unfinished":"')
                    self.wfile.flush()
                    for _ in range(50):
                        self.wfile.write(b"x")
                        self.wfile.flush()
                        time.sleep(0.08)
                    return
                if self.path.endswith("/responses"):
                    result={"status":"completed","incomplete_details":None,"output":[
                        {"type":"message","role":"assistant","status":"completed",
                         "content":[{"type":"output_text","text":"synthetic response"}]}]}
                else:
                    result={"choices":[{"finish_reason":"stop","message":{"role":"assistant",
                                                                         "content":"synthetic response"}}]}
                raw=json.dumps(result).encode()
                self.send_response(200)
                self.send_header("Content-Type","application/json")
                self.send_header("Connection","close")
                if mode=="oversize":
                    self.send_header("Content-Length","65537")
                else:
                    self.send_header("Content-Length",str(len(raw)))
                if mode=="duplicate_length":
                    self.send_header("Content-Length",str(len(raw)))
                if mode=="ambiguous":
                    self.send_header("Transfer-Encoding","chunked")
                if mode=="encoding":
                    self.send_header("Content-Encoding","gzip")
                self.end_headers()
                if mode=="normal":
                    self.wfile.write(raw)
                    self.wfile.flush()
            except OSError:
                scenario.closed.set()
    return Handler


class ProviderTransportTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp=tempfile.TemporaryDirectory(prefix="phonei-json-provider-")
        cls.addClassCleanup(temp.cleanup)
        root=Path(temp.name)
        ca=_ca(root,"fixture-json-ca")
        key,cert=_leaf(root,"fixture-json",ca,server=True)
        cls.tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        cls.tls.load_cert_chain(str(cert),str(key))
        cls.trust=ssl.create_default_context(cafile=str(ca[1]))

    def setUp(self):
        self.scenario=Scenario()
        self.upstream=start_server(upstream(self.scenario),self.addCleanup,self.tls)
        self.base=f"https://127.0.0.1:{self.upstream.server_port}/v1"

    def provider(self,**kwargs):
        return CompatibleProvider(self.base,"fixture-provider-key","fixture-model",
                                  timeout=1,nonstream_tls_context=self.trust,**kwargs)

    def fail_kind(self,kind,provider=None):
        provider=provider or self.provider()
        with self.assertRaises(ProviderError) as exc:
            provider.complete("respond","Explain rain","Auto")
        self.assertEqual(exc.exception.kind,kind)

    def test_real_tls_chat_profiles_and_responses_ignore_ambient_proxy(self):
        for profile,path,cap in (("chat_legacy","/v1/chat/completions","max_tokens"),
                                 ("chat_modern","/v1/chat/completions","max_completion_tokens"),
                                 ("responses","/v1/responses","max_output_tokens")):
            with self.subTest(profile=profile), patch.dict(os.environ,{
                    "HTTP_PROXY":"http://127.0.0.1:1","HTTPS_PROXY":"http://127.0.0.1:1",
                    "ALL_PROXY":"http://127.0.0.1:1","NO_PROXY":""}):
                provider=self.provider(main_profile=profile)
                self.assertIsNone(provider.opener)
                self.assertEqual(provider.complete("respond","Explain rain","Auto"),"synthetic response")
            actual_path,payload,encoding=self.scenario.requests[-1]
            self.assertEqual(actual_path,path)
            self.assertEqual(payload["model"],"fixture-model")
            self.assertEqual(payload[cap],provider.response_tokens)
            self.assertEqual(encoding,"identity")
            self.assertNotIn("stream",payload)
            if profile=="responses":
                self.assertEqual(payload["input"],"Explain rain")
                self.assertFalse(payload["store"])
            else:
                self.assertEqual(payload["messages"][-1],{"role":"user","content":"Explain rain"})
        self.assertEqual(self.scenario.calls,3)

    def test_real_redirect_and_status_mapping_without_retry(self):
        for mode,kind in (("redirect","unavailable"),("rate","rate_limit"),("timeout","timeout")):
            self.scenario.mode=mode
            self.fail_kind(kind)
        self.assertEqual(self.scenario.calls,3)

    def test_header_and_body_trickle_deadlines(self):
        for mode in ("header_stall","header_trickle","body_trickle"):
            with self.subTest(mode=mode):
                self.scenario.mode=mode
                self.scenario.closed.clear()
                start=time.monotonic()
                self.fail_kind("timeout")
                self.assertLess(time.monotonic()-start,2.5)
                self.assertTrue(self.scenario.closed.wait(2))
        self.assertEqual(self.scenario.calls,3)

    def test_response_framing_and_cap_rejected_before_retry(self):
        for mode in ("oversize","duplicate_length","ambiguous","encoding"):
            with self.subTest(mode=mode):
                self.scenario.mode=mode
                self.fail_kind("invalid")
        self.assertEqual(self.scenario.calls,4)

    def test_bounded_dns_stall_no_provider_or_unbounded_workers(self):
        release=threading.Event()
        started=threading.Event()
        count=[]
        def lookup(host,port,*_):
            count.append((host,port))
            started.set()
            release.wait(5)
            return [(socket.AF_INET,socket.SOCK_STREAM,socket.IPPROTO_TCP,"",("127.0.0.1",port))]
        resolver=BoundedResolver(max_workers=1,lookup=lookup)
        provider=self.provider(nonstream_resolver=resolver)
        try:
            start=time.monotonic()
            self.fail_kind("timeout",provider)
            self.assertTrue(started.is_set())
            self.assertLess(time.monotonic()-start,2.5)
            self.fail_kind("rate_limit",provider)
            self.assertEqual(len(count),1)
            self.assertEqual(self.scenario.calls,0)
        finally:
            release.set()
        deadline=time.monotonic()+2
        while time.monotonic()<deadline:
            if resolver._slots.acquire(blocking=False):
                resolver._slots.release()
                break
            time.sleep(0.02)
        else:
            self.fail("Resolver did not recover")

    def test_hostname_verification_blocks_http_credentials(self):
        port=self.upstream.server_port
        resolver=BoundedResolver(lookup=lambda *_:[
            (socket.AF_INET,socket.SOCK_STREAM,socket.IPPROTO_TCP,"",("127.0.0.1",port))])
        provider=CompatibleProvider(f"https://fixture.invalid:{port}/v1",
            "fixture-provider-key","fixture-model",timeout=1,
            nonstream_resolver=resolver,nonstream_tls_context=self.trust)
        self.fail_kind("unavailable",provider)
        self.assertEqual(self.scenario.calls,0)


if __name__=="__main__":
    unittest.main()
