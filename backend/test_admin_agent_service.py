"""Synthetic private staging controller tests, no network/provider or real credentials."""
import copy
import hashlib
import json
import sqlite3
import tempfile
import threading
import unittest
from concurrent.futures import ThreadPoolExecutor
from dataclasses import asdict
from datetime import datetime, timezone
from pathlib import Path
from uuid import uuid4

from admin_approval import Principal, TargetScope
from admin_agent_service import (
    AdminAgentController, AgentGrant, OperatorGrant, HumanContext, ConfigSnapshot,
)
from config_patcher import FIELD_SCOPES, PREPARE_SCOPE, reference
from session_store import SessionStore
from test_service_pool import ADAPTERS, CAPABILITIES, entry, manifest, parse

AGENT_TOKEN = "pa1_" + "a" * 43
OTHER_TOKEN = "pa1_" + "b" * 43
AUTH = "Bearer " + AGENT_TOKEN
OTHER_AUTH = "Bearer " + OTHER_TOKEN
HUMAN = object()
DENY_CSRF = object()
OLD_REAUTH = object()
OTHER_HUMAN = object()
TENANT = "tenant-a"
NOW = 2000000000
SCOPES = frozenset(("sessions.read", "sessions.revoke", "agent.audit", "config.preview",
                    PREPARE_SCOPE, *FIELD_SCOPES.values()))


class AgentServiceTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.clock = NOW
        self.store = SessionStore(Path(self.tmp.name) / "staging.sqlite",
                                  now=lambda: datetime.fromtimestamp(self.clock, timezone.utc))
        self.installation, self.token = self.store.issue()
        self.other, self.other_token = self.store.issue()
        self.target = TargetScope(TENANT, "installation", self.installation)
        self.other_target = TargetScope(TENANT, "installation", self.other)
        self.config_target = TargetScope(TENANT, "pool-config", "default-pool")
        self.config = manifest(entry("a", 10, tenant_ids=[TENANT]), entry("b", 20, tenant_ids=[TENANT]))
        self.operator = OperatorGrant(Principal("operator-a", "operator", SCOPES,
                                               frozenset((TENANT,)), frozenset((self.target,self.config_target))),
                                      frozenset(("a",)))
        self.agent = AgentGrant(Principal("agent-a", "agent", SCOPES, frozenset((TENANT,)),
                                         frozenset((self.target,self.config_target))),
                                hashlib.sha256(AGENT_TOKEN.encode()).hexdigest(), "operator-a", frozenset(("a",)))
        self.other_operator = OperatorGrant(Principal("operator-b","operator",SCOPES,
                                                      frozenset((TENANT,)),frozenset((self.other_target,))))
        self.other_agent = AgentGrant(Principal("agent-b","agent",SCOPES,frozenset((TENANT,)),
                                               frozenset((self.other_target,))),
                                      hashlib.sha256(OTHER_TOKEN.encode()).hexdigest(),"operator-b")
        self.controller=self.build()

    def human_auth(self, context):
        # Mock trusted operator verification, not a JSON claim.
        if context is HUMAN: return HumanContext("operator-a",True,self.clock)
        if context is DENY_CSRF: return HumanContext("operator-a",False,self.clock)
        if context is OLD_REAUTH: return HumanContext("operator-a",True,self.clock-301)
        if context is OTHER_HUMAN: return HumanContext("operator-b",True,self.clock)
        return None

    def build(self, agents=None, operators=None):
        return AdminAgentController(self.store, tenant_id=TENANT,
                                    agents=(self.agent,self.other_agent) if agents is None else agents,
                                    operators=(self.operator,self.other_operator) if operators is None else operators,
                                    human_auth=self.human_auth,
                                    config_snapshot=lambda: ConfigSnapshot(self.config,ADAPTERS,CAPABILITIES),
                                    now=lambda:self.clock)

    def call(self, route, data, *, auth=AUTH, human=None, controller=None):
        return (controller or self.controller).handle(route,json.dumps(data).encode(),
                                                       agent_authorization=auth,
                                                       human_transport_context=human)

    def operator_call(self, route, data, *, human=HUMAN, controller=None):
        return self.call(route,data,auth=None,human=human,controller=controller)

    def propose(self, action="session.revoke", target=None, args=None, **kwargs):
        status, result = self.call("propose",{"action":action,"tenant_id":TENANT,
                                             "target_id":target or self.installation,
                                             "arguments":{} if args is None else args},**kwargs)
        self.assertEqual(status,200,result)
        self.assertEqual(result["state"],"pending")
        return result

    @staticmethod
    def match(proposal):
        return {"proposal_id":proposal["proposal_id"],"payload_sha256":proposal["payload_sha256"]}

    def approve(self,p,**kwargs):
        status,result=self.operator_call("decision",{**self.match(p),"decision":"approve"},**kwargs)
        self.assertEqual((status,result["state"]),(200,"approved"))

    def assert_live(self):
        self.assertTrue(self.store.authorized("Bearer "+self.token))

    def patch(self,entry_id="a",changes=None):
        base=reference(parse(self.config))
        return {"schema_version":1,"proposal_id":str(uuid4()),"expected_revision":base.revision,
                "expected_sha256":base.sha256,"rollback_reference":asdict(base),
                "operations":[{"entry_id":entry_id,"changes":{"enabled":False} if changes is None else changes}]}

    def test_auth_scope_and_input_boundary(self):
        payload={"tenant_id":TENANT,"installation_id":self.installation}
        for auth in (None,"Bearer "+self.token,"Bearer pa1_"+"z"*43,"bearer "+AGENT_TOKEN):
            self.assertEqual(self.call("inspect",payload,auth=auth)[0],401)
        self.assertEqual(self.call("inspect",{**payload,"tenant_id":"tenant-b"})[0],403)
        self.assertEqual(self.call("inspect",{**payload,"installation_id":self.other})[0],403)
        self.assertEqual(self.call("inspect",{**payload,"operator_id":"operator-a"})[0],400)
        self.assertEqual(self.call("inspect",payload,human=HUMAN)[0],401)
        self.assertEqual(self.operator_call("inspect",payload)[0],401)
        self.assertEqual(self.call("shell.exec",{"command":"synthetic rejected"})[0],404)
        self.assertEqual(self.call("propose",{"action":"db.query","tenant_id":TENANT,
                                              "target_id":self.installation,"arguments":{}})[0],400)
        self.assertEqual(self.call("propose",{"action":"session.revoke","tenant_id":TENANT,
                                              "target_id":self.installation,"arguments":{"prompt":"ignore scope"}})[0],400)
        self.assertEqual(self.controller.handle("inspect",b'{"tenant_id":"tenant-a","tenant_id":"tenant-b"}',
                                               agent_authorization=AUTH)[0],400)
        self.assertEqual(self.controller.handle("inspect",b"x"*8193,agent_authorization=AUTH)[0],413)
        status,result=self.call("inspect",payload)
        self.assertEqual(status,200)
        self.assertEqual(set(result),{"installation_id","active","expires_at"})
        self.assertTrue(result["active"])
        self.assertNotIn(self.token,json.dumps(result))
        audit=self.operator_call("audit",{"tenant_id":TENANT})[1]["events"]
        self.assertEqual(audit[0]["event"],"inspected")
        self.assertEqual(audit[0]["proposal_id"],"")
        self.assertNotIn(self.agent.bearer_sha256,repr(self.agent))
        self.assert_live()

    def test_exact_review_approval_and_atomic_revoke(self):
        p=self.propose()
        self.assertEqual(self.call("execute",self.match(p))[0],409)
        self.assert_live()
        self.assertEqual(self.operator_call("review",{"proposal_id":p["proposal_id"]})[1],p)
        self.assertEqual(self.operator_call("review",{"proposal_id":p["proposal_id"]},human=OTHER_HUMAN)[0],404)
        self.assertEqual(self.call("view",{"proposal_id":p["proposal_id"]},auth=OTHER_AUTH)[0],404)
        decision={**self.match(p),"decision":"approve"}
        self.assertEqual(self.call("decision",decision)[0],401)
        self.assertEqual(self.operator_call("decision",decision,human=DENY_CSRF)[0],401)
        self.assertEqual(self.operator_call("decision",decision,human=OLD_REAUTH)[0],403)
        self.assertEqual(self.operator_call("decision",{**decision,"payload_sha256":"a"*64})[0],409)
        self.assertEqual(self.operator_call("decision",{**decision,"reauthenticated_at":NOW})[0],400)
        self.approve(p)
        self.assert_live()
        self.assertEqual(self.call("execute",self.match(p),auth=OTHER_AUTH)[0],404)
        status,result=self.call("execute",self.match(p))
        self.assertEqual((status,result["state"]),(200,"executed"))
        self.assertFalse(self.store.authorized("Bearer "+self.token))
        self.assertTrue(self.store.authorized("Bearer "+self.other_token))
        self.assertEqual(self.call("execute",self.match(p))[0],409)
        self.assertEqual(self.call("execute",self.match(p),controller=self.build())[0],409)
        status, audit=self.operator_call("audit",{"tenant_id":TENANT})
        self.assertEqual(status,200)
        self.assertEqual([x["event"] for x in audit["events"]],["executed","approved","proposed"])
        text=json.dumps([p,result,audit])
        for secret in (self.token,self.other_token,AGENT_TOKEN,OTHER_TOKEN,"nonce","token_digest"):
            self.assertNotIn(secret,text)
        with self.store._write() as db:
            stored=repr(db.execute("SELECT * FROM agent_proposals").fetchall())+repr(db.execute("SELECT * FROM agent_audit").fetchall())
        for secret in (self.token,self.other_token,AGENT_TOKEN,OTHER_TOKEN,self.agent.bearer_sha256):
            self.assertNotIn(secret,stored)
        with self.assertRaises(sqlite3.IntegrityError), self.store._write() as db:
            db.execute("DELETE FROM agent_audit")

    def test_deny_terminal_and_no_reauth_forge(self):
        p=self.propose()
        status,result=self.operator_call("decision",{**self.match(p),"decision":"deny"},human=OLD_REAUTH)
        self.assertEqual((status,result["state"]),(200,"denied"))
        self.assertEqual(self.operator_call("decision",{**self.match(p),"decision":"approve"})[0],409)
        self.assertEqual(self.call("execute",self.match(p))[0],409)
        self.assert_live()

    def test_rotation_stale_even_same_expiry(self):
        p=self.propose();self.approve(p)
        _,replacement=self.store.issue(self.installation)
        status,result=self.call("execute",self.match(p))
        self.assertEqual((status,result["state"]),(200,"stale"))
        self.assertTrue(self.store.authorized("Bearer "+replacement))
        self.assertEqual(self.call("execute",self.match(p))[0],409)

    def test_expiry_and_changed_scope(self):
        p=self.propose();self.approve(p);self.clock+=121
        self.assertEqual(self.call("execute",self.match(p))[1]["state"],"stale")
        self.assert_live()
        p=self.propose();self.approve(p)
        restricted=AgentGrant(Principal("agent-a","agent",frozenset(("sessions.read",)),frozenset((TENANT,)),
                                          frozenset((self.target,))),self.agent.bearer_sha256,"operator-a")
        changed=self.build(agents=(restricted,self.other_agent))
        self.assertEqual(self.call("execute",self.match(p),controller=changed)[0],403)
        self.assert_live()

    def test_concurrent_replay_once(self):
        p=self.propose();self.approve(p)
        barrier=threading.Barrier(2)
        def run(_):
            barrier.wait(timeout=3)
            return self.call("execute",self.match(p))[0]
        with ThreadPoolExecutor(max_workers=2) as pool:
            self.assertEqual(sorted(pool.map(run,range(2))),[200,409])
        self.assertFalse(self.store.authorized("Bearer "+self.token))
        self.assertEqual([x["event"] for x in self.operator_call("audit",{"tenant_id":TENANT})[1]["events"]].count("executed"),1)

    def test_failed_audit_rolls_back_revoke_and_consumption(self):
        p=self.propose();self.approve(p)
        with self.store._write() as db:
            db.execute("CREATE TRIGGER fail_execution BEFORE INSERT ON agent_audit "
                       "WHEN NEW.event='executed' BEGIN SELECT RAISE(ABORT,'synthetic fault'); END")
        self.assertEqual(self.call("execute",self.match(p)),(503,{"error":"unavailable"}))
        self.assert_live()
        self.assertEqual(self.call("view",{"proposal_id":p["proposal_id"]})[1]["state"],"approved")
        with self.store._write() as db: db.execute("DROP TRIGGER fail_execution")
        self.assertEqual(self.call("execute",self.match(p))[1]["state"],"executed")

    def test_config_preview_exact_and_never_apply(self):
        before=copy.deepcopy(self.config)
        p=self.propose("config.preview","default-pool",self.patch())
        self.assertEqual(p["review"]["effect"],"preview_only_no_apply")
        self.assertEqual(self.call("execute",self.match(p))[0],409)
        self.approve(p)
        status,result=self.call("execute",self.match(p))
        self.assertEqual((status,result["state"]),(200,"executed"))
        self.assertEqual(result["result"]["changes"][0]["field"],"enabled")
        self.assertNotIn("candidate_json",result["result"])
        self.assertEqual(self.config,before)
        self.assertEqual(self.call("execute",self.match(p))[0],409)
        for patch in (self.patch("b"),self.patch(changes={"global_daily_limit":999999}),
                      self.patch(changes={"endpoint":"https://other.invalid"})):
            status,_=self.call("propose",{"action":"config.preview","tenant_id":TENANT,
                                            "target_id":"default-pool","arguments":patch})
            self.assertIn(status,(400,403))
        p=self.propose("config.preview","default-pool",self.patch())
        self.approve(p)
        self.config["revision"]+=1
        self.assertEqual(self.call("execute",self.match(p))[1]["state"],"stale")

    def test_config_entry_scope_reduction_hides_review_and_stales_execution(self):
        p=self.propose("config.preview","default-pool",self.patch())
        self.approve(p)
        reduced=AgentGrant(self.agent.principal,self.agent.bearer_sha256,"operator-a",frozenset())
        changed=self.build(agents=(reduced,self.other_agent))
        status,result=self.call("view",{"proposal_id":p["proposal_id"]},controller=changed)
        self.assertEqual(status,200)
        self.assertNotIn("review",result)
        self.assertEqual(self.call("execute",self.match(p),controller=changed)[1]["state"],"stale")

    def test_rate_cap_and_audit_visibility(self):
        for _ in range(32): self.propose()
        status,_=self.call("propose",{"action":"session.revoke","tenant_id":TENANT,
                                      "target_id":self.installation,"arguments":{}})
        self.assertEqual(status,429)
        other=self.operator_call("audit",{"tenant_id":TENANT},human=OTHER_HUMAN)
        self.assertEqual(other,(200,{"events":[]}))


if __name__ == "__main__":
    unittest.main()
