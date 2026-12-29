"""Single-attempt, bounded nonstream provider JSON transport.

No ambient HTTP proxy, redirect, alternate endpoint or paid retry. Explicit
test trust/resolver injection only; the default connector verifies HTTPS.
"""
from http.client import HTTPException
import json
import socket
import threading
import time
from urllib.parse import urlsplit

from provider_protocol import ProviderError, read_json
from stream_connect import DeadlineHTTPSConnection
from stream_protocol import StreamControl, StreamFault


def validate_json_endpoint(base,path):
    endpoint=base+path
    parsed=urlsplit(endpoint)
    if (parsed.scheme!="https" or not parsed.hostname or parsed.username is not None
            or parsed.password is not None or parsed.query or parsed.fragment
            or any(ord(c)<=32 or ord(c)>=127 or c=="\\" for c in endpoint)
            or not parsed.path.startswith("/") or parsed.path.startswith("//")
            or parsed.port is not None and not 1<=parsed.port<=65535):
        raise ValueError("Invalid provider JSON endpoint")
    return parsed


def validate_provider_key(key):
    if (not isinstance(key,str) or not key or len(key)>4096
            or any(ord(c)<33 or ord(c)>126 for c in key)):
        raise ValueError("Invalid provider credential")


class _DeadlineRead:
    def __init__(self,response,connection,control):
        self.response=response
        self.connection=connection
        self.control=control
        self.headers=response.headers

    def read1(self,size):
        self.control.check()
        # HTTPResponse closes its socket/file at the end of a Content-Length
        # or chunked response. Preserve that EOF instead of setting a timeout
        # on an already closed descriptor; read_json checks exact length.
        if self.response.isclosed():
            return b""
        self.connection.settimeout(self.control.io_timeout())
        data=self.response.read1(size)
        self.control.check()
        return data


def _response_headers(response):
    headers=response.headers
    encodings=headers.get_all("Content-Encoding",[])
    if encodings and (len(encodings)!=1 or encodings[0].lower()!="identity"):
        raise ProviderError(kind="invalid")
    lengths=headers.get_all("Content-Length",[])
    transfers=headers.get_all("Transfer-Encoding",[])
    if transfers and (lengths or len(transfers)!=1 or transfers[0].lower()!="chunked"):
        raise ProviderError(kind="invalid")


def request_json(base,path,key,payload,timeout,*,resolver=None,tls_context=None):
    endpoint=validate_json_endpoint(base,path)
    validate_provider_key(key)
    # Exact pre-existing nonstream payload encoding; no stream/accounting fields.
    body=json.dumps(payload).encode("utf-8")
    headers={"Authorization":"Bearer "+key,"Content-Type":"application/json",
             "Accept":"application/json","Accept-Encoding":"identity"}
    control=StreamControl(total_seconds=timeout,wire_idle_seconds=timeout,text_idle_seconds=timeout)
    lock=threading.Lock()
    current=None
    expired=False
    finished=False

    def abort():
        nonlocal expired
        with lock:
            if finished:
                return
            expired=True
            sock=current
        if sock is not None:
            try:
                sock.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    def register(sock):
        nonlocal current
        with lock:
            current=sock
            timed_out=expired
        if timed_out:
            abort()
            raise StreamFault("timeout")
        control.check()

    timer=threading.Timer(control.io_timeout(),abort)
    timer.daemon=True
    timer.start()
    connection=response=None
    try:
        connection=DeadlineHTTPSConnection(endpoint.hostname,endpoint.port or 443,
            control=control,register_socket=register,resolver=resolver,context=tls_context)
        connection.connect()
        sock=connection.sock
        control.check()
        sock.settimeout(control.io_timeout())
        connection.request("POST",endpoint.path,body=body,headers=headers)
        sock.settimeout(control.io_timeout())
        response=connection.getresponse()
        control.check()
        if response.status!=200:
            raise ProviderError(kind="rate_limit" if response.status==429 else
                                "timeout" if response.status in (408,504) else "unavailable")
        _response_headers(response)
        result=read_json(_DeadlineRead(response,sock,control),control.deadline)
        control.check()
        return result
    except StreamFault as exc:
        raise ProviderError(kind=exc.code if exc.code in ("rate_limit","timeout","invalid")
                            else "unavailable") from None
    except ProviderError:
        with lock:
            timed_out=expired
        if timed_out or time.monotonic()>=control.deadline:
            raise ProviderError(kind="timeout") from None
        raise
    except TimeoutError:
        raise ProviderError(kind="timeout") from None
    except (OSError,HTTPException,ValueError,KeyError,IndexError,TypeError):
        with lock:
            timed_out=expired
        raise ProviderError(kind="timeout" if timed_out or time.monotonic()>=control.deadline
                            else "unavailable") from None
    finally:
        with lock:
            finished=True
        timer.cancel()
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
