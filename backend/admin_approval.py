"""Pure Admin Agent approval-binding foundation; never executes an operation.

Trusted principals, proposals, human decisions, current operation and one-use
state must be supplied by authenticated backend control records. These frozen
models are not signed authorization tokens or durable replay prevention.
"""
from dataclasses import dataclass, field
import re
import secrets
from types import MappingProxyType
from uuid import UUID, uuid4


STABLE_ID = re.compile(r"[a-z0-9][a-z0-9._-]{0,63}")
DIGEST = re.compile(r"[0-9a-f]{64}")
NONCE = re.compile(r"[A-Za-z0-9_-]{43}")
MAX_APPROVAL_AGE = 300
MAX_REAUTH_AGE = 300


@dataclass(frozen=True)
class ActionPolicy:
    target_kind: str
    required_scope: str


# Explicit typed operations only. A release approval requests the separate
# protected release workflow; it can never authorize shell or direct deployment.
ACTION_POLICY = MappingProxyType({
    "session.revoke": ActionPolicy("installation", "sessions.revoke"),
    "session.rotate": ActionPolicy("installation", "sessions.rotate"),
    "invitation.issue": ActionPolicy("tenant", "invitations.issue"),
    "quota.change": ActionPolicy("tenant", "quotas.change"),
    "config.preview": ActionPolicy("pool-config", "config.preview"),
    "config.patch.publish": ActionPolicy("pool-config", "config.publish"),
    "release.request": ActionPolicy("release", "releases.request"),
    "release.rollback": ActionPolicy("release", "releases.rollback"),
    "tenant.data.delete": ActionPolicy("tenant", "tenant.data.delete"),
})
TARGET_KINDS = frozenset(policy.target_kind for policy in ACTION_POLICY.values())


def _stable(value):
    return isinstance(value, str) and STABLE_ID.fullmatch(value) is not None


def _nonce(value):
    return isinstance(value, str) and NONCE.fullmatch(value) is not None


def _timestamp(value):
    if type(value) is not int or not 0 <= value <= 2**63 - 1:
        raise ValueError("Invalid trusted timestamp")
    return value


def _uuid4(value):
    try:
        return isinstance(value, str) and str(UUID(value)) == value and UUID(value).version == 4
    except ValueError:
        return False


@dataclass(frozen=True)
class TargetScope:
    tenant_id: str
    kind: str
    id: str

    def __post_init__(self):
        if (not _stable(self.tenant_id) or not _stable(self.id)
                or not isinstance(self.kind, str) or self.kind not in TARGET_KINDS
                or self.kind == "tenant" and self.id != self.tenant_id):
            raise ValueError("Invalid exact approval target")


@dataclass(frozen=True)
class Principal:
    """Trusted operator or service principal. Empty defaults authorize no writes."""
    id: str
    kind: str
    scopes: frozenset = field(default_factory=frozenset)
    tenant_ids: frozenset = field(default_factory=frozenset)
    targets: frozenset = field(default_factory=frozenset)

    def __post_init__(self):
        if not _stable(self.id) or self.kind not in ("operator", "agent"):
            raise ValueError("Invalid principal")
        for values in (self.scopes, self.tenant_ids):
            if not isinstance(values, frozenset) or not all(_stable(value) for value in values):
                raise ValueError("Invalid explicit principal scope")
        if not isinstance(self.targets, frozenset) or not all(
                isinstance(target, TargetScope) and target.tenant_id in self.tenant_ids
                for target in self.targets):
            raise ValueError("Invalid exact target scope")


@dataclass(frozen=True)
class Operation:
    """Digest comes from a separately validated canonical backend payload."""
    action: str
    target: TargetScope
    expected_revision: int
    payload_sha256: str

    def __post_init__(self):
        policy = ACTION_POLICY.get(self.action) if isinstance(self.action, str) else None
        if (policy is None or not isinstance(self.target, TargetScope)
                or self.target.kind != policy.target_kind
                or type(self.expected_revision) is not int or not 1 <= self.expected_revision <= 2**31 - 1
                or not isinstance(self.payload_sha256, str) or DIGEST.fullmatch(self.payload_sha256) is None):
            raise ValueError("Invalid typed approval operation")


@dataclass(frozen=True)
class Proposal:
    proposal_id: str
    nonce: str
    operator_id: str
    agent_id: str
    operation: Operation
    created_at: int
    expires_at: int

    def __post_init__(self):
        if (not _uuid4(self.proposal_id) or not _nonce(self.nonce)
                or not _stable(self.operator_id) or not _stable(self.agent_id)
                or self.operator_id == self.agent_id or not isinstance(self.operation, Operation)):
            raise ValueError("Invalid approval proposal binding")
        _timestamp(self.created_at)
        _timestamp(self.expires_at)
        if not 1 <= self.expires_at - self.created_at <= MAX_APPROVAL_AGE:
            raise ValueError("Invalid proposal lifetime")


@dataclass(frozen=True)
class ApprovalEnvelope:
    """Only an authenticated human decision record may populate this envelope."""
    proposal: Proposal
    decided_by: str
    decision: str
    decided_at: int
    reauthenticated_at: int | None

    def __post_init__(self):
        if (not isinstance(self.proposal, Proposal) or not _stable(self.decided_by)
                or self.decision not in ("approve", "deny")):
            raise ValueError("Explicit approve or deny required")
        _timestamp(self.decided_at)
        if self.reauthenticated_at is not None:
            _timestamp(self.reauthenticated_at)


@dataclass(frozen=True)
class Consumption:
    decision: str  # approved or denied; never an execution result
    proposal_id: str
    operation: Operation
    consumed_nonces: frozenset

    @property
    def approved(self):
        return self.decision == "approved"


def _authorize(operation, operator, agent):
    if (not isinstance(operator, Principal) or not isinstance(agent, Principal)
            or operator.kind != "operator" or agent.kind != "agent" or operator.id == agent.id):
        raise PermissionError("Separate operator and agent identities required")
    policy = ACTION_POLICY[operation.action]
    for principal in (operator, agent):
        if (policy.required_scope not in principal.scopes
                or operation.target.tenant_id not in principal.tenant_ids
                or operation.target not in principal.targets):
            raise PermissionError("Insufficient exact operation scope")


def make_proposal(operation, operator, agent, *, now, ttl_seconds=120):
    _timestamp(now)
    if (not isinstance(operation, Operation) or type(ttl_seconds) is not int
            or not 1 <= ttl_seconds <= MAX_APPROVAL_AGE):
        raise ValueError("Invalid proposal operation or lifetime")
    _authorize(operation, operator, agent)
    return Proposal(str(uuid4()), secrets.token_urlsafe(32), operator.id, agent.id,
                    operation, now, now + ttl_seconds)


def _verify_proposal(proposal, operator, agent, current_operation, now):
    _timestamp(now)
    if not isinstance(proposal, Proposal) or not isinstance(current_operation, Operation):
        raise ValueError("Expected trusted proposal and current operation")
    if not proposal.created_at <= now < proposal.expires_at:
        raise ValueError("Approval proposal expired or not yet valid")
    if current_operation != proposal.operation:
        raise ValueError("Approval operation, revision or payload changed")
    _authorize(current_operation, operator, agent)
    if operator.id != proposal.operator_id or agent.id != proposal.agent_id:
        raise PermissionError("Approval principal changed")


def _fresh_reauth(reauthenticated_at, decided_at, now):
    if (reauthenticated_at is None or reauthenticated_at > decided_at
            or now - reauthenticated_at > MAX_REAUTH_AGE):
        raise PermissionError("Recent operator re-authentication required")


def record_decision(proposal, decision, operator, agent, *, current_operation, now,
                    reauthenticated_at=None):
    """Build an envelope after a trusted human action; no execution or mutation."""
    _verify_proposal(proposal, operator, agent, current_operation, now)
    envelope = ApprovalEnvelope(proposal, operator.id, decision, now, reauthenticated_at)
    if decision == "approve":
        _fresh_reauth(reauthenticated_at, now, now)
    return envelope


def consume_decision(proposal, envelope, operator, agent, *, current_operation, now,
                     consumed_nonces):
    """Pure sequential replay check and next immutable nonce-state value.

    This cannot prevent concurrent replay against the same old snapshot. Future
    durable control plane MUST atomically verify/consume once with the operation
    authorization and reconcile uncertain execution. Never use this as a live
    execution grant or accept unauthenticated envelope data from a client/model.
    """
    _verify_proposal(proposal, operator, agent, current_operation, now)
    if not isinstance(consumed_nonces, frozenset) or not all(_nonce(value) for value in consumed_nonces):
        raise ValueError("Invalid trusted nonce state")
    if proposal.nonce in consumed_nonces:
        raise ValueError("Approval nonce already consumed")
    if (not isinstance(envelope, ApprovalEnvelope) or envelope.proposal != proposal
            or envelope.decided_by != operator.id
            or not proposal.created_at <= envelope.decided_at <= now
            or envelope.decided_at >= proposal.expires_at):
        raise ValueError("Approval envelope does not bind the exact proposal")
    if envelope.decision == "approve":
        _fresh_reauth(envelope.reauthenticated_at, envelope.decided_at, now)
        result = "approved"
    elif envelope.decision == "deny":
        result = "denied"
    else:
        raise ValueError("Explicit approve or deny required")
    return Consumption(result, proposal.proposal_id, proposal.operation,
                       consumed_nonces | frozenset((proposal.nonce,)))
