"""Synthetic bounded DNS / numeric TCP / verified TLS initial-connect gates."""
from contextlib import closing
from pathlib import Path
import socket
import ssl
import tempfile
import threading
import time
import unittest

from admin.test_admin_transport import _ca, _leaf
from stream_connect import BoundedResolver, DeadlineHTTPSConnection
from stream_protocol import StreamControl, StreamFault
from test_stream_transport import Scenario, start_server, upstream_handler


def row(ip,port):
    return (socket.AF_INET,socket.SOCK_STREAM,socket.IPPROTO_TCP,"",(ip,port))


def limits(seconds=0.4, cancelled=lambda:False):
    return StreamControl(total_seconds=seconds,wire_idle_seconds=seconds,
                         text_idle_seconds=seconds,cancelled=cancelled)


class InitialConnectTest(unittest.TestCase):
    def test_resolver_deadline_and_saturation_no_unbounded_workers(self):
        gate=threading.Event()
        started=threading.Event()
        calls=[]
        def lookup(host,port,*_):
            calls.append((host,port))
            started.set()
            gate.wait(5)
            return [row("127.0.0.1",port)]
        resolver=BoundedResolver(max_workers=1,lookup=lookup)
        start=time.monotonic()
        try:
            with self.assertRaises(StreamFault) as failure:
                resolver.resolve("fixture.invalid",443,limits())
            self.assertEqual(failure.exception.code,"timeout")
            self.assertTrue(started.is_set())
            self.assertLess(time.monotonic()-start,1.5)
            with self.assertRaises(StreamFault) as failure:
                resolver.resolve("fixture.invalid",443,limits())
            self.assertEqual(failure.exception.code,"rate_limit")
            self.assertEqual(len(calls),1)
        finally:
            gate.set()
        deadline=time.monotonic()+2
        while time.monotonic()<deadline:
            if resolver._slots.acquire(blocking=False):
                resolver._slots.release()
                break
            time.sleep(0.02)
        else:
            self.fail("Abandoned resolver slot did not recover")
        self.assertEqual(resolver.resolve("fixture.invalid",443,limits(1))[-1],("127.0.0.1",443))
        self.assertEqual(len(calls),2)

    def test_invalid_numeric_result_fails_closed(self):
        for records,host in (([row("127.0.0.2",443)],"127.0.0.1"),
                             ([row("127.0.0.1",444)],"fixture.invalid"),
                             ([row("127.0.0.1",443)]*33,"fixture.invalid"),
                             ([row("not-numeric",443)],"fixture.invalid"),
                             ([row("0.0.0.0",443)],"fixture.invalid"),
                             ([row("224.0.0.1",443)],"fixture.invalid")):
            resolver=BoundedResolver(lookup=lambda *_,records=records:records)
            with self.assertRaises(StreamFault) as failure:
                resolver.resolve(host,443,limits(1))
            self.assertEqual(failure.exception.code,"unavailable")

    def test_one_numeric_endpoint_only_no_second_address_or_retry(self):
        with socket.socket() as listening:
            listening.bind(("127.0.0.1",0))
            listening.listen(1)
            port=listening.getsockname()[1]
            resolver=BoundedResolver(lookup=lambda *_:[
                row("127.0.0.2",port),row("127.0.0.1",port)])
            connection=DeadlineHTTPSConnection("fixture.invalid",port,control=limits(1),
                                               register_socket=lambda _:None,resolver=resolver)
            with self.assertRaises(OSError):
                connection.connect()
            with self.assertRaises(StreamFault):
                connection.connect()
            listening.settimeout(0.2)
            with self.assertRaises(TimeoutError):
                listening.accept()
            connection.close()

    def tls_stall(self,cancel=False):
        with socket.socket() as listening:
            listening.bind(("127.0.0.1",0))
            listening.listen(1)
            port=listening.getsockname()[1]
            accepted=threading.Event()
            closed=threading.Event()
            tls_registered=threading.Event()
            cancellation=threading.Event()
            sockets=[]
            def stall():
                with closing(listening.accept()[0]) as peer:
                    accepted.set()
                    peer.settimeout(3)
                    try:
                        while peer.recv(8192):
                            pass
                        closed.set()
                    except ConnectionResetError:
                        closed.set()
            thread=threading.Thread(target=stall,daemon=True)
            thread.start()
            def register(sock):
                sockets.append(sock)
                if isinstance(sock,ssl.SSLSocket):
                    tls_registered.set()
            control=limits(2 if cancel else 0.4,cancellation.is_set)
            connection=DeadlineHTTPSConnection("127.0.0.1",port,control=control,
                                               register_socket=register)
            outcome=[]
            def connect():
                try:
                    connection.connect()
                    outcome.append("unexpected success")
                except StreamFault as exc:
                    outcome.append(exc.code)
                finally:
                    connection.close()
            start=time.monotonic()
            client=threading.Thread(target=connect,daemon=True)
            client.start()
            try:
                self.assertTrue(accepted.wait(1))
                self.assertTrue(tls_registered.wait(1))
                if cancel:
                    cancellation.set()
                    # Same live socket interrupt used by the actual stream watcher.
                    try:
                        sockets[-1].shutdown(socket.SHUT_RDWR)
                    except OSError:
                        pass
                client.join(1.5)
                self.assertFalse(client.is_alive())
                self.assertEqual(outcome,["cancelled" if cancel else "timeout"])
                self.assertLess(time.monotonic()-start,1.7)
                self.assertTrue(closed.wait(1))
            finally:
                cancellation.set()
                try:
                    if sockets:
                        sockets[-1].shutdown(socket.SHUT_RDWR)
                except OSError:
                    pass
                client.join(3)
                thread.join(4)

    def test_initial_tls_handshake_stall_total_deadline(self):
        self.tls_stall()

    def test_initial_tls_handshake_cancel_interrupts_raw_peer(self):
        self.tls_stall(cancel=True)

    def test_tls_hostname_verification_preserved_on_numeric_connect(self):
        with tempfile.TemporaryDirectory(prefix="phonei-connect-hostname-") as directory:
            root=Path(directory)
            ca=_ca(root,"fixture-host-ca")
            key,cert=_leaf(root,"fixture-host-server",ca,server=True)
            tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            tls.load_cert_chain(str(cert),str(key))
            trust=ssl.create_default_context(cafile=str(ca[1]))
            scenario=Scenario()
            upstream=start_server(upstream_handler(scenario),self.addCleanup,tls)
            port=upstream.server_port
            resolver=BoundedResolver(lookup=lambda *_:[row("127.0.0.1",port)])
            connection=DeadlineHTTPSConnection("fixture.invalid",port,control=limits(2),
                                               register_socket=lambda _:None,resolver=resolver,
                                               context=trust)
            with self.assertRaises(ssl.SSLCertVerificationError):
                connection.connect()
            connection.close()
            self.assertEqual(scenario.calls,0)
            insecure=ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
            insecure.check_hostname=False
            insecure.verify_mode=ssl.CERT_NONE
            with self.assertRaises(ValueError):
                DeadlineHTTPSConnection("fixture.invalid",port,control=limits(1),
                                        register_socket=lambda _:None,resolver=resolver,
                                        context=insecure)


    def test_unexpected_alpn_does_not_send_http_to_h2_endpoint(self):
        with tempfile.TemporaryDirectory(prefix="phonei-connect-alpn-") as directory:
            root=Path(directory)
            ca=_ca(root,"fixture-alpn-ca")
            key,cert=_leaf(root,"fixture-alpn-server",ca,server=True)
            tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            tls.load_cert_chain(str(cert),str(key))
            tls.set_alpn_protocols(["h2"])
            trust=ssl.create_default_context(cafile=str(ca[1]))
            trust.set_alpn_protocols(["h2"])
            scenario=Scenario()
            upstream=start_server(upstream_handler(scenario),self.addCleanup,tls)
            connection=DeadlineHTTPSConnection("127.0.0.1",upstream.server_port,control=limits(2),
                                               register_socket=lambda _:None,context=trust)
            with self.assertRaises(StreamFault) as failure:
                connection.connect()
            self.assertEqual(failure.exception.code,"invalid")
            connection.close()
            self.assertEqual(scenario.calls,0)


if __name__=="__main__":
    unittest.main()
