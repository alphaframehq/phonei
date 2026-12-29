"""Read-only configured gateway capability API tests, no provider traffic."""
from contextlib import closing
from datetime import datetime, timedelta, timezone
from http.client import HTTPConnection
from pathlib import Path
from types import SimpleNamespace
import json
import sqlite3
import tempfile
import unittest

from server import (CompatibleProvider, handler_for, Budget, LANGUAGES, ROLES,
                    MAX_BODY, MAX_TEXT, MAX_CAPABILITIES_RESPONSE)
from session_store import SessionStore
from stream_protocol import (MAX_FRAME_BYTES, MAX_FRAMES, MAX_WIRE_BYTES, MAX_DELTA_BYTES,
                             MAX_TEXT_CHARS, MAX_TEXT_BYTES)
from test_stream_transport import start_server

PATH="/v1/capabilities"


class CapabilityTest(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory(prefix="phonei-capability-")
        self.addCleanup(temp.cleanup)
        self.root=Path(temp.name)
        self.now=datetime(2026,1,1,tzinfo=timezone.utc)
        self.store=SessionStore(self.root/"sessions.sqlite",daily_calls=10,install_daily_calls=5,
                                now=lambda:self.now)
        self.install,self.token=self.store.issue(ttl_hours=1)
        self.calls=0

    def provider(self,slots):
        options={name+"_stream_profile":"openai_chat" for name in slots}
        provider=CompatibleProvider("https://127.0.0.1:1/v1","fixture-provider-key",
                                    "fixture-private-model",**options)
        def forbidden(*args,**kwargs):
            self.calls+=1
            raise AssertionError("Capability metadata must never invoke provider work")
        provider.complete=forbidden
        provider.prepare_stream=forbidden
        provider.opener=SimpleNamespace(open=forbidden)
        return provider

    def gateway(self,slots=(),enabled=False,shared=False):
        provider=self.provider(slots)
        budget=Budget(5) if shared else None
        handler=handler_for("synthetic-staging-bearer-fixture" if shared else None,
                            provider,budget,sessions=None if shared else self.store,
                            stream_enabled=enabled)
        return start_server(handler,self.addCleanup)

    def call(self,gateway,status,*,token=None,path=PATH,headers=None,body=None,missing=False):
        values={} if missing else {"Authorization":"Bearer "+(token or self.token)}
        if headers:
            values.update(headers)
        with closing(HTTPConnection("127.0.0.1",gateway.server_port,timeout=3)) as connection:
            connection.request("GET",path,body,values)
            response=connection.getresponse()
            raw=response.read()
            self.assertEqual(response.status,status)
            self.assertEqual(response.getheader("Cache-Control"),"no-store")
            self.assertEqual(response.getheader("Content-Type"),"application/json; charset=utf-8")
            self.assertLessEqual(len(raw),MAX_CAPABILITIES_RESPONSE)
            self.assertNotIn(self.token.encode(),raw)
            self.assertNotIn(b"fixture-provider-key",raw)
            self.assertNotIn(b"fixture-private-model",raw)
            self.assertNotIn(b"127.0.0.1:1",raw)
            return json.loads(raw)

    def test_disabled_limited_configured_metadata_without_inference(self):
        for slots,enabled,state,effective in (
                (("main","fast","analysis"),False,"disabled",[]),
                (("fast",),True,"limited",["fast"]),
                (("main","analysis"),True,"limited",["analysis","main"]),
                (("main","fast","analysis"),True,"configured",["analysis","fast","main"])):
            with self.subTest(state=state,slots=slots):
                gateway=self.gateway(slots,enabled)
                payload=self.call(gateway,200)
                self.assertEqual(payload,{
                    "version":1,"operations":sorted(set(ROLES)|{"localize"}),
                    "languages":sorted(LANGUAGES),
                    "request":{"max_body_bytes":MAX_BODY,"max_text_codepoints":MAX_TEXT},
                    "streaming":{"state":state,"protocol":"ndjson-v1","operation":"respond",
                        "eligible_target_slots":effective,"max_frame_bytes":MAX_FRAME_BYTES,
                        "max_frames":MAX_FRAMES,"max_response_bytes":MAX_WIRE_BYTES,
                        "max_delta_utf8_bytes":MAX_DELTA_BYTES,"max_text_codepoints":MAX_TEXT_CHARS,
                        "max_text_utf8_bytes":MAX_TEXT_BYTES},
                    "provider_verification":"not_checked"})
                self.assertIn("Auto",payload["languages"])
        self.assertEqual(self.calls,0)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],5)

    def test_rotation_revocation_expiry_and_shared_token_denied(self):
        gateway=self.gateway(("main",),True)
        self.call(gateway,200)
        _,replacement=self.store.issue(self.install,ttl_hours=1)
        self.call(gateway,401)
        self.call(gateway,200,token=replacement)
        self.store.revoke(self.install)
        self.call(gateway,401,token=replacement)
        _,expiring=self.store.issue(ttl_hours=1)
        self.now+=timedelta(hours=2)
        self.call(gateway,401,token=expiring)
        self.call(self.gateway(shared=True),401,token="synthetic-staging-bearer-fixture")
        self.assertEqual(self.calls,0)

    def test_body_headers_query_duplicate_credentials_before_provider(self):
        gateway=self.gateway()
        self.call(gateway,401,missing=True)
        self.call(gateway,401,token="synthetic-invalid")
        self.call(gateway,400,body=b"x")
        self.call(gateway,400,headers={"Transfer-Encoding":"chunked"})
        self.call(gateway,400,headers={"Content-Encoding":"gzip"})
        self.call(gateway,400,headers={"Expect":"100-continue"})
        self.call(gateway,404,path=PATH+"?x=1")
        with closing(HTTPConnection("127.0.0.1",gateway.server_port,timeout=3)) as conn:
            conn.putrequest("GET",PATH)
            conn.putheader("Authorization","Bearer "+self.token)
            conn.putheader("Authorization","Bearer "+self.token)
            conn.endheaders()
            res=conn.getresponse()
            self.assertEqual(res.status,401)
            self.assertEqual(set(json.loads(res.read())),{"error"})
        self.assertEqual(self.calls,0)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],5)

    def test_storage_failure_is_generic_and_bounded(self):
        gateway=self.gateway()
        def failing(_):
            raise sqlite3.Error("synthetic-private-storage-detail")
        self.store.authorized=failing
        self.assertEqual(self.call(gateway,503),{"error":"Session storage unavailable"})
        self.assertEqual(self.calls,0)


if __name__=="__main__":
    unittest.main()
