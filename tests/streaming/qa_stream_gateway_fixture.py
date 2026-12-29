"""Test-only Android loopback integration harness using the actual Phonei gateway.

Run with PYTHONPATH set to the exact integrated backend directory. It binds
synthetic provider, runtime gateway, and operator-only controls to loopback.
No external provider, no live credentials, no deployment or production writes.
"""
import argparse
from contextlib import ExitStack, contextmanager
from http.client import HTTPSConnection
from http.server import BaseHTTPRequestHandler
import json, os, secrets, ssl, time
from pathlib import Path
from threading import Event

from admin.test_admin_transport import _ca, _leaf
from server import CompatibleProvider, handler_for
from session_store import SessionStore
from test_stream_transport import Scenario, start_server, upstream_handler


def control_handler(scenario, store, control_key):
    class Control(BaseHTTPRequestHandler):
        def log_message(self,*args): pass
        def send_json(self,code,obj):
            data=json.dumps(obj,separators=(",",":")).encode()
            self.send_response(code)
            self.send_header("Content-Type","application/json")
            self.send_header("Content-Length",str(len(data)))
            self.send_header("Cache-Control","no-store")
            self.end_headers();self.wfile.write(data)
        def auth(self):
            if not secrets.compare_digest(self.headers.get("Authorization",""),"Bearer "+control_key):
                self.send_json(401,{"error":"denied"});return False
            return True
        def state(self):
            with store._stream_lock: leases=len(store._stream_leases)
            with scenario.lock: calls=scenario.calls
            return {"calls":calls,"activeLeases":leases,"started":scenario.started.is_set(),
                    "released":scenario.gate.is_set(),"closed":scenario.closed.is_set(),
                    "completed":scenario.completed.is_set()}
        def do_GET(self):
            if not self.auth():return
            if self.path != "/status":self.send_json(404,{"error":"not found"});return
            self.send_json(200,self.state())
        def do_POST(self):
            if not self.auth():return
            if self.headers.get("Content-Length","0")!="0" or "Transfer-Encoding" in self.headers:
                self.send_json(400,{"error":"invalid body"});return
            state=self.state()
            if self.path=="/release":
                if not state["started"] or state["released"] or state["completed"] or state["closed"] or state["activeLeases"]!=1:
                    self.send_json(409,{"error":"unexpected fixture state"});return
                scenario.gate.set()
            elif self.path=="/prepare-stall":
                if state["activeLeases"] or (state["started"] and not (state["completed"] or state["closed"])):
                    self.send_json(409,{"error":"fixture busy"});return
                with scenario.lock:
                    scenario.mode="stall"
                    for flag in (scenario.gate,scenario.started,scenario.closed,scenario.completed):flag.clear()
            elif self.path=="/prepare-normal":
                if state["activeLeases"] or (state["started"] and not (state["completed"] or state["closed"])):
                    self.send_json(409,{"error":"fixture busy"});return
                with scenario.lock:
                    scenario.mode="normal"
                    for flag in (scenario.gate,scenario.started,scenario.closed,scenario.completed):flag.clear()
            else:self.send_json(404,{"error":"not found"});return
            self.send_json(200,self.state())
    return Control


@contextmanager
def launch(root):
    root=Path(root)
    if root.exists():raise ValueError("Refuse existing fixture path")
    root.mkdir(mode=0o700)
    with ExitStack() as exits:
        ca=_ca(root,"synthetic-installed-qa-ca")
        key,cert=_leaf(root,"synthetic-installed-qa-server",ca,server=True)
        tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);tls.load_cert_chain(str(cert),str(key))
        trust=ssl.create_default_context(cafile=str(ca[1]))
        scenario=Scenario();scenario.mode="stall"
        store=SessionStore(root/"sessions.sqlite",daily_calls=10,install_daily_calls=10,parallel=1)
        installation,token=store.issue()
        control_key=secrets.token_urlsafe(24)
        upstream=start_server(upstream_handler(scenario),exits.callback,tls)
        provider=CompatibleProvider(f"https://127.0.0.1:{upstream.server_port}/v1",
            "synthetic-upstream-key","fixture-model",main_stream_profile="openai_chat",
            fast_stream_profile="openai_chat",analysis_stream_profile="openai_chat",
            stream_connection_factory=lambda host,port,timeout:HTTPSConnection(host,port,timeout=timeout,context=trust))
        gateway=start_server(handler_for(None,provider,None,sessions=store,stream_enabled=True),exits.callback,tls)
        control=start_server(control_handler(scenario,store,control_key),exits.callback,tls)
        config={"gatewayPort":gateway.server_port,"controlPort":control.server_port,
                "fixtureToken":token,"operatorControlKey":control_key,"ca":str(ca[1])}
        fd=os.open(root/"fixture.json",os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
        with os.fdopen(fd,"w") as out:json.dump(config,out)
        # Only this generic marker is intended for CI logs; never print config/tokens.
        print("PHONEI_QA_LOOPBACK_FIXTURE_READY",flush=True)
        yield config


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("root",type=Path)
    args=parser.parse_args()
    with launch(args.root):
        try:Event().wait()
        except KeyboardInterrupt:pass
