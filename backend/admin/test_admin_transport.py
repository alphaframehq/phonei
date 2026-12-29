"""Real private mTLS + HTTP integration; disposable synthetic keys only."""
from contextlib import closing, contextmanager, redirect_stderr
import http.client
import json
import io
from pathlib import Path
import socket
import ssl
import subprocess
import tempfile
import threading
import sys
import unittest
from unittest.mock import patch

from .security import AuthState
from .server import (AdminServer, API, LOGIN_COOKIE, SECURE_LOGIN_COOKIE,
                     SECURE_SESSION_COOKIE, SESSION_COOKIE)
from .test_admin import synthetic_console
from .transport import ProtectedTransport, https_host

ORIGIN = "https://admin.example.invalid"
HOST = "admin.example.invalid"


def _openssl(*args):
    subprocess.run(["openssl", *map(str, args)], check=True, timeout=20,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, umask=0o077)


def _ca(root, name):
    key, cert = root/(name+".key"), root/(name+".pem")
    _openssl("req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1",
             "-nodes", "-days", "2", "-subj", "/CN="+name,
             "-addext", "basicConstraints=critical,CA:TRUE",
             "-addext", "keyUsage=critical,keyCertSign,cRLSign",
             "-keyout", key, "-out", cert)
    return key, cert


def _leaf(root, name, ca, server=False):
    key, cert = root/(name+".key"), root/(name+".pem")
    csr, ext = root/(name+".csr"), root/(name+".ext")
    ext.write_text("basicConstraints=critical,CA:FALSE\n"
                   "keyUsage=critical,digitalSignature\n"
                   "extendedKeyUsage="+("serverAuth\nsubjectAltName=IP:127.0.0.1\n" if server else "clientAuth\n"))
    _openssl("req", "-new", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1",
             "-nodes", "-subj", "/CN="+name, "-keyout", key, "-out", csr)
    _openssl("x509", "-req", "-in", csr, "-CA", ca[1], "-CAkey", ca[0],
             "-CAcreateserial", "-days", "2", "-extfile", ext, "-out", cert)
    return key, cert


def _pin(cert):
    import hashlib
    return hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text())).hexdigest()


@contextmanager
def _server(fixture, transport):
    with AdminServer(0, AuthState(fixture.server.auth.operators), fixture.service,
                     transport=transport) as server:
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield server
        finally:
            server.shutdown()
            thread.join(5)


class ProxyBrowser:
    """A synthetic authorized upstream, not a real public browser/edge."""
    def __init__(self, port, context):
        self.port, self.context = port, context
        self.cookies = {}
        self.csrf = None

    def request(self, method, route, data=None, headers=None):
        values = {"Host":HOST}
        if self.cookies:
            values["Cookie"] = "; ".join(k+"="+v for k,v in self.cookies.items())
        body = None
        if method == "POST":
            values.update({"Origin":ORIGIN, "Content-Type":"application/json"})
            if self.csrf:
                values["X-CSRF-Token"] = self.csrf
            body = json.dumps(data if data is not None else {}).encode()
        if headers:
            values.update(headers)
        with closing(http.client.HTTPSConnection("127.0.0.1", self.port, context=self.context,
                                                 timeout=3)) as connection:
            connection.request(method, route, body, values)
            response = connection.getresponse()
            content = response.read()
            fields = response.getheaders()
            for name, value in fields:
                if name.lower() == "set-cookie":
                    key, val = value.split(";", 1)[0].split("=", 1)
                    if "Max-Age=0" in value:
                        self.cookies.pop(key, None)
                    else:
                        self.cookies[key] = val
            try:
                payload = json.loads(content)
            except ValueError:
                payload = content.decode()
            return response.status, payload, fields

    def login(self, operator, password):
        status, data, _ = self.request("GET", API+"/auth/challenge")
        if status != 200:
            raise AssertionError("challenge failed")
        self.csrf = data["csrf"]
        result = self.request("POST", API+"/auth/login", {"operator":operator,"password":password})
        if result[0] == 200:
            self.csrf = result[1]["csrf"]
        return result


class AdminProtectedTransportTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory(prefix="phonei-admin-mtls-test-")
        cls.addClassCleanup(temp.cleanup)
        cls.root = Path(temp.name)
        cls.server_ca = _ca(cls.root, "synthetic-server-ca")
        cls.proxy_ca = _ca(cls.root, "synthetic-proxy-ca")
        rogue_ca = _ca(cls.root, "synthetic-other-ca")
        cls.server_cert = _leaf(cls.root, "synthetic-upstream", cls.server_ca, server=True)
        cls.proxy_cert = _leaf(cls.root, "synthetic-proxy", cls.proxy_ca)
        cls.rotated_cert = _leaf(cls.root, "synthetic-replacement", cls.proxy_ca)
        cls.rogue_cert = _leaf(cls.root, "synthetic-other-proxy", rogue_ca)
        cm = synthetic_console()
        cls.fixture = cm.__enter__()
        cls.addClassCleanup(cm.__exit__, None, None, None)

    def context(self, credentials=None):
        context = ssl.create_default_context(cafile=str(self.server_ca[1]))
        context.minimum_version = ssl.TLSVersion.TLSv1_2
        if credentials:
            context.load_cert_chain(str(credentials[1]), str(credentials[0]))
        return context

    def transport(self, *, pin=None):
        return ProtectedTransport(ORIGIN, self.server_cert[1], self.server_cert[0],
                                  self.proxy_ca[1], pin or _pin(self.proxy_cert[1]))

    def setUp(self):
        cm = _server(self.fixture, self.transport())
        self.server = cm.__enter__()
        self.addCleanup(cm.__exit__, None, None, None)
        self.browser = ProxyBrowser(self.server.server_port, self.context(self.proxy_cert))

    def assertSecureCookies(self, fields, expected):
        cookies = [value for name,value in fields if name.lower()=="set-cookie"]
        self.assertEqual(len(cookies), expected)
        for value in cookies:
            self.assertTrue(value.startswith("__Host-phonei_admin_"))
            attrs = value.split("; ")[1:]
            self.assertIn("Secure", attrs)
            self.assertIn("HttpOnly", attrs)
            self.assertIn("SameSite=Strict", attrs)
            self.assertIn("Path=/", attrs)
            self.assertFalse(any(attr.lower().startswith("domain=") for attr in attrs))
        self.assertEqual(dict(fields)["Strict-Transport-Security"], "max-age=31536000")

    def test_configuration_rejects_bad_origin_pin_files(self):
        self.assertEqual(https_host(ORIGIN), HOST)
        for invalid in (None, "", "http://admin.example", "https://admin.example/",
                        "https://admin.example:443", "https://Admin.example",
                        "https://admin.example.", "https://127.0.0.1", "https://127.1",
                        "https://admin.localhost", "https://user@admin.example",
                        "https://admin.example?x", "https://admin.example#x",
                        "https://admin.example\n", "https://-admin.example",
                        "https://admin..example", "https://éxample.invalid", "https://a.0xff"):
            with self.subTest(origin=invalid), self.assertRaises(ValueError):
                https_host(invalid)
        for invalid in (None, "", "0"*63, "F"*64, "g"*64):
            with self.subTest(pin=invalid), self.assertRaises(ValueError):
                ProtectedTransport(ORIGIN,self.server_cert[1],self.server_cert[0],self.proxy_ca[1],invalid)
        key = self.server_cert[0]
        mode = key.stat().st_mode & 0o777
        try:
            key.chmod(0o644)
            with self.assertRaises(ValueError):
                self.transport()
        finally:
            key.chmod(mode)
        link = self.root/"synthetic-link.key"
        link.symlink_to(key)
        with self.assertRaises(ValueError):
            ProtectedTransport(ORIGIN,self.server_cert[1],link,self.proxy_ca[1],_pin(self.proxy_cert[1]))
        with self.assertRaises(OSError):
            ProtectedTransport(ORIGIN,self.server_cert[1],self.proxy_cert[0],self.proxy_ca[1],_pin(self.proxy_cert[1]))

    def test_partial_cli_configuration_fails_before_loading_operator(self):
        from .server import main
        args=["admin.server","--operators-file","unused","--session-db","unused","--audit-db","unused"]
        for extra in (["--https-origin",ORIGIN],["--tls-cert","unused"],["--https-origin",""]):
            with self.subTest(extra=extra), patch.object(sys,"argv",args+extra), \
                    patch("admin.server.Operators.load") as load, redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit) as failure:
                    main()
                self.assertEqual(failure.exception.code,2)
                load.assert_not_called()

    def test_no_proxy_or_untrusted_proxy_never_reaches_http(self):
        for credentials in (None, self.rogue_cert, self.rotated_cert):
            with self.subTest(credentials=credentials is not None):
                browser = ProxyBrowser(self.server.server_port,self.context(credentials))
                with self.assertRaises(OSError):
                    browser.request("GET",API+"/auth/challenge")
        self.assertEqual(len(self.server.auth.challenges),0)
        self.assertEqual(len(self.server.auth.sessions),0)
        self.assertEqual(self.browser.request("GET",API+"/auth/challenge")[0],200)

    def test_pin_rotation_requires_explicit_new_config(self):
        with _server(self.fixture, self.transport(pin=_pin(self.rotated_cert[1]))) as replacement:
            old = ProxyBrowser(replacement.server_port,self.context(self.proxy_cert))
            with self.assertRaises(OSError):
                old.request("GET",API+"/auth/challenge")
            new = ProxyBrowser(replacement.server_port,self.context(self.rotated_cert))
            self.assertEqual(new.request("GET",API+"/auth/challenge")[0],200)

    def test_cleartext_and_wrong_server_trust_fail_closed(self):
        with closing(http.client.HTTPConnection("127.0.0.1",self.server.server_port,timeout=3)) as connection:
            with self.assertRaises(OSError):
                connection.request("GET",API+"/auth/challenge",headers={"Host":HOST})
                connection.getresponse()
        bad = ssl.create_default_context(cafile=str(self.proxy_ca[1]))
        bad.load_cert_chain(str(self.proxy_cert[1]),str(self.proxy_cert[0]))
        with self.assertRaises(ssl.SSLCertVerificationError):
            ProxyBrowser(self.server.server_port,bad).request("GET","/admin/")
        self.assertEqual(len(self.server.auth.challenges),0)

    def test_exact_host_origin_and_forwarded_metadata(self):
        for headers in ({"Host":"evil.example.invalid"}, {"Host":HOST+":443"},
                        {"Host":"127.0.0.1:"+str(self.server.server_port)},
                        {"Origin":"http://"+HOST}, {"Origin":"https://sibling.example.invalid"},
                        {"Forwarded":"proto=https"}, {"X-Forwarded-Proto":"https"},
                        {"X-Forwarded-For":""}, {"X-Forwarded-Port":"443"},
                        {"X-Original-URL":"/admin/"}, {"X-Real-IP":"127.0.0.1"},
                        {"X-Authenticated-User":"owner"}, {"X-SSL-Client-Cert":"fake"}):
            with self.subTest(headers=headers):
                self.assertEqual(self.browser.request("GET",API+"/auth/challenge",headers=headers)[0],403)
        with closing(http.client.HTTPSConnection("127.0.0.1",self.server.server_port,
                                                context=self.context(self.proxy_cert),timeout=3)) as connection:
            connection.putrequest("GET",API+"/auth/challenge",skip_host=True)
            connection.putheader("Host",HOST)
            connection.putheader("Host",HOST)
            connection.endheaders()
            self.assertEqual(connection.getresponse().status,403)
        self.assertEqual(len(self.server.auth.challenges),0)

    def test_secure_challenge_login_rotation_logout_and_csrf(self):
        b = self.browser
        status,data,fields = b.request("GET",API+"/auth/challenge")
        self.assertEqual(status,200)
        self.assertSecureCookies(fields,1)
        self.assertIn(SECURE_LOGIN_COOKIE,b.cookies)
        self.assertNotIn(LOGIN_COOKIE,b.cookies)
        b.csrf=data["csrf"]
        payload={"operator":self.fixture.owner_id,"password":self.fixture.owner_secret}
        self.assertEqual(b.request("POST",API+"/auth/login",payload,{"Origin":"https://evil.example.invalid"})[0],403)
        self.assertEqual(b.request("POST",API+"/auth/login",payload,{"Origin":""})[0],403)
        status,data,fields=b.request("POST",API+"/auth/login",payload)
        self.assertEqual(status,200)
        self.assertSecureCookies(fields,2)
        self.assertNotIn(SECURE_LOGIN_COOKIE,b.cookies)
        self.assertIn(SECURE_SESSION_COOKIE,b.cookies)
        self.assertNotIn(SESSION_COOKIE,b.cookies)
        b.csrf=data["csrf"]
        old=b.cookies[SECURE_SESSION_COOKIE]
        self.assertEqual(b.request("GET",API+"/overview")[0],200)
        self.assertEqual(b.request("GET",API+"/overview",headers={"Cookie":SESSION_COOKIE+"="+old})[0],401)
        self.assertEqual(b.request("POST",API+"/auth/logout",headers={"X-CSRF-Token":"bad"})[0],403)
        status,data,fields=b.request("POST",API+"/auth/reauth",{"password":self.fixture.owner_secret})
        self.assertEqual(status,200)
        self.assertSecureCookies(fields,1)
        self.assertNotEqual(b.cookies[SECURE_SESSION_COOKIE],old)
        b.csrf=data["csrf"]
        self.assertEqual(b.request("GET",API+"/overview",headers={"Cookie":SECURE_SESSION_COOKIE+"="+old})[0],401)
        new=b.cookies[SECURE_SESSION_COOKIE]
        status,data,fields=b.request("POST",API+"/auth/logout")
        self.assertEqual(status,200)
        self.assertSecureCookies(fields,1)
        self.assertNotIn(SECURE_SESSION_COOKIE,b.cookies)
        self.assertEqual(b.request("GET",API+"/overview",headers={"Cookie":SECURE_SESSION_COOKIE+"="+new})[0],401)

    def test_incomplete_tls_handshake_has_deadline_and_does_not_block_accept(self):
        with patch("admin.transport.HANDSHAKE_TIMEOUT",0.3):
            with socket.create_connection(("127.0.0.1",self.server.server_port),timeout=2) as stalled:
                # No TLS bytes. A different authenticated connection is still serviced.
                self.assertEqual(self.browser.request("GET","/admin/")[0],200)
                stalled.settimeout(2)
                try:
                    self.assertEqual(stalled.recv(1),b"")
                except ConnectionResetError:
                    pass
        self.assertEqual(self.browser.request("GET","/admin/")[0],200)

    def test_default_staging_not_changed_or_promoted(self):
        from .test_admin import Browser
        browser=Browser(self.fixture)
        status,_,fields=browser.request("GET",API+"/auth/challenge")
        self.assertEqual(status,200)
        self.assertNotIn("Strict-Transport-Security",dict(fields))
        cookies=[v for k,v in fields if k.lower()=="set-cookie"]
        self.assertEqual(len(cookies),1)
        self.assertTrue(cookies[0].startswith(LOGIN_COOKIE+"="))
        self.assertNotIn("; Secure",cookies[0])
        self.assertIn("Path=/admin",cookies[0])
        self.assertEqual(browser.request("GET","/admin/",headers={"Host":HOST,"X-Forwarded-Proto":"https"})[0],403)


if __name__ == "__main__":
    unittest.main()
