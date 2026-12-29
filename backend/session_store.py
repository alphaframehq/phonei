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
MAX_HOURS = 30 * 24


def digest_header(authorization):
    match = TOKEN.fullmatch(authorization)
    return hashlib.sha256(match[1].encode("ascii")).digest() if match else None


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

    def __init__(self, path, daily_calls=100, install_daily_calls=20, parallel=4, now=None):
        if min(daily_calls, install_daily_calls, parallel) < 1:
            raise ValueError("Positive session limits required")
        self.path = Path(path)
        self.daily_calls = daily_calls
        self.install_daily_calls = install_daily_calls
        self.parallel = threading.BoundedSemaphore(parallel)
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
        """Check session again and reserve capacity atomically before a provider call."""
        digest = digest_header(authorization)
        if digest is None:
            return 401
        if not self.parallel.acquire(blocking=False):
            return 429
        reserved = False
        try:
            with self._write() as db:
                now = self.now().astimezone(timezone.utc)
                session = self._active_session(db, digest, now)
                if session is None:
                    return 401
                installation = session[0]
                day = now.date().isoformat()
                if db.execute(
                    "SELECT 1 FROM reservations WHERE day = ? AND installation_id = ? AND request_id = ?",
                    (day, installation, request_id),
                ).fetchone():
                    return 409
                used, install_used = self._usage(db, day, installation)
                if used >= self.daily_calls or install_used >= self.install_daily_calls:
                    return 429
                db.execute(
                    "INSERT INTO reservations (day, installation_id, request_id) VALUES (?, ?, ?)",
                    (day, installation, request_id),
                )
                db.execute("DELETE FROM reservations WHERE day < ?", (day,))
            # Count failed/uncertain calls too, but only after commit succeeded.
            reserved = True
            return 200
        finally:
            if not reserved:
                self.parallel.release()

    def release(self):
        self.parallel.release()


def main():
    parser = argparse.ArgumentParser(description="Manage Phonei gateway sessions on the server.")
    commands = parser.add_subparsers(dest="command", required=True)
    issue = commands.add_parser("issue", help="Issue or rotate a session")
    issue.add_argument("--install-id", help="Installation ID to rotate or reissue")
    issue.add_argument("--ttl-hours", type=int, default=24)
    revoke = commands.add_parser("revoke", help="Revoke a session")
    revoke.add_argument("install_id")
    args = parser.parse_args()
    path = os.getenv("PHONEI_SESSION_DB")
    if not path:
        parser.error("Set PHONEI_SESSION_DB to the gateway database path.")
    try:
        sessions = SessionStore(path)
        if args.command == "issue":
            installation, token = sessions.issue(args.install_id, args.ttl_hours)
            print(f"Installation ID: {installation}\nAccess token (shown once): {token}")
        elif sessions.revoke(args.install_id):
            print("Session revoked.")
        else:
            parser.exit(1, "No active or expired session found for this installation.\n")
    except (OSError, sqlite3.Error, ValueError) as exc:
        parser.exit(1, f"Session operation failed: {exc}\n")


if __name__ == "__main__":
    main()
