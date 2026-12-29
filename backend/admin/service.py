"""Typed, single-deployment staging service. No browser database access or inference."""
from contextlib import closing, contextmanager
from datetime import datetime, timedelta, timezone
import json
import os
from pathlib import Path
import sqlite3
import stat

from session_store import SessionStore, install_id
from .security import ID, Principal, private_parent, private_read

PAGE_SIZE = 50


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


class AuditStore:
    ACTION = "revoke"
    RESULTS = frozenset(("requested", "revoked", "not_found", "failed"))

    def __init__(self, path):
        self.path = private_database(path, create=True)
        with closing(self.connect()) as db, db:
            db.execute("CREATE TABLE IF NOT EXISTS admin_audit ("
                       "seq INTEGER PRIMARY KEY AUTOINCREMENT, "
                       "time_utc INTEGER NOT NULL, operator TEXT NOT NULL, "
                       "action TEXT NOT NULL, target TEXT NOT NULL, result TEXT NOT NULL)")

    def connect(self):
        return sqlite3.connect(self.path.as_uri() + "?mode=rw", uri=True, timeout=2)

    def record(self, principal, target, result, now):
        if result not in self.RESULTS or not isinstance(principal, Principal):
            raise ValueError("Invalid audit event")
        with closing(self.connect()) as db, db:
            db.execute("INSERT INTO admin_audit(time_utc,operator,action,target,result) VALUES(?,?,?,?,?)",
                       (int(now.timestamp()), principal.operator_id, self.ACTION, install_id(target), result))

    def recent(self):
        with closing(self.connect()) as db:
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
        with closing(self.connect()) as db:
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
    """Read-only SQL projection over existing staging schema; revoke via SessionStore.

    The gateway DB remains private on the same machine. No raw token digests,
    request IDs, prompts, provider keys or arbitrary SQL can leave this service.
    A production multi-tenant deployment requires a narrow internal service API.
    """
    def __init__(self, session_path, audit_path, daily_calls=100, install_daily_calls=20,
                 provider_status=None, now=None):
        if (type(daily_calls) is not int or type(install_daily_calls) is not int
                or not 1 <= daily_calls <= 1_000_000 or not 1 <= install_daily_calls <= daily_calls):
            raise ValueError("Invalid staging quota display")
        self.path = private_database(session_path)
        audit_path = private_parent(audit_path)
        if audit_path == self.path or audit_path.exists() and os.path.samefile(audit_path, self.path):
            raise ValueError("Use a separate audit database")
        self.daily_calls, self.install_daily_calls = daily_calls, install_daily_calls
        self.now = now or (lambda: datetime.now(timezone.utc))
        # Ensure the existing session schema is compatible before invoking store methods.
        with self.read() as db:
            db.execute("SELECT installation_id,expires_at FROM sessions LIMIT 0")
            db.execute("SELECT day,installation_id FROM reservations LIMIT 0")
        self.store = SessionStore(self.path, daily_calls, install_daily_calls, now=self.now)
        self.audit_store = AuditStore(audit_path)
        self.provider = ProviderStatus(provider_status)

    @staticmethod
    def require(principal, scope):
        if not isinstance(principal, Principal) or not principal.allows(scope):
            raise ServiceError(403, "forbidden")

    @contextmanager
    def read(self):
        with closing(sqlite3.connect(self.path.as_uri() + "?mode=ro", uri=True, timeout=2)) as db:
            db.execute("PRAGMA query_only=ON")
            db.execute("BEGIN")
            yield db

    def overview(self, principal):
        self.require(principal, "overview")
        now = self.now().astimezone(timezone.utc)
        day = now.date().isoformat()
        try:
            with self.read() as db:
                active, expired = db.execute(
                    "SELECT COALESCE(SUM(expires_at>?),0),COALESCE(SUM(expires_at<=?),0) FROM sessions",
                    (int(now.timestamp()), int(now.timestamp())),
                ).fetchone()
                used = db.execute("SELECT COUNT(*) FROM reservations WHERE day=?", (day,)).fetchone()[0]
            revoked = self.audit_store.revoked_count()
        except (sqlite3.Error, OSError, ValueError):
            raise ServiceError(503, "busy") from None
        resets = (now + timedelta(days=1)).replace(hour=0, minute=0, second=0, microsecond=0)
        return {"sessions": {"active": active, "expired": expired, "total": active + expired,
                             "revoked_by_console": revoked},
                "quota": {"reserved_today": used, "global_limit": self.daily_calls,
                          "install_limit": self.install_daily_calls,
                          "resets_at": utc_string(resets.timestamp())},
                "health": {"database": "ready"}, "provider": self.provider.snapshot()}

    def installations(self, principal, cursor=None):
        self.require(principal, "installations")
        try:
            boundary = "" if cursor is None else install_id(cursor)
        except (ValueError, TypeError, AttributeError):
            raise ServiceError(400, "invalid_request") from None
        now = self.now().astimezone(timezone.utc)
        try:
            with self.read() as db:
                # Fixed projection; no tokens/hashes, reservation IDs, or raw row objects.
                rows = db.execute(
                    "SELECT s.installation_id,s.expires_at,"
                    "(SELECT COUNT(*) FROM reservations r WHERE r.day=? AND r.installation_id=s.installation_id) "
                    "FROM sessions s WHERE s.installation_id>? ORDER BY s.installation_id LIMIT ?",
                    (now.date().isoformat(), boundary, PAGE_SIZE + 1),
                ).fetchall()
        except (sqlite3.Error, OSError):
            raise ServiceError(503, "busy") from None
        entries = []
        try:
            for identifier, expires, used in rows[:PAGE_SIZE]:
                entries.append({"installation_id": install_id(identifier),
                                "state": "active" if expires > now.timestamp() else "expired",
                                "expires_at": utc_string(expires), "reserved_today": used,
                                "install_limit": self.install_daily_calls})
        except (ValueError, TypeError, OverflowError):
            raise ServiceError(503, "busy") from None
        return {"items": entries, "next_cursor": entries[-1]["installation_id"] if len(rows) > PAGE_SIZE else None}

    def revoke(self, principal, installation, confirm=False):
        self.require(principal, "revoke")
        if confirm is not True:
            raise ServiceError(400, "invalid_request")
        try:
            target = install_id(installation)
        except (ValueError, TypeError, AttributeError):
            raise ServiceError(400, "invalid_request") from None
        try:
            # Durable requested event before the operation, so a failed audit
            # prevents the write. Separate SQLite files are not one transaction.
            self.audit_store.record(principal, target, "requested", self.now())
        except (sqlite3.Error, OSError, ValueError):
            raise ServiceError(503, "busy") from None
        try:
            changed = self.store.revoke(target)
        except (sqlite3.Error, OSError, ValueError):
            try:
                self.audit_store.record(principal, target, "failed", self.now())
            except (sqlite3.Error, OSError, ValueError):
                pass
            raise ServiceError(503, "busy") from None
        try:
            self.audit_store.record(principal, target, "revoked" if changed else "not_found", self.now())
        except (sqlite3.Error, OSError, ValueError):
            # Outcome may already have changed. Never retry automatically.
            raise ServiceError(503, "audit_pending") from None
        if not changed:
            raise ServiceError(404, "revoke_not_found")
        return {"state": "revoked"}

    def audit(self, principal):
        self.require(principal, "audit")
        try:
            return {"events": self.audit_store.recent()}
        except (sqlite3.Error, OSError, ValueError):
            raise ServiceError(503, "busy") from None
