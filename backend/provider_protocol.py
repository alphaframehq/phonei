"""Operator-selected provider wire profiles and strict, non-executable text output parsing."""
import json
import time
from dataclasses import dataclass


MAX_RESPONSE = 65_536
PROFILE_NAMES = ("chat_legacy", "chat_modern", "responses")


class ProviderError(Exception):
    """Typed safe failure; underlying provider data never returned to the client."""
    def __init__(self, message="Provider unavailable", *, kind="unavailable"):
        super().__init__(message)
        self.kind = kind


def public_error(error):
    return {
        "timeout": (504, "AI provider timed out"),
        "rate_limit": (503, "AI provider temporarily unavailable"),
        "refusal": (502, "AI provider declined this request"),
        "incomplete": (502, "AI provider returned an incomplete response"),
        "invalid": (502, "AI provider returned an invalid response"),
    }.get(error.kind, (502, "AI provider unavailable"))


def encode_success(request_id, answer, max_chars):
    if not isinstance(answer, str) or not answer.strip() or len(answer) > max_chars:
        raise ProviderError(kind="invalid")
    try:
        data = json.dumps({"request_id": request_id, "text": answer}, ensure_ascii=False).encode("utf-8")
    except (ValueError, UnicodeError) as exc:
        raise ProviderError(kind="invalid") from exc
    if len(data) > MAX_RESPONSE:
        raise ProviderError(kind="invalid")
    return data


def _object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("Duplicate JSON key")
        result[key] = value
    return result


def _reject_constant(_):
    raise ValueError("Unsupported JSON constant")


def read_json(stream, deadline, clock=time.monotonic):
    """Byte cap and monotonic body-read checks independent of transport.

    Production JSON transport separately enforces remaining socket/deadline
    bounds; an injected test opener alone may provide only inactivity timeout.
    """
    headers = stream.headers
    lengths = headers.get_all("Content-Length", [])
    if len(lengths) > 1 or (lengths and headers.get("Transfer-Encoding")):
        raise ProviderError(kind="invalid")
    expected = None
    if lengths:
        if not lengths[0].isascii() or not lengths[0].isdigit():
            raise ProviderError(kind="invalid")
        try:
            expected = int(lengths[0])
        except ValueError as exc:
            raise ProviderError(kind="invalid") from exc
        if not 0 < expected <= MAX_RESPONSE:
            raise ProviderError(kind="invalid")
    if headers.get("Content-Encoding", "identity").lower() != "identity":
        raise ProviderError(kind="invalid")

    data = bytearray()
    while True:
        if clock() >= deadline:
            raise ProviderError(kind="timeout")
        chunk = stream.read1(min(8192, MAX_RESPONSE + 1 - len(data)))
        if clock() >= deadline:
            raise ProviderError(kind="timeout")
        if not chunk:
            break
        data.extend(chunk)
        if len(data) > MAX_RESPONSE:
            raise ProviderError(kind="invalid")
    if expected is not None and len(data) != expected:
        raise ProviderError(kind="invalid")
    try:
        return json.loads(data.decode("utf-8"), object_pairs_hook=_object,
                          parse_constant=_reject_constant)
    except (ValueError, UnicodeError, RecursionError) as exc:
        raise ProviderError(kind="invalid") from exc


@dataclass(frozen=True)
class ProviderTarget:
    model: str
    profile: str

    def __post_init__(self):
        if not isinstance(self.model, str) or not self.model.strip() or len(self.model) > 200:
            raise ValueError("Set a valid provider model identifier")
        if self.profile not in PROFILE_NAMES:
            raise ValueError("Unknown provider protocol profile")

    @property
    def path(self):
        return "/responses" if self.profile == "responses" else "/chat/completions"

    def payload(self, system, text, max_tokens):
        if self.profile == "responses":
            return {"model": self.model, "instructions": system, "input": text,
                    "max_output_tokens": max_tokens, "store": False}
        token_parameter = "max_tokens" if self.profile == "chat_legacy" else "max_completion_tokens"
        return {"model": self.model, "messages": [{"role": "system", "content": system},
                                                   {"role": "user", "content": text}],
                token_parameter: max_tokens}

    def extract_text(self, body):
        if not isinstance(body, dict) or body.get("error") is not None:
            raise ProviderError(kind="invalid")
        answer = self._responses_text(body) if self.profile == "responses" else self._chat_text(body)
        if not isinstance(answer, str) or not answer.strip() or len(answer) > 32_000:
            raise ProviderError(kind="invalid")
        try:
            answer.encode("utf-8")
        except UnicodeError as exc:
            raise ProviderError(kind="invalid") from exc
        return answer

    @staticmethod
    def _chat_text(body):
        choices = body.get("choices")
        if not isinstance(choices, list) or len(choices) != 1 or not isinstance(choices[0], dict):
            raise ProviderError(kind="invalid")
        choice = choices[0]
        if choice.get("finish_reason") == "length":
            raise ProviderError(kind="incomplete")
        if choice.get("finish_reason") == "content_filter":
            raise ProviderError(kind="refusal")
        if choice.get("finish_reason") != "stop":
            raise ProviderError(kind="invalid")
        message = choice.get("message")
        if not isinstance(message, dict) or message.get("role") != "assistant":
            raise ProviderError(kind="invalid")
        refusal = message.get("refusal")
        if refusal is not None and not isinstance(refusal, str):
            raise ProviderError(kind="invalid")
        if refusal:
            raise ProviderError(kind="refusal")
        if message.get("tool_calls") or message.get("function_call"):
            raise ProviderError(kind="invalid")
        return message.get("content")

    @staticmethod
    def _responses_text(body):
        if body.get("status") == "incomplete":
            raise ProviderError(kind="incomplete")
        if body.get("status") != "completed" or body.get("incomplete_details") is not None:
            raise ProviderError(kind="invalid")
        output = body.get("output")
        if not isinstance(output, list):
            raise ProviderError(kind="invalid")
        texts = []
        for item in output:
            if not isinstance(item, dict):
                raise ProviderError(kind="invalid")
            if item.get("type") == "reasoning":
                continue  # Never forward internal reasoning items.
            if item.get("type") != "message" or item.get("role") != "assistant":
                raise ProviderError(kind="invalid")
            if item.get("status") == "incomplete":
                raise ProviderError(kind="incomplete")
            if item.get("status") != "completed" or not isinstance(item.get("content"), list):
                raise ProviderError(kind="invalid")
            for part in item["content"]:
                if not isinstance(part, dict):
                    raise ProviderError(kind="invalid")
                if part.get("type") == "refusal":
                    raise ProviderError(kind="refusal")
                if part.get("type") != "output_text" or not isinstance(part.get("text"), str):
                    raise ProviderError(kind="invalid")
                texts.append(part["text"])
        return "".join(texts)
