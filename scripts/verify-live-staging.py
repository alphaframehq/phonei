#!/usr/bin/env python3
"""Exercise an already provisioned, explicitly approved Phonei HTTPS staging gateway."""
import argparse
import http.client
import json
import os
import re
import ssl
from urllib.parse import urlsplit
from uuid import uuid4

MAX_REPLY_BYTES = 128 * 1024
TOKEN = re.compile(r"[A-Za-z0-9._~-]{16,512}")


def stage_origin(value):
    try:
        url = urlsplit(value)
        port = url.port or 443
    except ValueError:
        raise ValueError("Configure an approved HTTPS gateway origin.") from None
    if (url.scheme != "https" or not url.hostname or url.username is not None or url.password is not None
            or url.path not in ("", "/") or url.query or url.fragment):
        raise ValueError("Configure an approved HTTPS gateway origin.")
    return url.hostname, port


def exchange(origin, method, path, token=None, payload=None):
    """One HTTPS request with platform trust and no ambient proxy or redirect."""
    tls = ssl.create_default_context()
    host, port = origin
    headers = {"Accept": "application/json"}
    data = None
    if token is not None:
        headers["Authorization"] = "Bearer " + token
    if payload is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(payload).encode("utf-8")
    connection = http.client.HTTPSConnection(host, port, context=tls, timeout=15)
    try:
        connection.request(method, path, body=data, headers=headers)
        with connection.getresponse() as response:
            if response.status >= 300:
                raise ValueError(f"{method} {path} returned HTTP {response.status}.")
            if response.headers.get_content_type() != "application/json":
                raise ValueError(f"{method} {path} did not return JSON.")
            body = response.read(MAX_REPLY_BYTES + 1)
            if len(body) > MAX_REPLY_BYTES:
                raise ValueError(f"{method} {path} exceeded the response limit.")
        result = json.loads(body)
        if not isinstance(result, dict):
            raise ValueError(f"{method} {path} did not return an object.")
        return result
    finally:
        connection.close()


def verify(origin, token, live_reply):
    status = exchange(origin, "GET", "/v1/session/status", token)
    calls = status.get("remaining_calls")
    if status.get("status") != "active" or type(calls) is not int or calls < 0:
        raise ValueError("The staging installation session is not active.")
    if not live_reply:
        print("PHONEI_LIVE_STAGING_PASS tls=true session=true reply=not_requested")
        return
    if calls == 0:
        raise ValueError("The staging installation has no remaining call allowance.")
    request_id = str(uuid4())
    reply = exchange(origin, "POST", "/v1/ai/respond", token, {
        "text": "This is a staging connectivity check. Reply with a short hello.",
        "language": "English",
        "request_id": request_id,
    })
    text = reply.get("text")
    if reply.get("request_id") != request_id or not isinstance(text, str) or not text.strip() or token in text:
        raise ValueError("The staging response did not match the approved request contract.")
    print("PHONEI_LIVE_STAGING_PASS tls=true session=true reply=verified")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--one-live-reply", action="store_true",
                        help="Authorize one fixed synthetic prompt through the configured staging provider.")
    args = parser.parse_args()
    origin = os.environ.get("PHONEI_STAGING_GATEWAY_ORIGIN", "")
    token = os.environ.get("PHONEI_STAGING_INSTALLATION_TOKEN", "")
    if not TOKEN.fullmatch(token):
        parser.exit(2, "Configure the approved staging installation token in the environment.\n")
    try:
        verify(stage_origin(origin), token, args.one_live_reply)
    except (OSError, http.client.HTTPException, json.JSONDecodeError, UnicodeError, RecursionError):
        parser.exit(1, "Staging verification failed during HTTPS transport or decoding.\n")
    except ValueError as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
