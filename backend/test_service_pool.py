import copy
import unittest
from dataclasses import replace
from uuid import uuid4

from service_pool import AdapterSpec, EntryState, PoolConfig, RouteRequest, select


ADAPTERS = {
    "mock.ai": AdapterSpec(frozenset(("ai.respond.v1",)), "network", True,
                           frozenset(("ai.respond",)), frozenset(("approved_text", "public"))),
    "mock.service": AdapterSpec(frozenset(("service.read.v1",)), "network", False,
                                frozenset(("service.read",)), frozenset(("public",))),
    "mock.local": AdapterSpec(frozenset(("ai.respond.v1",)), "local", False,
                              frozenset(("ai.respond",)), frozenset(("approved_text", "local_private"))),
}
CAPABILITIES = frozenset(("ai.respond.v1", "service.read.v1"))
NOW = 1000


def entry(entry_id, priority=10, **overrides):
    return {
        "id": entry_id, "adapter_id": "mock.ai", "capability_ids": ["ai.respond.v1"],
        "tenant_ids": ["tenant-a"], "required_permissions": ["ai.respond"],
        "data_classes": ["approved_text", "public"], "transport": "network",
        "paid": True, "enabled": True, "priority": priority,
        "global_daily_limit": 10, "tenant_daily_limit": 3, "max_inflight": 2,
        **overrides,
    }


def manifest(*entries, revision=1):
    return {"schema_version":1, "revision":revision, "max_health_age_seconds":30,
            "entries":list(entries)}


def parse(data):
    return PoolConfig.parse(data, registered_adapters=ADAPTERS, registered_capabilities=CAPABILITIES)


class ServicePoolTest(unittest.TestCase):
    def setUp(self):
        self.request = RouteRequest(
            str(uuid4()), 1, "ai.respond.v1", "tenant-a", "approved_text",
            frozenset(("ai.respond",)), True, frozenset(("a", "b")), frozenset(("a", "b")),
        )
        self.ready = EntryState("ready", NOW - 1, "tenant-a", 0, 0, 0)
        self.states = {"a": self.ready, "b": self.ready}
        self.config = parse(manifest(entry("a", 10), entry("b", 20)))

    def route(self, request=None, states=None, config=None):
        return select(self.config if config is None else config,
                      self.request if request is None else request,
                      self.states if states is None else states, now=NOW)

    def test_deterministic_priority_and_input_order(self):
        reversed_config = parse(manifest(entry("b", 20), entry("a", 10)))
        self.assertEqual(self.config, reversed_config)
        for config in (self.config, reversed_config):
            decision = self.route(config=config)
            self.assertEqual((decision.status, decision.entry_id, decision.revision), ("selected", "a", 1))

    def test_ambiguous_top_priority_requires_eligible_explicit_pin(self):
        tie = parse(manifest(entry("b"), entry("a")))
        result = self.route(config=tie)
        self.assertEqual((result.status, result.entry_id, result.tied_entry_ids),
                         ("ambiguous", None, ("a", "b")))
        result = self.route(request=replace(self.request, pinned_entry_id="b"), config=tie)
        self.assertEqual((result.status, result.entry_id), ("selected", "b"))
        result = self.route(request=replace(self.request, pinned_entry_id="b"), config=tie,
                            states={"a": self.ready, "b":replace(self.ready, health="unhealthy")})
        self.assertEqual((result.status, result.entry_id), ("unavailable", None))

    def test_health_unknown_stale_future_and_circuit_open_are_ineligible(self):
        for invalid in (
            replace(self.ready, health="unknown"), replace(self.ready, health="unhealthy"),
            replace(self.ready, health="circuit_open"), replace(self.ready, health="half_open"),
            replace(self.ready, observed_at=NOW - 31), replace(self.ready, observed_at=NOW + 1),
        ):
            with self.subTest(state=invalid):
                self.assertEqual(self.route(states={"a": invalid, "b": self.ready}).entry_id, "b")
                result = self.route(states={"a": invalid})
                self.assertEqual((result.status, result.entry_id), ("unavailable", None))
        self.assertEqual(self.route(states={}).status, "unavailable")
        self.assertEqual(self.route(states={"b":self.ready}).entry_id, "b")

    def test_global_tenant_and_concurrency_capacity(self):
        for exhausted in (
            replace(self.ready, global_used=10), replace(self.ready, global_used=3, tenant_used=3),
            replace(self.ready, inflight=2), replace(self.ready, tenant_id="tenant-b"),
        ):
            with self.subTest(state=exhausted):
                self.assertEqual(self.route(states={"a": exhausted, "b": self.ready}).entry_id, "b")
                self.assertEqual(self.route(states={"a": exhausted}).status, "unavailable")

    def test_disabled_capability_permission_and_tenant_scope(self):
        self.assertEqual(self.route(request=replace(self.request, tenant_id="tenant-b")).status, "unavailable")
        self.assertEqual(self.route(request=replace(self.request, permissions=frozenset())).status, "unavailable")
        self.assertEqual(self.route(request=replace(self.request, capability_id="service.read.v1")).status, "unavailable")
        disabled = parse(manifest(entry("a", enabled=False), entry("b", 20)))
        self.assertEqual(self.route(config=disabled).entry_id, "b")
        missing = parse(manifest())
        result = self.route(config=missing)
        self.assertEqual((result.status, result.tied_entry_ids), ("unavailable", ()))

    def test_network_paid_and_data_approval_do_not_silently_switch(self):
        no_network = replace(self.request, allow_network=False)
        self.assertEqual(self.route(request=no_network).status, "unavailable")
        self.assertEqual(self.route(request=replace(self.request, approved_paid_entries=frozenset())).status,
                         "unavailable")
        self.assertEqual(self.route(request=replace(self.request, approved_network_entries=frozenset())).status,
                         "unavailable")
        self.assertEqual(self.route(request=replace(self.request, data_class="local_private")).status,
                         "unavailable")
        self.assertEqual(self.route(request=replace(self.request, approved_paid_entries=frozenset(("b",)))).entry_id, "b")
        # Explicit pin cannot authorize an unapproved paid destination or fall back.
        pinned = replace(self.request, pinned_entry_id="a", approved_paid_entries=frozenset(("b",)))
        self.assertEqual(self.route(request=pinned).status, "unavailable")

    def test_hybrid_offline_can_only_select_local_entry(self):
        cfg = parse(manifest(entry("a"), entry("local", 20, adapter_id="mock.local",
                            transport="local", paid=False, data_classes=["approved_text", "local_private"])))
        offline = replace(self.request, allow_network=False, data_class="local_private",
                          approved_network_entries=frozenset(), approved_paid_entries=frozenset())
        decision = self.route(request=offline, config=cfg, states={"a":self.ready, "local":self.ready})
        self.assertEqual((decision.status, decision.entry_id), ("selected", "local"))

    def test_distinct_service_adapter_requires_registered_capability_and_scope(self):
        cfg = parse(manifest(entry("s", adapter_id="mock.service",
                             capability_ids=["service.read.v1"], paid=False,
                             required_permissions=["service.read"], data_classes=["public"])))
        authorized = replace(self.request, capability_id="service.read.v1", data_class="public",
                             permissions=frozenset(("service.read",)),
                             approved_network_entries=frozenset(("s",)), approved_paid_entries=frozenset())
        result = self.route(request=authorized, config=cfg, states={"s": self.ready})
        self.assertEqual((result.status, result.entry_id), ("selected", "s"))
        self.assertEqual(self.route(request=replace(authorized, permissions=frozenset(("ai.respond",))),
                                    config=cfg, states={"s": self.ready}).status, "unavailable")

    def test_prior_attempt_never_reselects_or_retries(self):
        for attempt in ("dispatched", "uncertain", "complete", "failed_before_dispatch", "failed_after_dispatch"):
            with self.subTest(attempt=attempt):
                result = self.route(request=replace(self.request, attempt_state=attempt))
                self.assertEqual((result.status, result.entry_id), ("prior_attempt", None))
        newer = parse(manifest(entry("a"), revision=2))
        self.assertEqual(self.route(config=newer).status, "stale_config")

    def test_configuration_rejects_unknown_versions_fields_ids_and_limits(self):
        examples = []
        for field, value in (
            ("schema_version", 2), ("revision", True), ("revision", 0),
            ("max_health_age_seconds", 0), ("entries", "not-list"), ("password", "not-a-field"),
        ):
            invalid = manifest(entry("a"))
            invalid[field] = value
            examples.append(invalid)
        for field, value in (
            ("id", "https://unapproved.example"), ("adapter_id", "unknown.adapter"),
            ("capability_ids", ["unknown.v1"]), ("capability_ids", ["service.read.v1"]),
            ("transport", "local"), ("paid", False), ("required_permissions", []),
            ("data_classes", ["metadata"]), ("tenant_ids", ["*"]),
            ("tenant_ids", []), ("required_permissions", ["ai.respond", "ai.respond"]),
            ("data_classes", ["local_private"]), ("global_daily_limit", 0),
            ("tenant_daily_limit", 11), ("paid", 1), ("max_inflight", 0),
            ("priority", -1), ("api_key", "not-a-schema-field"),
        ):
            invalid = manifest(entry("a"))
            invalid["entries"][0][field] = value
            examples.append(invalid)
        examples.append(manifest(entry("a"), entry("a")))
        for invalid in examples:
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                parse(invalid)

    def test_immutable_configuration_and_request_shape(self):
        source = manifest(entry("a"))
        original = copy.deepcopy(source)
        pool = parse(source)
        source["entries"][0]["capability_ids"].append("service.read.v1")
        self.assertEqual(pool, parse(original))
        with self.assertRaises(AttributeError):
            pool.entries[0].priority = 99
        for value in ({"attempt_state":"model-says-new"}, {"allow_network":1},
                      {"data_class":"secret"}, {"request_id":"not-a-uuid"}):
            with self.assertRaises(ValueError):
                replace(self.request, **value)
        with self.assertRaises(ValueError):
            EntryState("ready", NOW, "tenant-a", 2, 3, 0)


if __name__ == "__main__":
    unittest.main()
