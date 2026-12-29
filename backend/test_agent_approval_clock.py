"""Actual SQLite lock contention + controlled trusted clock, synthetic controller only.
No DB tampering, real admin identities/credentials, network or real installations."""
from concurrent.futures import ThreadPoolExecutor
from dataclasses import asdict
from datetime import datetime, timezone
from hashlib import sha256
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import threading
import unittest
from uuid import uuid4

from admin_approval import Principal, TargetScope
from admin_agent_service import AdminAgentController, AgentGrant, ConfigSnapshot, HumanContext, OperatorGrant
from config_patcher import PREPARE_SCOPE, reference
from session_store import SessionStore
from test_service_pool import ADAPTERS, CAPABILITIES, entry, manifest, parse

TENANT = "synthetic-staging"
NOW = 2_000_000_000
SCOPES = frozenset(("sessions.read", "sessions.revoke", "agent.audit", "config.preview", PREPARE_SCOPE, "pool.disable"))
AUTH = "Bearer pa1_" + "w" * 43  # Synthetic only.
HUMAN = object()


class ObservedStore(SessionStore):
    def __init__(self, *args, **kwargs):
        self.waiting = threading.Event()
        super().__init__(*args, **kwargs)

    def _connect(self):
        db = super()._connect()
        # Observe the actual BEGIN IMMEDIATE before SQLite waits on the writer.
        # This neither changes transaction behavior nor simulates the database.
        if threading.current_thread().name.startswith("fixture-wait"):
            def observe(statement):
                if statement.upper().strip() == "BEGIN IMMEDIATE":
                    self.waiting.set()
            db.set_trace_callback(observe)
        return db


class ApprovalClockRegression(unittest.TestCase):
    def setUp(self):
        self.temp = TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.clock = NOW
        self.reauth = NOW
        self.slow_to = None
        self.store = ObservedStore(Path(self.temp.name) / "synthetic.sqlite",
                                   now=lambda: datetime.fromtimestamp(self.clock, timezone.utc))
        self.installation, self.token = self.store.issue()
        targets = frozenset((TargetScope(TENANT, "installation", self.installation),
                             TargetScope(TENANT, "pool-config", "default-pool")))
        operator = Principal("synthetic-operator", "operator", SCOPES, frozenset((TENANT,)), targets)
        agent = Principal("synthetic-agent", "agent", SCOPES, frozenset((TENANT,)), targets)
        self.config = manifest(entry("a", 10, tenant_ids=[TENANT]))
        self.controller = AdminAgentController(
            self.store, tenant_id=TENANT,
            agents=(AgentGrant(agent, sha256(AUTH[7:].encode("ascii")).hexdigest(), operator.id, frozenset(("a",))),),
            operators=(OperatorGrant(operator, frozenset(("a",))),),
            human_auth=lambda context: HumanContext(operator.id, True, self.reauth) if context is HUMAN else None,
            now=self.trusted_clock, config_snapshot=self.snapshot)

    def trusted_clock(self):
        if isinstance(self.clock, Exception):
            raise self.clock
        return self.clock

    def snapshot(self):
        # A trusted config snapshot callback may take time without changing the configuration.
        if self.slow_to is not None:
            self.clock, self.slow_to = self.slow_to, None
        return ConfigSnapshot(self.config, ADAPTERS, CAPABILITIES)

    def call(self, route, data, human=False):
        return self.controller.handle(route, json.dumps(data).encode("utf-8"),
                                      agent_authorization=None if human else AUTH,
                                      human_transport_context=HUMAN if human else None)

    def proposal(self, action="session.revoke"):
        if action == "session.revoke":
            args, target = {}, self.installation
        else:
            target = "default-pool"
            base = reference(parse(self.config))
            args = {"schema_version": 1, "proposal_id": str(uuid4()), "expected_revision": base.revision,
                    "expected_sha256": base.sha256, "rollback_reference": asdict(base),
                    "operations": [{"entry_id": "a", "changes": {"enabled": False}}]}
        status, proposal = self.call("propose", {"action": action, "tenant_id": TENANT, "target_id": target, "arguments": args})
        self.assertEqual(status, 200)
        return proposal

    @staticmethod
    def match(proposal):
        return {"proposal_id": proposal["proposal_id"], "payload_sha256": proposal["payload_sha256"]}

    def approve(self, proposal):
        self.assertEqual(self.call("decision", {**self.match(proposal), "decision": "approve"}, human=True)[1]["state"], "approved")

    def while_waiting(self, route, body, next_clock, human=False):
        self.store.waiting.clear()
        # Real concurrent SQLite writer holds the lock until the contender has
        # reached BEGIN IMMEDIATE. Advance the trusted fake clock deterministically.
        with ThreadPoolExecutor(max_workers=1, thread_name_prefix="fixture-wait") as pool:
            with self.store._write():
                result = pool.submit(self.call, route, body, human)
                self.assertTrue(self.store.waiting.wait(1), "request reached real transaction acquisition")
                self.assertFalse(result.done(), "writer lock still held")
                self.clock = next_clock
            return result.result(timeout=3)

    def assert_live(self):
        self.assertTrue(self.store.authorized("Bearer " + self.token))

    def audit(self):
        status, result = self.call("audit", {"tenant_id": TENANT}, human=True)
        self.assertEqual(status, 200)
        return [event["event"] for event in result["events"]]

    def test_execute_expires_while_waiting_for_actual_write_lock(self):
        proposal = self.proposal()
        self.approve(proposal)
        self.clock = proposal["expires_at"] - 1
        status, result = self.while_waiting("execute", self.match(proposal), proposal["expires_at"])
        self.assertEqual((status, result.get("state")), (200, "stale"))
        self.assert_live()
        self.assertEqual(self.call("execute", self.match(proposal))[0], 409)
        self.assertEqual(self.audit(), ["stale", "approved", "proposed"])

    def test_decision_expires_while_waiting_for_actual_write_lock(self):
        proposal = self.proposal()
        self.clock = proposal["expires_at"] - 1
        status, result = self.while_waiting("decision", {**self.match(proposal), "decision": "approve"},
                                           proposal["expires_at"], human=True)
        self.assertEqual((status, result.get("state")), (200, "stale"))
        self.assert_live()
        self.assertEqual(self.call("execute", self.match(proposal))[0], 409)
        self.assertEqual(self.audit(), ["stale", "proposed"])

    def test_execute_reauth_age_boundary_crossed_under_lock(self):
        self.reauth = NOW - 250
        proposal = self.proposal()
        self.approve(proposal)
        self.clock = NOW + 50  # exactly 300 seconds old, still valid
        status, result = self.while_waiting("execute", self.match(proposal), NOW + 51)
        self.assertEqual((status, result.get("state")), (200, "stale"))
        self.assert_live()
        self.assertEqual(self.audit(), ["stale", "approved", "proposed"])

    def test_decision_reauth_age_boundary_crossed_under_lock(self):
        self.reauth = NOW - 250
        proposal = self.proposal()
        self.clock = NOW + 50
        self.assertEqual(self.while_waiting("decision", {**self.match(proposal), "decision": "approve"},
                                          NOW + 51, human=True), (403, {"error": "forbidden"}))
        self.assert_live()
        self.assertEqual(self.call("execute", self.match(proposal))[0], 409)
        self.assertEqual(self.audit(), ["proposed"])

    def test_review_recomputation_crosses_expiry(self):
        proposal = self.proposal("config.preview")
        self.clock = proposal["expires_at"] - 1
        self.slow_to = proposal["expires_at"]
        status, result = self.call("review", {"proposal_id": proposal["proposal_id"]}, human=True)
        self.assertEqual(status, 200)
        self.assertNotIn("review", result)
        self.assertTrue(self.config["entries"][0]["enabled"])

    def test_execute_recomputation_crosses_expiry(self):
        proposal = self.proposal("config.preview")
        self.approve(proposal)
        self.clock = proposal["expires_at"] - 1
        self.slow_to = proposal["expires_at"]
        status, result = self.call("execute", self.match(proposal))
        self.assertEqual((status, result.get("state")), (200, "stale"))
        self.assertTrue(self.config["entries"][0]["enabled"])
        self.assertEqual(self.audit(), ["stale", "approved", "proposed"])

    def test_invalid_clock_after_lock_has_no_effect(self):
        proposal = self.proposal()
        self.approve(proposal)
        self.assertEqual(self.while_waiting("execute", self.match(proposal), True),
                         (503, {"error": "unavailable"}))
        self.clock = NOW + 1
        self.assert_live()
        self.assertEqual(self.audit(), ["approved", "proposed"])
        self.assertEqual(self.call("view", {"proposal_id": proposal["proposal_id"]})[1]["state"], "approved")

    def test_clock_exception_returns_unavailable_without_action(self):
        proposal = self.proposal()
        self.approve(proposal)
        self.assertEqual(self.while_waiting("execute", self.match(proposal), ValueError("synthetic clock failure")),
                         (503, {"error": "unavailable"}))
        self.clock = NOW + 1
        self.assert_live()
        self.assertEqual(self.audit(), ["approved", "proposed"])

    def test_clock_rollback_during_recompute_fails_closed(self):
        proposal = self.proposal("config.preview")
        self.approve(proposal)
        self.clock = NOW + 10
        self.slow_to = NOW + 9
        self.assertEqual(self.call("execute", self.match(proposal)), (503, {"error": "unavailable"}))
        self.assertTrue(self.config["entries"][0]["enabled"])
        self.assertEqual(self.audit(), ["approved", "proposed"])


if __name__ == "__main__":
    unittest.main()
