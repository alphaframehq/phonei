"""Typed, private single-tenant staging session administration boundary.

Only backend data-layer code opens the session database or projects session
rows. Callers supply a trusted authenticated actor grant, not request JSON,
SQL, bearer, or database credentials. One private SQLite file per staging
tenant; this is NOT row-level production multi-tenant isolation.
"""
from contextlib import closing, contextmanager
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
import hashlib
import os
from pathlib import Path
import re
import sqlite3
import stat
from typing import Protocol

from session_store import SessionStore, install_id

STABLE = re.compile(r"[a-z0-9][a-z0-9._-]{0,63}")
SCOPES = frozenset(("overview", "installations", "revoke", "audit"))
PAGE_SIZE = 50
MAX_EXACT_INSTALLATIONS = 64
AUDIT_LIMIT = 25
AUDIT_RESULTS = frozenset(("requested", "revoked", "not_found"))


class TenantBoundaryError(PermissionError):
    """Wrong or inconsistent private staging tenant; no operation authorized."""


def _stable(value):
    return isinstance(value, str) and STABLE.fullmatch(value) is not None


def _installation(value):
    try:
        return install_id(value)
    except (ValueError, TypeError, AttributeError):
        raise ValueError("Invalid installation identifier") from None


def _expiry(value):
    if type(value) is not int or not 0 <= value <= 2**63 - 1:
        raise ValueError("Invalid stored session expiry")
    return value


def _table_exists(db, name):
    return db.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", (name,)).fetchone() is not None


def bind_staging_tenant(db, tenant_id):
    """Trusted initialization in the same private DB write transaction.

    Old session rows do not contain tenant IDs; the operator must attest that
    the whole existing private database belongs to this staging tenant. Existing
    typed agent/audit rows provide a mismatch check, not proof of row ownership.
    """
    if not db.in_transaction or not _stable(tenant_id):
        raise ValueError("Expected trusted transaction and configured tenant")
    db.execute("CREATE TABLE IF NOT EXISTS session_admin_tenant ("
               "singleton INTEGER PRIMARY KEY CHECK(singleton=1), tenant_id TEXT NOT NULL)")
    rows = db.execute("SELECT tenant_id FROM session_admin_tenant WHERE singleton=1").fetchall()
    if rows and (len(rows) != 1 or rows[0][0] != tenant_id):
        raise TenantBoundaryError("Staging tenant mismatch")
    # Refuse claiming an existing DB with inconsistent legacy agent metadata.
    for table in ("agent_proposals", "agent_audit", "session_admin_audit"):
        if _table_exists(db, table) and db.execute(
                "SELECT 1 FROM " + table + " WHERE tenant_id<>? OR tenant_id IS NULL LIMIT 1",
                (tenant_id,)).fetchone() is not None:
            raise TenantBoundaryError("Existing control state belongs to another tenant")
    if not rows:
        db.execute("INSERT INTO session_admin_tenant(singleton,tenant_id) VALUES(1,?)", (tenant_id,))
    for action in ("UPDATE", "DELETE"):
        db.execute("CREATE TRIGGER IF NOT EXISTS session_admin_tenant_no_" + action.lower() +
                   " BEFORE " + action + " ON session_admin_tenant BEGIN "
                   "SELECT RAISE(ABORT, 'staging tenant binding immutable'); END")


def require_staging_tenant(db, tenant_id):
    """Check durable boundary in every read/write transaction (fail closed)."""
    if not db.in_transaction or not _stable(tenant_id):
        raise TenantBoundaryError("Invalid tenant transaction")
    row = db.execute("SELECT tenant_id FROM session_admin_tenant WHERE singleton=1").fetchone()
    if row is None or row[0] != tenant_id:
        raise TenantBoundaryError("Staging tenant mismatch")


def session_expiry_tx(db, tenant_id, installation):
    """Data-layer projection for an already authorized exact target."""
    require_staging_tenant(db, tenant_id)
    row = db.execute("SELECT expires_at FROM sessions WHERE installation_id=?",
                     (_installation(installation),)).fetchone()
    return None if row is None else _expiry(row[0])


@dataclass(frozen=True)
class RevocationState:
    expires_at: int
    revision: int
    state_sha256: str


def revocation_state_tx(db, tenant_id, installation):
    """Opaque exact state for approved Agent operation binding, not a digest export."""
    require_staging_tenant(db, tenant_id)
    row = db.execute("SELECT token_digest,expires_at FROM sessions WHERE installation_id=?",
                     (_installation(installation),)).fetchone()
    if row is None:
        return None
    # Preserve existing Agent operation fingerprint format across this schema
    # addition; no stored token digest leaves the data layer.
    expires = _expiry(row[1])
    if type(row[0]) is not bytes or len(row[0]) != 32:
        raise ValueError("Invalid stored session credential state")
    state = hashlib.sha256(b"agent-session-state-v1\0" + row[0] +
                           str(expires).encode("ascii")).hexdigest()
    return RevocationState(expires, (int(state[:8], 16) & 0x7fffffff) or 1, state)


def revoke_current_tx(db, tenant_id, installation):
    """Delete current token row inside caller's exact authorized write transaction.

    Agent caller must verify its approved exact state in the SAME BEGIN IMMEDIATE
    transaction. Manual console intentionally targets the current installation
    token, with explicit confirmation and named role checks; it does not claim
    an idempotent client-side approval receipt for a specific token version.
    """
    require_staging_tenant(db, tenant_id)
    changed = db.execute("DELETE FROM sessions WHERE installation_id=?",
                         (_installation(installation),)).rowcount
    if changed not in (0, 1):
        raise sqlite3.IntegrityError("Unexpected revoke result")
    return changed == 1


@dataclass(frozen=True)
class SessionAdminGrant:
    """Internal immutable grant; empty defaults authorize no operations.

    `tenant_wide` must be deliberately asserted by the trusted role adapter in
    single-tenant staging. Narrow callers instead provide exact installation
    UUIDs. Never deserialize this from a browser or AI/model payload.
    """
    actor_id: str
    tenant_id: str
    scopes: frozenset = frozenset()
    installation_ids: frozenset = frozenset()
    tenant_wide: bool = False

    def __post_init__(self):
        if (not _stable(self.actor_id) or not _stable(self.tenant_id)
                or not isinstance(self.scopes, frozenset) or not self.scopes.issubset(SCOPES)
                or not isinstance(self.installation_ids, frozenset)
                or len(self.installation_ids) > MAX_EXACT_INSTALLATIONS or type(self.tenant_wide) is not bool
                or self.tenant_wide and self.installation_ids):
            raise ValueError("Invalid trusted staging grant")
        for value in self.installation_ids:
            _installation(value)


@dataclass(frozen=True)
class Summary:
    active: int
    expired: int
    reserved_today: int
    revoked_by_console: int
    resets_at: int


@dataclass(frozen=True)
class Installation:
    installation_id: str
    expires_at: int
    reserved_today: int
    active: bool


@dataclass(frozen=True)
class InstallationPage:
    items: tuple
    next_cursor: str | None


@dataclass(frozen=True)
class AuditEvent:
    at: int
    actor: str
    target: str
    result: str


class SessionAdministration(Protocol):
    """Typed private service contract, not an externally callable API."""

    def overview(self, grant: SessionAdminGrant) -> Summary: ...
    def installations(self, grant: SessionAdminGrant, cursor: str | None = None) -> InstallationPage: ...
    def inspect(self, grant: SessionAdminGrant, installation: str) -> Installation | None: ...
    def revoke(self, grant: SessionAdminGrant, installation: str, *, confirmed: bool = False) -> bool: ...
    def audit(self, grant: SessionAdminGrant) -> tuple[AuditEvent, ...]: ...


def _private_existing(path):
    path = Path(path).absolute()
    parent, file = path.parent.lstat(), path.lstat()
    if (not stat.S_ISDIR(parent.st_mode) or not stat.S_ISREG(file.st_mode)
            or stat.S_IMODE(parent.st_mode) & 0o077 or stat.S_IMODE(file.st_mode) & 0o077
            or hasattr(os, "getuid") and (parent.st_uid != os.getuid() or file.st_uid != os.getuid())):
        raise ValueError("Expected existing private staging session database")
    return path


class SessionAdminAdapter:
    """Typed staging data/service adapter, no SQL or raw row returned to callers."""

    @classmethod
    def open_existing(cls, path, *, tenant_id, daily_calls=100, install_daily_calls=20, now=None):
        path = _private_existing(path)
        # Do not silently create a missing/incompatible gateway schema merely
        # because an admin process points at the wrong file.
        with closing(sqlite3.connect(path.as_uri() + "?mode=ro", uri=True, timeout=2)) as db:
            db.execute("SELECT installation_id,expires_at,token_digest FROM sessions LIMIT 0")
            db.execute("SELECT day,installation_id,request_id FROM reservations LIMIT 0")
        store = SessionStore(path, daily_calls, install_daily_calls, now=now)
        return cls(store, tenant_id=tenant_id)

    def __init__(self, store, *, tenant_id):
        if not isinstance(store, SessionStore):
            raise ValueError("Expected private session store")
        self.tenant_id = tenant_id
        self._store = store
        self._path = _private_existing(store.path)
        with store._write() as db:
            bind_staging_tenant(db, tenant_id)
            db.execute("CREATE TABLE IF NOT EXISTS session_admin_audit ("
                       "seq INTEGER PRIMARY KEY AUTOINCREMENT, tenant_id TEXT NOT NULL,"
                       "at INTEGER NOT NULL, actor TEXT NOT NULL, target TEXT NOT NULL,"
                       "result TEXT NOT NULL CHECK(result IN ('requested','revoked','not_found')))")
            for action in ("UPDATE", "DELETE"):
                db.execute("CREATE TRIGGER IF NOT EXISTS session_admin_audit_no_" + action.lower() +
                           " BEFORE " + action + " ON session_admin_audit BEGIN "
                           "SELECT RAISE(ABORT, 'audit append only'); END")

    @property
    def store_for_agent(self):
        # Trusted in-process Agent controller shares the same atomic store
        # transaction. Not part of the public/HTTP adapter contract.
        return self._store

    def _authorize(self, grant, scope, target=None, *, wide=False):
        if (not isinstance(grant, SessionAdminGrant) or grant.tenant_id != self.tenant_id
                or scope not in grant.scopes or wide and not grant.tenant_wide
                or target is not None and not grant.tenant_wide and target not in grant.installation_ids):
            raise PermissionError("Insufficient exact session scope")

    @contextmanager
    def _read(self):
        with closing(sqlite3.connect(self._path.as_uri() + "?mode=ro", uri=True, timeout=2)) as db:
            db.execute("PRAGMA query_only=ON")
            db.execute("BEGIN")
            require_staging_tenant(db, self.tenant_id)
            yield db

    def _now(self):
        now = self._store.now()
        if not isinstance(now, datetime) or now.tzinfo is None:
            raise ValueError("Expected trusted aware UTC clock")
        return now.astimezone(timezone.utc)

    @staticmethod
    def _filter(grant, column):
        # column is internal fixed schema literal, NEVER caller SQL.
        if grant.tenant_wide:
            return "", ()
        if not grant.installation_ids:
            return " AND 0", ()
        ids = tuple(sorted(grant.installation_ids))
        return " AND " + column + " IN (" + ",".join("?" for _ in ids) + ")", ids

    def overview(self, grant):
        # Global tenant-wide counts cannot be disclosed to a narrow target grant.
        self._authorize(grant, "overview", wide=True)
        now = self._now()
        at, day = int(now.timestamp()), now.date().isoformat()
        with self._read() as db:
            if db.execute("SELECT 1 FROM sessions WHERE typeof(expires_at)<>'integer' OR expires_at<0 LIMIT 1").fetchone():
                raise ValueError("Invalid stored session expiry")
            active, expired = db.execute(
                "SELECT COALESCE(SUM(expires_at>?),0),COALESCE(SUM(expires_at<=?),0) FROM sessions",
                (at, at)).fetchone()
            used = db.execute("SELECT COUNT(*) FROM reservations WHERE day=?", (day,)).fetchone()[0]
            revoked = db.execute("SELECT COUNT(*) FROM session_admin_audit WHERE tenant_id=? AND result='revoked'",
                                 (self.tenant_id,)).fetchone()[0]
        resets = int((now + timedelta(days=1)).replace(hour=0, minute=0, second=0, microsecond=0).timestamp())
        return Summary(active, expired, used, revoked, resets)

    def installations(self, grant, cursor=None):
        self._authorize(grant, "installations")
        start = "" if cursor is None else _installation(cursor)
        if cursor is not None:
            self._authorize(grant, "installations", start)
        now = self._now()
        clause, ids = self._filter(grant, "s.installation_id")
        with self._read() as db:
            rows = db.execute(
                "SELECT s.installation_id,s.expires_at,"
                "(SELECT COUNT(*) FROM reservations r WHERE r.day=? AND r.installation_id=s.installation_id) "
                "FROM sessions s WHERE s.installation_id>?" + clause +
                " ORDER BY s.installation_id LIMIT ?",
                (now.date().isoformat(), start, *ids, PAGE_SIZE + 1)).fetchall()
        items = tuple(Installation(_installation(identifier), _expiry(expires), used,
                                   _expiry(expires) > now.timestamp())
                      for identifier, expires, used in rows[:PAGE_SIZE])
        return InstallationPage(items, items[-1].installation_id if len(rows) > PAGE_SIZE else None)

    def inspect(self, grant, installation):
        target = _installation(installation)
        self._authorize(grant, "installations", target)
        now = self._now()
        with self._read() as db:
            expires = session_expiry_tx(db, self.tenant_id, target)
            if expires is None:
                return None
            used = db.execute("SELECT COUNT(*) FROM reservations WHERE day=? AND installation_id=?",
                              (now.date().isoformat(), target)).fetchone()[0]
        return Installation(target, expires, used, expires > now.timestamp())

    def revoke(self, grant, installation, *, confirmed=False):
        target = _installation(installation)
        self._authorize(grant, "revoke", target)
        if confirmed is not True:
            raise ValueError("Explicit confirmation required")
        at = int(self._now().timestamp())
        # Requested/outcome audit and revoke commit or roll back together; no
        # partial cross-file result. Existing token reservations are preserved.
        with self._store._write() as db:
            require_staging_tenant(db, self.tenant_id)
            self._audit(db, grant, target, "requested", at)
            changed = revoke_current_tx(db, self.tenant_id, target)
            self._audit(db, grant, target, "revoked" if changed else "not_found", at)
            return changed

    def _audit(self, db, grant, target, result, at):
        db.execute("INSERT INTO session_admin_audit(tenant_id,at,actor,target,result) "
                   "VALUES(?,?,?,?,?)", (self.tenant_id, at, grant.actor_id, target, result))

    def audit(self, grant):
        self._authorize(grant, "audit")
        clause, ids = self._filter(grant, "target")
        with self._read() as db:
            rows = db.execute("SELECT at,actor,target,result FROM session_admin_audit WHERE tenant_id=?" +
                              clause + " ORDER BY seq DESC LIMIT ?",
                              (self.tenant_id, *ids, AUDIT_LIMIT)).fetchall()
        events = []
        for at, actor, target, result in rows:
            if type(at) is not int or not _stable(actor) or result not in AUDIT_RESULTS:
                raise ValueError("Invalid stored audit event")
            events.append(AuditEvent(at, actor, _installation(target), result))
        return tuple(events)
