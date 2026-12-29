"""Pure, fail-closed policy selection for a future versioned service/provider pool.

No network, provider inference, quota reservation, automatic retry or runtime
registration is performed here; inputs are trusted backend policy/snapshots.
"""
from dataclasses import dataclass
import re
from uuid import UUID


SCHEMA_VERSION = 1
MAX_ENTRIES = 128
ID = re.compile(r"[a-z0-9][a-z0-9._-]{0,63}")
DATA_CLASSES = frozenset(("public", "approved_text", "metadata", "local_private"))
HEALTH_STATES = frozenset(("ready", "unhealthy", "unknown", "circuit_open", "half_open"))
ATTEMPT_STATES = frozenset(("new", "dispatched", "uncertain", "complete",
                            "failed_before_dispatch", "failed_after_dispatch"))
ENTRY_FIELDS = frozenset((
    "id", "adapter_id", "capability_ids", "tenant_ids", "required_permissions",
    "data_classes", "transport", "paid", "enabled", "priority",
    "global_daily_limit", "tenant_daily_limit", "max_inflight",
))


def _identifier(value):
    return isinstance(value, str) and ID.fullmatch(value) is not None


def _exact_keys(value, fields):
    if not isinstance(value, dict) or set(value) != set(fields):
        raise ValueError("Unexpected or missing pool configuration fields")


def _integer(value, minimum, maximum):
    if type(value) is not int or not minimum <= value <= maximum:
        raise ValueError("Invalid pool limit or version")
    return value


def _bool(value):
    if type(value) is not bool:
        raise ValueError("Expected explicit boolean policy setting")
    return value


def _identifiers(value, *, allow_empty=False):
    if not isinstance(value, list) or len(value) > MAX_ENTRIES or (not value and not allow_empty):
        raise ValueError("Invalid pool identifier list")
    if not all(_identifier(item) for item in value) or len(set(value)) != len(value):
        raise ValueError("Invalid or duplicate stable identifier")
    return frozenset(value)


@dataclass(frozen=True)
class AdapterSpec:
    """Trusted code-side adapter capability and minimum policy envelope."""
    capability_ids: frozenset
    transport: str
    paid: bool
    required_permissions: frozenset
    data_classes: frozenset

    def __post_init__(self):
        for values in (self.capability_ids, self.required_permissions, self.data_classes):
            if not isinstance(values, frozenset) or not all(_identifier(value) for value in values):
                raise ValueError("Invalid trusted adapter specification")
        if (not self.capability_ids or not self.data_classes or self.transport not in ("local", "network")
                or not self.data_classes.issubset(DATA_CLASSES)
                or self.transport == "network" and "local_private" in self.data_classes):
            raise ValueError("Invalid trusted adapter boundary")
        _bool(self.paid)


@dataclass(frozen=True)
class PoolEntry:
    id: str
    adapter_id: str
    capability_ids: frozenset
    tenant_ids: frozenset
    required_permissions: frozenset
    data_classes: frozenset
    transport: str
    paid: bool
    enabled: bool
    priority: int
    global_daily_limit: int
    tenant_daily_limit: int
    max_inflight: int


@dataclass(frozen=True)
class PoolConfig:
    revision: int
    max_health_age_seconds: int
    entries: tuple

    @classmethod
    def parse(cls, data, *, registered_adapters, registered_capabilities):
        """Strict version-1 data-only schema. Registry IDs come from trusted code."""
        _exact_keys(data, ("schema_version", "revision", "max_health_age_seconds", "entries"))
        if _integer(data["schema_version"], 1, SCHEMA_VERSION) != SCHEMA_VERSION:
            raise ValueError("Unsupported pool schema version")
        revision = _integer(data["revision"], 1, 2**31 - 1)
        max_age = _integer(data["max_health_age_seconds"], 1, 300)
        if not isinstance(data["entries"], list) or len(data["entries"]) > MAX_ENTRIES:
            raise ValueError("Invalid pool entries")
        entries = []
        seen = set()
        for raw in data["entries"]:
            _exact_keys(raw, ENTRY_FIELDS)
            entry_id, adapter_id = raw["id"], raw["adapter_id"]
            if (not _identifier(entry_id) or entry_id in seen or not _identifier(adapter_id)
                    or not isinstance(registered_adapters.get(adapter_id), AdapterSpec)):
                raise ValueError("Duplicate/invalid entry or unknown adapter")
            adapter = registered_adapters[adapter_id]
            seen.add(entry_id)
            capabilities = _identifiers(raw["capability_ids"])
            if (not capabilities.issubset(registered_capabilities)
                    or not capabilities.issubset(adapter.capability_ids)):
                raise ValueError("Unknown or incompatible adapter capability")
            tenants = _identifiers(raw["tenant_ids"])
            permissions = _identifiers(raw["required_permissions"], allow_empty=True)
            classes = _identifiers(raw["data_classes"])
            transport = raw["transport"]
            if transport not in ("local", "network") or not classes.issubset(DATA_CLASSES):
                raise ValueError("Unknown transport or data class")
            paid = _bool(raw["paid"])
            if (transport != adapter.transport or paid != adapter.paid
                    or not adapter.required_permissions.issubset(permissions)
                    or not classes.issubset(adapter.data_classes)):
                raise ValueError("Manifest may not widen the trusted adapter policy")
            if transport == "network" and "local_private" in classes:
                raise ValueError("Local-private data may not be routed to network adapters")
            global_limit = _integer(raw["global_daily_limit"], 1, 10**9)
            tenant_limit = _integer(raw["tenant_daily_limit"], 1, global_limit)
            entries.append(PoolEntry(
                entry_id, adapter_id, capabilities, tenants, permissions, classes, transport,
                paid, _bool(raw["enabled"]), _integer(raw["priority"], 0, 10**6),
                global_limit, tenant_limit, _integer(raw["max_inflight"], 1, 10**6),
            ))
        return cls(revision, max_age, tuple(sorted(entries, key=lambda e: (e.priority, e.id))))


@dataclass(frozen=True)
class RouteRequest:
    request_id: str
    expected_revision: int
    capability_id: str
    tenant_id: str
    data_class: str
    permissions: frozenset
    allow_network: bool
    approved_network_entries: frozenset
    approved_paid_entries: frozenset
    pinned_entry_id: str | None = None
    attempt_state: str = "new"

    def __post_init__(self):
        try:
            if not isinstance(self.request_id, str) or str(UUID(self.request_id)) != self.request_id:
                raise ValueError()
        except ValueError as exc:
            raise ValueError("Invalid request ID") from exc
        _integer(self.expected_revision, 1, 2**31 - 1)
        if (not _identifier(self.capability_id) or not _identifier(self.tenant_id)
                or not isinstance(self.data_class, str) or self.data_class not in DATA_CLASSES
                or not isinstance(self.attempt_state, str) or self.attempt_state not in ATTEMPT_STATES
                or self.pinned_entry_id is not None and not _identifier(self.pinned_entry_id)):
            raise ValueError("Invalid trusted route request")
        _bool(self.allow_network)
        for values in (self.permissions, self.approved_network_entries, self.approved_paid_entries):
            if (not isinstance(values, frozenset) or len(values) > MAX_ENTRIES
                    or not all(_identifier(item) for item in values)):
                raise ValueError("Invalid trusted route scope")


@dataclass(frozen=True)
class EntryState:
    """Trusted health/usage snapshot for a single entry and requesting tenant."""
    health: str
    observed_at: int
    tenant_id: str
    global_used: int
    tenant_used: int
    inflight: int

    def __post_init__(self):
        if not isinstance(self.health, str) or self.health not in HEALTH_STATES or not _identifier(self.tenant_id):
            raise ValueError("Invalid runtime snapshot")
        _integer(self.observed_at, 0, 2**63 - 1)
        for value in (self.global_used, self.tenant_used, self.inflight):
            _integer(value, 0, 10**12)
        if self.tenant_used > self.global_used:
            raise ValueError("Inconsistent usage snapshot")


@dataclass(frozen=True)
class Selection:
    status: str
    revision: int
    entry_id: str | None = None
    tied_entry_ids: tuple = ()


def select(config, request, states, *, now):
    """Return a candidate only, not execution authority or reserved quota.

    Any prior attempt is blocked by this router: a new authorized operation,
    not automatic failover/replay, is needed. Runtime state and attempt state
    must be read from trusted durable control records, not from a client/model.
    """
    _integer(now, 0, 2**63 - 1)
    if request.attempt_state != "new":
        return Selection("prior_attempt", config.revision)
    if request.expected_revision != config.revision:
        return Selection("stale_config", config.revision)
    candidates = []
    for entry in config.entries:
        if request.pinned_entry_id is not None and request.pinned_entry_id != entry.id:
            continue
        if (not entry.enabled or request.capability_id not in entry.capability_ids
                or request.tenant_id not in entry.tenant_ids
                or request.data_class not in entry.data_classes
                or not entry.required_permissions.issubset(request.permissions)):
            continue
        if entry.transport == "network" and (
                not request.allow_network or entry.id not in request.approved_network_entries
                or request.data_class == "local_private"):
            continue
        if entry.paid and entry.id not in request.approved_paid_entries:
            continue
        state = states.get(entry.id)
        if (not isinstance(state, EntryState) or state.tenant_id != request.tenant_id
                or state.health != "ready" or not 0 <= now - state.observed_at <= config.max_health_age_seconds
                or state.global_used >= entry.global_daily_limit
                or state.tenant_used >= entry.tenant_daily_limit or state.inflight >= entry.max_inflight):
            continue
        candidates.append(entry)
    if not candidates:
        return Selection("unavailable", config.revision)
    # Config order is canonical; explicit priority is required, never guess ties.
    first_priority = min(entry.priority for entry in candidates)
    top = tuple(sorted(entry.id for entry in candidates if entry.priority == first_priority))
    if len(top) != 1:
        return Selection("ambiguous", config.revision, tied_entry_ids=top)
    return Selection("selected", config.revision, entry_id=top[0])
