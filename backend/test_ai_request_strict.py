"""All private AI routes consume one strict UTF-8 JSON envelope before spend."""
import json
from http.client import HTTPResponse
from http.server import ThreadingHTTPServer
from pathlib import Path
import socket
import tempfile
import threading
import unittest
from uuid import uuid4

from server import Budget, CATALOG, handler_for
from session_store import SessionStore
from test_server import Fake, TOKEN


class CheckedFake(Fake):
    supports_streaming = True

    def __init__(self):
        super().__init__()
        self.selected = 0

    def stream_target(self, text):
        self.selected += 1
        return None


class StrictAIRequestTest(unittest.TestCase):
    routes = ("/v1/ai/respond", "/v1/ai/analyze", "/v1/ai/route",
              "/v1/ai/localize", "/v1/ai/respond/stream")

    def start(self, *, revocable=True):
        fake=CheckedFake()
        budget=None
        store=None
        if revocable:
            root=tempfile.TemporaryDirectory(prefix="phonei-strict-json-")
            self.addCleanup(root.cleanup)
            store=SessionStore(Path(root.name)/"synthetic.sqlite",
                               daily_calls=20,install_daily_calls=20)
            _,token=store.issue()
            handler=handler_for(None,fake,None,sessions=store,stream_enabled=True)
        else:
            token=TOKEN
            budget=Budget(20)
            handler=handler_for(token,fake,budget)
        server=ThreadingHTTPServer(("127.0.0.1",0),handler)
        worker=threading.Thread(target=server.serve_forever,daemon=True)
        worker.start()
        def stop():
            server.shutdown()
            server.server_close()
            worker.join(2)
        self.addCleanup(stop)
        return server,fake,token,store,budget

    def payload(self, route, *, request_id=None):
        if route.endswith("/localize"):
            text,lang=CATALOG["version"]+":0","fr"
        else:
            text,lang="Explain चाँद 🌙","Auto"
        return {"text":text,"language":lang,"request_id":request_id or str(uuid4())}

    def send(self, server, token, route, raw, *, content_type="application/json",
             extra=(), length=None):
        lines=["POST "+route+" HTTP/1.1","Host: localhost","Authorization: Bearer "+token,
               "Content-Type: "+content_type,
               "Content-Length: "+(str(len(raw)) if length is None else length),*extra]
        with socket.create_connection(("127.0.0.1",server.server_port),timeout=3) as con:
            con.sendall(("\r\n".join(lines)+"\r\n\r\n").encode("latin-1")+raw)
            response=HTTPResponse(con)
            try:
                response.begin()
                return response.status, json.loads(response.read())
            finally:
                response.close()

    def test_duplicate_fields_nonfinite_constants_and_encoding_all_revocable_routes(self):
        server,fake,token,store,_=self.start()
        auth="Bearer "+token
        for route in self.routes:
            body=self.payload(route)
            valid=json.dumps(body,ensure_ascii=False).encode("utf-8")
            for raw in (
                    b'{"text":"first reviewed",'+valid[1:],
                    b'{"language":"English",'+valid[1:],
                    b'{"request_id":"ignored",'+valid[1:],
                    b'{"te\\u0078t":"same decoded key",'+valid[1:],
                    valid[:-1]+b',"unknown":{"key":1,"key":2}}',
                    valid[:-1]+b',"unknown":NaN}',
                    valid[:-1]+b',"unknown":Infinity}',
                    valid[:-1]+b',"unknown":-Infinity}',
                    json.dumps(body,ensure_ascii=False).encode("utf-16"),
                    json.dumps(body,ensure_ascii=False).encode("utf-32"),
                    b'\xef\xbb\xbf'+valid,
                    b'\xff'+valid,
                    valid+b" {}",
                    ):
                with self.subTest(route=route,raw_length=len(raw)):
                    self.assertEqual(self.send(server,token,route,raw),
                                     (400,{"error":"Invalid JSON"}))
        self.assertEqual(fake.calls,[])
        self.assertEqual(fake.selected,0)
        self.assertEqual(store.status(auth)["remaining_calls"],20)

    def test_ambiguous_request_framing_all_routes_before_quota_selection(self):
        server,fake,token,store,_=self.start()
        for route in self.routes:
            raw=json.dumps(self.payload(route)).encode()
            for content_type,extra in (
                    ("application/json; charset=utf-16",()),
                    ("application/json; charset=utf-8; charset=utf-8",()),
                    ("application/json; x-test=ignored",()),
                    ("application/json",("Expect: 100-continue",)),
                    ("application/json",("Content-Encoding: identity",)),
                    ("application/json",("Content-Encoding:",)),
                    ("application/json",("Transfer-Encoding:",)),
                    ("application/json",("Content-Type: application/json",)),
                    ):
                with self.subTest(route=route,content_type=content_type,extra=extra):
                    self.assertEqual(self.send(server,token,route,raw,
                                               content_type=content_type,extra=extra),
                                     (415,{"error":"Expected JSON with Content-Length"}))
            self.assertEqual(self.send(server,token,route,raw,length="²"),
                             (400,{"error":"Content-Length required"}))
        self.assertEqual(fake.calls,[])
        self.assertEqual(fake.selected,0)
        self.assertEqual(store.status("Bearer "+token)["remaining_calls"],20)

    def test_valid_utf8_and_explicit_charset_normal_nonstream_routes(self):
        server,fake,token,store,_=self.start()
        roles=[]
        for route in self.routes[:-1]:
            body=self.payload(route)
            raw=json.dumps(body,ensure_ascii=False).encode("utf-8")
            # Existing clients may omit charset or explicitly declare UTF-8.
            media="application/json; charset=UTF-8" if route.endswith("/respond") else "application/json"
            status,response=self.send(server,token,route,raw,content_type=media)
            self.assertEqual(status,200,(route,response))
            self.assertEqual(response["request_id"],body["request_id"])
            if not route.endswith("/localize"):
                self.assertIn(body["text"],response["text"])
            roles.append(route.rsplit("/",1)[-1])
        self.assertEqual([c[0] for c in fake.calls],roles)
        self.assertEqual(store.status("Bearer "+token)["remaining_calls"],16)

    def test_shared_token_nonstream_is_same_strict_contract_and_no_quota_on_deny(self):
        server,fake,token,_,budget=self.start(revocable=False)
        body=self.payload(self.routes[0])
        valid=json.dumps(body,ensure_ascii=False).encode("utf-8")
        self.assertEqual(self.send(server,token,self.routes[0],
                                   b'{"text":"ignored",'+valid[1:])[0],400)
        self.assertEqual(self.send(server,token,self.routes[0],
                                   json.dumps(body).encode("utf-16"))[0],400)
        self.assertEqual(self.send(server,token,self.routes[0],valid,
                                   extra=("Content-Encoding: identity",))[0],415)
        self.assertFalse(budget.ids)
        self.assertFalse(fake.calls)
        self.assertEqual(self.send(server,token,self.routes[0],valid)[0],200)
        self.assertEqual(budget.ids,{body["request_id"]})
        self.assertEqual(len(fake.calls),1)


if __name__=="__main__":
    unittest.main()
