"""Private-staging Admin Agent controller; no HTTP listener, model or deploy access.

Only an authenticated adapter may call handle(). Human authentication/CSRF and
recent reauth come from a trusted admin adapter, never from the JSON body.
Session revoke, proposal consumption and audit commit in one SessionStore DB
transaction. This is a single-tenant staging boundary, not production IAM.
"""
from dataclasses import asdict, dataclass, field
import hashlib
import hmac
import json
import re
import sqlite3
import time
from uuid import UUID

from admin_approval import (
    ApprovalEnvelope, Operation, Principal, Proposal, TargetScope,
    consume_decision, make_proposal, record_decision,
)
from config_patcher import prepare_patch
from session_store import SessionStore, install_id
from session_admin import (bind_staging_tenant, require_staging_tenant, session_expiry_tx,
                           revocation_state_tx, revoke_current_tx)

MAX_BODY = 8192
MAX_PENDING = 32
MAX_DAILY = 128
AGENT_BEARER = re.compile(r"Bearer pa1_[A-Za-z0-9_-]{43}")
HEX = re.compile(r"[a-f0-9]{64}")
STABLE = re.compile(r"[a-z0-9][a-z0-9._-]{0,63}")
PROPOSE_TOOLS = frozenset(("session.revoke", "config.preview"))
AGENT_ROUTES = frozenset(("inspect", "propose", "view", "execute"))
HUMAN_ROUTES = frozenset(("review", "decision", "audit"))


class Rejected(Exception):
    def __init__(self, status=400, code="invalid_request"):
        self.status, self.code = status, code
        super().__init__(code)


def _exact(value, names):
    if type(value) is not dict or set(value) != set(names):
        raise Rejected()
    return value


def _id(value):
    return isinstance(value, str) and STABLE.fullmatch(value) is not None


def _uuid(value):
    try:
        return isinstance(value, str) and str(UUID(value)) == value and UUID(value).version == 4
    except (ValueError, AttributeError):
        return False


def _json(value):
    return json.dumps(value, ensure_ascii=True, sort_keys=True, separators=(",", ":"), allow_nan=False)


def _digest(value):
    return hashlib.sha256(_json(value).encode("ascii")).hexdigest()


def _pairs(values):
    answer = {}
    for key, value in values:
        if key in answer:
            raise Rejected()
        answer[key] = value
    return answer


def _bad_constant(_value):
    raise Rejected()


def _decode(body):
    if type(body) is not bytes or not 1 <= len(body) <= MAX_BODY:
        raise Rejected(413, "invalid_size")
    try:
        value = json.loads(body.decode("utf-8"), object_pairs_hook=_pairs, parse_constant=_bad_constant)
    except (UnicodeError, ValueError, RecursionError):
        raise Rejected() from None
    if type(value) is not dict:
        raise Rejected()
    return value


@dataclass(frozen=True)
class AgentGrant:
    principal: Principal
    bearer_sha256: str = field(repr=False)
    approver_id: str
    entry_ids: frozenset = frozenset()

    def __post_init__(self):
        if (not isinstance(self.principal, Principal) or self.principal.kind != "agent"
                or not isinstance(self.bearer_sha256, str) or HEX.fullmatch(self.bearer_sha256) is None
                or not _id(self.approver_id) or not isinstance(self.entry_ids, frozenset)
                or not all(_id(value) for value in self.entry_ids)):
            raise ValueError("Invalid provisioned agent grant")


@dataclass(frozen=True)
class OperatorGrant:
    principal: Principal
    entry_ids: frozenset = frozenset()

    def __post_init__(self):
        if (not isinstance(self.principal, Principal) or self.principal.kind != "operator"
                or not isinstance(self.entry_ids, frozenset) or not all(_id(value) for value in self.entry_ids)):
            raise ValueError("Invalid provisioned operator grant")


@dataclass(frozen=True)
class HumanContext:
    """Produced ONLY by the trusted human-auth adapter after cookie auth + CSRF.

    The adapter, not the supplied JSON or agent, decides whether a human's
    explicit reauthentication is recent. No standalone human bearer shortcut.
    """
    operator_id: str
    csrf_verified: bool
    reauthenticated_at: int | None = None


@dataclass(frozen=True)
class ConfigSnapshot:
    manifest: dict
    registered_adapters: dict
    registered_capabilities: frozenset


class AdminAgentController:
    """A bounded, deterministic structured planner/controller. No free text tools."""

    def __init__(self, store, *, tenant_id, agents, operators, human_auth,
                 config_snapshot=None, config_id="default-pool", now=None):
        if not isinstance(store, SessionStore) or not _id(tenant_id) or not _id(config_id):
            raise ValueError("Private staging store and exact tenant required")
        if (not isinstance(agents, tuple) or not 1 <= len(agents) <= 64
                or not all(isinstance(item, AgentGrant) for item in agents)
                or not isinstance(operators, tuple) or not 1 <= len(operators) <= 64
                or not all(isinstance(item, OperatorGrant) for item in operators)
                or not callable(human_auth) or config_snapshot is not None and not callable(config_snapshot)):
            raise ValueError("Invalid trusted agent registry")
        self.store, self.tenant_id, self.config_id = store, tenant_id, config_id
        self.agents = {item.principal.id: item for item in agents}
        self.operators = {item.principal.id: item for item in operators}
        if (len(self.agents) != len(agents) or len(self.operators) != len(operators)
                or set(self.agents) & set(self.operators)
                or len({item.bearer_sha256 for item in agents}) != len(agents)
                or any(item.approver_id not in self.operators for item in agents)):
            raise ValueError("Ambiguous or unpaired identities")
        self.human_auth, self.config_snapshot = human_auth, config_snapshot
        self.now = now or (lambda: int(time.time()))
        with self.store._write() as db:
            bind_staging_tenant(db, tenant_id)
            db.execute(
                "CREATE TABLE IF NOT EXISTS agent_proposals ("
                "proposal_id TEXT PRIMARY KEY, nonce TEXT UNIQUE NOT NULL, agent_id TEXT NOT NULL,"
                "operator_id TEXT NOT NULL, action TEXT NOT NULL, tenant_id TEXT NOT NULL,"
                "kind TEXT NOT NULL, target_id TEXT NOT NULL, revision INTEGER NOT NULL,"
                "payload_sha256 TEXT NOT NULL, arguments TEXT NOT NULL, review TEXT NOT NULL,"
                "created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL,"
                "state TEXT NOT NULL CHECK(state IN ('pending','approved','denied','executed','stale')),"
                "decided_at INTEGER, reauthenticated_at INTEGER)"
            )
            db.execute(
                "CREATE TABLE IF NOT EXISTS agent_audit ("
                "seq INTEGER PRIMARY KEY, proposal_id TEXT NOT NULL, event TEXT NOT NULL,"
                "actor_id TEXT NOT NULL, operator_id TEXT NOT NULL, agent_id TEXT NOT NULL,"
                "action TEXT NOT NULL, tenant_id TEXT NOT NULL, target_id TEXT NOT NULL,"
                "revision INTEGER NOT NULL, payload_sha256 TEXT NOT NULL, at INTEGER NOT NULL)"
            )
            for event in ("UPDATE", "DELETE"):
                db.execute(
                    "CREATE TRIGGER IF NOT EXISTS agent_audit_no_" + event.lower() +
                    " BEFORE " + event + " ON agent_audit BEGIN "
                    "SELECT RAISE(ABORT, 'audit append only'); END"
                )

    def _agent(self, auth):
        if not isinstance(auth, str) or AGENT_BEARER.fullmatch(auth) is None:
            raise Rejected(401, "unauthorized")
        digest = hashlib.sha256(auth[7:].encode("ascii")).hexdigest()
        found = None
        for grant in self.agents.values():
            if hmac.compare_digest(grant.bearer_sha256, digest):
                found = grant
        if found is None:
            raise Rejected(401, "unauthorized")
        return found

    def _human(self, transport_context):
        try:
            context = self.human_auth(transport_context)
        except Exception:
            raise Rejected(401, "unauthorized") from None
        if (not isinstance(context, HumanContext) or not _id(context.operator_id)
                or context.csrf_verified is not True
                or context.operator_id not in self.operators
                or context.reauthenticated_at is not None and type(context.reauthenticated_at) is not int):
            raise Rejected(401, "unauthorized")
        return self.operators[context.operator_id], context

    def _clock(self, previous=None):
        try:
            now = self.now()
        except Exception:
            raise Rejected(503, "unavailable") from None
        if (type(now) is not int or not 0 <= now <= 2**63-301
                or previous is not None and now < previous):
            raise Rejected(503, "unavailable")
        return now

    def handle(self, route, body, *, agent_authorization=None, human_transport_context=None):
        """Transport-neutral POST controller. No public gateway routes are installed.

        The future HTTP adapter must validate method, HTTPS/local auth, single
        Authorization header, body framing/size/deadline and no-store headers.
        Human transport context is server-verified cookie/CSRF data, not JSON.
        """
        try:
            if route not in AGENT_ROUTES | HUMAN_ROUTES:
                raise Rejected(404, "not_found")
            if route in AGENT_ROUTES:
                if human_transport_context is not None:
                    raise Rejected(401, "unauthorized")
                actor = self._agent(agent_authorization)
                context = None
            else:
                if agent_authorization is not None:
                    raise Rejected(401, "unauthorized")
                actor, context = self._human(human_transport_context)
            value = _decode(body)
            with self.store._write() as db:
                require_staging_tenant(db, self.tenant_id)
                db.row_factory = sqlite3.Row
                # BEGIN IMMEDIATE may block behind a real writer. Request-arrival
                # time is not authority to approve/execute after a deadline.
                now = self._clock()
                if route == "inspect":
                    result = self._inspect(db, actor, value, now)
                elif route == "propose":
                    result = self._propose(db, actor, value, now)
                elif route in ("view", "review"):
                    _exact(value, ("proposal_id",))
                    row = self._row(db, value["proposal_id"], actor)
                    operator, agent = self._current_pair(row)
                    proposal, current, _ = self._recheck(db, row, operator, agent, now)
                    now = self._clock(now)
                    result = self._public(row, include_review=(row["state"] in ("pending", "approved")
                                                               and now < proposal.expires_at
                                                               and current == proposal.operation))
                elif route == "decision":
                    result = self._decision(db, actor, context, value, now)
                elif route == "execute":
                    result = self._execute(db, actor, value, now)
                else:
                    result = self._audit_list(db, actor, value)
            return 200, result
        except Rejected as exc:
            return exc.status, {"error": exc.code}
        except PermissionError:
            return 403, {"error": "forbidden"}
        except (ValueError, TypeError, KeyError, RecursionError):
            return 400, {"error": "invalid_request"}
        except Exception:
            # No SQL, auth, prompts, path, token or exception text in responses.
            return 503, {"error": "unavailable"}

    def _target(self, action, tenant, target_id):
        if tenant != self.tenant_id:
            raise Rejected(403, "forbidden")
        if action == "session.revoke" or action == "session.inspect":
            if not _uuid(target_id):
                raise Rejected()
            target_id = install_id(target_id)
            return TargetScope(tenant, "installation", target_id)
        if action == "config.preview" and target_id == self.config_id:
            return TargetScope(tenant, "pool-config", target_id)
        raise Rejected()

    @staticmethod
    def _require(principal, target, scope):
        if (scope not in principal.scopes or target.tenant_id not in principal.tenant_ids
                or target not in principal.targets):
            raise Rejected(403, "forbidden")

    def _inspect(self, db, actor, value, now):
        _exact(value, ("tenant_id", "installation_id"))
        target = self._target("session.inspect", value["tenant_id"], value["installation_id"])
        self._require(actor.principal, target, "sessions.read")
        expires = session_expiry_tx(db, target.tenant_id, target.id)
        if expires is None:
            raise Rejected(404, "not_found")
        # Read-only session state; append only redacted access metadata.
        db.execute("INSERT INTO agent_audit (proposal_id,event,actor_id,operator_id,agent_id,action,"
                   "tenant_id,target_id,revision,payload_sha256,at) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                   ("", "inspected", actor.principal.id, actor.approver_id, actor.principal.id,
                    "session.inspect", target.tenant_id, target.id, 0,
                    _digest({"action":"session.inspect","tenant_id":target.tenant_id,"target_id":target.id}), now))
        return {"installation_id": target.id, "active": expires > now, "expires_at": expires}

    def _operation(self, db, action, target, args, operator, agent, now):
        if action not in PROPOSE_TOOLS:
            raise Rejected()
        scope = "sessions.revoke" if action == "session.revoke" else "config.preview"
        self._require(operator.principal, target, scope)
        self._require(agent.principal, target, scope)
        if action == "session.revoke":
            _exact(args, ())
            state = revocation_state_tx(db, target.tenant_id, target.id)
            if state is None:
                raise Rejected(404, "not_found")
            # Same exact domain-separated state binding; the session data layer
            # owns token-digest access, no raw or intermediate digest returned.
            revision = state.revision
            binding = {"state_sha256": state.state_sha256}
            review = {"installation_id": target.id, "expires_at": state.expires_at,
                      "effect": "revoke_current_installation_token"}
        else:
            if self.config_snapshot is None:
                raise Rejected(503, "unavailable")
            config = self.config_snapshot()
            if not isinstance(config, ConfigSnapshot):
                raise Rejected(503, "unavailable")
            patch = prepare_patch(config.manifest, args, actor_id=agent.principal.id,
                                  granted_scopes=operator.principal.scopes & agent.principal.scopes,
                                  authorized_entry_ids=operator.entry_ids & agent.entry_ids,
                                  authorized_tenant_ids=frozenset((self.tenant_id,)),
                                  prepared_at_utc=now, registered_adapters=config.registered_adapters,
                                  registered_capabilities=config.registered_capabilities)
            revision = patch.audit.base.revision
            binding = {"base": asdict(patch.audit.base), "candidate": asdict(patch.audit.candidate)}
            review = {**binding, "rollback_reference": asdict(patch.audit.rollback_reference),
                      "changes": [asdict(change) for change in patch.audit.changes],
                      "effect": "preview_only_no_apply"}
        digest = _digest({"action": action, "tenant_id": target.tenant_id, "target_id": target.id,
                          "arguments": args, "binding": binding})
        return Operation(action, target, revision, digest), review

    def _propose(self, db, agent, value, now):
        _exact(value, ("action", "tenant_id", "target_id", "arguments"))
        action = value["action"]
        if not isinstance(action, str) or action not in PROPOSE_TOOLS:
            raise Rejected()
        target = self._target(action, value["tenant_id"], value["target_id"])
        operator = self.operators[agent.approver_id]
        operation, review = self._operation(db, action, target, value["arguments"], operator, agent, now)
        now = self._clock(now)
        count = db.execute("SELECT COUNT(*) FROM agent_proposals WHERE agent_id=? AND state IN "
                           "('pending','approved') AND expires_at>?", (agent.principal.id, now)).fetchone()[0]
        daily = db.execute("SELECT COUNT(*) FROM agent_proposals WHERE agent_id=? AND created_at>=?",
                           (agent.principal.id, now - now % 86400)).fetchone()[0]
        if count >= MAX_PENDING or daily >= MAX_DAILY:
            raise Rejected(429, "limit_reached")
        proposal = make_proposal(operation, operator.principal, agent.principal, now=now)
        db.execute("INSERT INTO agent_proposals VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,'pending',NULL,NULL)",
                   (proposal.proposal_id, proposal.nonce, proposal.agent_id, proposal.operator_id,
                    action, target.tenant_id, target.kind, target.id, operation.expected_revision,
                    operation.payload_sha256, _json(value["arguments"]), _json(review),
                    proposal.created_at, proposal.expires_at))
        row = self._row(db, proposal.proposal_id, agent)
        self._audit(db, row, "proposed", agent.principal.id, now)
        return self._public(row)

    def _row(self, db, proposal_id, actor):
        if not _uuid(proposal_id):
            raise Rejected()
        row = db.execute("SELECT * FROM agent_proposals WHERE proposal_id=? AND tenant_id=?",
                         (proposal_id, self.tenant_id)).fetchone()
        identity = "agent_id" if actor.principal.kind == "agent" else "operator_id"
        if row is None or row[identity] != actor.principal.id:
            raise Rejected(404, "not_found")
        return row

    def _current_pair(self, row):
        agent = self.agents.get(row["agent_id"])
        operator = self.operators.get(row["operator_id"])
        if agent is None or operator is None or agent.approver_id != operator.principal.id:
            raise Rejected(403, "forbidden")
        target = TargetScope(row["tenant_id"], row["kind"], row["target_id"])
        scope = "sessions.revoke" if row["action"] == "session.revoke" else "config.preview"
        self._require(agent.principal, target, scope)
        self._require(operator.principal, target, scope)
        return operator, agent

    @staticmethod
    def _proposal(row):
        target = TargetScope(row["tenant_id"], row["kind"], row["target_id"])
        op = Operation(row["action"], target, row["revision"], row["payload_sha256"])
        return Proposal(row["proposal_id"], row["nonce"], row["operator_id"], row["agent_id"],
                        op, row["created_at"], row["expires_at"])

    @staticmethod
    def _public(row, include_review=True):
        result = {"proposal_id": row["proposal_id"], "state": row["state"], "action": row["action"],
                  "tenant_id": row["tenant_id"], "target_id": row["target_id"],
                  "expected_revision": row["revision"], "payload_sha256": row["payload_sha256"],
                  "created_at": row["created_at"], "expires_at": row["expires_at"]}
        if include_review:
            result["review"] = json.loads(row["review"])
        return result

    @staticmethod
    def _audit(db, row, event, actor_id, now):
        db.execute("INSERT INTO agent_audit (proposal_id,event,actor_id,operator_id,agent_id,action,"
                   "tenant_id,target_id,revision,payload_sha256,at) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                   (row["proposal_id"], event, actor_id, row["operator_id"], row["agent_id"], row["action"],
                    row["tenant_id"], row["target_id"], row["revision"], row["payload_sha256"], now))

    def _audit_list(self, db, operator, value):
        _exact(value, ("tenant_id",))
        if value["tenant_id"] != self.tenant_id or "agent.audit" not in operator.principal.scopes:
            raise Rejected(403, "forbidden")
        if self.tenant_id not in operator.principal.tenant_ids:
            raise Rejected(403, "forbidden")
        # Apply the current exact target grants BEFORE pagination. Otherwise 100
        # newer now-out-of-scope records can hide all retained authorized history.
        filters = []
        params = [operator.principal.id, self.tenant_id]
        for kind, actions in (("installation", ("session.revoke", "session.inspect")),
                              ("pool-config", ("config.preview",))):
            ids = sorted(target.id for target in operator.principal.targets
                         if target.tenant_id == self.tenant_id and target.kind == kind)
            if ids:
                # Only fixed SQL and placeholder counts are assembled here.
                # All action names and exact target identities are bound values.
                filters.append("(action IN (" + ",".join("?" for _ in actions) + ")"
                               " AND target_id IN (" + ",".join("?" for _ in ids) + "))")
                params.extend(actions)
                params.extend(ids)
        if not filters:
            return {"events": []}
        rows = db.execute("SELECT proposal_id,event,actor_id,agent_id,action,tenant_id,target_id,"
                          "revision,payload_sha256,at FROM agent_audit WHERE operator_id=? AND tenant_id=? "
                          "AND (" + " OR ".join(filters) + ") ORDER BY seq DESC LIMIT 100", params).fetchall()
        return {"events": [dict(row) for row in rows]}

    @staticmethod
    def _match(row, digest, state):
        if (not isinstance(digest, str) or HEX.fullmatch(digest) is None
                or not hmac.compare_digest(digest, row["payload_sha256"]) or row["state"] != state):
            raise Rejected(409, "proposal_conflict")

    def _recheck(self, db, row, operator, agent, now):
        proposal = self._proposal(row)
        if not proposal.created_at <= now < proposal.expires_at:
            return proposal, None, None
        try:
            op, review = self._operation(db, row["action"], proposal.operation.target,
                                         json.loads(row["arguments"]), operator, agent, now)
        except (Rejected, PermissionError, ValueError):
            return proposal, None, None
        return proposal, op, review

    def _stale(self, db, row, actor, now):
        db.execute("UPDATE agent_proposals SET state='stale' WHERE proposal_id=?", (row["proposal_id"],))
        self._audit(db, row, "stale", actor.principal.id, now)
        # Committed terminal state; never execute or reopen a stale decision.
        return {"proposal_id": row["proposal_id"], "state": "stale"}

    def _decision(self, db, operator, context, value, now):
        _exact(value, ("proposal_id", "decision", "payload_sha256"))
        if value["decision"] not in ("approve", "deny"):
            raise Rejected()
        row = self._row(db, value["proposal_id"], operator)
        self._match(row, value["payload_sha256"], "pending")
        current_operator, agent = self._current_pair(row)
        proposal, current, _ = self._recheck(db, row, current_operator, agent, now)
        now = self._clock(now)
        if current != proposal.operation or now >= proposal.expires_at:
            return self._stale(db, row, operator, now)
        envelope = record_decision(proposal, value["decision"], operator.principal, agent.principal,
                                   current_operation=current, now=now,
                                   reauthenticated_at=context.reauthenticated_at)
        state = "approved" if envelope.decision == "approve" else "denied"
        db.execute("UPDATE agent_proposals SET state=?,decided_at=?,reauthenticated_at=? WHERE proposal_id=?",
                   (state, now, envelope.reauthenticated_at, row["proposal_id"]))
        self._audit(db, row, state, operator.principal.id, now)
        return {"proposal_id": row["proposal_id"], "state": state}

    def _execute(self, db, agent, value, now):
        _exact(value, ("proposal_id", "payload_sha256"))
        row = self._row(db, value["proposal_id"], agent)
        self._match(row, value["payload_sha256"], "approved")
        operator, current_agent = self._current_pair(row)
        proposal, current, review = self._recheck(db, row, operator, current_agent, now)
        # Recomputing the exact operation may itself take time. Check the
        # proposal and human reauth against the fresh clock before execution.
        now = self._clock(now)
        if current != proposal.operation or now >= proposal.expires_at:
            return self._stale(db, row, agent, now)
        envelope = ApprovalEnvelope(proposal, operator.principal.id, "approve",
                                    row["decided_at"], row["reauthenticated_at"])
        try:
            decision = consume_decision(proposal, envelope, operator.principal, agent.principal,
                                        current_operation=current, now=now, consumed_nonces=frozenset())
        except (ValueError, PermissionError):
            return self._stale(db, row, agent, now)
        if not decision.approved:
            raise Rejected(409, "proposal_conflict")
        if row["action"] == "session.revoke":
            # SAME BEGIN IMMEDIATE locks session rotation/issuance until this
            # exact state check, revoke, consumption and audit commit together.
            changed = revoke_current_tx(db, row["tenant_id"], row["target_id"])
            if not changed:
                raise Rejected(409, "proposal_conflict")
        elif row["action"] != "config.preview":
            raise Rejected(403, "forbidden")
        db.execute("UPDATE agent_proposals SET state='executed' WHERE proposal_id=?", (row["proposal_id"],))
        self._audit(db, row, "executed", agent.principal.id, now)
        return {"proposal_id": row["proposal_id"], "state": "executed", "result": review}
