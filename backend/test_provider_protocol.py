import io
import json
import threading
import unittest
from contextlib import closing
from email.message import Message
from http.client import HTTPConnection, IncompleteRead
from http.server import ThreadingHTTPServer
from urllib.error import HTTPError, URLError
from uuid import uuid4

from provider_protocol import (MAX_RESPONSE, ProviderError, ProviderTarget,
                               encode_success, read_json)
from server import Budget, CompatibleProvider, handler_for


def chat(text="Example", finish="stop", **message):
    return {"choices": [{"finish_reason": finish, "message":
                         {"role": "assistant", "content": text, **message}}]}


def responses(text="Example", **kwargs):
    return {
        "status": "completed", "output": [
            {"type": "reasoning", "summary": [{"text": "NOT_FOR_CLIENT"}]},
            {"type": "message", "role": "assistant", "status": "completed",
             "content": [{"type": "output_text", "text": text}]}],
        **kwargs,
    }


class WireResponse(io.BytesIO):
    status = 200

    def __init__(self, body, expected=None, *, raw=False):
        data = body if raw else json.dumps(body, ensure_ascii=True).encode("utf-8")
        super().__init__(data)
        self.headers = Message()
        self.headers["Content-Length"] = str(len(data) if expected is None else expected)


class FakeOpener:
    def __init__(self, *results):
        self.results = list(results)
        self.calls = []

    def open(self, request, timeout):
        self.calls.append((request.full_url, json.loads(request.data), timeout))
        result = self.results.pop(0)
        if isinstance(result, Exception):
            raise result
        return result


class ProviderProtocolTest(unittest.TestCase):
    def test_operator_profiles_route_by_model_slot_and_no_extra_fields(self):
        provider = CompatibleProvider(
            "https://example.test/v1", "synthetic-key", "main", "fast", "analysis",
            main_profile="chat_legacy", fast_profile="chat_modern", analysis_profile="responses",
            localize_model="localization", localize_profile="chat_modern",
            timeout=12, response_tokens=700, localization_tokens=2000,
        )
        mock = FakeOpener(WireResponse(chat()), WireResponse(chat()), WireResponse(responses()),
                          WireResponse(chat('{"key":"Text"}')))
        provider.opener = mock
        self.assertEqual(provider.complete("respond", "x" * 180, "English"), "Example")
        self.assertEqual(provider.complete("route", "नमस्ते", "Hindi"), "Example")
        self.assertEqual(provider.complete("analyze", "kaise hai", "Hinglish"), "Example")
        self.assertEqual(provider.localize({"key": "Text"}, "es"), '{"key":"Text"}')
        legacy, modern, response, localization = mock.calls
        self.assertEqual(legacy[0], "https://example.test/v1/chat/completions")
        self.assertEqual(legacy[1]["max_tokens"], 700)
        self.assertNotIn("max_completion_tokens", legacy[1])
        self.assertEqual(modern[1]["model"], "fast")
        self.assertEqual(modern[1]["max_completion_tokens"], 700)
        self.assertNotIn("max_tokens", modern[1])
        self.assertIn("Hindi", modern[1]["messages"][0]["content"])
        self.assertEqual(modern[1]["messages"][1]["content"], "नमस्ते")
        self.assertEqual(response[0], "https://example.test/v1/responses")
        self.assertEqual(response[1]["max_output_tokens"], 700)
        self.assertIs(response[1]["store"], False)
        self.assertNotIn("messages", response[1])
        self.assertIn("Roman-script Hindi mixed with English", response[1]["instructions"])
        self.assertEqual(localization[1]["model"], "localization")
        self.assertEqual(localization[1]["max_completion_tokens"], 2000)
        self.assertTrue(all(x[2] == 12 for x in mock.calls))
        self.assertTrue(all("tools" not in x[1] for x in mock.calls))

    def test_profiles_fail_at_startup_for_invalid_options(self):
        for kwargs in ({"main_profile":"unknown"}, {"fast_profile":"unknown"},
                       {"timeout":0}, {"timeout":21}, {"response_tokens":0},
                       {"localization_tokens":8193}):
            with self.subTest(kwargs=kwargs), self.assertRaises(ValueError):
                CompatibleProvider("https://example.test/v1", "key", "main", **kwargs)

    def test_chat_rejects_refusal_truncation_tools_and_malformed_shape(self):
        target = ProviderTarget("mock", "chat_modern")
        for body, expected in (
            (chat(finish="length"), "incomplete"), (chat(finish="content_filter"), "refusal"),
            (chat(refusal="DO_NOT_ECHO"), "refusal"), (chat(finish="tool_calls"), "invalid"),
            (chat(tool_calls=[{"name": "forbidden"}]), "invalid"), (chat(text=None), "invalid"),
            (chat(text="\ud800"), "invalid"), ({"choices": []}, "invalid"),
            ({"choices": [{"message":{"role":"assistant","content":"ambiguous"}}]}, "invalid"),
        ):
            with self.subTest(expected=expected), self.assertRaises(ProviderError) as cm:
                target.extract_text(body)
            self.assertEqual(cm.exception.kind, expected)

    def test_responses_only_completed_assistant_text_no_reasoning_or_actions(self):
        target = ProviderTarget("mock", "responses")
        self.assertEqual(target.extract_text(responses("नमस्ते")), "नमस्ते")
        for body, kind in (
            (responses(status="incomplete"), "incomplete"),
            (responses(status="failed"), "invalid"),
            (responses(incomplete_details={"reason":"max_output_tokens"}), "invalid"),
            (responses(output=[{"type":"function_call", "name":"forbidden"}]), "invalid"),
            (responses(output=[{"type":"message","role":"assistant","status":"completed",
                                "content":[{"type":"refusal","refusal":"DO_NOT_ECHO"}]}]), "refusal"),
            (responses(output=[{"type":"message","role":"assistant","status":"incomplete",
                                "content":[{"type":"output_text","text":"partial"}]}]), "incomplete"),
        ):
            with self.subTest(kind=kind), self.assertRaises(ProviderError) as cm:
                target.extract_text(body)
            self.assertEqual(cm.exception.kind, kind)

    def test_body_cap_json_validation_and_declared_length(self):
        for body in (
            WireResponse(b"x" * (MAX_RESPONSE + 1), raw=True),
            WireResponse(b'{"text":"ok"}', expected=100, raw=True),
            WireResponse(b'{"x":1,"x":2}', raw=True),
            WireResponse(b'{"x":NaN}', raw=True),
            WireResponse(b'\xff', raw=True),
        ):
            with self.subTest(body_size=len(body.getvalue())), self.assertRaises(ProviderError) as cm:
                read_json(body, 100, clock=lambda: 0)
            self.assertEqual(cm.exception.kind, "invalid")
        body = WireResponse(chat())
        ticks = iter([0, 2])
        with self.assertRaises(ProviderError) as cm:
            read_json(body, 1, clock=lambda: next(ticks))
        self.assertEqual(cm.exception.kind, "timeout")

    def test_utf8_serialized_envelope_bound_includes_json_escapes(self):
        request_id = str(uuid4())
        valid = encode_success(request_id, "😀" * 16000, 32000)
        self.assertLessEqual(len(valid), MAX_RESPONSE)
        self.assertEqual(json.loads(valid)["text"], "😀" * 16000)
        for invalid in ("😀" * 16400, "\ud800", "x" * 32001):
            with self.subTest(length=len(invalid)), self.assertRaises(ProviderError):
                encode_success(request_id, invalid, 32000)
        escaped = encode_success(request_id, '"' * 32000, 32000)
        self.assertGreater(len(escaped), 32000)
        self.assertLessEqual(len(escaped), MAX_RESPONSE)

    def test_transport_maps_failures_once_and_does_not_fallback(self):
        for error, kind in (
            (HTTPError("https://example.test", 429, "HIDDEN", {}, io.BytesIO(b"HIDDEN")), "rate_limit"),
            (HTTPError("https://example.test", 307, "HIDDEN", {}, io.BytesIO(b"HIDDEN")), "unavailable"),
            (URLError(TimeoutError()), "timeout"),
            (TimeoutError(), "timeout"),
            (IncompleteRead(b"private"), "unavailable"),
        ):
            with self.subTest(kind=kind):
                provider = CompatibleProvider("https://example.test/v1", "key", "main", "fast")
                mock = FakeOpener(error, WireResponse(chat("WOULD RETRY")))
                provider.opener = mock
                with self.assertRaises(ProviderError) as cm:
                    provider.complete("route", "Hello", "English")
                self.assertEqual(cm.exception.kind, kind)
                self.assertEqual(len(mock.calls), 1)


class ProviderGatewayTest(unittest.TestCase):
    def setUp(self):
        self.token = "test-only-safe-staging-access-token"
        self.provider = CompatibleProvider("https://example.test/v1", "test-only-key", "mock",
                                           main_profile="chat_modern")
        self.mock = FakeOpener(
            WireResponse(chat(finish="length")),
            WireResponse(chat(refusal="DO_NOT_ECHO")),
            TimeoutError("SENSITIVE_UPSTREAM_ERROR"),
            HTTPError("https://example.test", 429, "HIDDEN", {}, io.BytesIO(b"HIDDEN")),
            WireResponse(chat("नमस्ते")),
        )
        self.provider.opener = self.mock
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), handler_for(self.token, self.provider, Budget(5)))
        thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(thread.join)
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)

    def send(self, request_id):
        with closing(HTTPConnection("127.0.0.1", self.server.server_port, timeout=4)) as con:
            con.request("POST", "/v1/ai/respond",
                        json.dumps({"text":"Explain the moon", "language":"Hindi", "request_id":request_id}),
                        {"Authorization":"Bearer " + self.token, "Content-Type":"application/json"})
            res = con.getresponse()
            return res.status, json.loads(res.read())

    def test_safe_error_mapping_quota_no_retry_and_success_envelope(self):
        for code, expected in ((502, "AI provider returned an incomplete response"),
                               (502, "AI provider declined this request"),
                               (504, "AI provider timed out"),
                               (503, "AI provider temporarily unavailable")):
            identifier = str(uuid4())
            self.assertEqual(self.send(identifier), (code, {"error": expected}))
            self.assertEqual(self.send(identifier)[0], 409)
        identifier = str(uuid4())
        self.assertEqual(self.send(identifier), (200, {"request_id": identifier, "text":"नमस्ते"}))
        self.assertEqual(self.send(str(uuid4()))[0], 429)
        self.assertEqual(len(self.mock.calls), 5)


if __name__ == "__main__":
    unittest.main()
