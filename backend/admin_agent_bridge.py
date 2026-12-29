"""Cookie-authenticated admin UI to scoped deterministic Admin Agent controller.

The existing admin HTTP handler must authenticate the operator and verify CSRF
before invoking this adapter. The browser never receives the internal agent
bearer, and no public AI/gateway endpoint is installed by this module.
"""
from dataclasses import dataclass, field
import hashlib
import json
import secrets
import time

from admin_approval import Principal, TargetScope, MAX_REAUTH_AGE
from admin_agent_service import (
    AdminAgentController, AgentGrant, OperatorGrant, HumanContext, ConfigSnapshot, Rejected, _decode, _exact, _id, _uuid,
)
from config_patcher import FIELD_SCOPES, PREPARE_SCOPE, reference
from service_pool import PoolConfig

AGENT_SCOPES = frozenset(("sessions.read", "sessions.revoke", "config.preview",
                          PREPARE_SCOPE, *FIELD_SCOPES.values()))
ROUTES = frozenset(("capabilities", "inspect", "propose", "view", "review", "decision", "execute", "audit"))
ROLE_NAMES = frozenset(("owner", "admin", "support", "read_only"))
GRANT_SCOPES = AGENT_SCOPES | frozenset(("agent.audit",))


def _grant_ids(values, validate):
    if (not isinstance(values, list) or len(values) > 64
            or not all(validate(value) for value in values) or len(set(values)) != len(values)):
        raise ValueError("Invalid exact staging grants")
    return frozenset(values)


def parse_demo_grants(raw, *, tenant_id):
    """Load strict trusted server-side grant configuration bytes, not API input.

    File reading/permissions and secret provisioning belong to the admin
    launcher. No operator password, agent bearer, wildcard, provider secret or
    user content is accepted by this data-only schema.
    """
    try:
        data = _decode(raw)
        _exact(data, ("schema_version", "tenant_id", "operators"))
        if (type(data["schema_version"]) is not int or data["schema_version"] != 1
                or not _id(tenant_id) or data["tenant_id"] != tenant_id
                or not isinstance(data["operators"], list) or not 1 <= len(data["operators"]) <= 64):
            raise ValueError("Invalid staging grant config")
        grants = []
        seen = set()
        for item in data["operators"]:
            _exact(item, ("operator_id", "installation_ids", "config_ids", "entry_ids", "scopes"))
            operator_id = item["operator_id"]
            if not _id(operator_id) or operator_id in seen:
                raise ValueError("Invalid named operator")
            seen.add(operator_id)
            installs = _grant_ids(item["installation_ids"], _uuid)
            configs = _grant_ids(item["config_ids"], lambda value: value == "default-pool")
            entries = _grant_ids(item["entry_ids"], _id)
            scopes = _grant_ids(item["scopes"], lambda value: isinstance(value, str) and value in GRANT_SCOPES)
            targets = frozenset(TargetScope(tenant_id, "installation", value) for value in installs)
            targets |= frozenset(TargetScope(tenant_id, "pool-config", value) for value in configs)
            grants.append(OperatorGrant(Principal(operator_id, "operator", scopes,
                                                   frozenset((tenant_id,)), targets), entries))
        return tuple(grants)
    except Rejected:
        raise ValueError("Invalid staging grant config") from None


@dataclass(frozen=True)
class _VerifiedHuman:
    marker: object = field(repr=False)
    operator_id: str
    reauthenticated_at: int | None


class AdminAgentBridge:
    """Separate internal agent per explicitly granted named operator.

    Grants are trusted server-side setup, never supplied in request JSON. This
    is a one-tenant private beta with an explicitly deterministic demo planner,
    not a live AI provider or unrestricted admin role.
    """

    def __init__(self, store, *, tenant_id, operator_grants, config_snapshot=None, now=None):
        if (not isinstance(operator_grants, tuple) or not 1 <= len(operator_grants) <= 64
                or not all(isinstance(grant, OperatorGrant) for grant in operator_grants)):
            raise ValueError("Explicit named operator grants required")
        self._marker = object()
        self._now = now or (lambda: int(time.time()))
        self._tenant = tenant_id
        self._config_enabled = config_snapshot is not None
        self._config_snapshot = config_snapshot
        self._operators = {grant.principal.id: grant for grant in operator_grants}
        if len(self._operators) != len(operator_grants):
            raise ValueError("Ambiguous operator grants")
        self._credentials = {}
        agents = []
        for grant in operator_grants:
            op = grant.principal
            if op.tenant_ids != frozenset((tenant_id,)):
                raise ValueError("Demo agent grants must bind one configured staging tenant")
            scopes = op.scopes & AGENT_SCOPES
            targets = frozenset(target for target in op.targets if target.kind in ("installation", "pool-config"))
            if any(target.kind == "pool-config" and target.id != "default-pool" for target in targets):
                raise ValueError("Unknown configured demo pool")
            # Same named agent identity across restart; freshly generated process
            # credential never enters JSON, config file, logs or durable records.
            agent_id = "demo-agent-" + hashlib.sha256(op.id.encode("ascii")).hexdigest()[:24]
            agent = Principal(agent_id, "agent", scopes, op.tenant_ids, targets)
            raw = "pa1_" + secrets.token_urlsafe(32)
            agents.append(AgentGrant(agent, hashlib.sha256(raw.encode("ascii")).hexdigest(), op.id, grant.entry_ids))
            self._credentials[op.id] = "Bearer " + raw
        self._controller = AdminAgentController(store, tenant_id=tenant_id, agents=tuple(agents),
                                                operators=operator_grants, human_auth=self._human,
                                                config_snapshot=config_snapshot, now=self._now)

    def _human(self, verified):
        if not isinstance(verified, _VerifiedHuman) or verified.marker is not self._marker:
            return None
        return HumanContext(verified.operator_id, True, verified.reauthenticated_at)

    @staticmethod
    def _allows(principal, scope):
        # principal is an authenticated, current admin.security.Principal from
        # server memory, not a role or identity asserted by the browser body.
        return principal.allows(scope) is True

    def _action_allowed(self, principal, action):
        if action == "session.revoke":
            return self._allows(principal, "revoke")
        if action == "config.preview":
            return self._config_enabled and self._allows(principal, "config_preview")
        return False

    def _recent(self, reauthenticated_at):
        current = self._now()
        return (type(reauthenticated_at) is int and type(current) is int
                and 0 <= current - reauthenticated_at <= MAX_REAUTH_AGE)

    def _preview_capability(self, principal, grant, configs):
        # The minimal UI supports an explicit disable-only preview. Advertise
        # actual eligible entries, not an unverified provider or full manifest.
        if (not configs or not {"config.preview", PREPARE_SCOPE, "pool.disable"}.issubset(grant.principal.scopes)
                or not grant.entry_ids or not self._action_allowed(principal, "config.preview")):
            return None
        try:
            snapshot = self._config_snapshot()
            if not isinstance(snapshot, ConfigSnapshot):
                return None
            current = PoolConfig.parse(snapshot.manifest, registered_adapters=snapshot.registered_adapters,
                                       registered_capabilities=snapshot.registered_capabilities)
            entries = sorted(entry.id for entry in current.entries if entry.id in grant.entry_ids
                             and entry.enabled and entry.tenant_ids == frozenset((self._tenant,)))
            if not entries:
                return None
            base = reference(current)
            return {"entry_ids":entries,"base_revision":base.revision,"base_sha256":base.sha256,
                    "rollback_reference":{"revision":base.revision,"sha256":base.sha256},"fields":["enabled"]}
        except Exception:
            # A bad, absent or unavailable snapshot never fakes capability or
            # reveals parser exceptions, paths, credentials or other entries.
            return None

    def _capabilities(self, principal, grant):
        scopes = grant.principal.scopes
        targets = grant.principal.targets
        sessions = sorted(target.id for target in targets if target.kind == "installation")
        configs = sorted(target.id for target in targets if target.kind == "pool-config")
        tools = []
        if sessions and "sessions.read" in scopes and self._allows(principal, "installations"):
            tools.append("session.inspect")
        if sessions and "sessions.revoke" in scopes and self._allows(principal, "revoke"):
            tools.append("session.revoke")
        preview = self._preview_capability(principal, grant, configs)
        if preview is not None:
            tools.append("config.preview")
        result = {"planner": "deterministic-demo", "live_llm": False, "tenant_id": self._tenant,
                  "tools": tools,
                  "allowed_installation_ids": sessions if any(tool.startswith("session.") for tool in tools) else [],
                  "allowed_config_ids": configs if preview is not None else [],
                  "audit_available": "agent.audit" in scopes and self._allows(principal, "audit")}
        if preview is not None:
            result["config_preview"] = preview
        return result

    def handle(self, route, body, *, principal, csrf_verified, reauthenticated_at=None):
        """Called by the authenticated POST adapter only; status + JSON result.

        HTTP must verify live operator session, same origin, CSRF, body framing
        and limits before calling. It passes an actual authenticated principal
        and explicit server-side step-up time; never parse them from JSON.
        """
        try:
            if (principal is None or csrf_verified is not True
                    or principal.role not in ROLE_NAMES
                    or not isinstance(principal.operator_id, str)):
                return 401, {"error":"unauthorized"}
            grant = self._operators.get(principal.operator_id)
            if grant is None:
                return 403, {"error":"forbidden"}
            if route not in ROUTES:
                return 404, {"error":"not_found"}
            payload = _decode(body)
            if route == "capabilities":
                _exact(payload, ())
                return 200, self._capabilities(principal, grant)
            auth = self._credentials[principal.operator_id]
            human = _VerifiedHuman(self._marker, principal.operator_id, reauthenticated_at)
            if route == "inspect":
                if not self._allows(principal, "installations"):
                    return 403, {"error":"forbidden"}
                return self._controller.handle(route, body, agent_authorization=auth)
            if route == "audit":
                if not self._allows(principal, "audit"):
                    return 403, {"error":"forbidden"}
                return self._controller.handle(route, body, human_transport_context=human)
            if route == "propose":
                if not self._action_allowed(principal, payload.get("action")):
                    return 403, {"error":"forbidden"}
                return self._controller.handle(route, body, agent_authorization=auth)
            # Authorize by trusted stored action, not a body-supplied tool name.
            if route in ("view", "review"):
                _exact(payload, ("proposal_id",))
            elif route == "decision":
                _exact(payload, ("proposal_id", "decision", "payload_sha256"))
            else:
                _exact(payload, ("proposal_id", "payload_sha256"))
            lookup = json.dumps({"proposal_id":payload["proposal_id"]}).encode("utf-8")
            status, proposal = self._controller.handle("view", lookup, agent_authorization=auth)
            if status != 200:
                return status, proposal
            if not self._action_allowed(principal, proposal.get("action")):
                return 403, {"error":"forbidden"}
            if route == "view":
                return status, proposal
            if route == "review":
                return self._controller.handle(route, body, human_transport_context=human)
            if route == "decision":
                if payload["decision"] == "approve" and not self._recent(reauthenticated_at):
                    return 403, {"error":"reauth_required"}
                return self._controller.handle(route, body, human_transport_context=human)
            if not self._recent(reauthenticated_at):
                return 403, {"error":"reauth_required"}
            return self._controller.handle(route, body, agent_authorization=auth)
        except Rejected as error:
            return error.status, {"error":error.code}
        except (TypeError, AttributeError, ValueError, KeyError, RecursionError):
            return 400, {"error":"invalid_request"}
        except Exception:
            return 503, {"error":"unavailable"}
