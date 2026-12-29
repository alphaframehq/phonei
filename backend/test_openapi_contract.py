"""Dependency-free regression checks against the gateway's documented API subset."""
import json
import re
import tempfile
import threading
import unittest
from contextlib import closing
from http.client import HTTPConnection
from http.server import ThreadingHTTPServer
from pathlib import Path
from uuid import uuid4

from server import (Budget, CATALOG, LANGUAGES, LANGUAGE_NAMES, MAX_ACTIVATION_BODY,
                    MAX_BODY, MAX_RESPONSE, MAX_TEXT, REQUEST_BODY_TIMEOUT_SECONDS, ROLES, ProviderError, handler_for)
from session_store import SessionStore


SPEC = json.loads((Path(__file__).with_name("openapi.json")).read_text(encoding="utf-8"))
TOKEN = "synthetic-staging-access-token-only"


class FakeProvider:
    def __init__(self):
        self.calls = 0

    def complete(self, _role, text, _language):
        self.calls += 1
        if text == "mock refusal":
            raise ProviderError(kind="refusal")
        if text == "mock rate limit":
            raise ProviderError(kind="rate_limit")
        if text == "mock provider timeout":
            raise ProviderError(kind="timeout")
        return "Test reply"

    def localize(self, chunk, _language):
        self.calls += 1
        return json.dumps(chunk)


class OpenAPIContractTest(unittest.TestCase):
    def assert_schema(self, schema, data):
        """Check the contract's bounded schema subset, not a full OAS validator."""
        if "$ref" in schema:
            prefix = "#/components/schemas/"
            self.assertTrue(schema["$ref"].startswith(prefix))
            schema = SPEC["components"]["schemas"][schema["$ref"][len(prefix):]]
        kind = schema.get("type")
        if kind == "object":
            self.assertIsInstance(data, dict)
            self.assertTrue(set(schema.get("required", ())).issubset(data))
            props = schema["properties"]
            if schema.get("additionalProperties") is False:
                self.assertTrue(set(data).issubset(props))
            for key, value in data.items():
                self.assert_schema(props[key], value)
        elif kind == "string":
            self.assertIsInstance(data, str)
            if "minLength" in schema:
                self.assertGreaterEqual(len(data), schema["minLength"])
            if "maxLength" in schema:
                self.assertLessEqual(len(data), schema["maxLength"])
            if "pattern" in schema:
                self.assertIsNotNone(re.search(schema["pattern"], data))
        elif kind == "array":
            self.assertIsInstance(data,list)
            if schema.get("uniqueItems"):
                self.assertEqual(len(data),len(set(data)))
            if "minItems" in schema:
                self.assertGreaterEqual(len(data),schema["minItems"])
            if "maxItems" in schema:
                self.assertLessEqual(len(data),schema["maxItems"])
            for value in data:
                self.assert_schema(schema["items"],value)
        elif kind == "integer":
            self.assertIs(type(data), int)
            if "minimum" in schema:
                self.assertGreaterEqual(data, schema["minimum"])
            if "maximum" in schema:
                self.assertLessEqual(data, schema["maximum"])
        elif kind == "boolean":
            self.assertIs(type(data), bool)
        if "const" in schema:
            self.assertEqual(data, schema["const"])
        if "enum" in schema:
            self.assertIn(data, schema["enum"])

    def call(self, server, path, *, method="POST", token=None, body=None, raw=None,
             content_type="application/json", expected=None):
        headers = {"Content-Type": content_type}
        if token is not None:
            headers["Authorization"] = "Bearer " + token
        if raw is None and method == "POST":
            raw = json.dumps(body, ensure_ascii=False).encode("utf-8")
        operation = SPEC["paths"][path][method.lower()]
        if expected == 200 and method == "POST":
            schema = operation["requestBody"]["content"]["application/json"]["schema"]
            self.assert_schema(schema, body)
        with closing(HTTPConnection("127.0.0.1", server.server_port, timeout=4)) as connection:
            connection.request(method, path, raw, headers)
            res = connection.getresponse()
            data = res.read()
            result = json.loads(data)
            self.assertEqual(res.status, expected)
            self.assertEqual(res.getheader("Cache-Control"), "no-store")
            self.assertEqual(res.getheader("Content-Type"), "application/json; charset=utf-8")
            self.assertEqual(int(res.getheader("Content-Length")), len(data))
            self.assertLessEqual(len(data), MAX_RESPONSE)
            documented = operation["responses"][str(res.status)]
            self.assert_schema(documented["content"]["application/json"]["schema"], result)
            return result

    def start(self, handler):
        server = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(thread.join)
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return server

    def test_schema_routes_version_auth_limits_and_language_sets(self):
        self.assertTrue(SPEC["openapi"].startswith("3.1."))
        from gateway_http import MAX_CONNECTIONS,MAX_HEADER_LINE,MAX_HEADER_BYTES,HEADER_TIMEOUT
        admission=SPEC["x-phonei-private-admission"]
        self.assertEqual(admission["bind"],"127.0.0.1")
        self.assertEqual(admission["default-worker-connections"],MAX_CONNECTIONS)
        self.assertEqual(admission["worker-connections-config-range"],[1,128])
        self.assertEqual(admission["max-request-line-and-header-line-bytes"],MAX_HEADER_LINE)
        self.assertEqual(admission["max-request-line-and-headers-total-bytes"],MAX_HEADER_BYTES)
        self.assertEqual(admission["max-request-line-and-header-read-seconds"],HEADER_TIMEOUT)
        self.assertEqual(admission["provider-global-slots-default"],4)
        self.assertEqual(admission["provider-installation-combined-slots-default"],2)
        self.assertEqual(admission["provider-installation-stream-slots"],1)
        expected_paths = {"/healthz", "/v1/session/status", "/v1/session/activate", "/v1/ai/respond/stream", "/v1/capabilities",
                          "/v1/ai/respond/attachment", "/v1/capabilities/attachments"} | {
            "/v1/ai/" + role for role in set(ROLES) | {"localize"}
        }
        self.assertEqual(set(SPEC["paths"]), expected_paths)
        ids = [operation["operationId"] for methods in SPEC["paths"].values() for operation in methods.values()]
        self.assertEqual(len(ids), len(set(ids)))
        schemas = SPEC["components"]["schemas"]
        self.assertEqual(set(schemas["AIRequest"]["properties"]["language"]["enum"]), set(LANGUAGES))
        self.assertEqual(set(schemas["LocalizeRequest"]["properties"]["language"]["enum"]),
                         set(LANGUAGE_NAMES) - {"English", "Hindi", "Hinglish"})
        self.assertEqual(schemas["AIRequest"]["properties"]["text"]["maxLength"], MAX_TEXT)
        self.assertIsNotNone(re.fullmatch(schemas["LocalizeRequest"]["properties"]["text"]["pattern"],
                                        CATALOG["version"] + ":0"))
        for role in set(ROLES) | {"localize"}:
            operation = SPEC["paths"]["/v1/ai/" + role]["post"]
            self.assertEqual(operation["security"], [{"StagingBearer":[]},{"InstallationBearer":[]}])
            self.assertEqual(operation["x-phonei-max-request-body-bytes"], MAX_BODY)
            self.assertEqual(operation["x-phonei-max-response-body-bytes"], MAX_RESPONSE)
            self.assertEqual(operation["x-phonei-max-body-read-seconds"], REQUEST_BODY_TIMEOUT_SECONDS)
            self.assertEqual(set(operation["responses"]), {"200","400","401","409","413","415","429","502","503","504"})
        stream = SPEC["paths"]["/v1/ai/respond/stream"]["post"]
        self.assertEqual(stream["security"], [{"InstallationBearer":[]}])
        self.assertIs(stream["x-phonei-enabled-by-default"], False)
        self.assertEqual(set(stream["responses"]),{"200","400","401","404","409","413","415","422","429","502","503","504"})
        from stream_protocol import MAX_FRAME_BYTES, MAX_FRAMES, MAX_WIRE_BYTES, MAX_TEXT_CHARS, MAX_TEXT_BYTES, MAX_DELTA_BYTES, ERROR_CODES
        for key, expected in (("max-frame-bytes",MAX_FRAME_BYTES),("max-frames",MAX_FRAMES),
                              ("max-response-body-bytes",MAX_WIRE_BYTES),("max-text-codepoints",MAX_TEXT_CHARS),
                              ("max-text-utf8-bytes",MAX_TEXT_BYTES),("max-delta-utf8-bytes",MAX_DELTA_BYTES)):
            self.assertEqual(stream["x-phonei-"+key],expected)
        self.assertEqual(set(schemas["StreamError"]["properties"]["code"]["enum"]),ERROR_CODES)
        capability = SPEC["paths"]["/v1/capabilities"]["get"]
        self.assertEqual(capability["security"], [{"InstallationBearer":[]}])
        self.assertEqual(set(capability["responses"]), {"200","400","401","503"})
        self.assertEqual(capability["x-phonei-max-response-body-bytes"],4096)
        self.assertEqual(set(schemas["GatewayCapabilities"]["properties"]["languages"]["items"]["enum"]),set(LANGUAGES))
        self.assertEqual(SPEC["paths"]["/healthz"]["get"]["security"], [])
        self.assertEqual(SPEC["paths"]["/v1/session/status"]["get"]["security"], [{"InstallationBearer":[]}])
        activation = SPEC["paths"]["/v1/session/activate"]["post"]
        self.assertEqual(activation["security"], [])
        self.assertIs(activation["x-phonei-enabled-by-default"], False)
        self.assertEqual(activation["x-phonei-max-request-body-bytes"], MAX_ACTIVATION_BODY)
        self.assertEqual(activation["x-phonei-max-body-read-seconds"], REQUEST_BODY_TIMEOUT_SECONDS)
        self.assertEqual(set(activation["responses"]), {"200","401","404","429","503"})
        self.assertEqual(set(schemas["SessionStatus"]["properties"]),
                         {"status","expires_at","remaining_calls","quota_resets_at"})
        self.assertEqual(set(schemas["ActivationResponse"]["properties"]), {"access_token","expires_at"})
        for name, schema in schemas.items():
            self.assertFalse(schema["additionalProperties"], name)
            self.assertEqual(set(schema["required"]), set(schema["properties"]), name)
            if name != "ActivationResponse":
                self.assertNotIn("access_token", schema["properties"])
            self.assertTrue({"provider_key","token_digest","password","api_key"}.isdisjoint(schema["properties"]))

    def test_reviewed_attachment_contract_matches_runtime_and_default_is_private(self):
        from attachment_contract import (ATTACHMENT_PATH, ATTACHMENT_CAPABILITIES_PATH,
                                         MAX_ATTACHMENT_BYTES, MEDIA_TYPE)
        from hashlib import sha256
        post = SPEC["paths"][ATTACHMENT_PATH]["post"]
        get = SPEC["paths"][ATTACHMENT_CAPABILITIES_PATH]["get"]
        self.assertEqual(post["security"], [{"InstallationBearer":[]}])
        self.assertEqual(get["security"], [{"InstallationBearer":[]}])
        self.assertIs(post["x-phonei-enabled-by-default"],False)
        self.assertEqual(post["x-phonei-max-attachment-bytes"],MAX_ATTACHMENT_BYTES)
        self.assertEqual(post["x-phonei-max-request-body-bytes"],MAX_BODY)
        self.assertEqual(set(post["responses"]),{"200","400","401","404","409","413","415","429","502","503","504"})
        class Stub(FakeProvider):
            def prepare_attachment(self,text,content,language):
                return text,content,language
            def complete_attachment(self,prepared):
                self.calls+=1
                return "Fixture text"
        with tempfile.TemporaryDirectory() as temp:
            sessions=SessionStore(Path(temp)/"session.sqlite")
            _,token=sessions.issue()
            provider=Stub()
            for enabled in (False,True):
                server=self.start(handler_for(None,provider,None,sessions=sessions,attachment_enabled=enabled))
                caps=self.call(server,ATTACHMENT_CAPABILITIES_PATH,method="GET",token=token,expected=200)
                self.assertEqual(caps["media_types"],[MEDIA_TYPE] if enabled else [])
                self.assertEqual(caps["state"],"configured" if enabled else "disabled")
                self.assertEqual(caps["provider_verification"],"not_checked")
                payload=self.payload()
                raw="Résumé".encode("utf-8")
                payload.update(reviewed=True,attachment={"media_type":MEDIA_TYPE,
                    "utf8_text":raw.decode(),"size_bytes":len(raw),"sha256":sha256(raw).hexdigest()})
                self.call(server,ATTACHMENT_PATH,token=token,body=payload,expected=200 if enabled else 404)
            self.assertEqual(provider.calls,1)

    @staticmethod
    def payload(text="Explain the moon", language="Auto"):
        return {"text":text,"language":language,"request_id":str(uuid4())}

    def test_current_shared_gateway_success_and_documented_error_responses(self):
        provider = FakeProvider()
        server = self.start(handler_for(TOKEN, provider, Budget(7)))
        self.call(server, "/healthz", method="GET", expected=200)
        self.call(server, "/v1/session/status", method="GET", token=TOKEN, expected=401)
        self.call(server, "/v1/capabilities", method="GET", token=TOKEN, expected=401)
        self.call(server, "/v1/session/activate", body={"invitation":"not-enabled"}, expected=404)
        self.call(server, "/v1/ai/respond/stream", token=TOKEN, body=self.payload(), expected=404)
        self.call(server, "/v1/ai/respond", body=self.payload(), expected=401)
        self.call(server, "/v1/ai/respond", token=TOKEN, raw=b"{", expected=400)
        self.call(server, "/v1/ai/respond", token=TOKEN, body=self.payload("OTP TEST_ONLY"), expected=400)
        self.call(server, "/v1/ai/respond", token=TOKEN, raw=b"x"*(MAX_BODY+1), expected=413)
        self.call(server, "/v1/ai/respond", token=TOKEN, body=self.payload(), content_type="text/plain", expected=415)
        first = self.payload()
        output = self.call(server, "/v1/ai/respond", token=TOKEN, body=first, expected=200)
        self.assertEqual(output["request_id"], first["request_id"])
        self.call(server, "/v1/ai/respond", token=TOKEN, body=first, expected=409)
        for role in ("route","analyze"):
            self.call(server, "/v1/ai/"+role, token=TOKEN, body=self.payload(), expected=200)
        localized = self.call(server, "/v1/ai/localize", token=TOKEN,
                              body=self.payload(CATALOG["version"]+":0","es"), expected=200)
        self.assertEqual(set(json.loads(localized["text"])), set(CATALOG["chunks"][0]))
        for text, status in (("mock refusal",502),("mock rate limit",503),("mock provider timeout",504)):
            self.call(server, "/v1/ai/respond", token=TOKEN, body=self.payload(text), expected=status)
        self.call(server, "/v1/ai/respond", token=TOKEN, body=self.payload(), expected=429)
        self.assertEqual(provider.calls, 7)

    def test_current_session_status_and_one_time_activation_contracts(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        sessions = SessionStore(Path(folder.name)/"sessions.sqlite3")
        provider = FakeProvider()
        _, manual = sessions.issue()
        _, _, invite = sessions.issue_invitation()
        disabled = self.start(handler_for(None, provider, None, sessions=sessions))
        self.call(disabled, "/v1/session/activate", body={"invitation":invite}, expected=404)
        self.call(disabled, "/v1/session/status", method="GET", token=manual, expected=200)
        capabilities=self.call(disabled,"/v1/capabilities",method="GET",token=manual,expected=200)
        self.assertEqual(capabilities["streaming"]["state"],"disabled")
        self.assertEqual(capabilities["provider_verification"],"not_checked")
        enabled = self.start(handler_for(None, provider, None, sessions=sessions,
                                         invite_activation=True, invite_attempts=3))
        self.call(enabled, "/v1/session/status", method="GET", expected=401)
        self.call(enabled, "/v1/session/activate", body={"invitation":"invalid"}, expected=401)
        activation = self.call(enabled, "/v1/session/activate", body={"invitation":invite}, expected=200)
        status = self.call(enabled, "/v1/session/status", method="GET", token=activation["access_token"], expected=200)
        self.assertEqual(status["remaining_calls"], 20)
        self.assertEqual(status["expires_at"], activation["expires_at"])
        self.assertNotIn("access_token", status)
        self.call(enabled, "/v1/session/activate", body={"invitation":invite}, expected=401)
        self.call(enabled, "/v1/session/activate", body={"invitation":invite}, expected=429)
        self.assertEqual(provider.calls, 0)


if __name__ == "__main__":
    unittest.main()
