"""Phonei local-only operator identity and bounded ephemeral sessions.

This is an independent staging login, not a production identity provider.
"""
import argparse
from collections import deque
from dataclasses import dataclass
import hashlib
import hmac
import json
import os
from pathlib import Path
import re
import secrets
import stat
import tempfile
import threading
import time

ID = re.compile(r"[a-z0-9][a-z0-9._-]{0,31}")
SECRET = re.compile(r"po1_[A-Za-z0-9_-]{43}")
SESSION = re.compile(r"poa1_[A-Za-z0-9_-]{43}")
CHALLENGE = re.compile(r"pc1_[A-Za-z0-9_-]{43}")
CSRF = re.compile(r"pf1_[A-Za-z0-9_-]{43}")
ROLE_SCOPES = {
    "owner": frozenset(("overview", "installations", "revoke", "audit", "config_preview")),
    "admin": frozenset(("overview", "installations", "revoke", "audit", "config_preview")),
    "support": frozenset(("overview", "installations")),
    "read_only": frozenset(("overview",)),
}
MAX_OPERATORS = 16
ABSOLUTE_TTL = 15 * 60
IDLE_TTL = 5 * 60
CHALLENGE_TTL = 120
RECENT_AUTH_TTL = 5 * 60


class AuthError(Exception):
    def __init__(self, status, code):
        self.status, self.code = status, code
        super().__init__(code)


def _match(regex, value):
    return isinstance(value, str) and regex.fullmatch(value) is not None


def _token(prefix):
    return prefix + secrets.token_urlsafe(32)


def _digest(value):
    return hashlib.sha256(value.encode("ascii")).digest()


def _derive(secret, salt):
    # The CLI generates a 256-bit operator secret; scrypt protects the stored verifier.
    return hashlib.scrypt(secret.encode("ascii"), salt=salt, n=2**15, r=8, p=1,
                          dklen=32, maxmem=64 * 1024 * 1024)


def private_parent(path):
    path = Path(path).absolute()
    st = path.parent.lstat()
    if not stat.S_ISDIR(st.st_mode) or stat.S_IMODE(st.st_mode) & 0o077:
        raise ValueError("Admin files require a private regular directory")
    if hasattr(os, "getuid") and st.st_uid != os.getuid():
        raise ValueError("Admin directory must be operator-owned")
    return path


def private_read(path, maximum=32_768):
    path = private_parent(path)
    fd = os.open(path, os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0))
    with os.fdopen(fd, "rb") as stream:
        st = os.fstat(stream.fileno())
        if (not stat.S_ISREG(st.st_mode) or stat.S_IMODE(st.st_mode) & 0o077
                or hasattr(os, "getuid") and st.st_uid != os.getuid()):
            raise ValueError("Admin file must be a private operator-owned regular file")
        data = stream.read(maximum + 1)
    if len(data) > maximum:
        raise ValueError("Admin file too large")
    return data


def _keys(value, names):
    return isinstance(value, dict) and set(value) == set(names)


def _hex(value, length):
    return isinstance(value, str) and re.fullmatch("[0-9a-f]{%d}" % length, value) is not None


@dataclass(frozen=True)
class Principal:
    operator_id: str
    role: str

    def allows(self, scope):
        return scope in ROLE_SCOPES[self.role]

    def public(self):
        return {"id": self.operator_id, "role": self.role, "scopes": sorted(ROLE_SCOPES[self.role])}


class Operators:
    def __init__(self, document):
        if (not _keys(document, ("version", "operators")) or type(document["version"]) is not int
                or document["version"] != 1 or not isinstance(document["operators"], list)
                or not 1 <= len(document["operators"]) <= MAX_OPERATORS):
            raise ValueError("Invalid operator file")
        rows = {}
        for row in document["operators"]:
            if (not _keys(row, ("id", "role", "salt", "verifier"))
                    or not _match(ID, row["id"]) or not isinstance(row["role"], str)
                    or row["role"] not in ROLE_SCOPES or not _hex(row["salt"], 32)
                    or not _hex(row["verifier"], 64) or row["id"] in rows):
                raise ValueError("Invalid operator record")
            rows[row["id"]] = (Principal(row["id"], row["role"]),
                              bytes.fromhex(row["salt"]), bytes.fromhex(row["verifier"]))
        if not any(p.role == "owner" for p, _, _ in rows.values()):
            raise ValueError("At least one owner must be configured")
        self._rows = rows
        self._dummy_salt = secrets.token_bytes(16)
        self._dummy_verifier = secrets.token_bytes(32)

    @classmethod
    def load(cls, path):
        return cls(json.loads(private_read(path)))

    def verify(self, operator, secret):
        row = self._rows.get(operator) if _match(ID, operator) else None
        # Even unknown or malformed input performs the same expensive verifier step.
        good_format = _match(SECRET, secret)
        candidate = secret if good_format else "po1_" + "A" * 43
        salt, expected = (row[1], row[2]) if row else (self._dummy_salt, self._dummy_verifier)
        success = hmac.compare_digest(_derive(candidate, salt), expected)
        return row[0] if row and good_format and success else None


def new_operator(operator, role, secret=None):
    if not _match(ID, operator) or role not in ROLE_SCOPES:
        raise ValueError("Invalid operator id or role")
    secret = _token("po1_") if secret is None else secret
    if not _match(SECRET, secret):
        raise ValueError("Use a generated operator secret")
    salt = secrets.token_bytes(16)
    return {"id": operator, "role": role, "salt": salt.hex(),
            "verifier": _derive(secret, salt).hex()}, secret


def provision(path, operator, role, add=False):
    path = private_parent(path)
    document = json.loads(private_read(path)) if add else {"version": 1, "operators": []}
    if add:
        Operators(document)
    elif path.exists():
        raise ValueError("Operator file already exists")
    record, secret = new_operator(operator, role)
    document["operators"].append(record)
    Operators(document)  # check duplicate IDs, role limits and owner presence
    data = json.dumps(document, indent=2).encode("utf-8") + b"\n"
    if add:
        # Offline provisioning only; stop the staging console while updating identities.
        fd, temporary = tempfile.mkstemp(prefix=".operators-", dir=path.parent)
        try:
            with os.fdopen(fd, "wb") as stream:
                stream.write(data)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(temporary, path)
        finally:
            if os.path.exists(temporary):
                os.unlink(temporary)
    else:
        fd = os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
        with os.fdopen(fd, "wb") as stream:
            stream.write(data)
    return secret


@dataclass
class LoginSession:
    principal: Principal
    csrf: str
    expires: float
    touched: float
    authenticated: float
    authenticated_at: int
    reauthenticated_at: int | None = None


class AuthState:
    """Memory-only hashed session handles; restart logs everyone out."""
    def __init__(self, operators, clock=time.monotonic, wall_clock=time.time):
        self.operators = operators
        self.clock = clock
        self.wall_clock = wall_clock
        self.lock = threading.Lock()
        self.challenges = {}
        self.sessions = {}
        self.fail_window = deque()
        self.verifiers = threading.BoundedSemaphore(2)

    def _prune(self, now):
        self.challenges = {k:v for k,v in self.challenges.items() if v[1] > now}
        self.sessions = {k:v for k,v in self.sessions.items()
                         if v.expires > now and v.touched + IDLE_TTL > now}
        while self.fail_window and self.fail_window[0] <= now - 60:
            self.fail_window.popleft()

    def challenge(self):
        with self.lock:
            now = self.clock()
            self._prune(now)
            if len(self.challenges) >= 64:
                raise AuthError(429, "busy")
            handle, csrf = _token("pc1_"), _token("pf1_")
            self.challenges[_digest(handle)] = (_digest(csrf), now + CHALLENGE_TTL)
            return handle, csrf

    def login(self, handle, csrf, operator, secret, prior=None):
        with self.lock:
            now = self.clock()
            self._prune(now)
            row = self.challenges.pop(_digest(handle), None) if _match(CHALLENGE, handle) else None
            if not row or not _match(CSRF, csrf) or not hmac.compare_digest(row[0], _digest(csrf)):
                raise AuthError(403, "forbidden")
            if len(self.fail_window) >= 10:
                raise AuthError(429, "busy")
            # Every valid-challenge login attempt takes a slot, even an unknown ID.
            self.fail_window.append(now)
        if not self.verifiers.acquire(blocking=False):
            raise AuthError(429, "busy")
        try:
            principal = self.operators.verify(operator, secret)
        finally:
            self.verifiers.release()
        if not principal:
            raise AuthError(401, "bad_login")
        with self.lock:
            now = self.clock()
            self._prune(now)
            if _match(SESSION, prior):
                self.sessions.pop(_digest(prior), None)
            if len(self.sessions) >= 32:
                raise AuthError(429, "busy")
            handle = _token("poa1_")
            session = LoginSession(principal, _token("pf1_"), now + ABSOLUTE_TTL, now, now, int(self.wall_clock()))
            self.sessions[_digest(handle)] = session
            return handle, session

    def session(self, handle):
        if not _match(SESSION, handle):
            raise AuthError(401, "session_expired")
        with self.lock:
            now = self.clock()
            self._prune(now)
            row = self.sessions.get(_digest(handle))
            if row is None:
                raise AuthError(401, "session_expired")
            row.touched = now
            return row

    def check_csrf(self, session, csrf):
        if not _match(CSRF, csrf) or not hmac.compare_digest(session.csrf, csrf):
            raise AuthError(403, "forbidden")

    def authorize_mutation(self, handle, session, csrf, *, scope=None, require_stepup=False):
        """Linearize admission after body parsing, before calling a stateful service.

        Logout/rotation/expiry which happened before this check invalidates the
        request. Work already admitted may finish; do not hold the auth lock while
        executing database or Agent work. Ordinary password login is not step-up.
        This is staging password reauthentication, not production MFA.
        """
        if not _match(SESSION, handle):
            raise AuthError(401, "session_expired")
        with self.lock:
            now = self.clock()
            self._prune(now)
            if session is None or self.sessions.get(_digest(handle)) is not session:
                raise AuthError(401, "session_expired")
            self.check_csrf(session, csrf)
            if scope is not None and not session.principal.allows(scope):
                raise AuthError(403, "forbidden")
            explicit = (session.reauthenticated_at if session.reauthenticated_at is not None
                        and 0 <= now - session.authenticated <= RECENT_AUTH_TTL else None)
            if require_stepup and explicit is None:
                raise AuthError(403, "reauth_required")
            session.touched = now
            return explicit

    def reauthenticate(self, handle, csrf, secret):
        session = self.session(handle)
        self.check_csrf(session, csrf)
        with self.lock:
            now = self.clock()
            self._prune(now)
            if len(self.fail_window) >= 10:
                raise AuthError(429, "busy")
            self.fail_window.append(now)
        if not self.verifiers.acquire(blocking=False):
            raise AuthError(429, "busy")
        try:
            principal = self.operators.verify(session.principal.operator_id, secret)
        finally:
            self.verifiers.release()
        if principal != session.principal:
            raise AuthError(403, "reauth_failed")
        with self.lock:
            now = self.clock()
            self._prune(now)
            if self.sessions.get(_digest(handle)) is not session:
                raise AuthError(401, "session_expired")
            self.sessions.pop(_digest(handle))
            rotated = _token("poa1_")
            # Preserve the original absolute expiry; never turn reauth into an endless session.
            epoch = int(self.wall_clock())
            replacement = LoginSession(principal, _token("pf1_"), session.expires,
                                       now, now, epoch, epoch)
            self.sessions[_digest(rotated)] = replacement
            return rotated, replacement

    def logout(self, handle):
        if _match(SESSION, handle):
            with self.lock:
                self.sessions.pop(_digest(handle), None)


def main():
    parser = argparse.ArgumentParser(description="Provision a local staging operator (not public signup)")
    parser.add_argument("--file", required=True)
    parser.add_argument("--operator", required=True)
    parser.add_argument("--role", choices=tuple(ROLE_SCOPES), required=True)
    parser.add_argument("--add", action="store_true")
    args = parser.parse_args()
    secret = provision(args.file, args.operator, args.role, args.add)
    print("Operator secret (shown once; do not put in logs or URLs): " + secret)


if __name__ == "__main__":
    main()
