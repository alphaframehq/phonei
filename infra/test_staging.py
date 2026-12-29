"""CPU-light offline staging template tests using temporary fake Git/SQLite."""
import gzip
import io
import json
import os
from pathlib import Path
import sqlite3
import subprocess
import tarfile
import tempfile
import unittest
from contextlib import closing

from build_runtime import PROFILES, MANIFEST, build, verify
from staging_tools import backup_sqlite, check_health, validate_templates


class BundleTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root=Path(self.tmp.name)
        self.repo=self.root/"repo";self.repo.mkdir()
        self.git("init","-q")
        self.git("config","user.name","Synthetic Fixture")
        self.git("config","user.email","fixture@example.invalid")
        for name in PROFILES["staging-full"]:
            p=self.repo/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text("synthetic "+name,encoding="utf-8")
        (self.repo/".env").write_text("synthetic-private-value")
        (self.repo/"backend/test_extra.py").write_text("not runtime")
        self.commit=self.commit_all()

    def git(self,*args):
        return subprocess.check_output(["git","-C",str(self.repo),*args],stderr=subprocess.STDOUT).decode().strip()

    def commit_all(self):
        self.git("add",".");self.git("commit","-qm","fixture")
        return self.git("rev-parse","HEAD")

    def test_deterministic_exact_commit_and_allowlist(self):
        first=self.root/"a.tar.gz";second=self.root/"b.tar.gz"
        a=build(self.repo,self.commit,"staging-full",first)
        # Dirty working tree or private incidental files never enter archive.
        (self.repo/"backend/server.py").write_text("uncommitted")
        b=build(self.repo,self.commit,"staging-full",second)
        self.assertEqual(a,b);self.assertEqual(first.read_bytes(),second.read_bytes())
        with tarfile.open(first) as tar:
            self.assertEqual(set(tar.getnames()),set(PROFILES["staging-full"])|{MANIFEST})
            self.assertEqual(tar.extractfile("backend/server.py").read(),b"synthetic backend/server.py")
            self.assertNotIn(".env",tar.getnames())
            self.assertIn("backend/admin/transport.py",tar.getnames())
            self.assertEqual(tar.extractfile("backend/admin/transport.py").read(),
                             b"synthetic backend/admin/transport.py")
            self.assertNotIn("backend/admin/transport.py",PROFILES["gateway-only"])
            for name in ("backend/stream_protocol.py","backend/stream_transport.py","backend/gateway_http.py",
                         "backend/stream_connect.py","backend/provider_transport.py","backend/attachment_contract.py"):
                self.assertIn(name,PROFILES["gateway-only"])
                self.assertEqual(tar.extractfile(name).read(),("synthetic "+name).encode())
        self.assertEqual(verify(first,self.commit,"staging-full",a["sha256"]),a)
        with self.assertRaises(ValueError):verify(first,self.commit,"staging-full","0"*64)
        with self.assertRaises(ValueError):verify(first,self.commit,"gateway-only")
        with self.assertRaises(FileExistsError):build(self.repo,self.commit,"staging-full",first)
        self.assertEqual(os.stat(first).st_mode & 0o777,0o600)

    def test_missing_admin_or_symlink_rejected(self):
        target=self.repo/"backend/admin/static/i18n.js";target.unlink()
        missing=self.commit_all()
        with self.assertRaises(ValueError):build(self.repo,missing,"staging-full",self.root/"missing.tar.gz")
        build(self.repo,missing,"gateway-only",self.root/"gateway.tar.gz")
        target.symlink_to("../../server.py")
        symlink=self.commit_all()
        with self.assertRaises(ValueError):build(self.repo,symlink,"staging-full",self.root/"symlink.tar.gz")
        with self.assertRaises(ValueError):build(self.repo,"HEAD","gateway-only",self.root/"bad.tar.gz")

    def test_tampered_tar_member_and_manifest_rejected(self):
        original=self.root/"good.tar.gz";build(self.repo,self.commit,"gateway-only",original)
        with tarfile.open(original) as tar:
            files={name:tar.extractfile(name).read() for name in tar.getnames()}
        def forged(name,content):
            file=self.root/"bad.tar.gz"
            with tarfile.open(file,"w:gz") as tar:
                for path,data in files.items():
                    entry=tarfile.TarInfo(path);entry.size=len(data);entry.mode=0o644
                    tar.addfile(entry,io.BytesIO(data))
                entry=tarfile.TarInfo(name);entry.size=len(content);entry.mode=0o644
                tar.addfile(entry,io.BytesIO(content))
            with self.assertRaises(ValueError):verify(file,self.commit,"gateway-only")
        forged("../outside",b"bad")
        forged("backend/server.py",b"duplicate")
        self.assertFalse((self.root/"outside").exists())
        files["backend/server.py"]=b"tampered"
        bad=self.root/"tampered.tar.gz"
        with tarfile.open(bad,"w:gz") as tar:
            for path,data in files.items():
                entry=tarfile.TarInfo(path);entry.size=len(data);entry.mode=0o644
                tar.addfile(entry,io.BytesIO(data))
        with self.assertRaises(ValueError):verify(bad,self.commit,"gateway-only")


class ToolsTest(unittest.TestCase):
    def test_backup_snapshot_privacy_and_rollback(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);root.chmod(0o700)
            db=root/"source.sqlite";snapshot=root/"snapshot.sqlite"
            with closing(sqlite3.connect(db)) as conn,conn:
                conn.execute("CREATE TABLE fixture (value TEXT)")
                conn.execute("INSERT INTO fixture VALUES ('synthetic')")
            db.chmod(0o600)
            result=backup_sqlite(db,snapshot)
            self.assertEqual(result["status"],"verified_local_snapshot")
            self.assertEqual(snapshot.stat().st_mode & 0o777,0o600)
            with closing(sqlite3.connect(db)) as conn,conn:
                conn.execute("INSERT INTO fixture VALUES ('later')")
            with closing(sqlite3.connect(snapshot)) as conn:
                self.assertEqual(conn.execute("SELECT value FROM fixture").fetchall(),[("synthetic",)])
            with self.assertRaises(FileExistsError):backup_sqlite(db,snapshot)
            bad=root/"bad.sqlite"
            with self.assertRaises(ValueError):backup_sqlite(db,bad,max_bytes=4096)
            self.assertFalse(bad.exists())
            db.chmod(0o644)
            with self.assertRaises(ValueError):backup_sqlite(db,bad)
            self.assertFalse(bad.exists())

    def test_health_routes_liveness_only(self):
        calls=[]
        def fake(port,path,size):
            calls.append((port,path,size))
            if path=="/healthz":
                return 200,"application/json",b'{"service":"phonei","status":"running"}'
            return 200,"text/html; charset=utf-8",b"<title>Phonei Admin</title>"
        result=check_health("staging-full",fake)
        self.assertEqual([(p,s) for p,s,_ in calls],[(8080,"/healthz"),(8765,"/admin/")])
        self.assertEqual(result["provider_readiness"],"not_checked")
        self.assertEqual(result["database_readiness"],"not_checked")
        with self.assertRaises(ValueError):check_health("gateway-only",lambda *_:(302,"text/html",b"redirect"))

    def test_template_allowlist_and_no_secrets(self):
        root=Path(__file__).resolve().parent/"staging"
        self.assertEqual(validate_templates(root),{"static_invariants":"verified"})
        with tempfile.TemporaryDirectory() as temp:
            target=Path(temp)
            for file in root.iterdir():
                if file.is_file():(target/file.name).write_bytes(file.read_bytes())
            proxy=target/"nginx.conf.template"
            proxy.write_text(proxy.read_text().replace("127.0.0.1:8443","0.0.0.0:8443"))
            with self.assertRaises(ValueError):validate_templates(target)


if __name__=="__main__":
    unittest.main()
