import copy
import json
import unittest
from dataclasses import FrozenInstanceError, asdict
from uuid import uuid4

from config_patcher import PREPARE_SCOPE, FIELD_SCOPES, prepare_patch, reference
from test_service_pool import ADAPTERS, CAPABILITIES, entry, manifest, parse


ALL_SCOPES = frozenset((PREPARE_SCOPE, *FIELD_SCOPES.values()))
ALL_ENTRIES = frozenset(("a", "b"))
ALL_TENANTS = frozenset(("tenant-a", "tenant-b"))


class ConfigPatcherTest(unittest.TestCase):
    def setUp(self):
        self.current = manifest(entry("a", 10, tenant_ids=["tenant-a", "tenant-b"]),
                                entry("b", 20))
        self.base = reference(parse(self.current))

    def proposal(self, *operations):
        return {
            "schema_version": 1, "proposal_id": str(uuid4()),
            "expected_revision": self.base.revision, "expected_sha256": self.base.sha256,
            "rollback_reference": asdict(self.base), "operations": list(operations),
        }

    def prep(self, proposal, *, current=None, scopes=ALL_SCOPES,
             entries=ALL_ENTRIES, tenants=ALL_TENANTS):
        return prepare_patch(self.current if current is None else current, proposal,
                             actor_id="operator-a", granted_scopes=scopes,
                             authorized_entry_ids=entries, authorized_tenant_ids=tenants,
                             prepared_at_utc=1000, registered_adapters=ADAPTERS,
                             registered_capabilities=CAPABILITIES)

    def test_candidate_preview_narrows_policy_and_preserves_original(self):
        old = copy.deepcopy(self.current)
        proposed = self.proposal({"entry_id":"a", "changes":{
            "enabled":False, "priority":5, "tenant_ids":["tenant-a"],
            "data_classes":["approved_text"], "required_permissions":["ai.review","ai.respond"],
            "global_daily_limit":8, "tenant_daily_limit":2, "max_inflight":1,
        }})
        result = self.prep(proposed)
        candidate = json.loads(result.candidate_json)
        self.assertEqual(self.current, old)
        self.assertEqual(candidate["revision"], 2)
        self.assertEqual(reference(parse(candidate)), result.audit.candidate)
        self.assertEqual(result.audit.base, self.base)
        self.assertEqual(result.audit.rollback_reference, self.base)
        self.assertEqual(result.audit.event, "patch.prepared")
        self.assertEqual(result.audit.actor_id, "operator-a")
        self.assertEqual(result.audit.proposal_id, proposed["proposal_id"])
        self.assertEqual(result.audit.affected_tenant_ids, ("tenant-a","tenant-b"))
        self.assertEqual(set(result.audit.required_scopes),
                         {PREPARE_SCOPE, "pool.disable", "pool.priority", "pool.scope.restrict",
                          "pool.permissions.require", "pool.quota.decrease"})
        a = next(item for item in candidate["entries"] if item["id"] == "a")
        self.assertFalse(a["enabled"])
        self.assertEqual(a["tenant_ids"], ["tenant-a"])
        self.assertEqual(a["required_permissions"], ["ai.respond","ai.review"])
        self.assertEqual(a["global_daily_limit"], 8)
        self.assertEqual(a["tenant_daily_limit"], 2)
        self.assertEqual(a["max_inflight"], 1)
        self.assertEqual(len(result.audit.changes), 8)
        with self.assertRaises(FrozenInstanceError):
            result.audit.candidate.revision = 99

    def test_canonical_digest_independent_of_list_and_operation_order(self):
        equivalent = copy.deepcopy(self.current)
        equivalent["entries"].reverse()
        for raw in equivalent["entries"]:
            raw["tenant_ids"].reverse()
            raw["data_classes"].reverse()
        self.assertEqual(reference(parse(equivalent)), self.base)
        one = {"entry_id":"b", "changes":{"priority":4, "max_inflight":1}}
        two = {"entry_id":"a", "changes":{"tenant_ids":["tenant-b"], "priority":7}}
        first = self.prep(self.proposal(one, two))
        second = self.prep(self.proposal(two, one), current=equivalent)
        self.assertEqual(first.candidate_json, second.candidate_json)
        self.assertEqual(first.audit.candidate, second.audit.candidate)
        self.assertEqual(first.audit.changes, second.audit.changes)

    def test_stale_version_digest_and_rollback_reference_fail(self):
        for field, value in (
            ("expected_revision", 2), ("expected_revision", True),
            ("expected_sha256", "a" * 64), ("expected_sha256", "INVALID"),
            ("rollback_reference", {"revision":2, "sha256":self.base.sha256}),
            ("rollback_reference", {"revision":1, "sha256":"a" * 64}),
            ("rollback_reference", {"revision":1, "sha256":self.base.sha256, "url":"untrusted"}),
        ):
            p = self.proposal({"entry_id":"a", "changes":{"priority":2}})
            p[field] = value
            with self.subTest(field=field,value=value), self.assertRaises(ValueError):
                self.prep(p)
        different = copy.deepcopy(self.current)
        different["entries"][0]["priority"] = 99
        with self.assertRaises(ValueError):
            self.prep(self.proposal({"entry_id":"a", "changes":{"priority":2}}), current=different)

    def test_no_widening_or_permission_reduction(self):
        for field, value in (
            ("tenant_ids", ["tenant-c"]), ("tenant_ids", ["tenant-a","tenant-c"]),
            ("capability_ids", ["ai.respond.v1","service.read.v1"]),
            ("data_classes", ["public","metadata"]), ("required_permissions", []),
            ("global_daily_limit", 11), ("tenant_daily_limit", 4),
            ("tenant_daily_limit", 0), ("max_inflight", 3),
        ):
            with self.subTest(field=field), self.assertRaises(ValueError):
                self.prep(self.proposal({"entry_id":"a", "changes":{field:value}}))
        disabled = manifest(entry("a", enabled=False))
        ref = reference(parse(disabled))
        p = self.proposal({"entry_id":"a","changes":{"enabled":True}})
        p.update(expected_sha256=ref.sha256, rollback_reference=asdict(ref))
        with self.assertRaises(ValueError):
            self.prep(p, current=disabled)

    def test_unknown_fields_and_malformed_proposals_never_prepare(self):
        for field, value in (("adapter_id","mock.service"), ("transport","local"),
                             ("paid",False), ("endpoint","https://example.test"),
                             ("api_key","NOT_REAL"), ("code","print('no')"),
                             ("priority",True), ("enabled",1),
                             ("tenant_ids",["tenant-a","tenant-a"])):
            with self.subTest(field=field), self.assertRaises(ValueError):
                self.prep(self.proposal({"entry_id":"a", "changes":{field:value}}))
        operation = {"entry_id":"a","changes":{"priority":5}}
        for bad in (
            self.proposal(operation, operation),
            self.proposal({"entry_id":"unknown","changes":{"priority":5}}),
            self.proposal({"entry_id":"a","changes":{}}), self.proposal(),
            self.proposal({"entry_id":"a","changes":{"priority":10}}),
            {**self.proposal(operation), "actor_id":"self-granted"},
            {**self.proposal(operation), "schema_version":2},
            {**self.proposal(operation), "proposal_id":"not-uuid"},
        ):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                self.prep(bad)

    def test_scope_checks_entry_and_all_affected_tenants(self):
        p = self.proposal({"entry_id":"a","changes":{"tenant_ids":["tenant-a"],"priority":5}})
        for scopes, entries, tenants in (
            (frozenset(), ALL_ENTRIES, ALL_TENANTS),
            (frozenset((PREPARE_SCOPE,"pool.priority")), ALL_ENTRIES, ALL_TENANTS),
            (ALL_SCOPES, frozenset(("b",)), ALL_TENANTS),
            (ALL_SCOPES, ALL_ENTRIES, frozenset(("tenant-a",))),
        ):
            with self.subTest(scopes=scopes,entries=entries,tenants=tenants), self.assertRaises(PermissionError):
                self.prep(p, scopes=scopes, entries=entries, tenants=tenants)
        result = self.prep(p)
        self.assertEqual(result.audit.required_scopes,
                         (PREPARE_SCOPE, "pool.priority", "pool.scope.restrict"))

    def test_validated_candidate_rejects_cross_field_quota_inconsistency(self):
        p = self.proposal({"entry_id":"a","changes":{"global_daily_limit":2}})
        with self.assertRaises(ValueError):
            self.prep(p)
        valid = self.prep(self.proposal({
            "entry_id":"a","changes":{"global_daily_limit":2,"tenant_daily_limit":2}}))
        self.assertEqual(valid.audit.candidate.revision, 2)


if __name__ == "__main__":
    unittest.main()
