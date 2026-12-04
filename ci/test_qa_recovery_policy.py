import importlib.util
import pathlib
import unittest
spec=importlib.util.spec_from_file_location("qa_recovery",pathlib.Path(__file__).with_name("qa-recovery-policy.py"))
m=importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)
class RecoveryPolicyTest(unittest.TestCase):
    def test_quota_is_not_code_error(self):
        self.assertEqual(m.classify("provider-api","Gemini Telugu TTS FAIL HTTP 429"),"provider_credentials_billing_or_quota")
    def test_failed_acceptance_is_never_retried_alone(self):
        self.assertEqual(m.decision([{"category":"acceptance_evidence_required"}]),"report")
    def test_retry_only_transient(self):
        self.assertEqual(m.classify("build-and-verify","temporary failure in name resolution"),"transient_infrastructure")
        self.assertEqual(m.decision([{"category":"transient_infrastructure"}]),"retry")
        self.assertEqual(m.decision([{"category":"transient_infrastructure"},{"category":"regression_needs_diagnosis"}]),"report")
    def test_assertion_not_transient(self):
        self.assertEqual(m.classify("build-and-verify","AssertionError: device offline"),"technical_failure_needs_diagnosis")
    def test_explicit_compiler_failure(self):
        self.assertEqual(m.classify("build-and-verify","e: file:///x/app/src/main/java/com/example/voice/PreloadedAckPlayer.kt:12: unresolved"),"bounded_source_repair")
    def test_signature_failure(self):
        self.assertEqual(m.classify("build-and-verify","Signing certificate mismatch"),"signing_or_security_blocker")

    def test_actual_apk_build_compiler_diagnosis(self):
        log = "e: file:///runner/app/src/main/java/com/example/ai/FinancialPulseEngine.kt:12:4 Unresolved reference hidden"
        self.assertEqual(m.classify("build", log), "bounded_source_repair")
        locations = m.compiler_locations(log)
        self.assertEqual(locations, [(m.REPAIR_FILE, 12, 4)])
        task = m.repair_task([{"category": "bounded_source_repair", "locations": locations}])
        self.assertIn("12:4", task)
        self.assertNotIn("hidden", task)

    def test_protected_and_mixed_failures_cannot_propose(self):
        good = {"category": "bounded_source_repair", "locations": [(m.REPAIR_FILE, 3, 2)]}
        protected = {"category": "bounded_source_repair", "locations": [("app/src/main/java/com/example/voice/MicLease.kt", 3, 2)]}
        self.assertEqual(m.repair_task([protected]), "")
        self.assertEqual(m.repair_task([good, protected]), "")
        self.assertEqual(m.repair_task([good, {"category": "provider_credentials_billing_or_quota", "locations": []}]), "")
        self.assertEqual(m.repair_task([{"category": "bounded_source_repair", "locations": []}]), "")
        self.assertEqual(m.classify("build", "HTTP 429"), "provider_credentials_billing_or_quota")
