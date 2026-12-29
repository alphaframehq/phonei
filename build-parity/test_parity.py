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
    def test_speech_query_allowlist_is_exact(self):
        def node(tag,children=(),attrs=None):
            return {"tag":tag,"children":list(children),"attrs":attrs or {}}
        def intent(action,*,extra=(),attrs=None):
            return node("intent",[node("action",attrs={"android:name":'"'+action+'"'}),*extra],attrs)
        def root(children,attrs=None):
            return node("manifest",[node("queries",children,attrs)])
        stt="android.speech.RecognitionService";tts="android.intent.action.TTS_SERVICE"
        for order in ([intent(stt),intent(tts)],[intent(tts),intent(stt)]):
            verify.verify_speech_queries(root(order))
        cases={
            "absent":node("manifest"),
            "missing_tts":root([intent(stt)]),
            "missing_stt":root([intent(tts)]),
            "duplicate_stt":root([intent(stt),intent(stt)]),
            "duplicate_tts":root([intent(tts),intent(tts)]),
            "unrelated":root([intent(stt),intent("android.intent.action.VIEW")]),
            "third_query":root([intent(stt),intent(tts),intent("android.intent.action.VIEW")]),
            "package_query":root([intent(stt),node("package",attrs={"android:name":'"example.test"'})]),
            "provider_query":root([intent(stt),node("provider",attrs={"android:authorities":'"test"'})]),
            "extra_mime":root([intent(stt),intent(tts,extra=[node("data")])]),
            "nested_action":root([intent(stt),node("intent",[node("action",[node("data")],{"android:name":'"'+tts+'"'})])]),
            "intent_attr":root([intent(stt),intent(tts,attrs={"android:label":'"test"'})]),
            "action_attr":root([intent(stt),node("intent",[node("action",attrs={"android:name":'"'+tts+'"',"android:label":'"test"'})])]),
            "queries_attr":root([intent(stt),intent(tts)],{"android:label":'"test"'}),
            "duplicate_queries":node("manifest",[node("queries",[intent(stt)]),node("queries",[intent(tts)])]),
        }
        for name,q in cases.items():
            with self.subTest(case=name),self.assertRaises(ValueError):
                verify.verify_speech_queries(q)
        self.assertNotIn("android.permission.QUERY_ALL_PACKAGES",verify.PERMISSIONS)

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

    def test_unreviewed_graph_and_known_vulnerability_rejected(self):
        lock="com.android.tools.build:gradle:8.13.2=toolchain\ncom.android.tools.build:aapt2:8.13.2-14304508=toolchain\norg.apache.commons:commons-compress:1.21=toolchain\n"
        with self.assertRaises(ValueError): run_agp.validate_lock(lock)
        run_agp.validate_lock(lock.replace("1.21=","1.27.1="))
        verification="a"*64; graph="b"*64
        with self.assertRaises(ValueError):
            run_agp.validate_review({"status":"CANDIDATE_ONLY_NOT_TRUST_APPROVAL"},verification,graph)
        record={"status":"reviewed_for_isolated_parity","verification_sha256":verification,"graph_sha256":graph,
                "all_binary_publisher_or_signature_verified":True,"all_metadata_verified":True,
                "license_review_complete":True,"build_tool_vulnerability_review_complete":True}
        run_agp.validate_review(record,verification,graph)
        record["license_review_complete"]=False
        with self.assertRaises(ValueError):run_agp.validate_review(record,verification,graph)
if __name__=="__main__":unittest.main()
