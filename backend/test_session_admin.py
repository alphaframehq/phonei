"""Private staging tenant/admin boundary; synthetic SQLite only."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import closing
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import sqlite3
import tempfile
import threading
import unittest
from uuid import uuid4

from session_store import SessionStore
from session_admin import (
    SessionAdminAdapter, SessionAdminGrant, TenantBoundaryError, SCOPES,
    session_expiry_tx, revoke_current_tx, revocation_state_tx,
)
from admin.service import AdminService, ServiceError
from admin.security import Principal as ConsolePrincipal
from admin_approval import Principal as AgentPrincipal, TargetScope
from admin_agent_service import AdminAgentController, AgentGrant, OperatorGrant

TENANT = "tenant-a"
NOW = datetime(2030, 1, 1, 12, tzinfo=timezone.utc)


class SessionAdminTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path = Path(self.temp.name) / "sessions.sqlite"
        self.store = SessionStore(self.path, daily_calls=10, install_daily_calls=3, now=lambda: NOW)
        self.one, self.token = self.store.issue()
        self.two, self.other_token = self.store.issue()
        self.adapter = SessionAdminAdapter(self.store, tenant_id=TENANT)
        self.admin = SessionAdminGrant("operator-a", TENANT, SCOPES, tenant_wide=True)
        self.narrow = SessionAdminGrant("operator-a", TENANT, SCOPES, frozenset((self.one,)))
        self.other = SessionAdminGrant("operator-b", "tenant-b", SCOPES, tenant_wide=True)

    def test_scope_bound_reads_no_raw_data(self):
        self.assertEqual(self.store.reserve("Bearer "+self.token, str(uuid4())), 200)
        self.store.release()
        summary = self.adapter.overview(self.admin)
        self.assertEqual((summary.active, summary.expired, summary.reserved_today), (2,0,1))
        with self.assertRaises(PermissionError): self.adapter.overview(self.narrow)
        with self.assertRaises(PermissionError): self.adapter.overview(self.other)
        self.assertEqual([x.installation_id for x in self.adapter.installations(self.narrow).items], [self.one])
        status = self.adapter.inspect(self.narrow, self.one)
        self.assertEqual(status.reserved_today, 1)
        self.assertTrue(status.active)
        with self.assertRaises(PermissionError): self.adapter.inspect(self.narrow, self.two)
        with self.assertRaises(PermissionError): self.adapter.installations(self.narrow, self.two)
        with self.assertRaises(PermissionError):
            self.adapter.installations(SessionAdminGrant("operator-a",TENANT))
        self.assertNotIn(self.token,repr(status))
        self.assertNotIn(self.other_token,repr(self.adapter.installations(self.admin)))
        self.assertNotIn("token_digest",repr(status))
        self.assertIsNone(self.adapter.inspect(self.admin, str(uuid4())))

    def test_pagination_scoped_target_set(self):
        # 52 exact scoped IDs, fixed page cap, excludes unrelated existing row.
        ids = [self.one]
        for _ in range(51):
            name, _ = self.store.issue()
            ids.append(name)
        grant = SessionAdminGrant("operator-a",TENANT,frozenset(("installations",)),frozenset(ids))
        first = self.adapter.installations(grant)
        self.assertEqual(len(first.items), 50)
        self.assertIsNotNone(first.next_cursor)
        second = self.adapter.installations(grant, first.next_cursor)
        self.assertEqual(len(second.items),2)
        self.assertIsNone(second.next_cursor)
        self.assertEqual({x.installation_id for x in first.items+second.items},set(ids))
        self.assertNotIn(self.two,{x.installation_id for x in first.items+second.items})

    def test_scoped_atomic_revoke_and_audit_preserves_usage(self):
        self.assertEqual(self.store.reserve("Bearer "+self.token,str(uuid4())),200)
        self.store.release()
        with self.assertRaises(ValueError): self.adapter.revoke(self.narrow,self.one)
        with self.assertRaises(PermissionError): self.adapter.revoke(self.narrow,self.two,confirmed=True)
        with self.assertRaises(PermissionError): self.adapter.revoke(self.other,self.one,confirmed=True)
        self.assertTrue(self.store.authorized("Bearer "+self.token))
        self.assertEqual(self.adapter.audit(self.admin),())
        self.assertTrue(self.adapter.revoke(self.narrow,self.one,confirmed=True))
        self.assertFalse(self.store.authorized("Bearer "+self.token))
        self.assertTrue(self.store.authorized("Bearer "+self.other_token))
        self.assertFalse(self.adapter.revoke(self.narrow,self.one,confirmed=True))
        self.assertTrue(self.adapter.revoke(self.admin,self.two,confirmed=True))
        events = self.adapter.audit(self.narrow)
        self.assertEqual([x.result for x in events],["not_found","requested","revoked","requested"])
        self.assertTrue(all(x.target==self.one for x in events))
        summary=self.adapter.overview(self.admin)
        self.assertEqual((summary.reserved_today,summary.revoked_by_console),(1,2))
        with self.store._write() as db:
            rows=repr(db.execute("SELECT * FROM session_admin_audit").fetchall())
        for secret in (self.token,self.other_token,hashlib.sha256(self.token.encode()).hexdigest()):
            self.assertNotIn(secret,rows)
        with self.assertRaises(sqlite3.IntegrityError), self.store._write() as db:
            db.execute("DELETE FROM session_admin_audit")

    def test_failed_audit_rolls_back_revoke(self):
        with self.store._write() as db:
            db.execute("CREATE TRIGGER synthetic_fail BEFORE INSERT ON session_admin_audit "
                       "WHEN NEW.result='revoked' BEGIN SELECT RAISE(ABORT,'synthetic fault'); END")
        with self.assertRaises(sqlite3.IntegrityError):
            self.adapter.revoke(self.narrow,self.one,confirmed=True)
        self.assertTrue(self.store.authorized("Bearer "+self.token))
        self.assertEqual(self.adapter.audit(self.admin),())
        with self.store._write() as db:
            db.execute("DROP TRIGGER synthetic_fail")
        self.assertTrue(self.adapter.revoke(self.narrow,self.one,confirmed=True))

    def test_concurrent_revoke_exactly_one_and_audit_pairs(self):
        barrier=threading.Barrier(2)
        def attempt(_):
            barrier.wait(timeout=3)
            return self.adapter.revoke(self.narrow,self.one,confirmed=True)
        with ThreadPoolExecutor(max_workers=2) as pool:
            self.assertEqual(sorted(pool.map(attempt, range(2))),[False,True])
        self.assertFalse(self.store.authorized("Bearer "+self.token))
        self.assertEqual([x.result for x in self.adapter.audit(self.admin)],
                         ["not_found","requested","revoked","requested"])

    def test_durable_tenant_binding_and_inconsistent_legacy_agent(self):
        restarted=SessionAdminAdapter.open_existing(self.path,tenant_id=TENANT,
                                                    daily_calls=10,install_daily_calls=3,now=lambda:NOW)
        self.assertEqual(restarted.overview(self.admin).active,2)
        with self.assertRaises(TenantBoundaryError):
            SessionAdminAdapter(self.store,tenant_id="tenant-b")
        with self.assertRaises(sqlite3.IntegrityError),self.store._write() as db:
            db.execute("UPDATE session_admin_tenant SET tenant_id='tenant-b'")
        # Synthetic local tamper after a trusted binding: every op re-checks.
        with self.store._write() as db:
            db.execute("DROP TRIGGER session_admin_tenant_no_update")
            db.execute("UPDATE session_admin_tenant SET tenant_id='tenant-b'")
        with self.assertRaises(TenantBoundaryError):self.adapter.overview(self.admin)
        with self.assertRaises(TenantBoundaryError):self.adapter.revoke(self.admin,self.one,confirmed=True)
        self.assertTrue(self.store.authorized("Bearer "+self.token))
        legacy=SessionStore(Path(self.temp.name)/"legacy.sqlite",now=lambda:NOW)
        with legacy._write() as db:
            db.execute("CREATE TABLE agent_proposals(tenant_id TEXT)")
            db.execute("INSERT INTO agent_proposals VALUES('tenant-b')")
        with self.assertRaises(TenantBoundaryError):SessionAdminAdapter(legacy,tenant_id=TENANT)
        with legacy._write() as db:
            self.assertIsNone(db.execute("SELECT 1 FROM sqlite_master WHERE name='session_admin_tenant'").fetchone())

    def test_agent_cannot_bind_same_private_db_to_another_tenant(self):
        tenant="tenant-b"
        target=TargetScope(tenant,"installation",self.one)
        scopes=frozenset(("sessions.read","sessions.revoke"))
        op=AgentPrincipal("operator-b","operator",scopes,frozenset((tenant,)),frozenset((target,)))
        agent=AgentPrincipal("agent-b","agent",scopes,frozenset((tenant,)),frozenset((target,)))
        grant=AgentGrant(agent,hashlib.sha256(b"synthetic").hexdigest(),op.id)
        with self.assertRaises(TenantBoundaryError):
            AdminAgentController(self.store,tenant_id=tenant,agents=(grant,),operators=(OperatorGrant(op),),
                                 human_auth=lambda _value:None)
        self.assertTrue(self.store.authorized("Bearer "+self.token))

    def test_corrupt_session_projection_fails_closed(self):
        with self.store._write() as db:
            db.execute("UPDATE sessions SET expires_at='synthetic-invalid' WHERE installation_id=?",(self.one,))
        with self.assertRaises(ValueError):self.adapter.overview(self.admin)
        with self.assertRaises(ValueError):self.adapter.inspect(self.narrow,self.one)
        with self.assertRaises(ValueError),self.store._write() as db:
            revocation_state_tx(db,TENANT,self.one)
        self.assertEqual(self.adapter.audit(self.admin),())

    def test_data_layer_transaction_primitives_reject_unbound_calls(self):
        with closing(sqlite3.connect(self.path)) as db:
            self.assertFalse(db.in_transaction)
            with self.assertRaises(TenantBoundaryError):session_expiry_tx(db,TENANT,self.one)
            with self.assertRaises(TenantBoundaryError):revoke_current_tx(db,TENANT,self.one)
        self.assertTrue(self.store.authorized("Bearer "+self.token))

    def test_open_existing_fails_without_compatible_schema(self):
        invalid=Path(self.temp.name)/"wrong.sqlite"
        with closing(sqlite3.connect(invalid)):pass
        invalid.chmod(0o600)
        with self.assertRaises(sqlite3.Error):
            SessionAdminAdapter.open_existing(invalid,tenant_id=TENANT)
        with closing(sqlite3.connect(invalid)) as db:
            self.assertEqual(db.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall(),[])
        link=Path(self.temp.name)/"link.sqlite";link.symlink_to(self.path)
        with self.assertRaises(ValueError):
            SessionAdminAdapter.open_existing(link,tenant_id=TENANT)

    def test_console_legacy_history_read_only_and_new_atomic(self):
        audit_path=Path(self.temp.name)/"legacy-audit.sqlite"
        old_at=int(NOW.timestamp())-60
        with closing(sqlite3.connect(audit_path)) as db,db:
            db.execute("CREATE TABLE admin_audit(seq INTEGER PRIMARY KEY AUTOINCREMENT,time_utc INTEGER,"
                       "operator TEXT,action TEXT,target TEXT,result TEXT)")
            db.execute("INSERT INTO admin_audit(time_utc,operator,action,target,result) VALUES(?,?,?,?,?)",
                       (old_at,"operator-a","revoke",self.two,"revoked"))
        audit_path.chmod(0o600)
        service=AdminService(self.path,audit_path,10,3,now=lambda:NOW,tenant_id=TENANT)
        owner=ConsolePrincipal("operator-a","owner")
        self.assertEqual(service.overview(owner)["sessions"]["revoked_by_console"],1)
        self.assertEqual(service.revoke(owner,self.one,True),{"state":"revoked"})
        self.assertFalse(self.store.authorized("Bearer "+self.token))
        events=service.audit(owner)["events"]
        self.assertEqual([row["result"] for row in events],["revoked","requested","revoked"])
        self.assertEqual(events[-1]["target"],self.two)
        self.assertEqual(service.overview(owner)["sessions"]["revoked_by_console"],2)
        with closing(sqlite3.connect(audit_path)) as db:
            self.assertEqual(db.execute("SELECT COUNT(*) FROM admin_audit").fetchone()[0],1)
            with self.assertRaises(sqlite3.IntegrityError):
                db.execute("INSERT INTO admin_audit(time_utc,operator,action,target,result) VALUES(?,?,?,?,?)",
                           (old_at,"operator-a","revoke",self.one,"revoked"))
        with self.assertRaises(TenantBoundaryError):
            AdminService(self.path,audit_path,10,3,now=lambda:NOW,tenant_id="tenant-b")
        self.assertNotIn(self.token,json.dumps(events))


if __name__ == "__main__":
    unittest.main()
