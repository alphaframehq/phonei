"""Loopback TLS request-contract fixture for developer provider QA only."""
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread, Lock, Event
from pathlib import Path
from urllib.parse import urlsplit, parse_qs
from admin.test_admin_transport import _ca, _leaf
import json, ssl, time

KEY="synthetic-provider-contract-key"
HOSTS={"openrouter.ai","generativelanguage.googleapis.com","api.example.net","api.openai.com"}

@contextmanager
def fixture(root):
    root=Path(root);root.mkdir(mode=0o700)
    ca=_ca(root,"phonei-provider-fixture-ca")
    key,cert=_leaf(root,"phonei-provider-fixture-server",ca,server=True)
    tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);tls.load_cert_chain(cert,key)
    lock=Lock();release=Event();stats={"calls":0,"lists":0,"generations":0,"rejected":0,"cancelMode":0,"timeoutMode":0,"cancelReplyAttempted":0}
    class Handler(BaseHTTPRequestHandler):
        def log_message(self,*args):pass
        def reply(self,status,obj):
            data=json.dumps(obj).encode()
            try:
                self.send_response(status);self.send_header("Content-Type","application/json")
                self.send_header("Content-Length",str(len(data)));self.end_headers();self.wfile.write(data)
            except (BrokenPipeError,ConnectionResetError,ssl.SSLError):pass
        def do_GET(self):
            if self.path=="/fixture/status":
                with lock:state=dict(stats)
                self.reply(200,state);return
            self.process()
        def do_POST(self):
            if self.path=="/fixture/release":
                with lock:allowed=stats["cancelMode"]==1 and not release.is_set()
                if not allowed:self.reply(409,{"error":"fixture gate not waiting"});return
                release.set();self.reply(200,{"released":True});return
            self.process()
        def process(self):
            host=self.headers.get("X-QA-Provider-Origin")
            mode=self.headers.get("X-QA-Mode","normal")
            path=urlsplit(self.path)
            try:
                assert host in HOSTS and mode in {"normal","401","429","504","timeout","cancel"}
                assert self.headers.get("Accept")=="application/json"
                assert self.headers.get("Accept-Encoding")=="identity"
                if host=="generativelanguage.googleapis.com":
                    assert self.headers.get("x-goog-api-key")==KEY and self.headers.get("Authorization") is None
                else:assert self.headers.get("Authorization")=="Bearer "+KEY and self.headers.get("x-goog-api-key") is None
                assert KEY not in self.path
                if self.command=="GET":
                    assert self.headers.get("Content-Length","0")=="0"
                    q=parse_qs(path.query)
                    if host=="openrouter.ai":
                        assert path.path=="/api/v1/models/user" and q.get("limit")==["100"] and q.get("output_modalities")==["text"]
                        offset=q.get("offset")
                        if offset==["0"]:
                            models=[{"id":"vendor/model"+str(i),"architecture":{"input_modalities":["text"],"output_modalities":["text"]}} for i in range(98)]
                            models += [{"id":"openrouter/auto"},{"id":"vendor/image","architecture":{"output_modalities":["image"]}}]
                            output={"data":models,"links":{"next":"/api/v1/models?offset=100&limit=100"},"total_count":101}
                        elif offset==["100"]:output={"data":[{"id":"vendor/second"}],"links":{"next":None},"total_count":101}
                        else:raise AssertionError()
                    elif host=="generativelanguage.googleapis.com":
                        assert path.path=="/v1beta/models" and q.get("pageSize")==["100"]
                        if "pageToken" not in q:
                            output={"models":[{"name":"models/gemini-first","supportedGenerationMethods":["generateContent"]},{"name":"models/embed","supportedGenerationMethods":["embedContent"]}],"nextPageToken":"next-token"}
                        else:
                            assert q["pageToken"]==["next-token"]
                            output={"models":[{"name":"models/gemini-second","supportedGenerationMethods":["generateContent"]}]}
                    elif host=="api.openai.com":
                        assert path.path=="/v1/models" and q.get("limit")==["100"]
                        output={"data":[{"id":"official-model"}],"has_more":False,"last_id":"official-model"}
                    else:
                        assert path.path=="/openai/v1/models" and not path.query
                        output={"data":[{"id":"custom-first"},{"id":"custom-second"}]}
                    with lock:stats["lists"]+=1
                else:
                    size=int(self.headers["Content-Length"]);assert 0<size<65536
                    body=json.loads(self.rfile.read(size));assert KEY not in json.dumps(body)
                    if host=="generativelanguage.googleapis.com":
                        assert path.path=="/v1beta/models/gemini-second:generateContent"
                        assert body["generationConfig"]["maxOutputTokens"] in {64,512} and body["generationConfig"]["candidateCount"]==1
                        assert body["contents"][0]["role"]=="user" and "tools" not in body
                        output={"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"internal","thought":True},{"text":"OK"}]}}]}
                    else:
                        assert path.path==({"openrouter.ai":"/api/v1","api.openai.com":"/v1","api.example.net":"/openai/v1"}[host]+"/chat/completions")
                        assert body["stream"] is False and "tools" not in body and body["messages"][0]["role"]=="user"
                        if host=="openrouter.ai":
                            assert body["model"]=="vendor/second" and body["provider"]=={"allow_fallbacks":False,"require_parameters":True}
                            assert body["max_completion_tokens"] in {64,512} and "max_tokens" not in body
                        elif host=="api.openai.com":
                            assert body["model"]=="official-model" and body["max_completion_tokens"] in {64,512}
                            assert "max_tokens" not in body
                        else:
                            assert body["model"]=="custom-second" and body["max_tokens"] in {64,512} and "max_completion_tokens" not in body
                        output={"choices":[{"finish_reason":"stop","message":{"content":"OK"}}]}
                    with lock:stats["generations"]+=1
                with lock:
                    stats["calls"]+=1
                    if mode=="cancel":stats["cancelMode"]+=1
                    if mode=="timeout":stats["timeoutMode"]+=1
                if mode=="timeout":time.sleep(.7)
                if mode=="cancel" and not release.wait(10):self.reply(504,{"error":"fixture gate timed out"});return
                if mode in {"401","429","504"}:self.reply(int(mode),{"error":{"message":"synthetic-private-error"}})
                else:self.reply(200,output)
                if mode=="cancel":
                    with lock:stats["cancelReplyAttempted"]+=1
            except (AssertionError,KeyError,ValueError,TypeError):
                with lock:stats["rejected"]+=1
                self.reply(400,{"error":"fixture contract mismatch"})
    server=ThreadingHTTPServer(("127.0.0.1",0),Handler)
    server.socket=tls.wrap_socket(server.socket,server_side=True)
    thread=Thread(target=server.serve_forever,daemon=True);thread.start()
    try:yield server.server_port,ca[1]
    finally:release.set();server.shutdown();server.server_close();thread.join(5)
