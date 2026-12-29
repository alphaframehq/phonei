"""Render an inert, explicitly opt-in exact streaming ingress review fixture.

Never starts/reloads nginx, changes a deployed service, obtains a cert or
opens a port. The checked-in default template remains deny-by-default.
"""
import argparse
import hashlib
import os
from pathlib import Path
import stat

BASE = Path(__file__).resolve().parent / "staging" / "nginx.conf.template"
REVIEWED_BASE_SHA256 = "a166a62eac06db1054fa2be7745ad85e2d670b686fd152dc4a4e6b901d9eb614"
ZONE_ANCHOR = "limit_conn_zone $server_name zone=phonei_conn_total:1m;\n"
STREAM_ZONES = (
    "limit_conn_zone $binary_remote_addr zone=phonei_stream_conn_ip:1m;\n"
    "limit_conn_zone $server_name zone=phonei_stream_conn_total:1m;\n"
)
ROUTE_ANCHOR = "    # Current admin is local HTTP only with exact Host/Origin and no proxy mode.\n"
STREAM_LOCATION = """    # Opt-in, private exact streaming fixture; not a production ingress activation.
    location = /v1/ai/respond/stream {
        # Reject normalized aliases, encoded separators and query markers.
        if ($request_uri != "/v1/ai/respond/stream") { return 404; }
        limit_except POST { deny all; }

        # location-level limit_conn overrides inheritance: repeat BOTH existing
        # limits, then reserve room for nonstreaming work.
        limit_conn phonei_conn_ip 4;
        limit_conn phonei_conn_total 16;
        limit_conn phonei_stream_conn_ip 1;
        limit_conn phonei_stream_conn_total 2;
        limit_conn_status 429;

        proxy_http_version 1.1;
        proxy_request_buffering on;
        proxy_buffering off;
        proxy_ignore_headers X-Accel-Buffering;
        proxy_cache off;
        proxy_ignore_client_abort off;
        proxy_next_upstream off;
        gzip off;
        proxy_connect_timeout 2s;
        proxy_send_timeout 10s;
        proxy_read_timeout 35s;
        send_timeout 10s;
        proxy_pass http://127.0.0.1:8080;
    }
"""


def render_streaming(source):
    """Fail closed on any changed default template; review and pin changes first."""
    if (not isinstance(source, bytes) or
            hashlib.sha256(source).hexdigest() != REVIEWED_BASE_SHA256):
        raise ValueError("Default ingress template changed; review required")
    text = source.decode("utf-8")
    if (text.count(ZONE_ANCHOR) != 1 or text.count(ROUTE_ANCHOR) != 1
            or "location = /v1/ai/respond/stream" in text):
        raise ValueError("Unexpected ingress template structure")
    return ("# REVIEW FIXTURE ONLY: optional exact stream route; no deployment.\n"
            + text.replace(ZONE_ANCHOR, ZONE_ANCHOR + STREAM_ZONES, 1)
                  .replace(ROUTE_ANCHOR, STREAM_LOCATION + ROUTE_ANCHOR, 1))


def write_local_fixture(path, content):
    """Review output only, confined to a private Linux temporary directory."""
    if not isinstance(content, bytes):
        raise ValueError("Expected fixture bytes")
    path = Path(path).absolute()
    parent = path.parent
    # Never follow symlinked directories, target a production path or overwrite.
    resolved = parent.resolve(strict=True)
    if (resolved != parent or not resolved.is_relative_to(Path("/tmp"))
            or resolved == Path("/tmp")):
        raise ValueError("Review output must be under /tmp")
    info = parent.lstat()
    if (not stat.S_ISDIR(info.st_mode) or stat.S_IMODE(info.st_mode) & 0o077
            or info.st_uid != os.getuid()):
        raise ValueError("Review directory must be private and owned")
    fd = os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY | os.O_NOFOLLOW, 0o600)
    with os.fdopen(fd, "wb") as stream:
        stream.write(content)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--enable-local-stream-fixture", action="store_true",
                        help="Explicit review-only configuration output; not activation")
    args = parser.parse_args()
    if not args.enable_local_stream_fixture:
        parser.error("Explicit local fixture opt-in is required")
    value = render_streaming(BASE.read_bytes()).encode("utf-8")
    try:
        write_local_fixture(args.output,value)
    except (OSError, ValueError):
        parser.exit(1, "Review fixture output requires a new file in an owned private /tmp directory.\n")


if __name__ == "__main__":
    main()
