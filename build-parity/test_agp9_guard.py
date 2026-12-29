#!/usr/bin/env python3
"""Synthetic review-gate tests; no AGP plugin, network, build or signer."""
import copy,unittest
import run_agp9 as r

class ReviewTests(unittest.TestCase):
    def record(self):
        return {"status":"reviewed_for_unsigned_isolated_java_parity",
                "source_commit":"a"*40,"agp_version":"9.5.3","gradle_version":"9.6.1",
                "verification_sha256":r.CANDIDATE_METADATA_SHA,"graph_sha256":r.CANDIDATE_LOCK_SHA,
                "all_binary_independent_official_bytes_or_publisher_verified":True,
                "all_metadata_verified":True,"license_review_complete":True,
                "build_tool_cve_exposure_review_complete":True,
                "trusted_source_only_no_external_inputs_no_jwt":True,
                "dedicated_disposable_workspace_no_credentials_or_user_data":True,
                "jose4j_cve_2024_29371_decision":"isolated_trusted_source_unsigned_apk_only",
                "production_signing_approved":False}
    def check(self,rec):
        r.validate_review(rec,"a"*40,r.CANDIDATE_METADATA_SHA,r.CANDIDATE_LOCK_SHA)
    def test_candidate_and_missing_gate_refused(self):
        with self.assertRaises(ValueError): self.check({"status":"CANDIDATE_ONLY_NOT_TRUST_APPROVAL"})
        self.check(self.record()) # synthetic shape only, not actual approval
        for key in ("all_metadata_verified","license_review_complete",
                    "all_binary_independent_official_bytes_or_publisher_verified",
                    "build_tool_cve_exposure_review_complete",
                    "trusted_source_only_no_external_inputs_no_jwt",
                    "dedicated_disposable_workspace_no_credentials_or_user_data"):
            rec=self.record();rec[key]=False
            with self.subTest(key=key),self.assertRaises(ValueError):self.check(rec)
    def test_source_pin_signing_or_jose_decision_refused(self):
        for key,value in (("source_commit","b"*40),("verification_sha256","b"*64),
                          ("graph_sha256","c"*64),("production_signing_approved",True),
                          ("jose4j_cve_2024_29371_decision","unreviewed")):
            rec=self.record();rec[key]=value
            with self.subTest(key=key),self.assertRaises(ValueError):self.check(rec)
    def test_lock_rejects_unreviewed_versions(self):
        safe="com.android.tools.build:gradle:9.5.3=toolchain\ncom.android.tools.build:aapt2:9.5.3-16666295=toolchain\norg.apache.commons:commons-compress:1.27.1=toolchain\norg.bitbucket.b_c:jose4j:0.9.5=toolchain\n"
        r.validate_lock(safe)
        for old,new in (("9.5.3=toolchain","8.13.2=toolchain"),("1.27.1=toolchain","1.21=toolchain"),("0.9.5=toolchain","0.9.7=toolchain")):
            with self.assertRaises(ValueError):r.validate_lock(safe.replace(old,new))
if __name__=="__main__":unittest.main()
