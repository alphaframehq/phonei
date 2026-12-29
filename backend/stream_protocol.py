"""Bounded incremental text stream framing and strict provider Chat profiles.

Pure pull-based adapter. No networking, server route, persistence or retries.
Only real upstream text deltas are emitted, never a split completed response.
"""
from dataclasses import dataclass, field
import json
import time
from uuid import UUID

PROFILES = ("openai_chat", "openrouter_chat")
ERROR_CODES = frozenset(("cancelled", "timeout", "incomplete", "refusal",
                         "invalid", "unavailable", "rate_limit", "limit"))
MAX_READ_CHUNK = 8192
MAX_SSE_EVENT = 32 * 1024
MAX_UPSTREAM_BYTES = 512 * 1024
MAX_UPSTREAM_EVENTS = 2048
MAX_TEXT_CHARS = 12000  # Existing gateway /respond limit, not localization.
MAX_TEXT_BYTES = 48_000
MAX_DELTA_BYTES = 1024
MAX_FRAME_BYTES = 8192
MAX_FRAMES = 1024  # Including start and terminal.
MAX_WIRE_BYTES = 256 * 1024


class StreamFault(Exception):
    def __init__(self, code):
        self.code = code if code in ERROR_CODES else "invalid"
        super().__init__(self.code)


class StreamControl:
    """Cancellation and absolute/byte idle/meaningful text deadlines.

    Checks before/after a pull; the eventual transport must also bound blocking
    socket reads/writes and close them on cancellation. A pure iterator cannot
    interrupt a blocking read. Heartbeats reset only byte idle, never text idle
    or the original absolute deadline.
    """
    def __init__(self, *, clock=time.monotonic, cancelled=lambda: False,
                 total_seconds=60, wire_idle_seconds=15, text_idle_seconds=25):
        if (not 0 < wire_idle_seconds <= total_seconds
                or not 0 < text_idle_seconds <= total_seconds <= 60):
            raise ValueError("Invalid stream limits")
        self.clock, self.cancelled = clock, cancelled
        now = clock()
        self.deadline = now+total_seconds
        self.last_wire = self.last_text = now
        self.wire_idle = wire_idle_seconds
        self.text_idle = text_idle_seconds

    def check(self):
        if self.cancelled():
            raise StreamFault("cancelled")
        now = self.clock()
        if (now >= self.deadline or now-self.last_wire >= self.wire_idle
                or now-self.last_text >= self.text_idle):
            raise StreamFault("timeout")

    def io_timeout(self):
        """Remaining bound for transport reads/connects; not a DNS interrupt."""
        self.check()
        now = self.clock()
        return max(0.001, min(self.deadline-now, self.last_wire+self.wire_idle-now,
                              self.last_text+self.text_idle-now))

    def wire_progress(self):
        self.check()
        self.last_wire = self.clock()

    def text_progress(self, text):
        self.check()
        if text.strip():
            self.last_text = self.clock()


@dataclass(frozen=True)
class SSEEvent:
    name: str
    data: str = field(repr=False)  # Never inadvertently dump provider payloads.


def iter_sse(chunks, control):
    """Incremental strict UTF-8 SSE framing (LF, CRLF, CR, comments, multiline data).

    Source must yield bounded nonempty byte chunks and end by StopIteration.
    Event/value/total/event-count bounds apply even if the source never emits
    useful text. Retry/id/unknown SSE metadata has no reconnect authority.
    """
    line = bytearray()
    data = []
    name = "message"
    skip_lf = False
    first = True
    block_bytes = total = count = 0
    source = iter(chunks)
    while True:
        control.check()
        try:
            chunk = next(source)
        except StopIteration:
            break
        control.check()
        if not isinstance(chunk, bytes) or not chunk:
            raise StreamFault("invalid")
        if len(chunk) > MAX_READ_CHUNK:
            raise StreamFault("limit")
        total += len(chunk)
        if total > MAX_UPSTREAM_BYTES:
            raise StreamFault("limit")
        control.wire_progress()
        for byte in chunk:
            if skip_lf:
                skip_lf = False
                if byte == 10:
                    continue
            # Reserve both CRLF bytes for a CR even if it is a bare CR.
            block_bytes += 2 if byte == 13 else 1
            if block_bytes > MAX_SSE_EVENT:
                raise StreamFault("limit")
            if byte not in (10, 13):
                line.append(byte)
                continue
            if byte == 13:
                skip_lf = True
            raw = bytes(line)
            line.clear()
            try:
                value = raw.decode("utf-8")
            except UnicodeError as exc:
                raise StreamFault("invalid") from exc
            if first:
                first = False
                value = value.removeprefix("\ufeff")
            if not value:
                if data:
                    count += 1
                    if count > MAX_UPSTREAM_EVENTS:
                        raise StreamFault("limit")
                    control.check()
                    yield SSEEvent(name or "message", "\n".join(data))
                data.clear()
                name = "message"
                block_bytes = 0
            elif not value.startswith(":"):
                key, _, value = value.partition(":")
                if value.startswith(" "):
                    value = value[1:]
                if key == "data":
                    data.append(value)
                elif key == "event":
                    name = value
    control.check()
    if line or data:
        # A truncated final SSE event is not a complete response.
        raise StreamFault("incomplete")


def _unique(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("Duplicate JSON key")
        result[key] = value
    return result


def _bad_constant(_):
    raise ValueError("Unsupported JSON constant")


def _json(data):
    try:
        value = json.loads(data, object_pairs_hook=_unique, parse_constant=_bad_constant)
    except (ValueError, UnicodeError, RecursionError) as exc:
        raise StreamFault("invalid") from exc
    if not isinstance(value, dict):
        raise StreamFault("invalid")
    return value


def _content(delta):
    if not isinstance(delta, dict) or set(delta)-{
            "role", "content", "refusal", "tool_calls", "function_call", "audio",
            "reasoning", "reasoning_content", "reasoning_details"}:
        raise StreamFault("invalid")
    if "role" in delta and delta["role"] not in (None, "assistant"):
        raise StreamFault("invalid")
    refusal = delta.get("refusal")
    if refusal is not None:
        if not isinstance(refusal, str):
            raise StreamFault("invalid")
        if refusal:
            raise StreamFault("refusal")
    if any(delta.get(key) not in (None, []) for key in ("tool_calls", "function_call", "audio")):
        raise StreamFault("invalid")
    # Recognized thought metadata is intentionally not emitted.
    content = delta.get("content")
    if content is None:
        return ""
    if not isinstance(content, str):
        raise StreamFault("invalid")
    try:
        content.encode("utf-8")
    except UnicodeError as exc:
        raise StreamFault("invalid") from exc
    return content


def _split_delta(text):
    """Subdivide only a real, already-received delta to fit downstream framing."""
    parts = []
    size = 0
    for character in text:
        width = len(character.encode("utf-8"))
        if size+width > MAX_DELTA_BYTES:
            yield "".join(parts)
            parts, size = [], 0
        parts.append(character)
        size += width
    if parts:
        yield "".join(parts)


def iter_chat_text(events, profile, control):
    """Explicit one-choice Chat SSE profile. Success requires stop then [DONE].

    OpenRouter's documented repeated finish in a content-free usage record
    differs from OpenAI's empty-choice usage record. Other protocols must have
    separate reviewed state machines, not this one guessed at runtime.
    """
    if profile not in PROFILES:
        raise ValueError("Unsupported stream profile")
    finished = usage_seen = meaningful = False
    response_id = None
    chars = text_bytes = 0
    for event in events:
        control.check()
        if event.name == "error":
            raise StreamFault("unavailable")
        if event.name != "message":
            raise StreamFault("invalid")
        if event.data == "[DONE]":
            if not finished or not meaningful or profile == "openrouter_chat" and not usage_seen:
                raise StreamFault("incomplete")
            return
        body = _json(event.data)
        if body.get("error") is not None:
            error = body["error"]
            raise StreamFault("rate_limit" if isinstance(error, dict)
                              and type(error.get("code")) is int and error["code"] == 429
                              else "unavailable")
        current_id = body.get("id")
        if (not isinstance(current_id, str) or not 1 <= len(current_id) <= 256
                or response_id is not None and current_id != response_id
                or body.get("object") != "chat.completion.chunk"):
            raise StreamFault("invalid")
        response_id = current_id
        choices = body.get("choices")
        usage = body.get("usage")
        if not isinstance(choices, list) or usage is not None and not isinstance(usage, dict):
            raise StreamFault("invalid")
        if not choices:
            if (profile != "openai_chat" or not finished or usage_seen or usage is None):
                raise StreamFault("invalid")
            usage_seen = True
            continue
        if len(choices) != 1 or not isinstance(choices[0], dict):
            raise StreamFault("invalid")
        choice = choices[0]
        if type(choice.get("index")) is not int or choice["index"] != 0 or "finish_reason" not in choice:
            raise StreamFault("invalid")
        finish = choice["finish_reason"]
        if finish == "length":
            raise StreamFault("incomplete")
        if finish == "content_filter":
            raise StreamFault("refusal")
        if finish == "error":
            raise StreamFault("unavailable")
        if finish not in (None, "stop"):
            raise StreamFault("invalid")
        delta = choice.get("delta")
        text = _content(delta)
        if finished:
            # OpenRouter includes one content-free choice repeating stop before
            # [DONE]. No second text segment, finish or arbitrary usage.
            if (profile != "openrouter_chat" or usage_seen or usage is None
                    or finish != "stop" or text or set(delta)-{"content", "role"}):
                raise StreamFault("invalid")
            usage_seen = True
            continue
        if usage is not None:
            raise StreamFault("invalid")
        if finish == "stop":
            finished = True
        if text:
            chars += len(text)
            text_bytes += len(text.encode("utf-8"))
            if chars > MAX_TEXT_CHARS or text_bytes > MAX_TEXT_BYTES:
                raise StreamFault("limit")
            meaningful = meaningful or bool(text.strip())
            control.text_progress(text)
            for piece in _split_delta(text):
                control.check()
                yield piece
    # An EOF after a stop chunk but without the explicit sentinel is incomplete.
    raise StreamFault("incomplete")


class _Frames:
    def __init__(self, request_id):
        self.request_id = request_id
        self.seq = self.wire = 0

    def emit(self, kind, *, text=None, code=None):
        terminal = kind in ("done", "error")
        value = {"v": 1, "request_id": self.request_id, "seq": self.seq, "type": kind}
        if kind == "delta":
            value["text"] = text
        elif kind == "error":
            value["code"] = code
        try:
            encoded = json.dumps(value, ensure_ascii=False, separators=(",", ":"),
                                 allow_nan=False).encode("utf-8")+b"\n"
        except (ValueError, UnicodeError) as exc:
            raise StreamFault("invalid") from exc
        # Reserve one complete frame and a wire budget for a terminal error/done.
        reserve = 0 if terminal else MAX_FRAME_BYTES
        if (len(encoded) > MAX_FRAME_BYTES or self.wire+len(encoded)+reserve > MAX_WIRE_BYTES
                or self.seq >= MAX_FRAMES-(0 if terminal else 1)):
            raise StreamFault("limit")
        self.seq += 1
        self.wire += len(encoded)
        return encoded


def gateway_frames(request_id, chunks, profile, *, control=None):
    """Yield start, genuine text deltas, then one done/error NDJSON record.

    Caller validates/bills the request and checks upstream HTTP headers/status
    before starting this generator. Pull one frame at a time; close generator
    on downstream disconnect instead of draining. No retry or fallback.
    """
    if not isinstance(request_id, str) or str(UUID(request_id)) != request_id or profile not in PROFILES:
        raise ValueError("Invalid stream request/profile")
    control = control or StreamControl()
    frames = _Frames(request_id)
    source = iter(chunks)
    terminal = "done"
    error = None
    try:
        control.check()
        yield frames.emit("start")
        try:
            for text in iter_chat_text(iter_sse(source, control), profile, control):
                control.check()
                yield frames.emit("delta", text=text)
            control.check()
        except StreamFault as exc:
            terminal, error = "error", exc.code
        except TimeoutError:
            terminal, error = "error", "timeout"
        except OSError:
            terminal, error = "error", "unavailable"
    finally:
        # Stop upstream before reporting terminal. Closing a partially consumed
        # generator also comes through this path. Network adapter owns I/O close.
        close = getattr(source, "close", None)
        if callable(close):
            try:
                close()
            except OSError:
                pass
    yield frames.emit(terminal, code=error)
