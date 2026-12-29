"""Real controller behind deterministic cookie-auth bridge; synthetic web identity."""
import copy
import json
import tempfile
import unittest
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from uuid import uuid4

from admin_agent_bridge import AdminAgentBridge, parse_demo_grants
from admin_agent_service import ConfigSnapshot
from config_patcher import reference
from session_store import SessionStore
from test_service_pool import ADAPTERS, CAPABILITIES, entry, manifest, parse

NOW=2000000000
TENANT="tenant-a"
ROLE_SCOPES={
    "owner":frozenset(("installations","revoke","audit","config_preview")),
    "admin":frozenset(("installations","revoke","audit","config_preview")),
    "support":frozenset(("installations",)),
    "read_only":frozenset(("installations",)),
}

@dataclass(frozen=True)
class MockAuthenticatedPrincipal:
    operator_id: str
    role: str
    def allows(self,scope):return scope in ROLE_SCOPES[self.role]

OWNER=MockAuthenticatedPrincipal("operator-a","owner")
SUPPORT=MockAuthenticatedPrincipal("operator-a","support")
OTHER=MockAuthenticatedPrincipal("operator-b","owner")


class AgentBridgeTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup)
        self.clock=NOW
        self.store=SessionStore(Path(self.tmp.name)/"private.sqlite",
                                now=lambda:datetime.fromtimestamp(self.clock,timezone.utc))
        self.installation,self.token=self.store.issue()
        self.other,self.other_token=self.store.issue()
        self.grant_config={"schema_version":1,"tenant_id":TENANT,"operators":[
            {"operator_id":"operator-a","installation_ids":[self.installation],
             "config_ids":["default-pool"],"entry_ids":["a"],
             "scopes":["sessions.read","sessions.revoke","agent.audit","config.preview",
                       "pool.patch.prepare","pool.disable"]},
            {"operator_id":"operator-b","installation_ids":[self.other],"config_ids":[],
             "entry_ids":[],"scopes":["sessions.read","sessions.revoke"]},
        ]}
        self.config=manifest(entry("a",10))
        self.bridge=self.build()

    def build(self,enable_config=True):
        grants=parse_demo_grants(json.dumps(self.grant_config).encode(),tenant_id=TENANT)
        return AdminAgentBridge(self.store,tenant_id=TENANT,operator_grants=grants,
                                config_snapshot=(lambda:ConfigSnapshot(self.config,ADAPTERS,CAPABILITIES)) if enable_config else None,
                                now=lambda:self.clock)

    def call(self,route,data,principal=OWNER,csrf=True,reauth=None,bridge=None):
        return (bridge or self.bridge).handle(route,json.dumps(data).encode(),
                                               principal=principal,csrf_verified=csrf,reauthenticated_at=reauth)

    def propose(self,action="session.revoke",target=None,args=None,**kwargs):
        status,result=self.call("propose",{"action":action,"tenant_id":TENANT,"target_id":target or self.installation,
                                           "arguments":{} if args is None else args},**kwargs)
        self.assertEqual(status,200,result)
        return result

    @staticmethod
    def match(p):return {"proposal_id":p["proposal_id"],"payload_sha256":p["payload_sha256"]}

    def test_capabilities_and_no_secret_disclosure(self):
        status,cap=self.call("capabilities",{})
        self.assertEqual(status,200)
        self.assertEqual(cap["planner"],"deterministic-demo");self.assertFalse(cap["live_llm"])
        self.assertEqual(set(cap["tools"]),{"session.inspect","session.revoke","config.preview"})
        self.assertEqual(cap["allowed_installation_ids"],[self.installation])
        self.assertEqual(cap["allowed_config_ids"],["default-pool"])
        base=reference(parse(self.config))
        self.assertEqual(cap["config_preview"],{"entry_ids":["a"],"base_revision":base.revision,"base_sha256":base.sha256,
                                               "rollback_reference":{"revision":base.revision,"sha256":base.sha256},"fields":["enabled"]})
        self.assertTrue(cap["audit_available"])
        _,support=self.call("capabilities",{},principal=SUPPORT)
        self.assertEqual(support["tools"],["session.inspect"]);self.assertFalse(support["audit_available"])
        _,other=self.call("capabilities",{},principal=OTHER)
        self.assertEqual(other["allowed_installation_ids"],[self.other])
        self.assertEqual(self.call("capabilities",{},principal=None)[0],401)
        self.assertEqual(self.call("capabilities",{},csrf=False)[0],401)
        self.assertEqual(self.call("capabilities",{"agent_authorization":"synthetic"})[0],400)
        self.assertEqual(self.call("capabilities",{},principal=MockAuthenticatedPrincipal("ungranted","owner"))[0],403)
        _,disabled=self.call("capabilities",{},bridge=self.build(False))
        self.assertNotIn("config.preview",disabled["tools"])
        self.assertNotIn("config_preview",disabled)
        for credential in self.bridge._credentials.values():
            self.assertNotIn(credential,json.dumps([cap,support,other,disabled]))

    def test_secure_grants_parse_rejects_widening(self):
        for mutate in (
            lambda d:d.update(tenant_id="tenant-b"),
            lambda d:d["operators"][0]["scopes"].append("config.publish"),
            lambda d:d["operators"][0]["installation_ids"].append("*"),
            lambda d:d["operators"][0].update(agent_token="synthetic"),
            lambda d:d["operators"].append(copy.deepcopy(d["operators"][0])),
        ):
            data=copy.deepcopy(self.grant_config);mutate(data)
            with self.assertRaises(ValueError):parse_demo_grants(json.dumps(data).encode(),tenant_id=TENANT)
        with self.assertRaises(ValueError):
            parse_demo_grants(b'{"schema_version":1,"schema_version":1}',tenant_id=TENANT)

    def test_real_revoke_review_step_up_execute(self):
        p=self.propose()
        self.assertEqual(p["state"],"pending")
        self.assertTrue(self.store.authorized("Bearer "+self.token))
        self.assertEqual(self.call("review",{"proposal_id":p["proposal_id"]})[1],p)
        self.assertEqual(self.call("review",{"proposal_id":p["proposal_id"]},principal=OTHER)[0],404)
        decision={**self.match(p),"decision":"approve"}
        self.assertEqual(self.call("decision",decision)[1],{"error":"reauth_required"})
        self.assertEqual(self.call("decision",decision,reauth=NOW-301)[1],{"error":"reauth_required"})
        self.assertEqual(self.call("decision",decision,reauth=NOW+1)[1],{"error":"reauth_required"})
        self.assertEqual(self.call("decision",{**decision,"operator_id":"operator-a"},reauth=NOW)[0],400)
        self.assertEqual(self.call("decision",decision,reauth=NOW,csrf=False)[0],401)
        self.assertEqual(self.call("decision",decision,reauth=NOW)[1]["state"],"approved")
        self.assertEqual(self.call("execute",self.match(p))[1],{"error":"reauth_required"})
        self.assertTrue(self.store.authorized("Bearer "+self.token))
        status,result=self.call("execute",self.match(p),reauth=NOW)
        self.assertEqual((status,result["state"]),(200,"executed"))
        self.assertFalse(self.store.authorized("Bearer "+self.token))
        self.assertTrue(self.store.authorized("Bearer "+self.other_token))
        self.assertEqual(self.call("execute",self.match(p),reauth=NOW)[0],409)
        _,audit=self.call("audit",{"tenant_id":TENANT})
        self.assertEqual([e["event"] for e in audit["events"]],["executed","approved","proposed"])
        text=json.dumps([p,result,audit])
        for credential in self.bridge._credentials.values():
            self.assertNotIn(credential,text)
        self.assertNotIn(self.token,text)

    def test_roles_and_exact_grant_checked_independently(self):
        data={"tenant_id":TENANT,"installation_id":self.installation}
        self.assertEqual(self.call("inspect",data,principal=SUPPORT)[0],200)
        self.assertEqual(self.call("inspect",{**data,"installation_id":self.other})[0],403)
        proposal={"action":"session.revoke","tenant_id":TENANT,"target_id":self.installation,"arguments":{}}
        self.assertEqual(self.call("propose",proposal,principal=SUPPORT)[0],403)
        self.assertEqual(self.call("propose",{**proposal,"target_id":self.other})[0],403)
        p=self.propose()
        self.assertEqual(self.call("review",{"proposal_id":p["proposal_id"]},principal=SUPPORT)[0],403)
        self.assertEqual(self.call("decision",{**self.match(p),"decision":"approve"},principal=SUPPORT,reauth=NOW)[0],403)
        self.assertEqual(self.call("decision",{**self.match(p),"decision":"approve"},reauth=NOW)[0],200)
        self.assertEqual(self.call("execute",self.match(p),principal=SUPPORT,reauth=NOW)[0],403)
        self.assertTrue(self.store.authorized("Bearer "+self.token))

    def test_deny_and_restart(self):
        p=self.propose()
        self.assertEqual(self.call("decision",{**self.match(p),"decision":"deny"})[1]["state"],"denied")
        self.assertEqual(self.call("execute",self.match(p),reauth=NOW)[0],409)
        p=self.propose()
        self.assertEqual(self.call("decision",{**self.match(p),"decision":"approve"},reauth=NOW)[1]["state"],"approved")
        restarted=self.build()
        self.assertNotEqual(self.bridge._credentials,restarted._credentials)
        self.assertEqual(self.call("execute",self.match(p),reauth=NOW,bridge=restarted)[1]["state"],"executed")
        self.assertEqual(self.call("execute",self.match(p),reauth=NOW,bridge=restarted)[0],409)

    def test_config_capability_only_meaningful_and_authorized(self):
        self.config=manifest(entry("a",10,enabled=False),entry("b",20))
        _,cap=self.call("capabilities",{})
        self.assertNotIn("config.preview",cap["tools"]);self.assertNotIn("config_preview",cap)
        self.config=manifest(entry("a",10,tenant_ids=[TENANT,"tenant-b"]))
        _,cap=self.call("capabilities",{})
        self.assertNotIn("config.preview",cap["tools"])
        self.config={"invalid":"synthetic"}
        _,cap=self.call("capabilities",{})
        self.assertNotIn("config.preview",cap["tools"])
        self.config=manifest(entry("a",10),entry("b",20))
        _,cap=self.call("capabilities",{})
        self.assertEqual(cap["config_preview"]["entry_ids"],["a"])
        self.assertNotIn("entries",cap["config_preview"]);self.assertNotIn("adapter_id",str(cap["config_preview"]))
        self.grant_config["operators"][0]["scopes"].remove("pool.disable")
        _,cap=self.call("capabilities",{},bridge=self.build())
        self.assertNotIn("config.preview",cap["tools"])

    def test_config_preview_and_off_switch(self):
        before=copy.deepcopy(self.config)
        base=reference(parse(self.config))
        args={"schema_version":1,"proposal_id":str(uuid4()),"expected_revision":base.revision,
              "expected_sha256":base.sha256,"rollback_reference":{"revision":base.revision,"sha256":base.sha256},
              "operations":[{"entry_id":"a","changes":{"enabled":False}}]}
        data={"action":"config.preview","tenant_id":TENANT,"target_id":"default-pool","arguments":args}
        self.assertEqual(self.call("propose",data,bridge=self.build(False))[0],403)
        self.assertEqual(self.call("propose",data,principal=SUPPORT)[0],403)
        p=self.propose("config.preview","default-pool",args)
        self.assertEqual(self.call("decision",{**self.match(p),"decision":"approve"},reauth=NOW)[0],200)
        status,result=self.call("execute",self.match(p),reauth=NOW)
        self.assertEqual((status,result["state"]),(200,"executed"))
        self.assertEqual(result["result"]["effect"],"preview_only_no_apply")
        self.assertEqual(self.config,before)


if __name__=="__main__":unittest.main()
