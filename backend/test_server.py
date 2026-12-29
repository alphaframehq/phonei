import json
import socket
import threading
import unittest
from http.client import HTTPConnection, HTTPResponse
from http.server import ThreadingHTTPServer
from uuid import uuid4
from server import Budget, CompatibleProvider, InputError, ProviderError, handler_for, validate_request, CATALOG, LANGUAGE_NAMES, validate_translations

TOKEN = "test-only-long-mock-access-token"

class Fake:
    def __init__(self): self.calls = []
    def localize(self,chunk,language):
        self.calls.append(("localize",chunk,language))
        return json.dumps({k:"Localized "+v for k,v in chunk.items()})
    def complete(self, role, text, language):
        self.calls.append((role, text, language))
        if text == "fail provider": raise ProviderError()
        return "Test answer: " + text

class GatewayTest(unittest.TestCase):
    def setUp(self):
        self.fake = Fake()
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), handler_for(TOKEN, self.fake, Budget(3, 1)))
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
    def tearDown(self):
        self.server.shutdown(); self.server.server_close(); self.thread.join()
    def request(self, path="/v1/ai/respond", body=None, token=TOKEN, raw=None):
        con = HTTPConnection("127.0.0.1", self.server.server_port, timeout=4)
        headers = {"Authorization": "Bearer " + token, "Content-Type": "application/json"}
        if raw is None: raw = json.dumps(body if body is not None else self.payload())
        con.request("POST", path, raw, headers)
        res = con.getresponse()
        value = res.status, json.loads(res.read())
        con.close()
        return value
    def payload(self, text="Explain the moon"):
        return {"text": text, "language":"Auto", "request_id":str(uuid4())}
    def test_chat_and_roles(self):
        for role in ["route", "analyze", "respond"]:
            status, body = self.request("/v1/ai/" + role)
            self.assertEqual(status, 200); self.assertIn("Test answer", body["text"])
        self.assertEqual([i[0] for i in self.fake.calls], ["route","analyze","respond"])
    def test_auth(self):
        self.assertEqual(self.request(token="wrong")[0],401); self.assertEqual(self.fake.calls,[])
    def test_shared_staging_token_cannot_read_session_status(self):
        con = HTTPConnection("127.0.0.1", self.server.server_port, timeout=4)
        try:
            con.request("GET", "/v1/session/status", headers={"Authorization": "Bearer " + TOKEN})
            res = con.getresponse()
            self.assertEqual((res.status, json.loads(res.read())), (401, {"error": "Access denied"}))
            self.assertEqual(res.getheader("Cache-Control"), "no-store")
        finally:
            con.close()
        self.assertEqual(self.fake.calls, [])

    def test_unknown_endpoint(self):
        self.assertEqual(self.request("/v1/weather")[0],404);self.assertEqual(self.fake.calls,[])
    def test_sensitive(self):
        self.assertEqual(self.request(body=self.payload("My OTP is 123456"))[0],400);self.assertEqual(self.fake.calls,[])
    def test_fields(self):
        p=self.payload();p["url"]="https://example.com";self.assertEqual(self.request(body=p)[0],400)
        self.assertEqual(self.request(raw="broken")[0],400)
        self.assertEqual(self.request(body=self.payload("x"*2200))[0],400)
    def test_reject_ambiguous_transfer_encoding_and_content_type_before_quota(self):
        payload = self.payload()
        raw = json.dumps(payload).encode("utf-8")
        authorization = "Authorization: Bearer " + TOKEN
        length = "Content-Length: " + str(len(raw))
        content_type = "Content-Type: application/json"

        def send(headers):
            request = "\r\n".join(["POST /v1/ai/respond HTTP/1.1",
                                  "Host: localhost", authorization, length, *headers]) + "\r\n\r\n"
            with socket.create_connection(("127.0.0.1", self.server.server_port), timeout=4) as con:
                con.sendall(request.encode("ascii") + raw)
                response = HTTPResponse(con)
                try:
                    response.begin()
                    return response.status, json.loads(response.read())
                finally:
                    response.close()

        expected = (415, {"error":"Expected JSON with Content-Length"})
        for headers in (
            (),
            ("Content-Type:",),
            ("Content-Type: text/plain",),
            (content_type, "Content-Type: text/plain"),
            (content_type, content_type),
            (content_type, "Transfer-Encoding:"),
            (content_type, "Transfer-Encoding: identity"),
            (content_type, "Transfer-Encoding: chunked"),
            (content_type, "Transfer-Encoding:", "Transfer-Encoding: chunked"),
        ):
            with self.subTest(headers=headers):
                self.assertEqual(send(headers), expected)
        self.assertEqual(send((content_type, length))[0], 400)
        self.assertEqual(send((content_type, authorization))[0], 401)
        self.assertEqual(self.fake.calls, [])
        # Same request ID remains available, and the full allowance is intact.
        status, body = send(("Content-Type: Application/JSON; charset=UTF-8",))
        self.assertEqual(status, 200)
        self.assertEqual(body["request_id"], payload["request_id"])
        self.assertEqual(self.request()[0], 200)
        self.assertEqual(self.request()[0], 200)
        self.assertEqual(self.request()[0], 429)
        self.assertEqual(len(self.fake.calls), 3)

    def test_duplicate_and_limit(self):
        p=self.payload()
        self.assertEqual(self.request(body=p)[0],200)
        self.assertEqual(self.request(body=p)[0],409)
        self.assertEqual(self.request()[0],200);self.assertEqual(self.request()[0],200)
        self.assertEqual(self.request()[0],429);self.assertEqual(len(self.fake.calls),3)
    def test_provider_error_no_retry(self):
        p=self.payload("fail provider");self.assertEqual(self.request(body=p)[0],502)
        self.assertEqual(self.request(body=p)[0],409);self.assertEqual(len(self.fake.calls),1)
    def test_named_languages(self):
        for lang in LANGUAGE_NAMES:
            p=self.payload();p["language"]=lang
            self.assertEqual(validate_request(p)[1],lang)
        p=self.payload();p["language"]="made-up"
        with self.assertRaises(InputError):validate_request(p)
    def test_unicode_sensitive(self):
        self.assertEqual(self.request(body=self.payload("code ১২৩৪৫৬"))[0],400)
    def test_global_language_secrets(self):
        for language, text in [("es", "mi contraseña es privada"), ("ar", "هذه كلمة المرور"),
                               ("ja", "パスワードは秘密です")]:
            p = self.payload(text)
            p["language"] = language
            self.assertEqual(self.request(body=p)[0], 400)
        self.assertEqual(self.fake.calls, [])

    def test_privacy_guard_rejects_before_quota_and_preserves_original(self):
        from test_privacy_guard import SENSITIVE_FIXTURES, UNSAFE_FORMAT_FIXTURES
        request_id = str(uuid4())
        for text in SENSITIVE_FIXTURES + UNSAFE_FORMAT_FIXTURES:
            with self.subTest(text=repr(text)):
                payload = self.payload(text)
                payload["request_id"] = request_id
                status, body = self.request(body=payload)
                self.assertEqual(status, 400)
                self.assertEqual(body, {"error": "Potentially sensitive text. Remove it before sending."})
        self.assertEqual(self.fake.calls, [])
        safe = "क्\u200dषेत्र, Ｃａｆｅ\u0301, A \u2067עברית\u2069 phrase"
        payload = self.payload(safe)
        payload["request_id"] = request_id
        status, body = self.request(body=payload)
        self.assertEqual(status, 200)
        self.assertEqual(body["text"], "Test answer: " + safe)
        self.assertEqual(self.fake.calls, [("respond", safe, "Auto")])
        self.assertEqual(self.request()[0], 200)
        self.assertEqual(self.request()[0], 200)
        self.assertEqual(self.request()[0], 429)

    def test_localization_fixed_catalog(self):
        p=self.payload(CATALOG["version"]+":0");p["language"]="ta"
        status,body=self.request("/v1/ai/localize",p);self.assertEqual(status,200)
        self.assertEqual(set(json.loads(body["text"])),set(CATALOG["chunks"][0]))
        self.assertEqual(self.fake.calls[0][1],CATALOG["chunks"][0])
        p["request_id"]=str(uuid4());p["text"]="arbitrary model prompt"
        self.assertEqual(self.request("/v1/ai/localize",p)[0],400)
        p["text"]=CATALOG["version"]+":99"
        self.assertEqual(self.request("/v1/ai/localize",p)[0],400)
        self.assertEqual(len(self.fake.calls),1)
    def test_localization_rejects_bad_data(self):
        chunk={"id":"Read"}
        for answer in ['{}','{"id":false}','{"id":"ok","extra":"x"}','{"id":"\\u202Eabc"}','{"id":" "}']:
            with self.assertRaises(ProviderError):validate_translations(answer,chunk)
        self.assertEqual(json.loads(validate_translations('{"id":"पढ़ें"}',chunk)),{"id":"पढ़ें"})
    def test_router(self):
        provider=CompatibleProvider("https://example.com/v1","test","main","fast","analysis")
        self.assertEqual(provider.pick_model("route","hello"),"fast")
        self.assertEqual(provider.pick_model("respond","hello"),"fast")
        self.assertEqual(provider.pick_model("respond","compare two plans"),"analysis")
        self.assertEqual(provider.pick_model("respond","x"*180),"main")
        self.assertEqual(provider.pick_model("analyze","hello"),"analysis")
    def test_invalid_provider_origin(self):
        for url in ("http://example.com", "https://x:y@example.com", "https://example.com?q=x"):
            with self.assertRaises(ValueError):CompatibleProvider(url,"test","main")
    def test_concurrency_limit(self):
        b=Budget(3,1);self.assertEqual(b.reserve("1"),200)
        self.assertEqual(b.reserve("2"),429);b.release()
        self.assertEqual(b.reserve("2"),200);b.release()

if __name__=="__main__":unittest.main()
