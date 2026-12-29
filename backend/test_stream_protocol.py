"""Synthetic upstream chunks only, no network provider or user data."""
import json
import unittest
from unittest.mock import patch

import stream_protocol as sp

ID = "12345678-1234-4321-8123-123456789abc"


def event(value, ending="\n"):
    if not isinstance(value, str):
        value = json.dumps(value, ensure_ascii=False, separators=(",", ":"))
    return ("data: "+value+ending+ending).encode("utf-8")


def chunk(text=None, finish=None, *, delta=None, identity="fixture-id", usage=None, index=0):
    if delta is None:
        delta = {"content":text} if text is not None else {}
    return {"id":identity,"object":"chat.completion.chunk",
            "choices":[{"index":index,"delta":delta,"finish_reason":finish}],
            "usage":usage}


def success(*texts):
    return [*(event(chunk(text)) for text in texts),
            event(chunk(finish="stop")),event("[DONE]")]


def records(frames):
    result = [json.loads(frame) for frame in frames]
    for seq, item in enumerate(result):
        assert item["seq"] == seq and item["request_id"] == ID and item["v"] == 1
        fields = {"v","request_id","seq","type"}
        if item["type"] == "delta":
            fields.add("text")
        elif item["type"] == "error":
            fields.add("code")
        assert set(item) == fields
    assert result[0]["type"]=="start"
    assert sum(r["type"] in ("done","error") for r in result)==1
    assert result[-1]["type"] in ("done","error")
    return result


class Source:
    def __init__(self, chunks):
        self.chunks=iter(chunks)
        self.pulls=0
        self.closed=False

    def __iter__(self):
        return self

    def __next__(self):
        self.pulls+=1
        item=next(self.chunks)
        if isinstance(item,Exception):
            raise item
        return item

    def close(self):
        self.closed=True


class FakeClock:
    now=0
    def __call__(self):
        return self.now
    def advance(self, seconds):
        self.now+=seconds


class StreamProtocolTest(unittest.TestCase):
    def stream(self,chunks,profile="openai_chat",control=None):
        return records(sp.gateway_frames(ID,chunks,profile,control=control))

    def error(self, chunks, code, *, profile="openai_chat", text=None, control=None):
        result=self.stream(chunks,profile,control)
        self.assertEqual(result[-1],{"v":1,"request_id":ID,"seq":len(result)-1,
                                     "type":"error","code":code})
        if text is not None:
            self.assertEqual("".join(r.get("text","") for r in result),text)
        return result

    def test_incremental_before_terminal_and_no_read_ahead(self):
        # Upstream source will not yield the second chunk until explicitly pulled.
        source=Source(success("नमस्ते"," café"))
        frames=sp.gateway_frames(ID,source,"openai_chat")
        start=json.loads(next(frames))
        self.assertEqual(start["type"],"start")
        self.assertEqual(source.pulls,0)
        first=json.loads(next(frames))
        self.assertEqual(first["text"],"नमस्ते")
        self.assertEqual(first["seq"],1)
        self.assertEqual(source.pulls,1)
        self.assertFalse(source.closed)
        second=json.loads(next(frames))
        self.assertEqual(second["text"]," café")
        self.assertEqual(source.pulls,2)
        done=json.loads(next(frames))
        self.assertEqual(done["type"],"done")
        self.assertEqual(source.pulls,4)
        self.assertTrue(source.closed)  # Before terminal is exposed.
        with self.assertRaises(StopIteration):
            next(frames)

    def test_utf8_fragmented_sse_multiline_and_crlf(self):
        raw=json.dumps(chunk("مرحبا नमस्ते 🌍"),ensure_ascii=False,separators=(",",":"))
        # Break JSON across lines at a comma; joined newline is JSON whitespace.
        left,right=raw.split(",",1)
        stream=("\ufeff: keepalive\r\n\r\ndata: "+left+",\r\ndata: "+right+"\r\n\r\n").encode()
        stream+=event(chunk(finish="stop"),"\r")+event("[DONE]","\r\n")
        result=self.stream([bytes((b,)) for b in stream])
        self.assertEqual([r["type"] for r in result],["start","delta","done"])
        self.assertEqual(result[1]["text"],"مرحبا नमस्ते 🌍")

    def test_openai_role_and_usage_accounting_not_text(self):
        usage={"id":"fixture-id","object":"chat.completion.chunk","choices":[],
               "usage":{"completion_tokens":1,"synthetic_meta":"not user display"}}
        result=self.stream([event(chunk(delta={"role":"assistant","content":""})),
                            event(chunk("hi",delta={"content":"hi","reasoning_content":"hidden fixture"})),
                            event(chunk(finish="stop")),event(usage),event("[DONE]")])
        self.assertEqual([r["type"] for r in result],["start","delta","done"])
        self.assertEqual(result[1]["text"],"hi")
        self.assertNotIn("hidden fixture",json.dumps(result))
        self.assertNotIn("synthetic_meta",json.dumps(result))

    def test_openrouter_required_repeated_usage_finish_and_comments(self):
        last=chunk(finish="stop",delta={"role":"assistant","content":""})
        usage=chunk(finish="stop",delta={"role":"assistant","content":""},
                    usage={"total_tokens":12})
        result=self.stream([b": keepalive\n\n",event(chunk("hello")),event(last),
                            event(usage),event("[DONE]")],"openrouter_chat")
        self.assertEqual([r["type"] for r in result],["start","delta","done"])
        self.error([event(chunk("hello")),event(last),event("[DONE]")],
                   "incomplete",profile="openrouter_chat",text="hello")
        self.error([event(chunk("hello")),event(last),event(usage),event("[DONE]")],
                   "invalid",text="hello")
        self.error([event(chunk("hello")),event(last),event(usage),event(usage),event("[DONE]")],
                   "invalid",profile="openrouter_chat",text="hello")
        self.error([event(chunk("hello")),event(last),event(chunk("extra","stop",usage={})),event("[DONE]")],
                   "invalid",profile="openrouter_chat",text="hello")

    def test_unverified_finish_and_malformed_terminal(self):
        first=event(chunk("partial"))
        for chunks,code in (
            ([first],"incomplete"),
            ([first,event(chunk(finish="stop"))],"incomplete"),
            ([first,event("[DONE]")],"incomplete"),
            ([first,event(chunk("tail","length")),event("[DONE]")],"incomplete"),
            ([first,event(chunk(finish="content_filter"))],"refusal"),
            ([first,event(chunk(finish="error"))],"unavailable"),
            ([first,event(chunk(finish="tool_calls"))],"invalid"),
            ([first,event(chunk(finish="unknown"))],"invalid"),
            ([first,event(chunk(finish="stop")),b"data: [DONE]\n"],"incomplete"),
            ([first,event(chunk(finish="stop")),event(chunk("late"))],"invalid"),
        ):
            with self.subTest(code=code,chunks=len(chunks)):
                self.error(chunks,code,text="partial")
        self.error(success("   "),"incomplete",text="   ")

    def test_refusal_tool_audio_unknown_and_surrogate_never_emitted(self):
        first=event(chunk("partial"))
        for delta, code in (
            ({"refusal":"private refusal detail","content":"do not emit"},"refusal"),
            ({"content":"do not emit","tool_calls":[{"function":"not permitted"}]},"invalid"),
            ({"content":"do not emit","function_call":{}},"invalid"),
            ({"content":"do not emit","audio":{"data":"not permitted"}},"invalid"),
            ({"content":"do not emit","role":"user"},"invalid"),
            ({"content":"do not emit","unrecognized":"not permitted"},"invalid"),
        ):
            result=self.error([first,event(chunk(delta=delta)),event("[DONE]")],code,text="partial")
            self.assertNotIn("do not emit",json.dumps(result))
            self.assertNotIn("private refusal detail",json.dumps(result))
        bad=json.dumps(chunk(delta={"content":"\ud800"}),ensure_ascii=True)
        self.error([first,event(bad)],"invalid",text="partial")

    def test_midstream_error_safe_mapping_and_source_close(self):
        secret="SYNTHETIC_DO_NOT_REFLECT"
        for incoming,code in (
            (event({"error":{"code":429,"message":secret}}),"rate_limit"),
            (event({"error":{"code":502,"message":secret}}),"unavailable"),
            (b"event: error\ndata: "+secret.encode()+b"\n\n","unavailable"),
            (OSError(secret),"unavailable"),
            (TimeoutError(secret),"timeout"),
        ):
            source=Source([event(chunk("partial")),incoming,event(chunk("late"))])
            result=self.error(source,code,text="partial")
            self.assertTrue(source.closed)
            self.assertEqual(source.pulls,2)
            self.assertNotIn(secret,json.dumps(result))

    def test_wrong_choice_id_duplicate_json_and_utf8(self):
        first=event(chunk("partial"))
        wrong=chunk("x")
        wrong["choices"]*=2
        missing=chunk("x")
        missing["choices"][0].pop("finish_reason")
        invalid_events=[
            event(wrong),event(missing),event(chunk("x",index=True)),event(chunk("x",index=1)),
            event(chunk("x",identity="other")), event('{"choices":[],"choices":[]}'),
            event('{"error":NaN}'), b"data: \xff\n\n", b"event: something\ndata: {}\n\n",
            event({"id":"fixture-id","object":"chat.completion.chunk","choices":[]}),
        ]
        for incoming in invalid_events:
            with self.subTest(incoming=incoming[:32]):
                self.error([first,incoming],"invalid",text="partial")

    def test_frame_utf8_size_and_output_text_caps(self):
        # Escapes may grow 6x; output preserves content, stays within frame cap.
        text="\u0000"*1700+"🌍"*150
        upstream=success(text)
        pieces=[part[i:i+sp.MAX_READ_CHUNK] for part in upstream for i in range(0,len(part),sp.MAX_READ_CHUNK)]
        frames=list(sp.gateway_frames(ID,pieces,"openai_chat"))
        result=records(frames)
        self.assertEqual(result[-1]["type"],"done")
        self.assertTrue(all(len(f)<=sp.MAX_FRAME_BYTES for f in frames))
        self.assertTrue(all(len(r["text"].encode())<=sp.MAX_DELTA_BYTES for r in result if r["type"]=="delta"))
        self.assertEqual("".join(r.get("text","") for r in result),text)
        with patch.object(sp,"MAX_TEXT_CHARS",4):
            self.error([event(chunk("hello"))],"limit",text="")
        with patch.object(sp,"MAX_TEXT_BYTES",3):
            self.error([event(chunk("🌍"))],"limit",text="")

    def test_source_line_event_and_wire_caps_reserve_terminal(self):
        self.error([b"x"*(sp.MAX_READ_CHUNK+1)],"limit")
        self.error([b":" + b"x"*8191 for _ in range(5)],"limit")
        with patch.object(sp,"MAX_UPSTREAM_BYTES",80):
            self.error([b":heartbeat\n\n"*10],"limit")
        with patch.object(sp,"MAX_UPSTREAM_EVENTS",1):
            self.error(success("one","two"),"limit",text="one")
        with patch.object(sp,"MAX_FRAMES",3):
            self.error(success("one","two"),"limit",text="one")
        with patch.object(sp,"MAX_FRAME_BYTES",256),patch.object(sp,"MAX_WIRE_BYTES",500):
            frames=list(sp.gateway_frames(ID,success("a"*40,"b"*40,"c"*40),"openai_chat"))
            result=records(frames)
            self.assertEqual(result[-1]["type"],"error")
            self.assertEqual(result[-1]["code"],"limit")
            self.assertLessEqual(sum(map(len,frames)),500)
        self.error([b""],"invalid")

    def test_cancel_before_start_midstream_and_downstream_close(self):
        state={"cancel":True}
        source=Source(success("never"))
        control=sp.StreamControl(cancelled=lambda: state["cancel"])
        frames=sp.gateway_frames(ID,source,"openai_chat",control=control)
        with self.assertRaises(sp.StreamFault) as failure:
            next(frames)
        self.assertEqual(failure.exception.code,"cancelled")
        self.assertEqual(source.pulls,0)
        self.assertTrue(source.closed)
        state["cancel"]=False
        source=Source(success("partial","never"))
        frames=sp.gateway_frames(ID,source,"openai_chat",control=control)
        next(frames); self.assertEqual(json.loads(next(frames))["text"],"partial")
        state["cancel"]=True
        self.assertEqual(json.loads(next(frames))["code"],"cancelled")
        self.assertTrue(source.closed)
        self.assertEqual(source.pulls,1)
        with self.assertRaises(StopIteration):
            next(frames)
        source=Source(success("partial","never"))
        frames=sp.gateway_frames(ID,source,"openai_chat")
        next(frames);next(frames);frames.close()
        self.assertTrue(source.closed)
        self.assertEqual(source.pulls,1)

    def test_deadlines_wire_idle_meaningful_idle_and_absolute(self):
        for steps,kwargs in (
            ([(4,event(chunk("late")))],dict(total_seconds=10,wire_idle_seconds=3,text_idle_seconds=8)),
            ([(2,b":heartbeat\n\n"),(2,b":heartbeat\n\n"),(2,event(chunk("late")))],
             dict(total_seconds=12,wire_idle_seconds=3,text_idle_seconds=5)),
            ([(2,event(chunk("one"))),(2,event(chunk("two"))),(2,event(chunk("late")))],
             dict(total_seconds=5,wire_idle_seconds=3,text_idle_seconds=3)),
        ):
            clock=FakeClock()
            def timed():
                for advance,data in steps:
                    clock.advance(advance)
                    yield data
            self.error(timed(),"timeout",control=sp.StreamControl(clock=clock,**kwargs))

    def test_profile_and_request_validation_before_source_read(self):
        source=Source(success("never"))
        with self.assertRaises(ValueError):
            next(sp.gateway_frames("invalid",source,"openai_chat"))
        with self.assertRaises(ValueError):
            next(sp.gateway_frames(ID,source,"guess"))
        self.assertEqual(source.pulls,0)


if __name__ == "__main__":
    unittest.main()
