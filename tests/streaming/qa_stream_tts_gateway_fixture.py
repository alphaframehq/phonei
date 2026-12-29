"""Test-only actual gateway/TLS SSE fixture with a sentence boundary before release."""
import argparse,json,select,time
from pathlib import Path
from threading import Event
from http.server import BaseHTTPRequestHandler
from test_stream_protocol import chunk,event
import qa_stream_gateway_fixture as base

PREFIX="This is a synthetic local sentence for playback verification. Next"
SUFFIX=" sentence completes the synthetic response."

def tts_upstream_handler(scenario):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self,*args):pass
        def do_POST(self):
            payload=json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            if payload.get("stream") is not True or payload.get("model")!="fixture-model":
                self.send_response(400);self.send_header("Content-Length","0");self.end_headers();return
            with scenario.lock:
                scenario.calls+=1;mode=scenario.mode
            scenario.started.set()
            try:
                self.send_response(200);self.send_header("Content-Type","text/event-stream")
                self.send_header("Connection","close");self.end_headers()
                self.wfile.write(event(chunk(PREFIX)));self.wfile.flush()
                if mode=="stall":
                    deadline=time.monotonic()+12
                    while not scenario.gate.is_set() and time.monotonic()<deadline:
                        if select.select([self.connection],[],[],.05)[0] and not self.connection.recv(1):
                            scenario.closed.set();return
                    if not scenario.gate.is_set():return
                self.wfile.write(event(chunk(SUFFIX))+event(chunk(finish="stop"))+event("[DONE]"))
                self.wfile.flush();scenario.completed.set()
            except OSError:scenario.closed.set()
    return Handler

# Replace only the private synthetic upstream factory, not gateway/server/session code.
base.upstream_handler=tts_upstream_handler
if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("root",type=Path);a=p.parse_args()
    with base.launch(a.root):
        try:Event().wait()
        except KeyboardInterrupt:pass
