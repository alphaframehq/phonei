#!/usr/bin/env python3
"""Synthetic preparation and metadata policy checks. No network, SDK or keys."""
import hashlib
import io
import json
from pathlib import Path
import tarfile
import tempfile
import unittest
import zipfile

import prepare
import verify
import run_agp

class PolicyTests(unittest.TestCase):
    def archive(self,name,kind=tarfile.REGTYPE):
        out=io.BytesIO()
        with tarfile.open(fileobj=out,mode="w") as tf:
            t=tarfile.TarInfo(name);t.type=kind
            if kind==tarfile.REGTYPE:
                t.size=1;tf.addfile(t,io.BytesIO(b"x"))
            else:
                t.linkname="../outside";tf.addfile(t)
        return out.getvalue()

    def test_source_extract_rejects_escape_and_symlink(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            for name,kind in (("../outside",tarfile.REGTYPE),("link",tarfile.SYMTYPE),("/absolute",tarfile.REGTYPE)):
                with self.subTest(name=name), self.assertRaises(ValueError):
                    prepare.extract_source(self.archive(name,kind),root)
            prepare.extract_source(self.archive("src/example.java"),root)
            self.assertEqual((root/"src/example.java").read_bytes(),b"x")
    def test_unsigned_zip_rejects_v1_material(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk=Path(tmp)/"synthetic.apk"
            with zipfile.ZipFile(apk,"w") as z: z.writestr("AndroidManifest.xml","synthetic")
            self.assertIn("AndroidManifest.xml",verify.unsigned_zip(apk))
            with zipfile.ZipFile(apk,"a") as z: z.writestr("META-INF/TEST.SF","synthetic")
            with self.assertRaises(ValueError): verify.unsigned_zip(apk)
    def test_verified_prepared_changes_refused(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp);project=root/"build-parity";project.mkdir()
            stage=project/"reader-runtime";stage.mkdir()
            source=root/"source.txt";source.write_text("source")
            build=project/"build.gradle";build.write_text("build")
            jar=stage/"x.jar";jar.write_text("jar")
            data={"source_files":{"source.txt":verify.sha(source)},
                  "build_inputs":{"build.gradle":verify.sha(build)},
                  "reader_staged":{"x.jar":verify.sha(jar)}}
            (project/"candidate-provenance.json").write_text(json.dumps(data))
            verify.verify_prepared(project)
            for path in (source,build,jar):
                old=path.read_bytes();path.write_bytes(b"tampered")
                with self.subTest(path=path.name), self.assertRaises(ValueError):
                    verify.verify_prepared(project)
                path.write_bytes(old)
            (root/"extra.txt").write_text("extra")
            with self.assertRaises(ValueError): verify.verify_prepared(project)
    def test_dependency_metadata_must_be_nonempty_and_exact(self):
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"verification.xml"
            conf="<configuration><verify-metadata>true</verify-metadata></configuration>"
            component='<component group="com.android.tools.build" name="gradle" version="8.13.2"><artifact name="gradle-8.13.2.jar"><sha256 value="'+run_agp.AGP_SHA+'"/></artifact></component>'
            aapt='<component group="com.android.tools.build" name="aapt2" version="8.13.2-14304508"><artifact name="aapt2-8.13.2-14304508-linux.jar"><sha256 value="'+run_agp.AAPT2_SHA+'"/></artifact></component>'
            valid="<verification-metadata>"+conf+"<components>"+component+aapt+"</components></verification-metadata>"
            path.write_text(valid);run_agp.validate_metadata(path)
            for bad in (valid.replace(component,""),valid.replace("8.13.2","8.13.1"),
                        valid.replace("true","false"),valid.replace(conf,conf.replace("</configuration>","<trusted-artifacts><trust group='any'/></trusted-artifacts></configuration>")),
                        valid.replace(run_agp.AGP_SHA,"b"*64),valid.replace(aapt,""),valid.replace(run_agp.AAPT2_SHA,"bad")):
                path.write_text(bad)
                with self.assertRaises(ValueError):run_agp.validate_metadata(path)

if __name__=="__main__":unittest.main()
