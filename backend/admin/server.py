"""Independent loopback Admin service; optional authenticated private TLS upstream."""
import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import re
import socket
import sqlite3
import threading
from urllib.parse import parse_qs, urlsplit

from .security import AuthError, AuthState, CHALLENGE_TTL, ABSOLUTE_TTL, Operators
from .service import AdminService, ServiceError
from .transport import ProtectedTransport

MAX_BODY = 4096
LOGIN_COOKIE = "phonei_admin_challenge"
SESSION_COOKIE = "phonei_admin_session"
SECURE_LOGIN_COOKIE = "__Host-phonei_admin_challenge"
SECURE_SESSION_COOKIE = "__Host-phonei_admin_session"
API = "/admin/api/v1"
STATIC = Path(__file__).resolve().parent / "static"
FILES = {
    "/admin/": ("index.html", "text/html; charset=utf-8"),
    "/admin/static/style.css": ("style.css", "text/css; charset=utf-8"),
    "/admin/static/app.js": ("app.js", "text/javascript; charset=utf-8"),
    "/admin/static/i18n.js": ("i18n.js", "text/javascript; charset=utf-8"),
    "/admin/static/agent.js": ("agent.js", "text/javascript; charset=utf-8"),
}
SECURITY_HEADERS = {
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff",
    "X-Frame-Options": "DENY",
    "Referrer-Policy": "no-referrer",
    "Permissions-Policy": "camera=(), microphone=(), geolocation=()",
    "Cross-Origin-Resource-Policy": "same-origin",
    "Cross-Origin-Opener-Policy": "same-origin",
    "Content-Security-Policy": (
        "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; "
        "img-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'"
    ),
}


def cookie(name, value, ttl, protected=False):
    scope = "Path=/; Secure" if protected else "Path=/admin"
    return f"{name}={value}; Max-Age={ttl}; {scope}; HttpOnly; SameSite=Strict"


class AdminServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = False

    def __init__(self, port, auth, service, agent=None, *, transport=None):
        self.auth, self.service = auth, service
        self.agent = agent
        self.slots = threading.BoundedSemaphore(16)
        if transport is not None and not isinstance(transport, ProtectedTransport):
            raise ValueError("Invalid Admin transport")
        self.transport = transport
        # Always private loopback. Protected mode admits only a pinned mTLS proxy.
        super().__init__(("127.0.0.1", port), AdminHandler)
        self.expected_host = transport.expected_host if transport else f"127.0.0.1:{self.server_port}"
        self.origin = transport.origin if transport else "http://" + self.expected_host
        self.login_cookie = SECURE_LOGIN_COOKIE if transport else LOGIN_COOKIE
        self.session_cookie = SECURE_SESSION_COOKIE if transport else SESSION_COOKIE

    def process_request(self, request, client_address):
        if not self.slots.acquire(blocking=False):
            self.shutdown_request(request)
            return
        try:
            super().process_request(request, client_address)
        except BaseException:
            self.slots.release()
            raise

    def process_request_thread(self, request, client_address):
        try:
            if self.transport is not None:
                try:
                    request = self.transport.accept(request)
                except (OSError, ValueError):
                    self.shutdown_request(request)
                    return
            super().process_request_thread(request, client_address)
        finally:
            self.slots.release()

    def handle_error(self, request, client_address):
        # No stack trace, request path, credentials or raw headers in logs.
        pass


class AdminHandler(BaseHTTPRequestHandler):
    server_version = "PhoneiAdmin"
    sys_version = ""
    protocol_version = "HTTP/1.0"

    def setup(self):
        self.request.settimeout(5)
        super().setup()

    def log_message(self, format, *args):
        pass

    def _values(self, name):
        return self.headers.get_all(name, [])

    def _header(self, name):
        values = self._values(name)
        if len(values) > 1:
            raise ServiceError(400, "invalid_request")
        return values[0] if values else None

    def _send(self, status, data, content_type, cookies=()):
        self.close_connection = True
        self.send_response(status)
        for key, value in SECURITY_HEADERS.items():
            self.send_header(key, value)
        if self.server.transport is not None:
            self.send_header("Strict-Transport-Security", "max-age=31536000")
        self.send_header("Connection", "close")
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        for value in cookies:
            self.send_header("Set-Cookie", value)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def _json(self, status, data, cookies=()):
        body = json.dumps(data, ensure_ascii=True, separators=(",", ":"), allow_nan=False).encode()
        self._send(status, body, "application/json; charset=utf-8", cookies)

    def send_error(self, code, message=None, explain=None):
        self._json(code, {"error": "invalid_request"})

    def _check_boundary(self, write):
        if self.client_address[0] != "127.0.0.1" or self._values("Host") != [self.server.expected_host]:
            raise ServiceError(403, "forbidden")
        # Host/Origin are fixed configuration, never inferred from proxy headers.
        # Even a mutually authenticated upstream must strip forwarded metadata.
        if any(self._values(k) for k in ("Forwarded", "X-Forwarded-Host", "X-Forwarded-Proto", "X-Forwarded-For")):
            raise ServiceError(403, "forbidden")
        if self.server.transport is not None and any(
                name.lower().startswith(("x-forwarded-", "x-original-", "x-rewrite-", "x-authenticated-",
                                         "x-ssl-", "proxy-"))
                or name.lower() in ("x-real-ip", "remote-user", "x-remote-user", "x-client-cert")
                for name in self.headers.keys()):
            raise ServiceError(403, "forbidden")
        origin = self._header("Origin")
        if (write and origin != self.server.origin) or (origin is not None and origin != self.server.origin):
            raise ServiceError(403, "forbidden")
        if self._values("Transfer-Encoding") or self._values("Expect"):
            raise ServiceError(400, "invalid_request")
        if not write and self._header("Content-Length") not in (None, "0"):
            raise ServiceError(400, "invalid_request")

    def _route(self):
        if not self.path.startswith("/") or self.path.startswith("//") or len(self.path)>512:
            raise ServiceError(400, "invalid_request")
        parts = urlsplit(self.path)
        if parts.scheme or parts.netloc or parts.fragment:
            raise ServiceError(400, "invalid_request")
        return parts.path, parts.query

    def _cookie(self, name):
        header = self._header("Cookie")
        if header is None:
            return None
        if len(header)>4096:
            raise ServiceError(400, "invalid_request")
        results = []
        for part in header.split(";"):
            key, sep, value = part.strip().partition("=")
            if sep and key == name:
                results.append(value)
        if len(results)>1:
            raise ServiceError(400, "invalid_request")
        return results[0] if results else None

    def _set_cookie(self, name, value, ttl):
        return cookie(name, value, ttl, self.server.transport is not None)

    def _session(self, csrf=False):
        handle = self._cookie(self.server.session_cookie)
        auth = self.server.auth
        session = auth.session(handle)
        if csrf:
            auth.check_csrf(session, self._header("X-CSRF-Token"))
        return handle, session

    @staticmethod
    def _public_session(session):
        return {"operator": session.principal.public(), "csrf": session.csrf}

    def _body(self):
        if self._values("Content-Type") != ["application/json"]:
            raise ServiceError(415, "invalid_request")
        length = self._header("Content-Length")
        if length is None or not re.fullmatch(r"[0-9]{1,5}", length):
            raise ServiceError(400, "invalid_request")
        size = int(length)
        if not 1 <= size <= MAX_BODY:
            raise ServiceError(413, "invalid_request")
        data = self.rfile.read(size)
        if len(data) != size:
            raise ServiceError(400, "invalid_request")
        def no_duplicates(pairs):
            result = {}
            for key,value in pairs:
                if key in result:
                    raise ValueError("duplicate field")
                result[key]=value
            return result
        value = json.loads(data, object_pairs_hook=no_duplicates)
        if not isinstance(value, dict):
            raise ServiceError(400, "invalid_request")
        return value

    def _get(self):
        self._check_boundary(False)
        path, query = self._route()
        if path in FILES and not query:
            name, content_type = FILES[path]
            self._send(200, (STATIC / name).read_bytes(), content_type)
            return
        if path == API+"/auth/challenge" and not query:
            handle, csrf = self.server.auth.challenge()
            self._json(200, {"csrf": csrf}, (self._set_cookie(self.server.login_cookie, handle, CHALLENGE_TTL),))
            return
        _, session = self._session()
        principal = session.principal
        service = self.server.service
        if path == API+"/auth/session" and not query:
            self._json(200, self._public_session(session))
        elif path == API+"/overview" and not query:
            self._json(200, service.overview(principal))
        elif path == API+"/audit" and not query:
            self._json(200, service.audit(principal))
        elif path == API+"/installations":
            params = parse_qs(query, keep_blank_values=True, strict_parsing=True, max_num_fields=1) if query else {}
            if params and (set(params)!={"cursor"} or len(params["cursor"])!=1 or not params["cursor"][0]):
                raise ServiceError(400, "invalid_request")
            self._json(200, service.installations(principal, params.get("cursor",[None])[0]))
        else:
            raise ServiceError(404, "invalid_request")

    def _post(self):
        self._check_boundary(True)
        path, query = self._route()
        if query:
            raise ServiceError(400, "invalid_request")
        if path == API+"/auth/login":
            data = self._body()
            if set(data)!={"operator","password"} or not all(isinstance(v,str) for v in data.values()):
                raise ServiceError(400, "invalid_request")
            handle, session = self.server.auth.login(
                self._cookie(self.server.login_cookie), self._header("X-CSRF-Token"),
                data["operator"], data["password"], self._cookie(self.server.session_cookie))
            self._json(200, self._public_session(session), (
                self._set_cookie(self.server.session_cookie, handle, ABSOLUTE_TTL),
                self._set_cookie(self.server.login_cookie, "", 0)))
            return
        handle, session = self._session(csrf=True)
        data = self._body()
        if path == API+"/auth/logout" and not data:
            self.server.auth.logout(handle)
            self._json(200, {"ok": True}, (self._set_cookie(self.server.session_cookie, "", 0),))
        elif path == API+"/auth/reauth" and set(data)=={"password"} and isinstance(data["password"],str):
            rotated, replacement = self.server.auth.reauthenticate(handle, self._header("X-CSRF-Token"), data["password"])
            remaining = max(1, int(replacement.expires-self.server.auth.clock()))
            self._json(200, self._public_session(replacement), (self._set_cookie(self.server.session_cookie,rotated,remaining),))
        elif path.startswith(API+"/agent/"):
            if self._values("Authorization"):
                raise ServiceError(400, "invalid_request")
            if self.server.agent is None:
                raise ServiceError(404, "agent_unavailable")
            route = path[len(API+"/agent/"):]
            # Body parsing may outlive a logout or rotation on another request.
            stepup = self.server.auth.authorize_mutation(
                handle, session, self._header("X-CSRF-Token"))
            status, result = self.server.agent.handle(
                route, json.dumps(data, separators=(",", ":"), allow_nan=False).encode("utf-8"),
                principal=session.principal, csrf_verified=True,
                reauthenticated_at=stepup)
            self._json(status, result)
        elif path == API+"/installations/revoke" and set(data)=={"installation_id","confirm"}:
            self.server.auth.authorize_mutation(
                handle, session, self._header("X-CSRF-Token"),
                scope="revoke", require_stepup=True)
            self._json(200, self.server.service.revoke(session.principal, data["installation_id"], data["confirm"]))
        else:
            raise ServiceError(400, "invalid_request")

    def _dispatch(self, method):
        try:
            method()
        except (ServiceError, AuthError) as exc:
            self._json(exc.status, {"error": exc.code})
        except (ValueError, TypeError, UnicodeError, RecursionError):
            self._json(400, {"error": "invalid_request"})
        except (OSError, sqlite3.Error):
            self._json(503, {"error": "busy"})

    def do_GET(self):
        self._dispatch(self._get)

    def do_POST(self):
        self._dispatch(self._post)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--operators-file", required=True)
    parser.add_argument("--session-db", required=True)
    parser.add_argument("--audit-db", required=True)
    parser.add_argument("--provider-status-file")
    parser.add_argument("--agent-grants-file", help="Private explicit named staging Agent grants (optional)")
    parser.add_argument("--agent-demo-pool-file", help="Optional private data-only demo pool manifest, no provider")
    parser.add_argument("--agent-tenant", default="staging", help="Configured tenant for the entire private session/admin DB (and Agent if enabled)")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--https-origin", help="Dedicated canonical HTTPS admin DNS origin")
    parser.add_argument("--tls-cert", help="Private upstream server certificate PEM file")
    parser.add_argument("--tls-key", help="Private upstream server key PEM file")
    parser.add_argument("--proxy-client-ca", help="Dedicated upstream proxy client CA PEM file")
    parser.add_argument("--proxy-client-sha256", help="Exact SHA256 of authorized proxy client leaf DER")
    parser.add_argument("--daily-calls", type=int, default=int(os.getenv("PHONEI_DAILY_CALLS", "100")))
    parser.add_argument("--install-daily-calls", type=int, default=int(os.getenv("PHONEI_INSTALL_DAILY_CALLS", "20")))
    args = parser.parse_args()
    if not 1024 <= args.port <= 65535:
        parser.error("Choose a non-privileged loopback port")
    tls = (args.https_origin, args.tls_cert, args.tls_key, args.proxy_client_ca, args.proxy_client_sha256)
    if any(v is not None for v in tls) and not all(tls):
        parser.error("Protected Admin transport requires all five TLS options")
    try:
        transport = ProtectedTransport(*tls) if all(tls) else None
        operators = Operators.load(args.operators_file)
        service = AdminService(args.session_db, args.audit_db, args.daily_calls,
                               args.install_daily_calls, args.provider_status_file, tenant_id=args.agent_tenant)
        agent = None
        if args.agent_grants_file:
            from .agent_setup import AgentAccess
            agent = AgentAccess(service.store, args.agent_grants_file, args.agent_tenant,
                                args.agent_demo_pool_file)
        elif args.agent_demo_pool_file:
            raise ValueError("Agent preview requires explicit operator grants")
        with AdminServer(args.port, AuthState(operators), service, agent, transport=transport) as server:
            mode = "Private mTLS Admin upstream (not an ingress)" if transport else "Private staging Admin"
            print(f"{mode}: {server.origin}/admin/", flush=True)
            server.serve_forever()
    except KeyboardInterrupt:
        return
    except (OSError, ValueError, TypeError, RecursionError, sqlite3.Error):
        parser.exit(1, "Admin startup failed; check private operator and database configuration.\n")


if __name__ == "__main__":
    main()
