"""Operator-managed Phonei gateway sessions and durable UTC daily quotas."""

import argparse
import hashlib
import os
import re
import secrets
import sqlite3
import stat
import threading
from contextlib import closing, contextmanager
from datetime import datetime, timedelta, timezone
from pathlib import Path
from uuid import UUID, uuid4


TOKEN = re.compile(r"Bearer (ps1_[A-Za-z0-9_-]{43})")
INVITE_TOKEN = re.compile(r"pi1_[A-Za-z0-9_-]{43}")
MAX_HOURS = 30 * 24
MAX_INVITE_MINUTES = 60
MAX_INVITE_ATTEMPTS = 120


def digest_header(authorization):
    match = TOKEN.fullmatch(authorization)
    return hashlib.sha256(match[1].encode("ascii")).digest() if match else None


def invitation_digest(value):
    if not isinstance(value, str) or INVITE_TOKEN.fullmatch(value) is None:
        return None
    return hashlib.sha256(value.encode("ascii")).digest()


def install_id(value):
    try:
        parsed = UUID(value)
        if str(parsed) == value and parsed.version == 4:
            return value
    except ValueError:
        pass
    raise ValueError("Expected a canonical v4 installation UUID")


class SessionStore:
    """Use one private database per deployment; no requests or plaintext tokens are saved."""

    def __init__(self, path, daily_calls=100, install_daily_calls=20, parallel=4, now=None, *, install_parallel=2):
        if (min(daily_calls, install_daily_calls, parallel) < 1 or type(install_parallel) is not int
                or not 1<=install_parallel<=128):
            raise ValueError("Positive bounded session limits required")
        self.path = Path(path)
        self.daily_calls = daily_calls
        self.install_daily_calls = install_daily_calls
        self.parallel = threading.BoundedSemaphore(parallel)
        self.install_parallel = install_parallel
        self._stream_lock = threading.Lock()  # Protects every local active lease.
        self._leases = {}  # Opaque lease -> (durable installation ID, streaming).
        self._active_counts = {}  # Installation -> combined active request count.
        self._stream_leases = {}  # Installation -> at most one active streaming lease.
        self._legacy_local = threading.local()  # Same-thread reserve/release compatibility.
        self.now = now or (lambda: datetime.now(timezone.utc))

        # The parent must be an operator-controlled directory. Never create a
        # database with group/world permissions or use an existing public one.
        try:
            fd = os.open(self.path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
        except FileExistsError:
            pass
        else:
            os.close(fd)
        mode = self.path.lstat().st_mode
        if not stat.S_ISREG(mode) or stat.S_IMODE(mode) & 0o077:
            raise ValueError("Session database must be a private regular file")
        with self._write() as db:
            db.execute(
                "CREATE TABLE IF NOT EXISTS sessions (installation_id TEXT PRIMARY KEY, "
                "token_digest BLOB UNIQUE NOT NULL, expires_at INTEGER NOT NULL)"
            )
            db.execute(
                "CREATE TABLE IF NOT EXISTS reservations (day TEXT NOT NULL, "
                "installation_id TEXT NOT NULL, request_id TEXT NOT NULL, "
                "PRIMARY KEY (day, installation_id, request_id)) WITHOUT ROWID"
            )
            db.execute(
                "CREATE TABLE IF NOT EXISTS invitations (invite_id TEXT PRIMARY KEY, "
                "installation_id TEXT UNIQUE NOT NULL, token_digest BLOB UNIQUE NOT NULL, "
                "expires_at INTEGER NOT NULL, session_hours INTEGER NOT NULL)"
            )
            db.execute("CREATE TABLE IF NOT EXISTS invite_attempts (attempted_at REAL NOT NULL)")

    def _connect(self):
        return sqlite3.connect(self.path.absolute().as_uri() + "?mode=rw", uri=True, timeout=2)

    @contextmanager
    def _write(self):
        with closing(self._connect()) as db, db:
            db.execute("BEGIN IMMEDIATE")
            yield db

    def issue(self, installation=None, ttl_hours=24):
        """Issue (or rotate) a token without resetting that installation's allowance."""
        installation = str(uuid4()) if installation is None else install_id(installation)
        if not isinstance(ttl_hours, int) or not 1 <= ttl_hours <= MAX_HOURS:
            raise ValueError(f"Session duration must be 1–{MAX_HOURS} hours")
        token = "ps1_" + secrets.token_urlsafe(32)
        with self._write() as db:
            expires_at = int(self.now().timestamp()) + ttl_hours * 3600
            db.execute(
                "INSERT INTO sessions (installation_id, token_digest, expires_at) VALUES (?, ?, ?) "
                "ON CONFLICT (installation_id) DO UPDATE SET "
                "token_digest = excluded.token_digest, expires_at = excluded.expires_at",
                (installation, digest_header("Bearer " + token), expires_at),
            )
        return installation, token

    def revoke(self, installation):
        with self._write() as db:
            return db.execute(
                "DELETE FROM sessions WHERE installation_id = ?", (install_id(installation),)
            ).rowcount == 1

    def issue_invitation(self, ttl_minutes=15, session_hours=24):
        """Operator-only creation; raw invitation returned once and never stored."""
        if not isinstance(ttl_minutes, int) or not 1 <= ttl_minutes <= MAX_INVITE_MINUTES:
            raise ValueError(f"Invitation duration must be 1–{MAX_INVITE_MINUTES} minutes")
        if not isinstance(session_hours, int) or not 1 <= session_hours <= MAX_HOURS:
            raise ValueError(f"Session duration must be 1–{MAX_HOURS} hours")
        invitation, installation = str(uuid4()), str(uuid4())
        token = "pi1_" + secrets.token_urlsafe(32)
        with self._write() as db:
            now = int(self.now().timestamp())
            db.execute("DELETE FROM invitations WHERE expires_at <= ?", (now,))
            db.execute(
                "INSERT INTO invitations (invite_id, installation_id, token_digest, expires_at, session_hours) "
                "VALUES (?, ?, ?, ?, ?)",
                (invitation, installation, invitation_digest(token), now + ttl_minutes * 60, session_hours),
            )
        return invitation, installation, token

    def revoke_invitation(self, invitation):
        with self._write() as db:
            return db.execute(
                "DELETE FROM invitations WHERE invite_id = ?", (install_id(invitation),)
            ).rowcount == 1

    def redeem_invitation(self, token, attempts_per_minute=12):
        """One transaction: spend a rate-limit slot, then consume and issue once.

        The global rolling window is durable and shared by all connections and
        does not trust caller-supplied IP/header values. Even malformed attempts
        consume a slot. No provider calls or inference quota are involved.
        """
        if not isinstance(attempts_per_minute, int) or not 1 <= attempts_per_minute <= MAX_INVITE_ATTEMPTS:
            raise ValueError("Invalid invitation attempt limit")
        digest = invitation_digest(token)
        with self._write() as db:
            now = self.now().timestamp()
            db.execute("DELETE FROM invite_attempts WHERE attempted_at <= ?", (now - 60,))
            used = db.execute("SELECT COUNT(*) FROM invite_attempts").fetchone()[0]
            if used >= attempts_per_minute:
                return 429, None
            db.execute("INSERT INTO invite_attempts (attempted_at) VALUES (?)", (now,))
            row = db.execute(
                "SELECT invite_id, installation_id, session_hours FROM invitations "
                "WHERE token_digest = ? AND expires_at > ?", (digest, int(now)),
            ).fetchone() if digest is not None else None
            if row is None:
                return 401, None
            invitation, installation, session_hours = row
            access_token = "ps1_" + secrets.token_urlsafe(32)
            expires_at = int(now) + session_hours * 3600
            db.execute(
                "INSERT INTO sessions (installation_id, token_digest, expires_at) VALUES (?, ?, ?)",
                (installation, digest_header("Bearer " + access_token), expires_at),
            )
            db.execute("DELETE FROM invitations WHERE invite_id = ?", (invitation,))
        return 200, {
            "access_token": access_token,
            "expires_at": datetime.fromtimestamp(expires_at, timezone.utc).isoformat().replace("+00:00", "Z"),
        }

    @staticmethod
    def _active_session(db, digest, now):
        return db.execute(
            "SELECT installation_id, expires_at FROM sessions WHERE token_digest = ? AND expires_at > ?",
            (digest, int(now.timestamp())),
        ).fetchone()

    @staticmethod
    def _usage(db, day, installation):
        used = db.execute(
            "SELECT COUNT(*) FROM reservations WHERE day = ?", (day,)
        ).fetchone()[0]
        install_used = db.execute(
            "SELECT COUNT(*) FROM reservations WHERE day = ? AND installation_id = ?",
            (day, installation),
        ).fetchone()[0]
        return used, install_used

    def authorized(self, authorization):
        digest = digest_header(authorization)
        if digest is None:
            return False
        with closing(self._connect()) as db:
            return self._active_session(db, digest, self.now()) is not None

    def authorized_active_stream(self, authorization):
        """Bounded read-only recheck; no reservation, quota update or raw token storage.

        The short SQLite busy timeout fails closed on lock contention rather
        than letting periodic rechecks delay cancellation indefinitely. OS
        filesystem I/O latency is still a separate deployment limit.
        """
        digest = digest_header(authorization)
        if digest is None:
            return False
        with closing(sqlite3.connect(self.path.absolute().as_uri()+"?mode=ro",
                                     uri=True,timeout=0.1)) as db:
            return self._active_session(db,digest,self.now()) is not None

    def status(self, authorization):
        """Authorized, read-only snapshot of effective daily allowance; no reservation."""
        digest = digest_header(authorization)
        if digest is None:
            return None
        with closing(self._connect()) as db:
            db.execute("BEGIN")
            now = self.now().astimezone(timezone.utc)
            session = self._active_session(db, digest, now)
            if session is None:
                return None
            installation, expires_at = session
            used, install_used = self._usage(db, now.date().isoformat(), installation)
            remaining = max(0, min(self.daily_calls - used, self.install_daily_calls - install_used))
        reset_at = (now + timedelta(days=1)).replace(hour=0, minute=0, second=0, microsecond=0)
        return {
            "status": "active",
            "expires_at": datetime.fromtimestamp(expires_at, timezone.utc).isoformat().replace("+00:00", "Z"),
            "remaining_calls": remaining,
            "quota_resets_at": reset_at.isoformat().replace("+00:00", "Z"),
        }

    def reserve(self, authorization, request_id):
        """Compatibility for existing same-thread reserve/release callers.

        Actual gateway handlers use opaque leases explicitly; the compatibility
        stack also uses the combined cap and cannot release another thread's work.
        """
        status, lease = self.reserve_request(authorization,request_id)
        if status == 200:
            stack = getattr(self._legacy_local,"leases",None)
            if stack is None:
                stack = []
                self._legacy_local.leases = stack
            stack.append(lease)
        return status

    def reserve_request(self, authorization, request_id):
        """Reserve one completed-response provider operation with an opaque lease."""
        return self._reserve(authorization,request_id,streaming=False)

    def reserve_stream(self, authorization, request_id):
        """Share combined per-install and global slots, with at most one stream.

        No waiting admission queue or quota spend on rejection. Coordination is
        process-local; durable SQLite reservations retain quota and dedupe.
        """
        return self._reserve(authorization,request_id,streaming=True)

    def _reserve(self, authorization, request_id, *, streaming):
        digest = digest_header(authorization)
        if digest is None:
            return 401, None
        if not self.parallel.acquire(blocking=False):
            return 429, None
        reserved = False
        lease = None
        try:
            with self._write() as db:
                now = self.now().astimezone(timezone.utc)
                session = self._active_session(db, digest, now)
                if session is None:
                    return 401, None
                installation = session[0]
                day = now.date().isoformat()
                if db.execute(
                    "SELECT 1 FROM reservations WHERE day = ? AND installation_id = ? AND request_id = ?",
                    (day, installation, request_id),
                ).fetchone():
                    return 409, None
                used, install_used = self._usage(db, day, installation)
                if used >= self.daily_calls or install_used >= self.install_daily_calls:
                    return 429, None
                with self._stream_lock:
                    count = self._active_counts.get(installation,0)
                    if (count >= self.install_parallel or
                            streaming and installation in self._stream_leases):
                        return 429, None
                    lease = object()
                    self._leases[lease] = (installation,streaming)
                    self._active_counts[installation] = count+1
                    if streaming:
                        self._stream_leases[installation] = lease
                db.execute(
                    "INSERT INTO reservations (day, installation_id, request_id) VALUES (?, ?, ?)",
                    (day, installation, request_id),
                )
                db.execute("DELETE FROM reservations WHERE day < ?", (day,))
            # Count failed/uncertain calls too, but only after commit succeeded.
            reserved = True
            return 200, lease
        finally:
            if not reserved:
                if lease is not None:
                    self._drop_lease(lease,streaming)
                self.parallel.release()

    def _drop_lease(self, lease, streaming):
        with self._stream_lock:
            try:
                record = self._leases.get(lease)
            except TypeError:
                record = None
            if record is None or record[1] is not streaming:
                raise ValueError("Invalid or released operation lease")
            installation = record[0]
            count = self._active_counts[installation]
            if streaming:
                if self._stream_leases.get(installation) is not lease:
                    raise ValueError("Invalid stream lease")
                del self._stream_leases[installation]
            del self._leases[lease]
            if count == 1:
                del self._active_counts[installation]
            else:
                self._active_counts[installation] = count-1

    def release_request(self, lease):
        self._drop_lease(lease,False)
        self.parallel.release()

    def release_stream(self, lease):
        self._drop_lease(lease,True)
        self.parallel.release()

    def release(self):
        stack = getattr(self._legacy_local,"leases",None)
        if not stack:
            raise ValueError("No same-thread compatibility lease")
        self.release_request(stack[-1])
        stack.pop()



def main():
    parser = argparse.ArgumentParser(description="Manage Phonei gateway sessions on the server.")
    commands = parser.add_subparsers(dest="command", required=True)
    issue = commands.add_parser("issue", help="Issue or rotate a session")
    issue.add_argument("--install-id", help="Installation ID to rotate or reissue")
    issue.add_argument("--ttl-hours", type=int, default=24)
    revoke = commands.add_parser("revoke", help="Revoke a session")
    revoke.add_argument("install_id")
    invite_issue = commands.add_parser("invite-issue", help="Issue a one-time onboarding invitation")
    invite_issue.add_argument("--ttl-minutes", type=int, default=15)
    invite_issue.add_argument("--session-hours", type=int, default=24)
    invite_revoke = commands.add_parser("invite-revoke", help="Revoke a pending invitation")
    invite_revoke.add_argument("invite_id")
    args = parser.parse_args()
    path = os.getenv("PHONEI_SESSION_DB")
    if not path:
        parser.error("Set PHONEI_SESSION_DB to the gateway database path.")
    try:
        sessions = SessionStore(path)
        if args.command == "issue":
            installation, token = sessions.issue(args.install_id, args.ttl_hours)
            print(f"Installation ID: {installation}\nAccess token (shown once): {token}")
        elif args.command == "revoke":
            if sessions.revoke(args.install_id):
                print("Session revoked.")
            else:
                parser.exit(1, "No active or expired session found for this installation.\n")
        elif args.command == "invite-issue":
            invitation, installation, token = sessions.issue_invitation(args.ttl_minutes, args.session_hours)
            print(f"Invitation ID: {invitation}\nInstallation ID: {installation}\nInvitation token (shown once): {token}")
        elif sessions.revoke_invitation(args.invite_id):
            print("Invitation revoked.")
        else:
            parser.exit(1, "No pending invitation found.\n")
    except (OSError, sqlite3.Error, ValueError) as exc:
        parser.exit(1, f"Session operation failed: {exc}\n")


if __name__ == "__main__":
    main()
