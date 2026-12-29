"""Private gateway upstream streaming transport, no redirects or retries."""
from http.client import HTTPException
import json
import select
import socket
import threading
import time
from urllib.parse import urlsplit

from stream_protocol import (MAX_READ_CHUNK, MAX_UPSTREAM_BYTES, PROFILES,
                             StreamFault)
from stream_connect import DeadlineHTTPSConnection

ACTIVE_ACCESS_INTERVAL_SECONDS = 1


def validate_stream_target(base, target, profile):
    if profile not in PROFILES or target.profile not in ("chat_legacy", "chat_modern"):
        raise ValueError("Unsupported streaming provider profile")
    endpoint = base + target.path
    parsed = urlsplit(endpoint)
    if (parsed.scheme != "https" or not parsed.hostname or parsed.username is not None
            or parsed.password is not None or parsed.query or parsed.fragment
            or any(ord(c) <= 32 or ord(c) >= 127 or c == "\\" for c in endpoint)
            or not parsed.path.startswith("/") or parsed.path.startswith("//")):
        raise ValueError("Invalid streaming provider endpoint")
    if parsed.port is not None and not 1 <= parsed.port <= 65535:
        raise ValueError("Invalid streaming provider port")
    if profile == "openrouter_chat" and base != "https://openrouter.ai/api/v1":
        raise ValueError("OpenRouter stream profile requires its exact HTTPS API base")
    if parsed.hostname.rstrip(".") in ("openrouter.ai","www.openrouter.ai") and (
            profile != "openrouter_chat" or base != "https://openrouter.ai/api/v1"):
        raise ValueError("OpenRouter requires its exact explicit stream profile")
    return parsed


def _validate_response(response):
    if response.status != 200:
        raise StreamFault("rate_limit" if response.status == 429 else
                          "timeout" if response.status in (408,504) else "unavailable")
    headers = response.headers
    types = headers.get_all("Content-Type", [])
    params = headers.get_params(header="Content-Type") or []
    if (len(types) != 1 or headers.get_content_type() != "text/event-stream"
            or len(params) > 2 or len(params) == 2
            and (params[1][0].lower() != "charset"
                 or not isinstance(params[1][1],str) or params[1][1].lower() != "utf-8")):
        raise StreamFault("invalid")
    encodings = headers.get_all("Content-Encoding", [])
    if encodings and (len(encodings) != 1 or encodings[0].lower() != "identity"):
        raise StreamFault("invalid")
    lengths = headers.get_all("Content-Length", [])
    transfers = headers.get_all("Transfer-Encoding", [])
    if transfers and (lengths or len(transfers) != 1 or transfers[0].lower() != "chunked"):
        raise StreamFault("invalid")
    if lengths:
        if (len(lengths) != 1 or not lengths[0].isascii() or not lengths[0].isdigit()
                or len(lengths[0]) > 6 or not 0 < int(lengths[0]) <= MAX_UPSTREAM_BYTES):
            raise StreamFault("limit")


class ChatUpstream:
    """One explicitly selected HTTPS Chat attempt; pull actual bounded bytes.

    connection_factory is injectable for disposable trusted TLS fixtures;
    production default uses the bounded one-attempt DNS/TCP/TLS connection.
    No ambient HTTP proxy or redirect following. The injected factory is an
    internal fixture seam only; production selects no alternate transport. A disconnect watcher can interrupt an
    established upstream socket without closing a buffered reader cross-thread.
    """
    def __init__(self, base, key, target, profile, system, text, max_tokens,
                 control, *, connection_factory=None, resolver=None, tls_context=None):
        self.endpoint = validate_stream_target(base,target,profile)
        if (not isinstance(key,str) or not key or len(key)>4096
                or any(ord(c)<33 or ord(c)>126 for c in key)):
            raise ValueError("Invalid streaming provider credential")
        payload = target.payload(system,text,max_tokens)
        payload["stream"] = True
        if profile == "openrouter_chat":
            payload["provider"]={"allow_fallbacks":False,"require_parameters":True}
        self._body=json.dumps(payload,ensure_ascii=False,separators=(",",":")).encode("utf-8")
        self._headers={"Authorization":"Bearer "+key,"Content-Type":"application/json",
                       "Accept":"text/event-stream","Accept-Encoding":"identity"}
        self.control=control
        if connection_factory is not None and (resolver is not None or tls_context is not None):
            raise ValueError("Ambiguous streaming transport fixture")
        self._factory=connection_factory
        self._resolver=resolver
        self._tls_context=tls_context
        self._connection=self._response=self._socket=None
        self._lock=threading.Lock()
        self._aborted=False
        self._opened=False

    def _register_socket(self, connection):
        with self._lock:
            self._socket=connection
            aborted=self._aborted
        if aborted:
            self.abort()
            self.control.check()
            raise StreamFault("cancelled")

    def open(self):
        if self._opened or self._aborted:
            self.control.check()
            raise StreamFault("invalid")
        self._opened=True
        self.control.check()
        try:
            if self._factory is None:
                connection=DeadlineHTTPSConnection(self.endpoint.hostname,self.endpoint.port or 443,
                    control=self.control,register_socket=self._register_socket,
                    resolver=self._resolver,context=self._tls_context)
            else:
                connection=self._factory(self.endpoint.hostname,self.endpoint.port or 443,
                                         timeout=self.control.io_timeout())
            self._connection=connection
            connection.connect()
            self._register_socket(connection.sock)
            self.control.check()
            self._socket.settimeout(self.control.io_timeout())
            connection.request("POST",self.endpoint.path,body=self._body,headers=self._headers)
            self._socket.settimeout(self.control.io_timeout())
            self._response=connection.getresponse()
            self.control.check()
            _validate_response(self._response)
        except StreamFault:
            raise
        except TimeoutError:
            self.control.check()
            raise StreamFault("timeout") from None
        except (OSError,HTTPException,ValueError):
            self.control.check()
            raise StreamFault("unavailable") from None

    def __iter__(self):
        return self

    def __next__(self):
        self.control.check()
        if self._response is None or self._socket is None:
            raise StreamFault("invalid")
        try:
            self._socket.settimeout(self.control.io_timeout())
            data=self._response.read1(MAX_READ_CHUNK)
        except TimeoutError:
            self.control.check()
            raise StreamFault("timeout") from None
        except (OSError,HTTPException,ValueError):
            self.control.check()
            raise StreamFault("incomplete") from None
        self.control.check()
        if not data:
            raise StopIteration
        return data

    def abort(self):
        with self._lock:
            self._aborted=True
            connection=self._socket
        if connection is not None:
            try:
                connection.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    def close(self):
        self.abort()
        with self._lock:
            self._socket=None
        response,connection=self._response,self._connection
        self._response=self._connection=None
        try:
            if response is not None:
                response.close()
        except OSError:
            pass
        finally:
            if connection is not None:
                try:
                    connection.close()
                except OSError:
                    pass


class DisconnectWatch:
    """One bounded watcher per admitted stream, independent of provider read.

    After a complete request the connection is close-delimited (no next
    pipelined request). Readable downstream input/EOF or a deadline aborts
    the upstream; no request content is consumed or stored. Proxy propagation
    of an external client disconnect still needs real edge acceptance.
    """
    def __init__(self, downstream, upstream, control, cancelled, *, access_check=None, access_lost=None):
        if (access_check is None) != (access_lost is None):
            raise ValueError("Complete stream access guard required")
        self._stop=threading.Event()
        def watch():
            # Initial access check happens before the upstream opens; this
            # watcher performs at most one bounded refresh per second, never
            # a catch-up loop or per-frame database query.
            next_access=time.monotonic()+ACTIVE_ACCESS_INTERVAL_SECONDS
            while not self._stop.is_set():
                try:
                    control.check()
                    now=time.monotonic()
                    if access_check is not None and now>=next_access:
                        next_access=now+ACTIVE_ACCESS_INTERVAL_SECONDS
                        try:
                            allowed=access_check()
                        except Exception:
                            allowed=False  # no raw storage error or credential leakage
                        if not allowed:
                            access_lost.set()
                            upstream.abort()
                            return
                    ready,_,_=select.select([downstream],[],[],0.1)
                    if ready and not self._stop.is_set():
                        cancelled.set()
                        upstream.abort()
                        return
                except StreamFault:
                    upstream.abort()
                    return
                except (OSError,ValueError):
                    if not self._stop.is_set():
                        cancelled.set()
                        upstream.abort()
                    return
        self._thread=threading.Thread(target=watch,daemon=True)
        self._thread.start()

    def close(self):
        self._stop.set()
        self._thread.join(0.5)
