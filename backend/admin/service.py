"""Typed, single-deployment staging service. No browser database access or inference."""
from contextlib import closing, contextmanager
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import sqlite3
import stat

from session_store import install_id
from session_admin import SessionAdministration, SessionAdminAdapter, SessionAdminGrant, SCOPES, TenantBoundaryError
from .security import ID, Principal, private_parent, private_read



class ServiceError(Exception):
    def __init__(self, status, code):
        self.status, self.code = status, code
        super().__init__(code)


def utc_string(value):
    return datetime.fromtimestamp(value, timezone.utc).isoformat().replace("+00:00", "Z")


def private_database(path, create=False):
    path = private_parent(path)
    if create:
        try:
            fd = os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
        except FileExistsError:
            pass
        else:
            os.close(fd)
    st = path.lstat()
    if (not stat.S_ISREG(st.st_mode) or stat.S_IMODE(st.st_mode) & 0o077
            or hasattr(os, "getuid") and st.st_uid != os.getuid()):
        raise ValueError("Database must be a private operator-owned regular file")
    return path


class LegacyAuditStore:
    """Read-only history from the old separate staging manual-revoke audit DB.

    Bind the whole pre-existing deployment history to its trusted configured
    tenant, never migrate/rewrite old events or append new revocation results.
    """
    ACTION = "revoke"
    RESULTS = frozenset(("requested", "revoked", "not_found", "failed"))

    def __init__(self, path, tenant_id):
        self.path = private_database(path, create=True)
        self.tenant_id = tenant_id
        with closing(sqlite3.connect(self.path.as_uri() + "?mode=rw", uri=True, timeout=2)) as db, db:
            db.execute("BEGIN IMMEDIATE")
            db.execute("CREATE TABLE IF NOT EXISTS admin_audit ("
                       "seq INTEGER PRIMARY KEY AUTOINCREMENT, "
                       "time_utc INTEGER NOT NULL, operator TEXT NOT NULL, "
                       "action TEXT NOT NULL, target TEXT NOT NULL, result TEXT NOT NULL)")
            db.execute("CREATE TABLE IF NOT EXISTS legacy_admin_audit_tenant ("
                       "singleton INTEGER PRIMARY KEY CHECK(singleton=1), tenant_id TEXT NOT NULL)")
            row = db.execute("SELECT tenant_id FROM legacy_admin_audit_tenant WHERE singleton=1").fetchone()
            if row is None:
                db.execute("INSERT INTO legacy_admin_audit_tenant VALUES(1,?)", (tenant_id,))
            elif row[0] != tenant_id:
                raise TenantBoundaryError("Legacy audit belongs to another staging tenant")
            for action in ("UPDATE", "DELETE"):
                db.execute("CREATE TRIGGER IF NOT EXISTS legacy_admin_audit_tenant_no_" + action.lower() +
                           " BEFORE " + action + " ON legacy_admin_audit_tenant BEGIN "
                           "SELECT RAISE(ABORT, 'legacy audit tenant immutable'); END")
            # Freeze the old event ledger after binding; stale/older binaries
            # fail closed rather than silently writing a second audit history.
            for action in ("INSERT", "UPDATE", "DELETE"):
                db.execute("CREATE TRIGGER IF NOT EXISTS legacy_admin_audit_history_no_" + action.lower() +
                           " BEFORE " + action + " ON admin_audit BEGIN "
                           "SELECT RAISE(ABORT, 'legacy audit read only'); END")

    @contextmanager
    def _read(self):
        with closing(sqlite3.connect(self.path.as_uri() + "?mode=ro", uri=True, timeout=2)) as db:
            db.execute("PRAGMA query_only=ON")
            db.execute("BEGIN")
            row = db.execute("SELECT tenant_id FROM legacy_admin_audit_tenant WHERE singleton=1").fetchone()
            if row is None or row[0] != self.tenant_id:
                raise TenantBoundaryError("Legacy audit tenant mismatch")
            yield db

    def recent(self):
        with self._read() as db:
            rows = db.execute("SELECT time_utc,operator,action,target,result "
                              "FROM admin_audit ORDER BY seq DESC LIMIT 25").fetchall()
        events = []
        for at, actor, action, target, result in rows:
            if (action != self.ACTION or result not in self.RESULTS or not isinstance(actor,str)
                    or ID.fullmatch(actor) is None or type(at) is not int):
                raise ValueError("Unsupported audit event")
            events.append({"at": utc_string(at), "actor": actor, "action": action,
                           "target": install_id(target), "result": result})
        return events

    def revoked_count(self):
        with self._read() as db:
            return db.execute("SELECT COUNT(*) FROM admin_audit WHERE action=? AND result=?",
                              (self.ACTION, "revoked")).fetchone()[0]


class ProviderStatus:
    """Optional operator-supplied redacted status only, not a live probe."""
    ROLES = ("main", "fast", "analysis", "localize")

    def __init__(self, path=None):
        self.path = path

    def snapshot(self):
        unknown = {"source": "unknown", "configured": None, "checked_at": None, "roles": None}
        if not self.path:
            return unknown
        try:
            value = json.loads(private_read(self.path, 4096))
            if (not isinstance(value, dict) or set(value) != {"checked_at_utc", "roles"}
                    or type(value["checked_at_utc"]) is not int
                    or not 0 <= value["checked_at_utc"] <= 4_102_444_800
                    or not isinstance(value["roles"], dict) or set(value["roles"]) != set(self.ROLES)
                    or any(type(v) is not bool for v in value["roles"].values())):
                return unknown
            roles = {key: value["roles"][key] for key in self.ROLES}
            return {"source": "operator_reported", "configured": roles["main"],
                    "checked_at": utc_string(value["checked_at_utc"]), "roles": roles}
        except (OSError, ValueError, TypeError, OverflowError):
            # Never surface the invalid file or configuration material.
            return unknown


class AdminService:
    """Named human admin API delegates typed session operations to data layer.

    Existing role-based manual console intentionally grants the authenticated
    operator role the whole configured SINGLE staging tenant. The adapter also
    supports exact installation grants, not exposed as a browser input. No SQL,
    session bearer/digest, device text or provider key leaves the data layer.
    Multi-tenant shared-store/remote service authentication remains pending.
    """
    def __init__(self, session_path, audit_path, daily_calls=100, install_daily_calls=20,
                 provider_status=None, now=None, *, tenant_id="staging"):
        if (type(daily_calls) is not int or type(install_daily_calls) is not int
                or not 1 <= daily_calls <= 1_000_000 or not 1 <= install_daily_calls <= daily_calls):
            raise ValueError("Invalid staging quota display")
        self.path = private_database(session_path)
        audit_path = private_parent(audit_path)
        if audit_path == self.path or audit_path.exists() and os.path.samefile(audit_path, self.path):
            raise ValueError("Use a separate legacy audit database")
        self.daily_calls, self.install_daily_calls = daily_calls, install_daily_calls
        self.now = now or (lambda: datetime.now(timezone.utc))
        self.tenant_id = tenant_id
        adapter = SessionAdminAdapter.open_existing(
            self.path, tenant_id=tenant_id, daily_calls=daily_calls,
            install_daily_calls=install_daily_calls, now=self.now)
        # Existing trusted in-process Agent setup must share exactly this store
        # and tenant. Browser/admin route callers cannot obtain this reference.
        self.sessions: SessionAdministration = adapter
        self.store = adapter.store_for_agent
        self.audit_store = LegacyAuditStore(audit_path, tenant_id)
        self.provider = ProviderStatus(provider_status)

    @staticmethod
    def require(principal, scope):
        if not isinstance(principal, Principal) or not principal.allows(scope):
            raise ServiceError(403, "forbidden")

    def _grant(self, principal, scope):
        self.require(principal, scope)
        return SessionAdminGrant(principal.operator_id, self.tenant_id,
                                 frozenset(item for item in SCOPES if principal.allows(item)),
                                 tenant_wide=True)

    def overview(self, principal):
        grant = self._grant(principal, "overview")
        try:
            summary = self.sessions.overview(grant)
            revoked = self.audit_store.revoked_count() + summary.revoked_by_console
        except PermissionError:
            raise ServiceError(403, "forbidden") from None
        except (sqlite3.Error, OSError, ValueError, TypeError, OverflowError):
            raise ServiceError(503, "busy") from None
        return {"sessions": {"active": summary.active, "expired": summary.expired,
                             "total": summary.active + summary.expired, "revoked_by_console": revoked},
                "quota": {"reserved_today": summary.reserved_today, "global_limit": self.daily_calls,
                          "install_limit": self.install_daily_calls,
                          "resets_at": utc_string(summary.resets_at)},
                "health": {"database": "ready"}, "provider": self.provider.snapshot()}

    def installations(self, principal, cursor=None):
        grant = self._grant(principal, "installations")
        try:
            boundary = None if cursor is None else install_id(cursor)
        except (ValueError, TypeError, AttributeError):
            raise ServiceError(400, "invalid_request") from None
        try:
            page = self.sessions.installations(grant, boundary)
            entries = [{"installation_id": item.installation_id,
                        "state": "active" if item.active else "expired",
                        "expires_at": utc_string(item.expires_at),
                        "reserved_today": item.reserved_today,
                        "install_limit": self.install_daily_calls} for item in page.items]
        except PermissionError:
            raise ServiceError(403, "forbidden") from None
        except (sqlite3.Error, OSError, ValueError, TypeError, OverflowError):
            raise ServiceError(503, "busy") from None
        return {"items": entries, "next_cursor": page.next_cursor}

    def revoke(self, principal, installation, confirm=False):
        grant = self._grant(principal, "revoke")
        if confirm is not True:
            raise ServiceError(400, "invalid_request")
        try:
            target = install_id(installation)
        except (ValueError, TypeError, AttributeError):
            raise ServiceError(400, "invalid_request") from None
        try:
            changed = self.sessions.revoke(grant, target, confirmed=True)
        except PermissionError:
            raise ServiceError(403, "forbidden") from None
        except (sqlite3.Error, OSError, ValueError, TypeError):
            # New requested/outcome audit and mutation are one transaction.
            raise ServiceError(503, "busy") from None
        if not changed:
            raise ServiceError(404, "revoke_not_found")
        return {"state": "revoked"}

    def audit(self, principal):
        grant = self._grant(principal, "audit")
        try:
            events = [{"at": utc_string(event.at), "actor": event.actor, "action": "revoke",
                       "target": event.target, "result": event.result} for event in self.sessions.audit(grant)]
            # Old history remains read-only, not double-copied to the new ledger.
            # Stable sort preserves sequence order for same-second events.
            events.extend(self.audit_store.recent())
            events.sort(key=lambda item: item["at"], reverse=True)
            return {"events": events[:25]}
        except PermissionError:
            raise ServiceError(403, "forbidden") from None
        except (sqlite3.Error, OSError, ValueError, TypeError, OverflowError):
            raise ServiceError(503, "busy") from None
