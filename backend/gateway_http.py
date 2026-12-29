"""Bounded pre-auth loopback gateway HTTP admission and header parsing.

This gate does not authenticate an operator or replace the edge proxy.
"""
from http.server import ThreadingHTTPServer
import socket
import threading
import time

MAX_CONNECTIONS = 32
MAX_HEADER_LINE = 8192
MAX_HEADER_BYTES = 16 * 1024
HEADER_TIMEOUT = 5


class BoundedGatewayServer(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 32
    allow_reuse_address = True

    def __init__(self,address,handler,*,max_connections=MAX_CONNECTIONS):
        if (not isinstance(address,tuple) or len(address)!=2 or address[0]!="127.0.0.1"
                or type(max_connections) is not int or not 1<=max_connections<=128):
            raise ValueError("Gateway requires private loopback and bounded connections")
        self._slots=threading.BoundedSemaphore(max_connections)
        super().__init__(address,handler)

    def process_request(self,request,client_address):
        if not self._slots.acquire(blocking=False):
            # No authenticated/parsed request yet, so close rather than
            # construct a misleading HTTP/API response or queue a worker.
            self.shutdown_request(request)
            return
        try:
            super().process_request(request,client_address)
        except BaseException:
            self._slots.release()
            raise

    def process_request_thread(self,*args):
        try:
            super().process_request_thread(*args)
        finally:
            self._slots.release()

    def handle_error(self,request,client_address):
        pass  # No raw requests, peer address, traceback or credentials.


class _HeaderReader:
    def __init__(self,source,line_limit,total_limit):
        self.source=source
        self.line_limit=line_limit
        self.remaining=total_limit

    def readline(self,size=-1):
        bound=min(self.line_limit,self.remaining)
        if bound<=0:
            raise TimeoutError("Header exceeds bound")
        maximum=min(size,bound+1) if size>=0 else bound+1
        data=self.source.readline(maximum)
        if len(data)>bound or len(data)==bound and not data.endswith(b"\n"):
            raise TimeoutError("Header exceeds bound")
        self.remaining-=len(data)
        return data

    def __getattr__(self,name):
        return getattr(self.source,name)


class _HeaderDeadline:
    """One bounded timer per accepted worker while request headers are read."""
    def __init__(self,connection,timeout):
        self.connection=connection
        self.deadline=time.monotonic()+timeout
        self.lock=threading.Lock()
        self.admitted=None
        self.timer=threading.Timer(timeout,self._expire)
        self.timer.daemon=True
        self.timer.start()

    def _abort(self):
        try:
            self.connection.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass

    def _expire(self):
        with self.lock:
            if self.admitted is not None:
                return
            self.admitted=False
        self._abort()

    def finish(self):
        with self.lock:
            if self.admitted is None:
                self.admitted=time.monotonic()<self.deadline
                abort=not self.admitted
            else:
                abort=False
            result=self.admitted
        self.timer.cancel()
        if abort:
            self._abort()
        return result


class BoundedHeaders:
    """Mixin for BaseHTTPRequestHandler; headers only, body deadline is separate."""
    header_timeout_seconds=HEADER_TIMEOUT
    max_header_line_bytes=MAX_HEADER_LINE
    max_header_bytes=MAX_HEADER_BYTES

    def handle_one_request(self):
        source=self.rfile
        guard=_HeaderDeadline(self.connection,self.header_timeout_seconds)
        self._header_deadline=guard
        self._header_source=source
        self.rfile=_HeaderReader(source,self.max_header_line_bytes,self.max_header_bytes)
        try:
            return super().handle_one_request()
        except OSError:
            self.close_connection=True
        finally:
            guard.finish()
            self.rfile=source
            self._header_deadline=None
            self._header_source=None

    def parse_request(self):
        guard=self._header_deadline
        try:
            parsed=super().parse_request()
        finally:
            admitted=guard.finish()
            self.rfile=self._header_source
        if not admitted:
            self.close_connection=True
            return False
        return parsed
