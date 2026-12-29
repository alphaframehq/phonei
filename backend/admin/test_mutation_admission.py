"""Synthetic admin mutation-admission tests; no network, files or real credentials."""
from types import SimpleNamespace
import unittest

from .security import AuthError, AuthState, Principal
from .server import AdminHandler, API, SESSION_COOKIE


class SyntheticOperators:
    def verify(self, operator, secret):
        if secret != "synthetic-fixture-password":
            return None
        role = {"fixture-owner": "owner", "fixture-support": "support"}.get(operator)
        return Principal(operator, role) if role else None


class MutationAdmissionTests(unittest.TestCase):
    def setUp(self):
        self.now = 100.0
        self.auth = AuthState(SyntheticOperators(), clock=lambda: self.now,
                              wall_clock=lambda: 100000 + int(self.now))
        self.effects = []
        self.agent_calls = []
        self.service = SimpleNamespace(revoke=self.revoke)
        self.agent = SimpleNamespace(handle=self.agent_call)

    def revoke(self, principal, installation, confirm):
        self.effects.append((principal.role, installation, confirm))
        return {"state": "revoked"}

    def agent_call(self, route, data, *, principal, csrf_verified, reauthenticated_at):
        self.agent_calls.append((route, principal.role, csrf_verified, reauthenticated_at))
        return 200, {"ok": True}

    def login(self, role="owner"):
        challenge, csrf = self.auth.challenge()
        return self.auth.login(challenge, csrf, "fixture-"+role, "synthetic-fixture-password")

    def stepup(self, handle, session):
        return self.auth.reauthenticate(handle, session.csrf, "synthetic-fixture-password")

    def post(self, handle, session, *, path="/installations/revoke", during_body=None, csrf=None):
        """Exercise actual AdminHandler._post and _session with inert service/transport.
        Body callbacks deterministically simulate races before mutation admission.
        """
        handler = SimpleNamespace()
        handler.server = SimpleNamespace(auth=self.auth, service=self.service, agent=self.agent,
                                         session_cookie=SESSION_COOKIE)
        handler._check_boundary = lambda write: None
        handler._route = lambda: (API+path, "")
        handler._cookie = lambda name: handle
        handler._header = lambda name: session.csrf if csrf is None else csrf
        handler._values = lambda name: []
        handler._session = lambda csrf=False: AdminHandler._session(handler, csrf)
        def read_body():
            if during_body:
                during_body()
            return ({"installation_id":"synthetic-target","confirm":True}
                    if path == "/installations/revoke" else {})
        handler._body = read_body
        written = []
        handler._json = lambda status, result: written.append((status,result))
        AdminHandler._post(handler)
        self.assertEqual(len(written),1)
        return written[0]

    def expect_error(self, status, code, operation):
        with self.assertRaises(AuthError) as raised:
            operation()
        self.assertEqual((raised.exception.status,raised.exception.code),(status,code))

    def test_fresh_login_not_stepup_rotated_handle_and_csrf(self):
        handle,session=self.login()
        self.expect_error(403,"reauth_required",lambda:self.post(handle,session))
        self.assertEqual(self.effects,[])
        new_handle,new_session=self.stepup(handle,session)
        self.expect_error(401,"session_expired",lambda:self.post(handle,session))
        self.expect_error(403,"forbidden",lambda:self.post(new_handle,new_session,csrf=session.csrf))
        self.assertEqual(self.effects,[])
        self.assertEqual(self.post(new_handle,new_session)[0],200)
        self.assertEqual(self.effects,[("owner","synthetic-target",True)])

    def test_logout_after_initial_session_before_body_completion(self):
        handle,session=self.stepup(*self.login())
        self.expect_error(401,"session_expired",
                          lambda:self.post(handle,session,during_body=lambda:self.auth.logout(handle)))
        self.assertEqual(self.effects,[])

    def test_rotation_after_initial_session_before_body_completion(self):
        handle,session=self.stepup(*self.login())
        replacement=[]
        self.expect_error(401,"session_expired",lambda:self.post(
            handle,session,during_body=lambda:replacement.append(self.stepup(handle,session))))
        self.assertEqual(self.effects,[])
        self.assertEqual(self.post(*replacement[0])[0],200)

    def test_expiry_during_body_and_expired_stepup_while_session_active(self):
        handle,session=self.stepup(*self.login())
        self.expect_error(401,"session_expired",lambda:self.post(
            handle,session,during_body=lambda:setattr(self,"now",self.now+301)))
        self.assertEqual(self.effects,[])
        handle,session=self.stepup(*self.login())
        self.now+=299
        self.auth.session(handle)  # session still live, but step-up will expire
        self.now+=2
        self.expect_error(403,"reauth_required",lambda:self.post(handle,session))
        self.assertEqual(self.effects,[])

    def test_roles_remain_enforced_after_stepup(self):
        handle,session=self.stepup(*self.login("support"))
        self.expect_error(403,"forbidden",lambda:self.post(handle,session))
        self.assertEqual(self.effects,[])

    def test_agent_admission_uses_current_trusted_stepup(self):
        handle,session=self.login()
        self.assertEqual(self.post(handle,session,path="/agent/inspect")[0],200)
        self.assertEqual(self.agent_calls[-1],("inspect","owner",True,None))
        handle,session=self.stepup(handle,session)
        self.assertEqual(self.post(handle,session,path="/agent/execute")[0],200)
        self.assertEqual(self.agent_calls[-1],("execute","owner",True,100100))
        # Existing Agent controller decides whether a route requires explicit
        # step-up; a revoked cookie cannot enter any Agent route at all.
        self.expect_error(401,"session_expired",lambda:self.post(handle,session,
                          path="/agent/execute",during_body=lambda:self.auth.logout(handle)))
        self.assertEqual(len(self.agent_calls),2)

    def test_direct_admission_rechecks_csrf_scope_and_handle_identity(self):
        handle,session=self.stepup(*self.login())
        other_handle,other_session=self.stepup(*self.login())
        self.expect_error(401,"session_expired",lambda:self.auth.authorize_mutation(
            handle,other_session,other_session.csrf,scope="revoke",require_stepup=True))
        self.expect_error(403,"forbidden",lambda:self.auth.authorize_mutation(
            handle,session,other_session.csrf,scope="revoke",require_stepup=True))
        self.assertEqual(self.auth.authorize_mutation(handle,session,session.csrf,
                         scope="revoke",require_stepup=True),100100)
        self.auth.logout(other_handle)
        self.assertEqual(self.effects,[])


if __name__ == "__main__":
    unittest.main()
