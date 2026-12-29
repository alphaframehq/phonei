"""Actual Admin cookie + CSRF + explicit password step-up on loopback."""
import json
import unittest
from uuid import uuid4

from .test_admin import Browser, synthetic_console
from .server import SESSION_COOKIE


API="/admin/api/v1"
AGENT=API+"/agent/"


class AgentHttpTest(unittest.TestCase):
    def setUp(self):
        self.context=synthetic_console(agent_enabled=True)
        self.f=self.context.__enter__()
        self.addCleanup(self.context.__exit__,None,None,None)

    def browser(self,role="owner"):
        b=Browser(self.f)
        self.assertEqual(b.login(getattr(self.f,role+"_id"),getattr(self.f,role+"_secret"))[0],200)
        return b

    def call(self,b,route,body,headers=None):
        status,data,_=b.request("POST",AGENT+route,body,headers)
        return status,data

    def ok(self,b,route,body):
        status,data=self.call(b,route,body)
        self.assertEqual(status,200,data)
        return data

    def propose(self,b):
        return self.ok(b,"propose",{"action":"session.revoke","tenant_id":"staging",
                                   "target_id":self.f.installation_id,"arguments":{}})

    def stepup(self,b):
        status,session,_=b.request("POST",API+"/auth/reauth",{"password":self.f.owner_secret})
        self.assertEqual(status,200,session)
        b.csrf=session["csrf"]

    @staticmethod
    def match(p):return {"proposal_id":p["proposal_id"],"payload_sha256":p["payload_sha256"]}

    def test_disabled_and_cookie_only_boundary(self):
        b=Browser(self.f)
        self.assertEqual(self.call(b,"capabilities",{})[0],401)
        b=self.browser()
        self.assertEqual(b.request("GET",AGENT+"capabilities")[0],404)
        self.assertEqual(self.call(b,"capabilities",{},{"Origin":"http://example.invalid"})[0],403)
        self.assertEqual(self.call(b,"capabilities",{},{"X-CSRF-Token":"invalid"})[0],403)
        self.assertEqual(self.call(b,"capabilities",{},{"Authorization":"Bearer synthetic"})[0],400)
        self.assertEqual(self.call(b,"capabilities",{"operator_id":"test-owner"})[0],400)
        with synthetic_console() as disabled:
            n=Browser(disabled);n.login(disabled.owner_id,disabled.owner_secret)
            self.assertEqual(self.call(n,"capabilities",{})[0],404)

    def test_actual_grants_and_redaction(self):
        b=self.browser()
        cap=self.ok(b,"capabilities",{})
        self.assertEqual((cap["planner"],cap["live_llm"]),("deterministic-demo",False))
        self.assertEqual(set(cap["tools"]),{"session.inspect","session.revoke","config.preview"})
        self.assertEqual(cap["allowed_installation_ids"],[self.f.installation_id])
        status=self.ok(b,"inspect",{"tenant_id":"staging","installation_id":self.f.installation_id})
        self.assertTrue(status["active"])
        self.assertNotIn(self.f.token,json.dumps([cap,status]))
        self.assertNotIn("pa1_",json.dumps([cap,status]))
        self.assertEqual(self.call(b,"inspect",{"tenant_id":"other","installation_id":self.f.installation_id})[0],403)
        self.assertEqual(self.call(b,"inspect",{"tenant_id":"staging","installation_id":self.f.other_installation})[0],403)
        support=self.browser("support")
        self.assertEqual(self.ok(support,"capabilities",{})["tools"],["session.inspect"])
        self.assertEqual(self.call(support,"propose",{"action":"session.revoke","tenant_id":"staging",
                                                    "target_id":self.f.installation_id,"arguments":{}})[0],403)
        reader=self.browser("read_only")
        self.assertEqual(self.call(reader,"capabilities",{})[0],403)

    def test_review_explicit_stepup_approve_execute_once(self):
        b=self.browser();p=self.propose(b)
        self.assertTrue(self.f.store.authorized("Bearer "+self.f.token))
        self.assertEqual(self.ok(b,"review",{"proposal_id":p["proposal_id"]}),p)
        decision={**self.match(p),"decision":"approve"}
        self.assertEqual(self.call(b,"decision",decision)[1],{"error":"reauth_required"})
        self.assertEqual(self.call(b,"decision",{**decision,"reauthenticated_at":2000000000})[0],400)
        old_cookie=b.cookies[SESSION_COOKIE];old_csrf=b.csrf
        self.assertEqual(b.request("POST",API+"/auth/reauth",{"password":"bad"})[0],403)
        self.stepup(b)
        self.assertNotEqual(old_cookie,b.cookies[SESSION_COOKIE]);self.assertNotEqual(old_csrf,b.csrf)
        self.assertEqual(self.call(b,"decision",decision,{"X-CSRF-Token":old_csrf})[0],403)
        stale=Browser(self.f);stale.cookies[SESSION_COOKIE]=old_cookie;stale.csrf=old_csrf
        self.assertEqual(self.call(stale,"decision",decision)[0],401)
        self.assertEqual(self.ok(b,"decision",decision)["state"],"approved")
        self.assertTrue(self.f.store.authorized("Bearer "+self.f.token))
        session=self.f.server.auth.session(b.cookies[SESSION_COOKIE])
        session.authenticated-=301
        self.assertEqual(self.call(b,"execute",self.match(p))[1],{"error":"reauth_required"})
        self.stepup(b)
        self.assertEqual(self.ok(b,"execute",self.match(p))["state"],"executed")
        self.assertFalse(self.f.store.authorized("Bearer "+self.f.token))
        self.assertTrue(self.f.store.authorized("Bearer "+self.f.other_token))
        self.assertEqual(self.call(b,"execute",self.match(p))[0],409)
        events=self.ok(b,"audit",{"tenant_id":"staging"})["events"]
        self.assertEqual([e["event"] for e in events],["executed","approved","proposed"])
        self.assertNotIn(self.f.token,json.dumps(events))
        self.assertNotIn("pa1_",json.dumps(events))

    def test_deny_and_wrong_digest_never_mutate(self):
        b=self.browser();p=self.propose(b)
        self.assertEqual(self.call(b,"decision",{**self.match(p),"payload_sha256":"0"*64,"decision":"deny"})[0],409)
        self.assertEqual(self.ok(b,"decision",{**self.match(p),"decision":"deny"})["state"],"denied")
        self.stepup(b)
        self.assertEqual(self.call(b,"execute",self.match(p))[0],409)
        self.assertTrue(self.f.store.authorized("Bearer "+self.f.token))

    def test_grants_changed_fail_closed_and_stale_session(self):
        b=self.browser();p=self.propose(b)
        self.stepup(b)
        self.ok(b,"decision",{**self.match(p),"decision":"approve"})
        self.f.store.issue(self.f.installation_id)
        self.assertEqual(self.ok(b,"execute",self.match(p))["state"],"stale")
        original=self.f.grants_path.read_text()
        self.f.grants_path.write_text(original+"\n")
        self.assertEqual(self.call(b,"capabilities",{})[1],{"error":"agent_unavailable"})
        self.assertEqual(self.call(b,"execute",self.match(p))[0],503)

    def test_config_preview_real_no_apply(self):
        b=self.browser();cap=self.ok(b,"capabilities",{})["config_preview"]
        before=self.f.pool_path.read_bytes()
        self.assertEqual(cap["entry_ids"],["demo-one"])
        args={"schema_version":1,"proposal_id":str(uuid4()),"expected_revision":cap["base_revision"],
              "expected_sha256":cap["base_sha256"],"rollback_reference":cap["rollback_reference"],
              "operations":[{"entry_id":"demo-one","changes":{"enabled":False}}]}
        p=self.ok(b,"propose",{"action":"config.preview","tenant_id":"staging","target_id":"default-pool","arguments":args})
        self.assertEqual(p["review"]["effect"],"preview_only_no_apply")
        self.assertEqual(p["review"]["changes"][0]["field"],"enabled")
        self.stepup(b);self.ok(b,"decision",{**self.match(p),"decision":"approve"})
        result=self.ok(b,"execute",self.match(p))
        self.assertEqual(result["result"]["effect"],"preview_only_no_apply")
        self.assertEqual(self.f.pool_path.read_bytes(),before)
        self.assertTrue(self.f.store.authorized("Bearer "+self.f.token))
        support=self.browser("support")
        self.assertEqual(self.call(support,"propose",{"action":"config.preview","tenant_id":"staging",
                                                     "target_id":"default-pool","arguments":args})[0],403)

    def test_static_agent_assets_and_no_anonymous_tool_data(self):
        b=Browser(self.f)
        status,html,_=b.request("GET","/admin/")
        self.assertEqual(status,200);self.assertIn('id="nav-agent" data-view="agent" hidden',html)
        status,script,_=b.request("GET","/admin/static/agent.js")
        self.assertEqual(status,200);self.assertIn("deterministic-demo",script)
        self.assertNotIn("innerHTML",script)
        self.assertNotIn(self.f.owner_secret,script)
        self.assertNotIn(self.f.installation_id,script)


if __name__=="__main__":unittest.main()
