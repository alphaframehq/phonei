"""Real loopback HTTP integration using a disposable private staging DB."""
from contextlib import contextmanager
from datetime import datetime, timezone
import http.client
import json
import os
from pathlib import Path
import tempfile
import threading
from types import SimpleNamespace
import unittest
from uuid import uuid4

from session_store import SessionStore
from .security import AuthError, AuthState, Operators, new_operator, provision, private_read
from .service import AdminService
from .server import AdminServer, LOGIN_COOKIE, SESSION_COOKIE


def private_write(path, value):
    fd = os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as handle:
        json.dump(value, handle)


@contextmanager
def synthetic_console(*, agent_enabled=False):
    """Browser/API tests reuse the real service; only generated test secrets/data."""
    with tempfile.TemporaryDirectory(prefix="phonei-admin-test-") as directory:
        root = Path(directory)
        store = SessionStore(root/"gateway.sqlite", daily_calls=10, install_daily_calls=3)
        installation, token = store.issue()
        assert store.reserve("Bearer "+token, str(uuid4())) == 200
        store.release()
        owner, owner_secret = new_operator("test-owner", "owner")
        reader, read_only_secret = new_operator("test-reader", "read_only")
        support, support_secret = new_operator("test-support", "support")
        operators = Operators({"version":1,"operators":[owner, reader, support]})
        status_path = root/"provider-status.json"
        private_write(status_path, {"checked_at_utc":1767225600,
                                      "roles":{"main":True,"fast":False,"analysis":True,"localize":False}})
        service = AdminService(root/"gateway.sqlite", root/"audit.sqlite", 10, 3, status_path)
        agent = None
        grants_path = pool_path = other_installation = other_token = None
        if agent_enabled:
            from .agent_setup import AgentAccess
            other_installation, other_token = store.issue()
            grants_path = root/"agent-grants.json"
            pool_path = root/"agent-pool.json"
            private_write(grants_path, {"schema_version":1,"tenant_id":"staging","operators":[
                {"operator_id":"test-owner","installation_ids":[installation],"config_ids":["default-pool"],
                 "entry_ids":["demo-one"],"scopes":["sessions.read","sessions.revoke","agent.audit",
                     "config.preview","pool.patch.prepare","pool.disable"]},
                {"operator_id":"test-support","installation_ids":[installation],"config_ids":[],
                 "entry_ids":[],"scopes":["sessions.read","sessions.revoke"]}
            ]})
            private_write(pool_path, {"schema_version":1,"revision":1,"max_health_age_seconds":30,
                "entries":[{"id":"demo-one","adapter_id":"demo.local","capability_ids":["ai.respond.v1"],
                  "tenant_ids":["staging"],"required_permissions":["ai.respond"],"data_classes":["public"],
                  "transport":"local","paid":False,"enabled":True,"priority":10,"global_daily_limit":10,
                  "tenant_daily_limit":3,"max_inflight":2}]})
            agent = AgentAccess(service.store, grants_path, "staging", pool_path)
        server = AdminServer(0, AuthState(operators), service, agent)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield SimpleNamespace(origin=server.origin, owner_id="test-owner", owner_secret=owner_secret,
                read_only_id="test-reader", read_only_secret=read_only_secret, support_id="test-support",
                support_secret=support_secret, installation_id=installation, store=store, token=token,
                server=server, service=service, status_path=status_path, root=root,
                grants_path=grants_path, pool_path=pool_path, other_installation=other_installation, other_token=other_token)
        finally:
            server.shutdown()
            server.server_close()
            thread.join(5)


class Browser:
    def __init__(self, fixture):
        self.fixture = fixture
        self.cookies = {}
        self.csrf = None

    def request(self, method, path, data=None, headers=None):
        connection = http.client.HTTPConnection("127.0.0.1", self.fixture.server.server_port, timeout=10)
        values = {}
        if self.cookies:
            values["Cookie"] = "; ".join(k+"="+v for k,v in self.cookies.items())
        body = None
        if method == "POST":
            body = json.dumps(data if data is not None else {}).encode()
            values.update({"Origin":self.fixture.origin, "Content-Type":"application/json"})
            if self.csrf:
                values["X-CSRF-Token"] = self.csrf
        if headers:
            values.update(headers)
        try:
            connection.request(method,path,body,values)
            response=connection.getresponse()
            data=response.read()
            fields=response.getheaders()
            for name,value in fields:
                if name.lower()=="set-cookie":
                    key,val=value.split(";",1)[0].split("=",1)
                    if "Max-Age=0" in value:self.cookies.pop(key,None)
                    else:self.cookies[key]=val
            try:
                parsed=json.loads(data)
            except json.JSONDecodeError:
                parsed=data.decode()
            return response.status,parsed,fields
        finally:
            connection.close()

    def login(self, operator, secret):
        status,data,_=self.request("GET","/admin/api/v1/auth/challenge")
        assert status==200
        self.csrf=data["csrf"]
        status,data,headers=self.request("POST","/admin/api/v1/auth/login",{"operator":operator,"password":secret})
        if status==200:self.csrf=data["csrf"]
        return status,data,headers


class AdminHttpTest(unittest.TestCase):
    def setUp(self):
        self.context=synthetic_console()
        self.f=self.context.__enter__()
        self.addCleanup(self.context.__exit__,None,None,None)

    def browser(self, who="owner"):
        b=Browser(self.f)
        status,data,headers=b.login(getattr(self.f,who+"_id"),getattr(self.f,who+"_secret"))
        self.assertEqual(status,200)
        return b,data,headers

    def test_anonymous_and_security_headers(self):
        b=Browser(self.f)
        for route in ("/overview","/installations","/audit","/auth/session"):
            self.assertEqual(b.request("GET","/admin/api/v1"+route)[0],401)
        status,page,headers=b.request("GET","/admin/")
        self.assertEqual(status,200)
        self.assertIn("Phonei",page)
        h=dict(headers)
        self.assertEqual(h["Cache-Control"],"no-store")
        self.assertIn("frame-ancestors 'none'",h["Content-Security-Policy"])
        self.assertEqual(h["X-Content-Type-Options"],"nosniff")
        self.assertNotIn("Access-Control-Allow-Origin",h)
        for name in ("app.js","style.css","i18n.js"):
            self.assertEqual(b.request("GET","/admin/static/"+name)[0],200)
        self.assertEqual(b.request("GET","/admin/static/../../session_store.py")[0],401)
        self.assertEqual(b.request("GET","/admin/",headers={"Host":"attacker.example"})[0],403)
        self.assertEqual(b.request("GET","/admin/",headers={"X-Forwarded-For":"192.0.2.1"})[0],403)

    def test_login_cookie_dashboard_redaction_and_logout(self):
        b,data,headers=self.browser()
        self.assertEqual(data["operator"]["role"],"owner")
        self.assertIn("revoke",data["operator"]["scopes"])
        cookies=[v for k,v in headers if k.lower()=="set-cookie"]
        self.assertTrue(any(v.startswith(SESSION_COOKIE+"=") and "HttpOnly" in v and "SameSite=Strict" in v and "Path=/admin" in v for v in cookies))
        # Admin bearer, password and gateway token never appear in data responses.
        for route in ("/overview","/installations","/audit","/auth/session"):
            status,payload,_=b.request("GET","/admin/api/v1"+route)
            self.assertEqual(status,200)
            rendered=json.dumps(payload)
            self.assertNotIn(self.f.owner_secret,rendered)
            self.assertNotIn(self.f.token,rendered)
            self.assertNotIn(b.cookies[SESSION_COOKIE],rendered)
            self.assertNotIn("token_digest",rendered)
        _,p,_=b.request("GET","/admin/api/v1/overview")
        self.assertEqual(p["sessions"]["active"],1)
        self.assertEqual(p["quota"]["reserved_today"],1)
        self.assertEqual(p["provider"]["source"],"operator_reported")
        self.assertEqual(p["provider"]["configured"],True)
        _,p,_=b.request("GET","/admin/api/v1/installations")
        self.assertEqual(p["items"][0]["installation_id"],self.f.installation_id)
        old=b.cookies[SESSION_COOKIE]
        self.assertEqual(b.request("POST","/admin/api/v1/auth/logout",{})[0],200)
        b.cookies[SESSION_COOKIE]=old
        self.assertEqual(b.request("GET","/admin/api/v1/overview")[0],401)

    def test_strict_origin_csrf_confirmation_and_revocation_audit(self):
        b,_,_=self.browser()
        body={"installation_id":self.f.installation_id,"confirm":True}
        route="/admin/api/v1/installations/revoke"
        self.assertEqual(b.request("POST",route,body,{"Origin":"https://attacker.example"})[0],403)
        self.assertEqual(b.request("POST",route,body,{"Host":"attacker.example"})[0],403)
        self.assertEqual(b.request("POST",route,body,{"X-CSRF-Token":"wrong"})[0],403)
        status,data,_=b.request("POST",route,body)
        self.assertEqual((status,data["error"]),(403,"reauth_required"))
        self.assertTrue(self.f.store.authorized("Bearer "+self.f.token))
        self.assertEqual(b.request("GET","/admin/api/v1/audit")[1]["events"],[])
        status,data,_=b.request("POST","/admin/api/v1/auth/reauth",{"password":self.f.owner_secret})
        self.assertEqual(status,200)
        b.csrf=data["csrf"]
        self.assertEqual(b.request("POST",route,{"installation_id":self.f.installation_id,"confirm":False})[0],400)
        self.assertEqual(b.request("POST",route,{"installation_id":"bad","confirm":True})[0],400)
        self.assertTrue(self.f.store.authorized("Bearer "+self.f.token))
        self.assertEqual(b.request("POST",route,body)[0],200)
        self.assertFalse(self.f.store.authorized("Bearer "+self.f.token))
        self.assertEqual(b.request("POST",route,body)[0],404)
        _,p,_=b.request("GET","/admin/api/v1/audit")
        self.assertEqual([x["result"] for x in p["events"]],["not_found","requested","revoked","requested"])
        self.assertTrue(all(x["target"]==self.f.installation_id for x in p["events"]))
        self.assertNotIn(self.f.token,json.dumps(p))
        self.assertNotIn(self.f.owner_secret,json.dumps(p))

    def test_roles_and_read_only_side_effects(self):
        readonly,_,_=self.browser("read_only")
        support,_,_=self.browser("support")
        for b in (readonly,support):
            self.assertEqual(b.request("GET","/admin/api/v1/overview")[0],200)
            self.assertEqual(b.request("GET","/admin/api/v1/audit")[0],403)
            self.assertEqual(b.request("POST","/admin/api/v1/installations/revoke",{"installation_id":self.f.installation_id,"confirm":True})[0],403)
        self.assertEqual(readonly.request("GET","/admin/api/v1/installations")[0],403)
        self.assertEqual(support.request("GET","/admin/api/v1/installations")[0],200)
        self.assertTrue(self.f.store.authorized("Bearer "+self.f.token))

    def test_login_challenge_and_invalid_provider_file(self):
        b=Browser(self.f)
        status,data,_=b.request("GET","/admin/api/v1/auth/challenge")
        self.assertEqual(status,200); b.csrf=data["csrf"]
        self.assertEqual(b.request("POST","/admin/api/v1/auth/login",{"operator":self.f.owner_id,"password":"invalid"})[0],401)
        self.assertEqual(b.request("POST","/admin/api/v1/auth/login",{"operator":self.f.owner_id,"password":self.f.owner_secret})[0],403)
        b,_,_=self.browser()
        with self.f.status_path.open("w") as handle:
            json.dump({"provider_key":"must-not-leak"},handle)
        _,p,_=b.request("GET","/admin/api/v1/overview")
        self.assertEqual(p["provider"]["source"],"unknown")
        self.assertNotIn("must-not-leak",json.dumps(p))

    def test_strict_body_and_duplicate_headers(self):
        b,_,_=self.browser()
        path="/admin/api/v1/installations/revoke"
        data={"installation_id":self.f.installation_id,"confirm":True}
        self.assertEqual(b.request("POST",path,data,{"Content-Type":"text/plain"})[0],415)
        self.assertEqual(b.request("POST",path,{**data,"extra":True})[0],400)
        self.assertEqual(b.request("POST",path,data,{"Transfer-Encoding":"chunked"})[0],400)
        raw=http.client.HTTPConnection("127.0.0.1",self.f.server.server_port,timeout=10)
        try:
            raw.putrequest("POST",path)
            raw.putheader("Origin",self.f.origin)
            raw.putheader("Origin",self.f.origin)
            raw.putheader("Content-Type","application/json")
            raw.putheader("Content-Length","2")
            raw.endheaders(b"{}")
            self.assertEqual(raw.getresponse().status,400)
        finally:raw.close()
        self.assertTrue(self.f.store.authorized("Bearer "+self.f.token))

    def test_private_provisioning(self):
        path=self.f.root/"operators.json"
        secret=provision(path,"local-owner","owner")
        self.assertNotIn(secret,private_read(path).decode())
        operators=Operators.load(path)
        self.assertTrue(operators.verify("local-owner",secret).allows("revoke"))
        self.assertIsNone(operators.verify("local-owner","wrong"))
        path.chmod(0o644)
        with self.assertRaises(ValueError):Operators.load(path)

    def test_recent_auth_and_rotated_csrf(self):
        b,_,_=self.browser()
        old_cookie=b.cookies[SESSION_COOKIE]; old_csrf=b.csrf
        row=self.f.server.auth.session(old_cookie)
        # Synthetic trusted clock state: active session, authentication older than limit.
        row.authenticated-=301
        body={"installation_id":self.f.installation_id,"confirm":True}
        route="/admin/api/v1/installations/revoke"
        status,data,_=b.request("POST",route,body)
        self.assertEqual((status,data["error"]),(403,"reauth_required"))
        self.assertTrue(self.f.store.authorized("Bearer "+self.f.token))
        status,data,_=b.request("POST","/admin/api/v1/auth/reauth",{"password":"wrong"})
        self.assertEqual((status,data["error"]),(403,"reauth_failed"))
        status,data,_=b.request("POST","/admin/api/v1/auth/reauth",{"password":self.f.owner_secret})
        self.assertEqual(status,200); new_cookie=b.cookies[SESSION_COOKIE]
        self.assertNotEqual(old_cookie,new_cookie)
        self.assertNotEqual(old_csrf,data["csrf"])
        b.csrf=data["csrf"]
        b.cookies[SESSION_COOKIE]=old_cookie
        self.assertEqual(b.request("GET","/admin/api/v1/overview")[0],401)
        b.cookies[SESSION_COOKIE]=new_cookie
        self.assertEqual(b.request("POST",route,body,{"X-CSRF-Token":old_csrf})[0],403)
        self.assertEqual(b.request("POST",route,body)[0],200)
        self.assertFalse(self.f.store.authorized("Bearer "+self.f.token))

    def test_login_rate_limit(self):
        owner,secret=new_operator("rate-owner","owner")
        now=[0.0]
        auth=AuthState(Operators({"version":1,"operators":[owner]}),clock=lambda:now[0])
        for _ in range(10):
            handle,csrf=auth.challenge()
            with self.assertRaises(AuthError) as err:auth.login(handle,csrf,"unknown","invalid")
            self.assertEqual(err.exception.status,401)
        handle,csrf=auth.challenge()
        with self.assertRaises(AuthError) as err:auth.login(handle,csrf,"rate-owner",secret)
        self.assertEqual(err.exception.status,429)
        now[0]+=61
        handle,csrf=auth.challenge()
        session,_=auth.login(handle,csrf,"rate-owner",secret)
        self.assertEqual(auth.session(session).principal.operator_id,"rate-owner")

    def test_idle_expiry(self):
        owner,secret=new_operator("expiry-owner","owner")
        now=[100.0]
        auth=AuthState(Operators({"version":1,"operators":[owner]}),clock=lambda:now[0])
        chall,csrf=auth.challenge()
        handle,session=auth.login(chall,csrf,"expiry-owner",secret)
        self.assertEqual(auth.session(handle).principal.operator_id,"expiry-owner")
        now[0]+=301
        with self.assertRaises(AuthError) as err:auth.session(handle)
        self.assertEqual(err.exception.status,401)


if __name__ == "__main__":
    unittest.main()
