"""Disposable SQLite controller regression for current target scope before the audit page limit.
No network, provider, live admin identity, deployment or genuine credentials."""
from datetime import datetime, timezone
from hashlib import sha256
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from admin_approval import Principal, TargetScope
from admin_agent_service import AdminAgentController, AgentGrant, HumanContext, OperatorGrant
from session_store import SessionStore

TENANT = "synthetic-staging"
NOW = 2_000_000_000
SCOPES = frozenset(("sessions.read", "sessions.revoke", "agent.audit"))
# Clearly artificial, disposable fixture string, never an actual provisioned credential.
AUTH = "Bearer pa1_" + "q" * 43
VERIFIED = object()


class AuditScopeRegression(unittest.TestCase):
    def setUp(self):
        self.temp = TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.clock = NOW
        self.store = SessionStore(Path(self.temp.name) / "synthetic.sqlite",
                                  now=lambda: datetime.fromtimestamp(self.clock, timezone.utc))
        first, self.first_token = self.store.issue()
        second, self.second_token = self.store.issue()
        self.first = TargetScope(TENANT, "installation", first)
        self.second = TargetScope(TENANT, "installation", second)

    def controller(self, targets, scopes=SCOPES):
        targets = frozenset(targets)
        human = Principal("synthetic-operator", "operator", scopes, frozenset((TENANT,)), targets)
        agent = Principal("synthetic-agent", "agent", scopes, frozenset((TENANT,)), targets)
        return AdminAgentController(self.store, tenant_id=TENANT,
                                    agents=(AgentGrant(agent, sha256(AUTH[7:].encode("ascii")).hexdigest(), human.id),),
                                    operators=(OperatorGrant(human),),
                                    human_auth=lambda context: HumanContext(human.id, True, self.clock) if context is VERIFIED else None,
                                    now=lambda: self.clock)

    def call(self, controller, route, payload, human=False):
        return controller.handle(route, json.dumps(payload).encode("utf-8"),
                                 agent_authorization=None if human else AUTH,
                                 human_transport_context=VERIFIED if human else None)

    def inspect(self, controller, target):
        self.clock += 1
        status, result = self.call(controller, "inspect", {"tenant_id": TENANT, "installation_id": target.id})
        self.assertEqual(status, 200)
        self.assertEqual(result["installation_id"], target.id)

    def events(self, controller):
        status, result = self.call(controller, "audit", {"tenant_id": TENANT}, human=True)
        self.assertEqual(status, 200)
        return result["events"]

    def test_grant_reduction_does_not_hide_retained_audit_history(self):
        original = self.controller((self.first, self.second))
        status, proposal = self.call(original, "propose", {"action": "session.revoke", "tenant_id": TENANT,
                                     "target_id": self.first.id, "arguments": {}})
        self.assertEqual(status, 200)
        self.clock += 1
        status, result = self.call(original, "decision", {"proposal_id": proposal["proposal_id"],
                                    "payload_sha256": proposal["payload_sha256"], "decision": "deny"}, human=True)
        self.assertEqual((status, result["state"]), (200, "denied"))
        # Populate newer events via the actual controller, not fabricated audit rows.
        self.inspect(original, self.first)
        for _ in range(105):
            self.inspect(original, self.second)
        self.assertEqual(len(self.events(original)), 100)
        self.assertTrue(all(item["target_id"] == self.second.id for item in self.events(original)))

        # Ordinary provisioning change: same named operator/agent, exact grant narrowed.
        reduced = self.controller((self.first,))
        allowed = self.events(reduced)
        self.assertEqual([item["event"] for item in allowed], ["inspected", "denied", "proposed"])
        self.assertTrue(all(item["target_id"] == self.first.id and item["tenant_id"] == TENANT for item in allowed))
        self.assertEqual([item["at"] for item in allowed], sorted((item["at"] for item in allowed), reverse=True))
        self.assertEqual(self.call(reduced, "inspect", {"tenant_id": TENANT, "installation_id": self.second.id})[0], 403)
        self.assertEqual(self.call(reduced, "execute", {"proposal_id": proposal["proposal_id"],
                         "payload_sha256": proposal["payload_sha256"]})[0], 409)
        self.assertTrue(self.store.authorized("Bearer " + self.first_token))
        self.assertTrue(self.store.authorized("Bearer " + self.second_token))

        # Kind is part of the exact target grant. A pool-config grant with the same
        # string ID must never disclose installation events.
        different_kind = self.controller((TargetScope(TENANT, "pool-config", self.first.id),))
        self.assertEqual(self.events(different_kind), [])
        self.assertEqual(self.events(self.controller(())), [])
        self.assertEqual(self.call(self.controller((self.first,), frozenset(("sessions.read",))),
                         "audit", {"tenant_id": TENANT}, human=True)[0], 403)
        self.assertEqual(self.call(reduced, "audit", {"tenant_id": "other-tenant"}, human=True)[0], 403)

    def test_latest_page_contains_100_allowed_events_not_global_prefix(self):
        original = self.controller((self.first, self.second))
        allowed_times = []
        for _ in range(105):
            self.inspect(original, self.first)
            allowed_times.append(self.clock)
            self.inspect(original, self.second)
        reduced = self.controller((self.first,))
        events = self.events(reduced)
        self.assertEqual(len(events), 100)
        self.assertEqual([row["at"] for row in events], list(reversed(allowed_times[-100:])))
        self.assertTrue(all(row["target_id"] == self.first.id and row["action"] == "session.inspect" for row in events))
        # Read audit changes no durable state.
        self.assertEqual(self.events(reduced), events)
        with self.store._write() as db:
            self.assertEqual(db.execute("SELECT COUNT(*) FROM agent_audit").fetchone()[0], 210)


if __name__ == "__main__":
    unittest.main()
