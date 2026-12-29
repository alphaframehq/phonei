#!/usr/bin/env python3
"""Local-only staging helpers. No deployment, external fetch or provider calls."""
import argparse
import configparser
from contextlib import closing
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import shutil
import sqlite3
import stat
import subprocess
import tempfile
import time

MAX_BACKUP_BYTES = 256 * 1024 * 1024
MAX_HEALTH_BYTES = 64 * 1024


def _private(path, directory=False):
    st = Path(path).lstat()
    regular = stat.S_ISDIR(st.st_mode) if directory else stat.S_ISREG(st.st_mode)
    if not regular or stat.S_IMODE(st.st_mode) & 0o077 or (hasattr(os, "getuid") and st.st_uid != os.getuid()):
        raise ValueError("Expected private owner-controlled regular path")
    return st


def _file_sha(path):
    digest = hashlib.sha256()
    with Path(path).open("rb") as stream:
        for chunk in iter(lambda: stream.read(256 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def backup_sqlite(source, destination, *, max_bytes=MAX_BACKUP_BYTES, timeout=30):
    """Consistent single-DB online backup to a NEW private local file.

    Backups contain sensitive state. Use only on expressly approved staging
    DBs/storage; encryption/retention/off-host transfer are separate gates.
    Does not restore, copy to a remote system, or stop/write the source.
    """
    source, destination = Path(source).absolute(), Path(destination).absolute()
    _private(source.parent, directory=True)
    _private(destination.parent, directory=True)
    _private(source)
    if source == destination or not 1 <= timeout <= 120 or not 4096 <= max_bytes <= MAX_BACKUP_BYTES:
        raise ValueError("Invalid backup boundary")
    # O_EXCL refuses files/symlinks and avoids accidental replacement.
    fd = os.open(destination, os.O_CREAT | os.O_EXCL | os.O_WRONLY | getattr(os, "O_NOFOLLOW", 0), 0o600)
    os.close(fd)
    deadline = time.monotonic() + timeout
    try:
        with closing(sqlite3.connect(source.as_uri() + "?mode=ro", uri=True, timeout=2)) as src:
            with closing(sqlite3.connect(destination.as_uri() + "?mode=rw", uri=True, timeout=2)) as dst:
                page_size = src.execute("PRAGMA page_size").fetchone()[0]
                count = src.execute("PRAGMA page_count").fetchone()[0]
                if page_size * count > max_bytes:
                    raise ValueError("Backup exceeds approved budget")
                def progress(_status, _remaining, total):
                    if time.monotonic() >= deadline or total * page_size > max_bytes:
                        raise TimeoutError("Backup exceeded time/size budget")
                src.backup(dst, pages=128, progress=progress, sleep=0.05)
                dst.set_progress_handler(lambda: int(time.monotonic() >= deadline), 1000)
                if dst.execute("PRAGMA quick_check").fetchall() != [("ok",)]:
                    raise ValueError("Backup integrity check failed")
        st = _private(destination)
        if st.st_size > max_bytes or time.monotonic() >= deadline:
            raise ValueError("Backup exceeded approved budget")
        return {"status": "verified_local_snapshot", "size": st.st_size, "sha256": _file_sha(destination)}
    except BaseException:
        destination.unlink(missing_ok=True)
        raise


def _local_get(port, path, max_bytes):
    # Fixed loopback, no proxy/redirect/auth/body, no provider or admin challenge.
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=2)
    try:
        conn.request("GET", path, headers={"Connection": "close", "Accept-Encoding": "identity"})
        response = conn.getresponse()
        try:
            body = response.read(max_bytes + 1)
            if len(body) > max_bytes:
                raise ValueError("Health response exceeds budget")
            return response.status, response.getheader("Content-Type", ""), body
        finally:
            response.close()
    finally:
        conn.close()


def check_health(profile, fetch=_local_get):
    """Liveness only; no session token, provider call, quota or consent mutation."""
    if profile not in ("gateway-only", "staging-full"):
        raise ValueError("Unknown staging profile")
    status, content_type, body = fetch(8080, "/healthz", 4096)
    if (status != 200 or not content_type.lower().startswith("application/json")
            or json.loads(body) != {"service": "phonei", "status": "running"}):
        raise ValueError("Gateway liveness not verified")
    result = {"gateway": "loopback_liveness_verified", "provider_readiness": "not_checked",
              "database_readiness": "not_checked", "admin_auth_readiness": "not_checked"}
    if profile == "staging-full":
        status, content_type, body = fetch(8765, "/admin/", MAX_HEALTH_BYTES)
        if status != 200 or not content_type.lower().startswith("text/html") or b"Phonei" not in body:
            raise ValueError("Admin static liveness not verified")
        result["admin"] = "loopback_static_liveness_verified"
    return result


def _unit(path):
    parser = configparser.ConfigParser(interpolation=None, strict=False)
    parser.optionxform = str
    parser.read_string(path.read_text(encoding="utf-8"))
    return parser["Service"]


def validate_templates(directory):
    root = Path(directory)
    gateway = _unit(root / "phonei-gateway-staging.service")
    admin = _unit(root / "phonei-admin-staging.service")
    for service in (gateway, admin):
        if (service.get("User") != "phonei-staging" or service.get("Group") != "phonei-staging"
                or service.get("NoNewPrivileges") != "yes" or service.get("UMask") != "0077"
                or service.get("ProtectSystem") != "strict" or service.get("StateDirectoryMode") != "0700"
                or service.get("ReadWritePaths") != "/var/lib/phonei"
                or service.get("CapabilityBoundingSet") != "" or service.get("Restart") != "on-failure"
                or service.get("TasksMax") is None or service.get("MemoryMax") is None
                or service.get("ExecStartPre") != '/usr/bin/python3 -c "import sys; sys.exit(0 if sys.version_info[:2] == (3, 12) else 1)"'):
            raise ValueError("Staging service safety invariant failed")
    if (gateway.get("ExecStart") != "/usr/bin/env PORT=8080 PHONEI_SESSION_DB=/var/lib/phonei/sessions.sqlite3 PHONEI_ENABLE_INVITE_ACTIVATION=0 /usr/bin/python3 -B backend/server.py"
            or admin.get("ExecStart") != "/usr/bin/python3 -B -m admin.server --operators-file /etc/phonei-admin/operators.json --session-db /var/lib/phonei/sessions.sqlite3 --audit-db /var/lib/phonei/admin-audit.sqlite3 --port 8765"
            or admin.get("IPAddressDeny") != "any" or admin.get("IPAddressAllow") != "localhost"
            or admin.get("EnvironmentFile") != "/etc/phonei/staging-limits.env"):
        raise ValueError("Staging service boundary failed")
    proxy = (root / "nginx.conf.template").read_text(encoding="utf-8")
    if (re.findall(r"(?m)^\s*listen\s+([^;]+);", proxy) != ["127.0.0.1:8443 ssl"]
            or re.findall(r"(?m)^\s*proxy_pass\s+([^;]+);", proxy) != ["http://127.0.0.1:8080"] * 2
            or any(value not in proxy for value in (
                "location ^~ /admin { return 404; }", "location = /v1/session/activate { return 404; }",
                "location = /healthz { return 404; }", "location / { return 404; }",
                "proxy_next_upstream off;", "client_max_body_size 16k;", "access_log off;",
                "server_name phonei-api.invalid;", "limit_conn phonei_conn_total 16;"))):
        raise ValueError("Proxy allowlist/loopback invariant failed")
    for line in (root / "gateway.env.example").read_text(encoding="utf-8").splitlines():
        if line.startswith(("PHONEI_PROVIDER_KEY=", "PHONEI_PROVIDER_BASE=", "PHONEI_MAIN_MODEL=")) and not line.endswith("="):
            raise ValueError("Example contains populated provider input")
    return {"static_invariants": "verified"}


def optional_syntax(directory):
    """Syntax-only checks on inert units/temp self-signed test certificate.
    No service process, host config write, external download or port activation.
    """
    root = Path(directory).resolve()
    reports = {}
    systemd = shutil.which("systemd-analyze")
    if systemd:
        run = subprocess.run([systemd, "verify", "--man=no",
                              str(root / "phonei-gateway-staging.service"),
                              str(root / "phonei-admin-staging.service")],
                             stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=20)
        if run.returncode:
            raise ValueError("systemd-analyze verify failed (template syntax/environment)")
        reports["systemd"] = "syntax_verified"
    else:
        reports["systemd"] = "tool_unavailable"
    nginx, openssl = shutil.which("nginx"), shutil.which("openssl")
    if nginx and openssl:
        with tempfile.TemporaryDirectory(prefix="phonei-nginx-syntax-") as tmp:
            temp = Path(tmp)
            cert, key = temp / "cert.pem", temp / "key.pem"
            subprocess.run([openssl, "req", "-x509", "-newkey", "ec", "-pkeyopt",
                            "ec_paramgen_curve:prime256v1", "-nodes", "-subj", "/CN=phonei-api.invalid",
                            "-days", "1", "-keyout", str(key), "-out", str(cert)],
                           check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=10)
            proxy = (root / "nginx.conf.template").read_text(encoding="utf-8").replace(
                "/etc/phonei/tls/certificate.pem", str(cert)).replace("/etc/phonei/tls/private-key.pem", str(key))
            full = temp / "nginx.conf"
            full.write_text("pid " + str(temp / "nginx.pid") + ";\nerror_log /dev/null crit;\n"
                            "events {}\nhttp {\nclient_body_temp_path " + str(temp / "body") + ";\n"
                            "proxy_temp_path " + str(temp / "proxy") + ";\n" + proxy + "\n}\n", encoding="utf-8")
            # -t only parses/tests files; never start nginx.
            run = subprocess.run([nginx, "-t", "-p", str(temp) + "/", "-c", str(full)],
                                 stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=10)
            if run.returncode:
                raise ValueError("nginx -t failed (template syntax/environment)")
            reports["nginx"] = "syntax_verified"
    else:
        reports["nginx"] = "tool_unavailable"
    return reports


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="task", required=True)
    check = sub.add_parser("validate")
    check.add_argument("--templates", default=str(Path(__file__).resolve().parent / "staging"))
    check.add_argument("--syntax", action="store_true")
    check = sub.add_parser("health")
    check.add_argument("--profile", choices=("gateway-only", "staging-full"), required=True)
    item = sub.add_parser("backup")
    item.add_argument("--source", required=True)
    item.add_argument("--destination", required=True)
    args = parser.parse_args()
    try:
        if args.task == "validate":
            result = validate_templates(args.templates)
            if args.syntax:
                result.update(optional_syntax(args.templates))
        elif args.task == "health":
            result = check_health(args.profile)
        else:
            result = backup_sqlite(args.source, args.destination)
        print(json.dumps(result, sort_keys=True))
        return 0
    except (ValueError, OSError, sqlite3.Error, subprocess.SubprocessError, http.client.HTTPException,
            configparser.Error, UnicodeError):
        # Do not expose DB paths, contents, headers or tracebacks.
        print(json.dumps({"error": "staging_check_failed"}))
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
