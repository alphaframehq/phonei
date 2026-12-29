"""Review-only exact ingress tests: synthetic loopback TLS, no deployed listener."""
from contextlib import closing
from http.client import HTTPSConnection, RemoteDisconnected
import json
import os
from pathlib import Path
import shutil
import socket
import ssl
import subprocess
import sys
import tempfile
import time
import unittest
from unittest.mock import patch
from uuid import uuid4

from render_stream_ingress import (BASE, STREAM_LOCATION, CAPABILITIES_LOCATION,
                                   render_streaming, write_local_fixture)

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "backend"))
from admin.test_admin_transport import _ca, _leaf
from server import CompatibleProvider, handler_for
from session_store import SessionStore
from test_stream_transport import Scenario, upstream_handler, start_server

ROUTE = "/v1/ai/respond/stream"
CAPABILITIES = "/v1/capabilities"


class RendererTest(unittest.TestCase):
    def test_exact_review_opt_in_preserves_default_deny(self):
        original = BASE.read_bytes()
        result = render_streaming(original)
        self.assertEqual(result, render_streaming(original))
        self.assertNotIn("location = " + ROUTE, original.decode())
        self.assertEqual(result.count("location = " + ROUTE), 1)
        self.assertIn(STREAM_LOCATION, result)
        for invariant in ("listen 127.0.0.1:8443 ssl;", "server_name phonei-api.invalid;",
                          "location ^~ /admin { return 404; }",
                          "location = /v1/session/activate { return 404; }",
                          "location / { return 404; }",
                          'if ($request_uri != "/v1/ai/respond/stream") { return 404; }',
                          "limit_except POST { deny all; }", "proxy_next_upstream off;",
                          "proxy_ignore_client_abort off;", "proxy_buffering off;",
                          "proxy_ignore_headers X-Accel-Buffering;", "proxy_read_timeout 35s;",
                          "limit_conn phonei_conn_ip 4;", "limit_conn phonei_conn_total 16;",
                          "limit_conn phonei_stream_conn_ip 1;", "limit_conn phonei_stream_conn_total 2;"):
            self.assertIn(invariant, result)
        self.assertNotIn("listen 0.0.0.0", result)
        self.assertEqual(original, BASE.read_bytes())

    def test_capabilities_requires_second_explicit_opt_in_and_keeps_default_unchanged(self):
        original=BASE.read_bytes()
        stream_only=render_streaming(original)
        combined=render_streaming(original,include_capabilities=True)
        self.assertEqual(combined,render_streaming(original,include_capabilities=True))
        self.assertNotIn("location = "+CAPABILITIES,original.decode())
        self.assertNotIn("location = "+CAPABILITIES,stream_only)
        self.assertEqual(combined.count("location = "+CAPABILITIES),1)
        self.assertIn(CAPABILITIES_LOCATION,combined)
        self.assertIn(STREAM_LOCATION,combined)
        self.assertIn('if ($request_method != GET) { return 405; }',combined)
        self.assertIn('if ($request_uri != "/v1/capabilities") { return 404; }',combined)
        self.assertIn("location ^~ /admin { return 404; }",combined)
        self.assertIn("location = /v1/session/activate { return 404; }",combined)
        self.assertIn("location = /healthz { return 404; }",combined)
        self.assertIn("listen 127.0.0.1:8443 ssl;",combined)
        self.assertNotIn("listen 0.0.0.0",combined)
        self.assertEqual(original,BASE.read_bytes())
        with self.assertRaises(ValueError):
            render_streaming(original,include_capabilities=1)
        # The local renderer CLI does not accept capabilities-only activation.
        with tempfile.TemporaryDirectory(prefix="phonei-cap-optin-",dir="/tmp") as directory:
            output=Path(directory)/"combined.conf"
            args=[sys.executable,str(ROOT/"infra"/"render_stream_ingress.py"),
                  "--output",str(output),"--enable-local-capabilities-fixture"]
            denied=subprocess.run(args,capture_output=True,timeout=10)
            self.assertNotEqual(denied.returncode,0)
            self.assertFalse(output.exists())
            accepted=subprocess.run(args+["--enable-local-stream-fixture"],capture_output=True,timeout=10)
            self.assertEqual(accepted.returncode,0)
            self.assertEqual(output.read_text(),combined)
            self.assertEqual(output.stat().st_mode & 0o777,0o600)

    def test_review_output_private_temp_only_and_no_overwrite(self):
        with tempfile.TemporaryDirectory(prefix="phonei-render-fixture-",dir="/tmp") as directory:
            root = Path(directory)
            path = root/"inert.conf"
            write_local_fixture(path,b"synthetic review fixture")
            self.assertEqual(path.read_bytes(),b"synthetic review fixture")
            self.assertEqual(path.stat().st_mode & 0o777,0o600)
            with self.assertRaises(FileExistsError):
                write_local_fixture(path,b"changed")
            self.assertEqual(path.read_bytes(),b"synthetic review fixture")
            public = root/"public"
            public.mkdir(mode=0o755)
            with self.assertRaises(ValueError):
                write_local_fixture(public/"no.conf",b"fixture")
            link = root/"alias"
            link.symlink_to(root,target_is_directory=True)
            with self.assertRaises(ValueError):
                write_local_fixture(link/"no.conf",b"fixture")
            target = root/"target"
            target.symlink_to(path)
            with self.assertRaises(FileExistsError):
                write_local_fixture(target,b"fixture")
        outside=ROOT if not ROOT.resolve().is_relative_to(Path("/tmp")) else Path("/")
        # A disposable checkout may itself be inside a private /tmp directory.
        # Ensure the outside-path assertion never attempts an actual write.
        with patch("render_stream_ingress.os.open") as attempted:
            with self.assertRaises(ValueError):
                write_local_fixture(outside/"no.conf",b"fixture")
            attempted.assert_not_called()

    def test_unknown_default_source_fails_closed(self):
        source = BASE.read_bytes()
        for altered in (source+b"\n", source.replace(b"127.0.0.1:8443", b"0.0.0.0:8443"),
                        source.replace(b"proxy_next_upstream off;", b"proxy_next_upstream error;")):
            with self.assertRaises(ValueError):
                render_streaming(altered)


class ActualIngressTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.nginx = os.getenv("PHONEI_TEST_NGINX") or shutil.which("nginx")
        if not cls.nginx:
            raise unittest.SkipTest("Explicit local NGINX executable not available")
        cls.nginx = str(Path(cls.nginx).resolve())

    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="phonei-review-ingress-")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        upstream_ca = _ca(self.root, "fixture-upstream-ca")
        key, cert = _leaf(self.root, "fixture-upstream", upstream_ca, server=True)
        edge_ca = _ca(self.root, "fixture-edge-ca")
        self.edge_cert = _leaf(self.root, "fixture-edge", edge_ca, server=True)
        self.edge_trust = ssl.create_default_context(cafile=str(edge_ca[1]))
        upstream_trust = ssl.create_default_context(cafile=str(upstream_ca[1]))
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.load_cert_chain(str(cert), str(key))
        self.scenario = Scenario()
        upstream = start_server(upstream_handler(self.scenario), self.addCleanup, tls)
        self.store = SessionStore(self.root/"synthetic.sqlite", daily_calls=10,
                                  install_daily_calls=5, parallel=2)
        self.install, self.token = self.store.issue()
        self.install2, self.token2 = self.store.issue()
        provider = CompatibleProvider(
            f"https://127.0.0.1:{upstream.server_port}/v1",
            "fixture-provider-key", "fixture-model",
            main_stream_profile="openai_chat", fast_stream_profile="openai_chat",
            analysis_stream_profile="openai_chat", stream_tls_context=upstream_trust)
        handler = handler_for(None, provider, None, sessions=self.store, stream_enabled=True)
        self.gateway = start_server(handler, self.addCleanup)

    def edge(self, opt_in, *, include_capabilities=False):
        self.assertTrue(opt_in or not include_capabilities)
        config = (render_streaming(BASE.read_bytes(),include_capabilities=include_capabilities)
                  if opt_in else BASE.read_text())
        with socket.socket() as free:
            free.bind(("127.0.0.1",0))
            port = free.getsockname()[1]
        base = self.root/("combined-opt-in" if include_capabilities else
                          "opt-in" if opt_in else "default")
        base.mkdir(mode=0o700)
        # Only synthetic fixture placeholders are changed, never deployed config.
        config = config.replace("127.0.0.1:8443", f"127.0.0.1:{port}")
        config = config.replace("127.0.0.1:8080", f"127.0.0.1:{self.gateway.server_port}")
        config = config.replace("phonei-api.invalid", "127.0.0.1")
        config = config.replace("/etc/phonei/tls/private-key.pem", str(self.edge_cert[0]))
        config = config.replace("/etc/phonei/tls/certificate.pem", str(self.edge_cert[1]))
        temp_paths = "\n".join(f"{kind}_temp_path {base}/{kind}_tmp;"
                               for kind in ("client_body","proxy","fastcgi","uwsgi","scgi"))
        complete = ("daemon off; master_process off;\n"
                    f"pid {base}/nginx.pid; lock_file {base}/nginx.lock;\n"
                    "error_log stderr crit; events { worker_connections 32; }\n"
                    "http {\n"+temp_paths+"\n"+config+"\n}\n")
        path = base/"nginx.conf"
        path.write_text(complete, encoding="utf-8")
        args = [self.nginx, "-p", str(base), "-c", str(path)]
        syntax = subprocess.run(args+["-t"], capture_output=True, timeout=10)
        self.assertEqual(syntax.returncode, 0, "Synthetic NGINX syntax check failed")
        log = (base/"errors").open("w+")
        self.addCleanup(log.close)
        process = subprocess.Popen(args, stdout=subprocess.DEVNULL, stderr=log)
        def stop():
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait(timeout=5)
        self.addCleanup(stop)
        for _ in range(100):
            if process.poll() is not None:
                self.fail("Synthetic NGINX exited before loopback readiness")
            try:
                with socket.create_connection(("127.0.0.1",port), timeout=0.1):
                    return port
            except OSError:
                time.sleep(0.025)
        self.fail("Synthetic NGINX readiness timed out")

    def request(self, port, *, path=ROUTE, method="POST", token=None, headers=None):
        connection = HTTPSConnection("127.0.0.1",port,context=self.edge_trust,timeout=4)
        self.addCleanup(connection.close)
        values = {"Content-Type":"application/json","Authorization":"Bearer "+(token or self.token),
                  "Connection":"close"}
        if headers:
            values.update(headers)
        payload = {"text":"Local synthetic test request","language":"Auto","request_id":str(uuid4())}
        connection.request(method,path,json.dumps(payload),values)
        response = connection.getresponse()
        self.addCleanup(response.close)
        return connection, response, payload

    def check_status(self, port, expected, **kwargs):
        connection, response, _ = self.request(port, **kwargs)
        with closing(connection), closing(response):
            self.assertEqual(response.status, expected)
            response.read()

    def test_attachment_paths_denied_in_all_existing_ingress_modes(self):
        # An enabled private app route must not accidentally become a rollout.
        # No user content or credentials; disposable TLS listener on loopback.
        for opt_in,with_caps in ((False,False),(True,False),(True,True)):
            edge=self.edge(opt_in,include_capabilities=with_caps)
            self.check_status(edge,404,path="/v1/ai/respond/attachment")
            self.check_status(edge,404,path="/v1/capabilities/attachments",method="GET")
        self.assertEqual(self.scenario.calls,0)

    def test_default_deny_and_exact_negative_routes(self):
        default = self.edge(False)
        self.check_status(default,404)
        edge = self.edge(True)
        self.check_status(edge,403,method="GET")
        for alias in (ROUTE+"/", ROUTE+"?x=1", ROUTE+"?", "/v1/ai/respond%2fstream",
                      "/v1/ai/respond//stream", "/admin/", "/v1/session/activate"):
            with self.subTest(path=alias):
                self.check_status(edge,404,path=alias)
                time.sleep(0.26)  # stay within deliberate ingress request rate.
        self.check_status(edge,401,token="synthetic-invalid")
        # NGINX 444 deliberately closes without HTTP. Depending on the TLS
        # close/write timing, the client observes EOF or an abrupt socket error.
        with self.assertRaises((RemoteDisconnected,BrokenPipeError,ConnectionResetError,ssl.SSLEOFError)):
            self.request(edge,headers={"Host":"not-the-approved-host.invalid"})
        self.assertEqual(self.scenario.calls,0)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],5)

    def capability_request(self, port, expected, *, token=None, path=CAPABILITIES,
                           method="GET", body=None, headers=None, duplicate=False):
        values={"Connection":"close"}
        if token is not None:
            values["Authorization"]="Bearer "+token
        if headers:
            values.update(headers)
        with closing(HTTPSConnection("127.0.0.1",port,context=self.edge_trust,timeout=4)) as con:
            if duplicate:
                con.putrequest(method,path)
                for key,value in values.items():
                    con.putheader(key,value)
                con.putheader("Authorization","Bearer "+self.token2)
                con.endheaders()
            else:
                con.request(method,path,body,values)
            with closing(con.getresponse()) as response:
                raw=response.read()
                if isinstance(expected,tuple):
                    self.assertIn(response.status,expected,(method,path))
                else:
                    self.assertEqual(response.status,expected,(method,path))
                if response.status in (200,401,400) and response.headers.get_content_type()=="application/json":
                    self.assertIn("no-store",response.getheader("Cache-Control",""))
                    self.assertLessEqual(len(raw),4096)
                    for forbidden in (self.token.encode(),self.token2.encode(),b"fixture-provider-key",
                                      b"fixture-model",b"synthetic.sqlite"):
                        self.assertNotIn(forbidden,raw)
                    return json.loads(raw)
                return raw

    def test_capability_default_and_stream_only_deny_then_combined_valid_auth(self):
        default=self.edge(False)
        self.capability_request(default,404,token=self.token)
        stream_only=self.edge(True)
        self.capability_request(stream_only,404,token=self.token)
        edge=self.edge(True,include_capabilities=True)
        payload=self.capability_request(edge,200,token=self.token)
        self.assertEqual(payload["version"],1)
        self.assertEqual(payload["provider_verification"],"not_checked")
        self.assertIn("Auto",payload["languages"])
        self.assertEqual(payload["streaming"]["state"],"configured")
        self.assertEqual(payload["streaming"]["eligible_target_slots"],["analysis","fast","main"])
        self.assertEqual(payload["streaming"]["protocol"],"ndjson-v1")
        self.assertEqual(self.capability_request(edge,401),{"error":"Access denied"})
        self.assertEqual(self.capability_request(edge,401,token="synthetic-invalid"),{"error":"Access denied"})
        self.capability_request(edge,(400,401),token=self.token,duplicate=True)
        _,rotated=self.store.issue(self.install)
        self.capability_request(edge,401,token=self.token)
        replaced=self.capability_request(edge,200,token=rotated)
        self.assertEqual(replaced,payload)
        self.assertTrue(self.store.revoke(self.install2))
        self.capability_request(edge,401,token=self.token2)
        self.assertEqual(self.store.status("Bearer "+rotated)["remaining_calls"],5)
        self.assertEqual(self.scenario.calls,0)

    def test_capability_exact_method_query_host_and_private_routes_no_provider(self):
        edge=self.edge(True,include_capabilities=True)
        for method in ("HEAD","POST","OPTIONS","PUT","DELETE"):
            with self.subTest(method=method):
                self.capability_request(edge,405,method=method,token=self.token)
        for alias in (CAPABILITIES+"/",CAPABILITIES+"?x=1",CAPABILITIES+"?",
                      "/v1/%63apabilities","/v1//capabilities","/admin/api/v1/overview",
                      "/v1/session/activate","/healthz"):
            with self.subTest(path=alias):
                self.capability_request(edge,404,path=alias,token=self.token)
        # A reviewed capability GET is bodyless. Do not strip a supplied body
        # at the proxy to make a malformed request look legitimate.
        self.assertEqual(self.capability_request(edge,400,token=self.token,body=b"x"),
                         {"error":"Invalid capability request"})
        self.assertEqual(self.capability_request(edge,400,token=self.token,
                                                headers={"Content-Encoding":"identity"}),
                         {"error":"Invalid capability request"})
        with self.assertRaises((RemoteDisconnected,BrokenPipeError,ConnectionResetError,ssl.SSLEOFError)):
            self.capability_request(edge,200,token=self.token,
                                    headers={"Host":"not-the-approved-host.invalid"})
        self.assertEqual(self.scenario.calls,0)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],5)

    def test_real_first_delta_and_edge_connection_limit(self):
        edge = self.edge(True,include_capabilities=True)
        self.capability_request(edge,200,token=self.token)
        self.assertEqual(self.scenario.calls,0)
        self.assertEqual(self.store.status("Bearer "+self.token)["remaining_calls"],5)
        self.scenario.mode="stall"
        conn,reply,payload = self.request(edge)
        with closing(conn), closing(reply):
            self.assertEqual(reply.status,200)
            self.assertEqual(reply.headers.get_content_type(),"application/x-ndjson")
            self.assertIn("no-store",reply.getheader("Cache-Control",""))
            self.assertEqual(json.loads(reply.readline())["type"],"start")
            self.assertEqual(json.loads(reply.readline())["text"],"नमस्ते")
            self.assertFalse(self.scenario.completed.is_set())
            self.check_status(edge,429,token=self.token2)
            self.assertEqual(self.store.status("Bearer "+self.token2)["remaining_calls"],5)
            self.assertEqual(self.scenario.calls,1)
            self.scenario.gate.set()
            rest = [json.loads(line) for line in reply]
            self.assertEqual([r["type"] for r in rest],["delta","done"])
            self.assertEqual([r["seq"] for r in rest],[2,3])
            self.assertTrue(all(r["request_id"]==payload["request_id"] for r in rest))
        self.assertTrue(self.scenario.completed.is_set())

    def test_slow_consumer_disconnect_releases_edge_and_gateway_capacity(self):
        edge = self.edge(True)
        self.scenario.mode="stall"
        connection,response,_=self.request(edge)
        self.assertEqual(json.loads(response.readline())["type"],"start")
        self.assertEqual(json.loads(response.readline())["type"],"delta")
        # Pause consumption while upstream is genuinely stalled, then cancel.
        time.sleep(0.25)
        self.assertFalse(self.scenario.completed.is_set())
        response.close()
        connection.close()
        self.assertTrue(self.scenario.closed.wait(3))
        deadline=time.monotonic()+2
        while self.store._stream_leases and time.monotonic()<deadline:
            time.sleep(0.02)
        self.assertFalse(self.store._stream_leases)
        self.scenario.mode="normal"
        conn,reply,_=self.request(edge,token=self.token2)
        with closing(conn), closing(reply):
            self.assertEqual(reply.status,200)
            self.assertEqual([json.loads(line)["type"] for line in reply],["start","delta","delta","done"])
        self.assertEqual(self.scenario.calls,2)


if __name__ == "__main__":
    unittest.main()
