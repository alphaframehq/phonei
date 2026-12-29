"""Pure preparation for versioned, data-only pool configuration patches.

No signing, activation, filesystem writes, policy mutation or deployment. The
caller must be a trusted control plane; actor/scopes and current manifest must
come from authoritative server records, never directly from model/user input.
"""
from dataclasses import dataclass
import hashlib
import json
import re
from uuid import UUID

from service_pool import ENTRY_FIELDS, MAX_ENTRIES, PoolConfig, SCHEMA_VERSION


PATCH_SCHEMA_VERSION = 1
SHA256 = re.compile(r"[0-9a-f]{64}")
STABLE_ID = re.compile(r"[a-z0-9][a-z0-9._-]{0,63}")
FIELD_SCOPES = {
    "enabled": "pool.disable",
    "priority": "pool.priority",
    "tenant_ids": "pool.scope.restrict",
    "capability_ids": "pool.scope.restrict",
    "data_classes": "pool.scope.restrict",
    "required_permissions": "pool.permissions.require",
    "global_daily_limit": "pool.quota.decrease",
    "tenant_daily_limit": "pool.quota.decrease",
    "max_inflight": "pool.quota.decrease",
}
RESTRICTED_LISTS = frozenset(("tenant_ids", "capability_ids", "data_classes"))
DECREASE_ONLY = frozenset(("global_daily_limit", "tenant_daily_limit", "max_inflight"))
PREPARE_SCOPE = "pool.patch.prepare"


def _id(value):
    return isinstance(value, str) and STABLE_ID.fullmatch(value) is not None


def _exact(value, fields):
    if not isinstance(value, dict) or set(value) != set(fields):
        raise ValueError("Unexpected or missing patch fields")


def _uuid(value):
    try:
        return isinstance(value, str) and str(UUID(value)) == value and UUID(value).version == 4
    except ValueError:
        return False


def _hash(value):
    return isinstance(value, str) and SHA256.fullmatch(value) is not None


def canonical_manifest(config):
    """Canonical normalized pool data; list order cannot change its digest."""
    entries = []
    for entry in sorted(config.entries, key=lambda e: e.id):
        fields = {}
        for name in ENTRY_FIELDS:
            value = getattr(entry, name)
            fields[name] = sorted(value) if isinstance(value, frozenset) else value
        entries.append(fields)
    return {
        "schema_version": SCHEMA_VERSION,
        "revision": config.revision,
        "max_health_age_seconds": config.max_health_age_seconds,
        "entries": entries,
    }


def _canonical_json(value):
    return json.dumps(value, ensure_ascii=True, sort_keys=True, separators=(",", ":"), allow_nan=False)


def _digest(serialized):
    return hashlib.sha256(serialized.encode("ascii")).hexdigest()


@dataclass(frozen=True)
class ManifestReference:
    revision: int
    sha256: str


def reference(config):
    return ManifestReference(config.revision, _digest(_canonical_json(canonical_manifest(config))))


@dataclass(frozen=True)
class FieldChange:
    entry_id: str
    field: str
    before: object
    after: object


@dataclass(frozen=True)
class PatchAuditMetadata:
    """Immutable event values for a future append-only authorized audit store."""
    event: str
    proposal_id: str
    actor_id: str
    prepared_at_utc: int
    base: ManifestReference
    candidate: ManifestReference
    rollback_reference: ManifestReference
    required_scopes: tuple
    affected_tenant_ids: tuple
    changes: tuple


@dataclass(frozen=True)
class PreparedPatch:
    """Preview only. Canonical hash is integrity metadata, not a signature."""
    candidate_json: str
    audit: PatchAuditMetadata


def _ordered_list(value):
    if (not isinstance(value, list) or len(value) > MAX_ENTRIES
            or not all(_id(item) for item in value) or len(set(value)) != len(value)):
        raise ValueError("Invalid patch identifier list")
    return sorted(value)


def _change(field, before, value):
    if field in RESTRICTED_LISTS:
        after = _ordered_list(value)
        if not after or not set(after).issubset(before):
            raise ValueError("Patch may not widen tenant, capability or data-class scope")
        return after
    if field == "required_permissions":
        after = _ordered_list(value)
        if not set(before).issubset(after):
            raise ValueError("Patch may not reduce required permissions")
        return after
    if field == "enabled":
        if type(value) is not bool or (value and not before):
            raise ValueError("Patch may disable but not enable an entry")
        return value
    if field == "priority" or field in DECREASE_ONLY:
        if type(value) is not int or value < 0:
            raise ValueError("Invalid patch numeric setting")
        if field in DECREASE_ONLY and not 1 <= value <= before:
            raise ValueError("Patch may not increase quota or concurrency")
        return value
    raise ValueError("Field is not patchable")


def prepare_patch(current_manifest, proposal, *, actor_id, granted_scopes, authorized_entry_ids,
                  authorized_tenant_ids, prepared_at_utc, registered_adapters, registered_capabilities):
    """Validate and preview a candidate, never applying it.

    Expected revision, digest and rollback reference bind the precise current
    configuration. The rollback reference is metadata only; restoring an older
    manifest requires separately authorized validation and signed release gates.
    """
    if not _id(actor_id) or type(prepared_at_utc) is not int or not 0 <= prepared_at_utc <= 2**63 - 1:
        raise ValueError("Invalid trusted actor metadata")
    for values in (granted_scopes, authorized_entry_ids, authorized_tenant_ids):
        if (not isinstance(values, frozenset) or len(values) > MAX_ENTRIES
                or not all(_id(value) for value in values)):
            raise ValueError("Invalid trusted actor scope")
    if PREPARE_SCOPE not in granted_scopes:
        raise PermissionError("Insufficient patch preparation scope")
    _exact(proposal, ("schema_version", "proposal_id", "expected_revision", "expected_sha256",
                      "rollback_reference", "operations"))
    if (type(proposal["schema_version"]) is not int or proposal["schema_version"] != PATCH_SCHEMA_VERSION
            or not _uuid(proposal["proposal_id"]) or type(proposal["expected_revision"]) is not int
            or not _hash(proposal["expected_sha256"])):
        raise ValueError("Invalid patch version, ID or base reference")
    current = PoolConfig.parse(current_manifest, registered_adapters=registered_adapters,
                               registered_capabilities=registered_capabilities)
    base = reference(current)
    if (proposal["expected_revision"] != base.revision or proposal["expected_sha256"] != base.sha256):
        raise ValueError("Stale patch base")
    rollback = proposal["rollback_reference"]
    _exact(rollback, ("revision", "sha256"))
    if (type(rollback["revision"]) is not int or rollback["revision"] != base.revision
            or not _hash(rollback["sha256"]) or rollback["sha256"] != base.sha256):
        raise ValueError("Rollback reference does not match current validated manifest")

    operations = proposal["operations"]
    if not isinstance(operations, list) or not 1 <= len(operations) <= MAX_ENTRIES:
        raise ValueError("Invalid patch operation count")
    candidate_manifest = canonical_manifest(current)
    by_id = {entry["id"]: entry for entry in candidate_manifest["entries"]}
    seen = set()
    changes = []
    affected_tenants = set()
    required = {PREPARE_SCOPE}
    for operation in operations:
        _exact(operation, ("entry_id", "changes"))
        entry_id, edits = operation["entry_id"], operation["changes"]
        if not _id(entry_id) or entry_id in seen or entry_id not in by_id:
            raise ValueError("Unknown or duplicate patch entry")
        seen.add(entry_id)
        if not isinstance(edits, dict) or not edits or not set(edits).issubset(FIELD_SCOPES):
            raise ValueError("Unexpected or empty patch fields")
        target = by_id[entry_id]
        if (entry_id not in authorized_entry_ids
                or not set(target["tenant_ids"]).issubset(authorized_tenant_ids)):
            raise PermissionError("Insufficient entry or tenant scope")
        affected_tenants.update(target["tenant_ids"])
        for field, value in edits.items():
            required.add(FIELD_SCOPES[field])
            before = target[field]
            after = _change(field, before, value)
            if before != after:
                changes.append(FieldChange(entry_id, field,
                                           tuple(before) if isinstance(before, list) else before,
                                           tuple(after) if isinstance(after, list) else after))
                target[field] = after
    if not required.issubset(granted_scopes):
        raise PermissionError("Insufficient patch preparation scope")
    if not changes:
        raise ValueError("Patch has no effective changes")

    candidate_manifest["revision"] = current.revision + 1
    candidate = PoolConfig.parse(candidate_manifest, registered_adapters=registered_adapters,
                                 registered_capabilities=registered_capabilities)
    serialized = _canonical_json(canonical_manifest(candidate))
    candidate_ref = ManifestReference(candidate.revision, _digest(serialized))
    audit = PatchAuditMetadata(
        "patch.prepared", proposal["proposal_id"], actor_id, prepared_at_utc, base, candidate_ref,
        base, tuple(sorted(required)), tuple(sorted(affected_tenants)),
        tuple(sorted(changes, key=lambda change: (change.entry_id, change.field))),
    )
    return PreparedPatch(serialized, audit)
