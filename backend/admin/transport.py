"""Opt-in private TLS transport for a dedicated HTTPS admin reverse proxy.

This authenticates only the upstream proxy connection, not human operators.
No public bind, forwarded identity, or plaintext fallback is provided.
"""
import hashlib
import hmac
import os
import re
import ssl
import stat

from .security import private_parent

HANDSHAKE_TIMEOUT = 5
_DNS_LABEL = re.compile(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
_PIN = re.compile(r"[0-9a-f]{64}")


def https_host(origin):
    """Require canonical ASCII DNS HTTPS origin at default port, no URL extras."""
    if not isinstance(origin, str) or not origin.startswith("https://"):
        raise ValueError("Invalid dedicated HTTPS origin")
    host = origin[len("https://"):]
    labels = host.split(".")
    if (not 1 <= len(host) <= 253 or len(labels) < 2
            or any(not _DNS_LABEL.fullmatch(label) for label in labels)
            # Reject numeric/ambiguous IP-style terminal labels and loopback names.
            or not labels[-1][0].isalpha() or labels[-1] == "localhost"):
        raise ValueError("Invalid dedicated HTTPS origin")
    return host


def _private_pem(path):
    """Configured PEM files must be regular, private, owned and non-symlinks."""
    path = private_parent(path)
    st = path.lstat()
    if (not stat.S_ISREG(st.st_mode) or stat.S_IMODE(st.st_mode) & 0o077
            or hasattr(os, "getuid") and st.st_uid != os.getuid()
            or not 1 <= st.st_size <= 128 * 1024):
        raise ValueError("Invalid private Admin TLS file")
    return str(path)


class ProtectedTransport:
    def __init__(self, origin, certificate, private_key, proxy_ca, proxy_sha256):
        self.expected_host = https_host(origin)
        self.origin = origin
        if not isinstance(proxy_sha256, str) or not _PIN.fullmatch(proxy_sha256):
            raise ValueError("Invalid proxy certificate SHA256")
        self._pin = bytes.fromhex(proxy_sha256)
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.minimum_version = ssl.TLSVersion.TLSv1_2
        context.verify_mode = ssl.CERT_REQUIRED
        context.options |= ssl.OP_NO_TICKET
        context.num_tickets = 0
        # No ambient system CA trust and no interactive PEM passphrase prompt.
        context.load_verify_locations(cafile=_private_pem(proxy_ca))
        context.load_cert_chain(_private_pem(certificate), _private_pem(private_key),
                                password=lambda: "")
        self._context = context

    def accept(self, request):
        # Run inside the existing bounded HTTP worker, not the accept loop.
        request.settimeout(HANDSHAKE_TIMEOUT)
        connection = self._context.wrap_socket(request, server_side=True,
                                               do_handshake_on_connect=False)
        try:
            connection.do_handshake()
            leaf = connection.getpeercert(binary_form=True)
            if not leaf or not hmac.compare_digest(hashlib.sha256(leaf).digest(), self._pin):
                raise ssl.SSLError("Untrusted proxy")
            return connection
        except BaseException:
            connection.close()
            raise
