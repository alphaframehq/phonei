"""Single fixed-origin provider DNS/TCP/TLS attempt with bounded initial deadline.

The OS resolver cannot be forcibly interrupted by Python. Abandoned lookups
retain a finite daemon worker slot until the OS returns; no queue, retries,
or unlimited background threads.
"""
import errno
from http.client import HTTPSConnection
import ipaddress
import select
import socket
import ssl
import threading

from stream_protocol import StreamFault

RESOLVER_WORKERS = 2
MAX_RESOLVED_ADDRESSES = 32
POLL_SECONDS = 0.05


class BoundedResolver:
    def __init__(self,max_workers=RESOLVER_WORKERS,lookup=socket.getaddrinfo):
        if type(max_workers) is not int or not 1<=max_workers<=8 or not callable(lookup):
            raise ValueError("Invalid resolver configuration")
        self._slots=threading.BoundedSemaphore(max_workers)
        self._lookup=lookup

    def resolve(self,host,port,control):
        control.check()
        if not self._slots.acquire(blocking=False):
            raise StreamFault("rate_limit")
        done=threading.Event()
        result=[]
        def worker():
            try:
                rows=self._lookup(host,port,socket.AF_UNSPEC,socket.SOCK_STREAM,socket.IPPROTO_TCP)
                result.append(self._candidate(rows,host,port))
            except Exception:
                result.append(None)  # no resolver details or configured host in errors
            finally:
                self._slots.release()
                done.set()
        thread=threading.Thread(target=worker,daemon=True)
        try:
            thread.start()
        except Exception:
            self._slots.release()
            raise StreamFault("unavailable") from None
        except BaseException:
            self._slots.release()
            raise
        while not done.wait(min(POLL_SECONDS,control.io_timeout())):
            control.check()
        control.check()
        if not result or result[0] is None:
            raise StreamFault("unavailable")
        return result[0]

    @staticmethod
    def _candidate(rows,host,port):
        # One OS-ordered address only. Never retry/fall back to another A/AAAA
        # result if connect or TLS fails. Do not re-resolve when connecting.
        if not isinstance(rows,list) or not 1<=len(rows)<=MAX_RESOLVED_ADDRESSES:
            raise ValueError("Invalid resolver result")
        family,kind,protocol,_,address=rows[0]
        if (family not in (socket.AF_INET,socket.AF_INET6)
                or kind!=socket.SOCK_STREAM or protocol!=socket.IPPROTO_TCP
                or not isinstance(address,tuple)
                or len(address)!=(2 if family==socket.AF_INET else 4)
                or not isinstance(address[0],str) or "%" in address[0]
                or type(address[1]) is not int or address[1]!=port):
            raise ValueError("Invalid resolver result")
        numeric=ipaddress.ip_address(address[0])
        if (numeric.version!=(4 if family==socket.AF_INET else 6)
                or numeric.is_unspecified or numeric.is_multicast or str(numeric)=="255.255.255.255"):
            raise ValueError("Invalid resolver address")
        if family==socket.AF_INET6 and any(type(value) is not int or value<0 for value in address[2:]):
            raise ValueError("Invalid IPv6 endpoint")
        try:
            literal=ipaddress.ip_address(host)
        except ValueError:
            literal=None
        if literal is not None and literal!=numeric:
            raise ValueError("Resolver changed a numeric operator origin")
        # Private addresses remain operator-configured hybrid/local targets;
        # no request-supplied origin, DNS redial, alternate IP or TLS bypass.
        return family,kind,protocol,address


DEFAULT_RESOLVER=BoundedResolver()


def _wait_socket(sock,control,*,read=False,write=False):
    while True:
        control.check()
        timeout=min(POLL_SECONDS,control.io_timeout())
        readable,writable,exceptional=select.select(
            [sock] if read else [],[sock] if write else [],[sock],timeout)
        if exceptional or readable or writable:
            control.check()
            return


class DeadlineHTTPSConnection(HTTPSConnection):
    """A verified one-attempt connection; register live socket before handshake."""
    def __init__(self,host,port,*,control,register_socket,resolver=None,context=None):
        if context is None:
            context=ssl.create_default_context()
            context.minimum_version=ssl.TLSVersion.TLSv1_2
            context.set_alpn_protocols(["http/1.1"])
        if (not context.check_hostname or context.verify_mode!=ssl.CERT_REQUIRED
                or context.minimum_version<ssl.TLSVersion.TLSv1_2):
            raise ValueError("Verified provider TLS 1.2+ context required")
        # An injected trusted test context may be shared; never reconfigure it
        # after use. Validate negotiated application protocol below instead.
        super().__init__(host,port,timeout=control.io_timeout(),context=context)
        self._verified_context=context
        self._control=control
        self._register_socket=register_socket
        self._resolver=DEFAULT_RESOLVER if resolver is None else resolver
        self._attempted=False

    def connect(self):
        if self._attempted or self._tunnel_host is not None:
            raise StreamFault("invalid")
        self._attempted=True
        control=self._control
        family,kind,protocol,address=self._resolver.resolve(self.host,self.port,control)
        control.check()
        raw=socket.socket(family,kind,protocol)
        self.sock=raw
        try:
            self._register_socket(raw)
            raw.setblocking(False)
            status=raw.connect_ex(address)
            if status not in (0,errno.EISCONN):
                if status not in (errno.EINPROGRESS,errno.EWOULDBLOCK,errno.EALREADY,errno.EINTR):
                    raise OSError(status,"Provider TCP connection failed")
                _wait_socket(raw,control,write=True)
                status=raw.getsockopt(socket.SOL_SOCKET,socket.SO_ERROR)
                if status:
                    raise OSError(status,"Provider TCP connection failed")
            control.check()
            tls=self._verified_context.wrap_socket(raw,server_hostname=self.host,
                                                   do_handshake_on_connect=False)
            self.sock=tls
            self._register_socket(tls)
            tls.setblocking(False)
            while True:
                control.check()
                try:
                    tls.do_handshake()
                    break
                except ssl.SSLWantReadError:
                    _wait_socket(tls,control,read=True)
                except ssl.SSLWantWriteError:
                    _wait_socket(tls,control,write=True)
            control.check()
            if tls.selected_alpn_protocol() not in (None,"http/1.1"):
                raise StreamFault("invalid")
            tls.settimeout(control.io_timeout())
        except (OSError,ValueError):
            # shutdown during nonblocking connect/TLS may surface a raw
            # socket error before the next poll. Cancellation/deadline wins;
            # genuine certificate/network errors remain distinct otherwise.
            try:
                control.check()
            finally:
                self.close()
            raise
        except BaseException:
            self.close()
            raise
