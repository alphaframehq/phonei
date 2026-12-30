#!/usr/bin/env python3
"""Boot a verified Phonei staging bundle against a synthetic loopback TLS provider."""

import argparse
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
import http.client
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import secrets
import shutil
import socket
import ssl
import subprocess
import sys
import tarfile
import tempfile
import threading
import time
from uuid import uuid4


LOOPBACK = "127.0.0.1"
PROMPT = "Say hello in one word."
ANSWER = "Hello."
MAX_RESPONSE_BYTES = 262144


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def command(argv, cwd, env, label):
    result = subprocess.run(
        argv, cwd=cwd, env=env, capture_output=True, check=False, timeout=15
    )
    require(result.returncode == 0, label + " failed.")
    return result.stdout.decode("utf-8")


def loopback_port():
    with socket.socket() as listener:
        listener.bind((LOOPBACK, 0))
        return listener.getsockname()[1]


@contextmanager
def process(argv, cwd, env):
    child = subprocess.Popen(
        argv, cwd=cwd, env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL
    )
    try:
        yield child
    finally:
        if child.poll() is None:
            child.terminate()
            try:
                child.wait(timeout=5)
            except subprocess.TimeoutExpired:
                child.kill()
                child.wait(timeout=5)


def request(port, path, body=None, token=None, method="GET"):
    headers = {"Connection": "close"}
    if token is not None:
        headers["Authorization"] = "Bearer " + token
    data = None
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode("utf-8")
    conn = http.client.HTTPConnection(LOOPBACK, port, timeout=3)
    try:
        conn.request(method, path, body=data, headers=headers)
        with conn.getresponse() as response:
            data = response.read(MAX_RESPONSE_BYTES + 1)
            require(len(data) <= MAX_RESPONSE_BYTES, "HTTP response exceeded the test limit.")
            return response.status, data
    finally:
        conn.close()


def wait_for_service(child, port, path, label):
    deadline = time.monotonic() + 12
    while time.monotonic() < deadline:
        require(child.poll() is None, f"{label} exited during startup.")
        try:
            if request(port, path)[0] == 200:
                return
        except (OSError, http.client.HTTPException):
            pass
        time.sleep(0.1)
    raise RuntimeError(f"{label} did not respond on loopback.")


@contextmanager
def fake_provider(directory):
    openssl = shutil.which("openssl")
    require(openssl is not None, "OpenSSL is required for the synthetic HTTPS fixture.")
    cert = directory / "provider-fixture.pem"
    key = directory / "provider-fixture.key"
    command(
        [openssl, "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:P-256",
         "-noenc", "-days", "1", "-subj", "/CN=Phonei synthetic fixture",
         "-addext", f"subjectAltName=IP:{LOOPBACK}", "-out", str(cert), "-keyout", str(key)],
        directory, {"LANG": "C.UTF-8"}, "Synthetic TLS setup",
    )
    provider_key = secrets.token_urlsafe(24)
    calls = []

    class ProviderHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def setup(self):
            super().setup()
            self.connection.settimeout(3)

        def log_message(self, *_args):
            pass

        def do_POST(self):
            valid = False
            try:
                length = int(self.headers.get("Content-Length", "0"))
                if 0 < length <= 16384:
                    payload = json.loads(self.rfile.read(length))
                    valid = (
                        self.path == "/v1/chat/completions"
                        and self.headers.get("Authorization") == "Bearer " + provider_key
                        and payload["model"] == "synthetic-model"
                        and payload["messages"][-1] == {"role": "user", "content": PROMPT}
                    )
            except (ValueError, KeyError, IndexError, TypeError, OSError):
                pass
            calls.append(valid)
            result = {"error": "fixture"}
            if valid:
                result = {"choices": [{
                    "finish_reason": "stop",
                    "message": {"role": "assistant", "content": ANSWER},
                }]}
            data = json.dumps(result).encode("utf-8")
            self.send_response(200 if valid else 400)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

    with ThreadingHTTPServer((LOOPBACK, 0), ProviderHandler) as server:
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.load_cert_chain(cert, key)
        server.socket = tls.wrap_socket(server.socket, server_side=True)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield f"https://{LOOPBACK}:{server.server_port}/v1", cert, provider_key, calls
        finally:
            server.shutdown()
            thread.join(timeout=5)


def load_verified_bundle(repo, commit, profile, root):
    sys.path.insert(0, str(repo / "infra"))
    from build_runtime import PROFILES, build, verify

    archive = root / "runtime.tar.gz"
    built = build(repo, commit, profile, archive)
    verify(archive, commit, profile, built["sha256"])
    runtime = root / "runtime"
    # Write only the verified, fixed allowlist into a new private test directory.
    with tarfile.open(archive, "r:gz") as bundle:
        for relative in PROFILES[profile]:
            destination = runtime / relative
            destination.parent.mkdir(parents=True, exist_ok=True)
            with bundle.extractfile(relative) as member:
                destination.write_bytes(member.read())
    return runtime, built["sha256"]


def check_gateway(port, backend, env, calls):
    status_path = "/v1/session/status"
    ai_path = "/v1/ai/respond"
    session_cli = [sys.executable, "-B", "session_store.py"]
    output = command([*session_cli, "issue", "--ttl-hours", "1"], backend, env, "Session issuance")
    values = dict(line.split(": ", 1) for line in output.splitlines())
    install_id, token = values["Installation ID"], values["Access token (shown once)"]
    prompt = {"text": PROMPT, "language": "Auto", "request_id": str(uuid4())}

    require(request(port, "/admin/")[0] == 404, "Gateway should not serve Admin.")
    require(request(port, "/v1/session/activate", {}, method="POST")[0] == 404,
            "Unconfigured invitation activation should be disabled.")
    require(request(port, status_path)[0] == 401, "Session status should require authorization.")
    require(request(port, ai_path, prompt, method="POST")[0] == 401,
            "Inference should require authorization.")
    code, body = request(port, status_path, token=token)
    require(code == 200, "New session status did not load.")
    status = json.loads(body)
    require(status["status"] == "active", "New session was not active.")
    require(status["remaining_calls"] == 1, "Initial session quota was incorrect.")
    now = datetime.now(timezone.utc)
    expires = datetime.fromisoformat(status["expires_at"])
    require(now < expires <= now + timedelta(hours=1), "Session expiry did not match its configured TTL.")
    require(not calls, "Read-only or unauthorized requests reached the provider.")

    code, body = request(port, ai_path, prompt, token, "POST")
    require(code == 200, f"Authorized inference returned HTTP {code} (fixture calls: {len(calls)}).")
    require(json.loads(body) == {"request_id": prompt["request_id"], "text": ANSWER},
            "Authorized response did not match the mock provider.")
    require(request(port, ai_path, prompt, token, "POST")[0] == 409,
            "Duplicate request ID should not be dispatched again.")
    newer_prompt = {**prompt, "request_id": str(uuid4())}
    require(request(port, ai_path, newer_prompt, token, "POST")[0] == 429,
            "A spent session quota should prevent a new request.")
    code, body = request(port, status_path, token=token)
    require(code == 200 and json.loads(body)["remaining_calls"] == 0, "Remaining calls did not reflect the reservation.")

    command([*session_cli, "revoke", install_id], backend, env, "Session revocation")
    require(request(port, status_path, token=token)[0] == 401,
            "Revoked session should have no access to status.")
    require(request(port, ai_path, newer_prompt, token, "POST")[0] == 401,
            "Revoked session should have no access to inference.")
    require(calls == [True], "Expected exactly one valid synthetic provider call.")

    output = command([*session_cli, "issue", "--ttl-hours", "1"], backend, env, "Recovery test session")
    active_token = dict(line.split(": ", 1) for line in output.splitlines())["Access token (shown once)"]
    code, body = request(port, status_path, token=active_token)
    require(code == 200, "Recovery test session is unavailable.")
    return token, active_token, json.loads(body)


def check_restore(runtime, state, backend, env, revoked, active, expected, calls):
    # Restore to a clean, private fixture DB and boot a separate gateway from it.
    sys.path.insert(0, str(runtime / "infra"))
    from staging_tools import backup_sqlite

    source = Path(env["PHONEI_SESSION_DB"])
    snapshot = state / "gateway-backup.sqlite3"
    restored = state / "gateway-restored.sqlite3"
    backup_sqlite(source, snapshot, timeout=10)
    backup_sqlite(snapshot, restored, timeout=10)
    port = loopback_port()
    restore_env = {**env, "PORT": str(port), "PHONEI_SESSION_DB": str(restored)}
    with process([sys.executable, "-B", "server.py"], backend, restore_env) as gateway:
        wait_for_service(gateway, port, "/healthz", "Restored gateway")
        status_path = "/v1/session/status"
        code, body = request(port, status_path, token=active)
        require(code == 200 and json.loads(body) == expected,
                "Restored active session or its quota differed from the snapshot.")
        require(request(port, status_path, token=revoked)[0] == 401,
                "The restored snapshot admitted a revoked session.")
        require(calls == [True], "Restore checks unexpectedly contacted the provider.")
    print("PHONEI_STAGING_SQLITE_RESTORE_PASS")


def check_admin(backend, state, env):
    operators = state / "operators.json"
    command([sys.executable, "-B", "-m", "admin.security", "--file", str(operators),
             "--operator", "test-owner", "--role", "owner"], backend, env, "Synthetic Admin identity")
    port = loopback_port()
    args = [sys.executable, "-B", "-m", "admin.server", "--operators-file", str(operators),
            "--session-db", str(state / "sessions.sqlite3"), "--audit-db", str(state / "legacy-audit.sqlite3"),
            "--port", str(port), "--daily-calls", "1", "--install-daily-calls", "1"]
    with process(args, backend, env) as admin:
        wait_for_service(admin, port, "/admin/", "Admin")
        require(request(port, "/admin/api/overview")[0] == 401, "Anonymous Admin overview should be blocked.")


def run(repo, commit, profile):
    with tempfile.TemporaryDirectory(prefix="phonei-bundle-smoke-") as directory:
        root = Path(directory)
        runtime, digest = load_verified_bundle(repo, commit, profile, root)
        state = root / "state"
        state.mkdir(mode=0o700)
        (state / "sessions.sqlite3").touch(mode=0o600, exist_ok=False)
        backend = runtime / "backend"
        port = loopback_port()
        # Dedicating the environment to mock values prevents inheriting real provider settings.
        env = {"LANG": "C.UTF-8"}
        with fake_provider(state) as (base, cert, provider_key, calls):
            gateway_env = {
                **env,
                "SSL_CERT_FILE": str(cert),
                "PHONEI_PROVIDER_BASE": base,
                "PHONEI_PROVIDER_KEY": provider_key,
                "PHONEI_MAIN_MODEL": "synthetic-model",
                "PHONEI_SESSION_DB": str(state / "sessions.sqlite3"),
                "PHONEI_DAILY_CALLS": "1",
                "PHONEI_INSTALL_DAILY_CALLS": "1",
                "PHONEI_ENABLE_INVITE_ACTIVATION": "0",
                "PORT": str(port),
            }
            with process([sys.executable, "-B", "server.py"], backend, gateway_env) as gateway:
                wait_for_service(gateway, port, "/healthz", "Gateway")
                restored = check_gateway(port, backend, gateway_env, calls)
                check_restore(runtime, state, backend, gateway_env, *restored, calls)
                if profile == "staging-full":
                    check_admin(backend, state, env)

        print(json.dumps({"status": "passed", "commit": commit, "profile": profile, "bundle_sha256": digest}))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--commit", required=True, help="Exact commit to test")
    parser.add_argument("--profile", choices=("gateway-only", "staging-full"), default="staging-full")
    args = parser.parse_args()
    try:
        run(args.repo.resolve(), args.commit, args.profile)
    except RuntimeError as error:
        parser.exit(1, f"Staging bundle acceptance failed: {error}\n")
    except (OSError, ValueError, KeyError, ImportError, http.client.HTTPException, subprocess.SubprocessError):
        parser.exit(1, "Staging bundle acceptance failed while building, starting, or reading a fixture.\n")


if __name__ == "__main__":
    main()
