"""Independent performance, source security and Telugu reporting regression tests."""

import json
import os
import subprocess
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

from tools.evo.daily_telugu_report import EvolutionMemoryAndReporter
from tools.evo.perf_gate import PerformanceGate
from tools.evo.security_qa_gate import validate_candidate

PROTECTED_SOURCE = "\n".join(
    f"class {name}" for name in (
        "OnlineBackgroundVoiceService",
        "MicLease",
        "WakeOrbActivity",
        "GeminiLiveDuplexEngine",
    )
)

MANIFEST = """<manifest xmlns:android="http://schemas.android.com/apk/res/android">
  <uses-permission android:name="android.permission.RECORD_AUDIO" />
  <service android:name=".omega.OnlineBackgroundVoiceService" />
</manifest>
"""


def make_repo(root: Path, extra_files=None) -> Path:
    """Create a minimal but structurally valid candidate repository."""
    main = root / "app" / "src" / "main"
    (main / "java" / "com" / "example").mkdir(parents=True)
    (main / "AndroidManifest.xml").write_text(MANIFEST, encoding="utf-8")
    (main / "java" / "com" / "example" / "VoiceCore.kt").write_text(
        PROTECTED_SOURCE + "\n", encoding="utf-8"
    )
    (root / "app" / "build.gradle.kts").write_text(
        'dependencies {\n    implementation("org.example:lib:1.0.0")\n}\n', encoding="utf-8"
    )
    (root / "gradle").mkdir()
    (root / "gradle" / "libs.versions.toml").write_text('[versions]\nlib = "1.0.0"\n', encoding="utf-8")
    for rel, content in (extra_files or {}).items():
        target = root / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(content, encoding="utf-8")
    return root


def git(repo: Path, *args: str) -> str:
    return subprocess.run(
        ["git", *args], cwd=repo, capture_output=True, text=True, check=True
    ).stdout.strip()


class Stage4PerformanceGateTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.gate = PerformanceGate(state_dir=Path(self.tmp.name))

    def tearDown(self):
        self.tmp.cleanup()

    def test_build_metrics_are_compared_and_nonfinite_values_rejected(self):
        baseline = {"build_time_ms": 100.0, "apk_size_bytes": 1000.0}
        self.assertTrue(self.gate.compare_candidate({"build_time_ms": 90.0, "apk_size_bytes": 1000.0}, baseline)["accepted"])
        self.assertFalse(self.gate.compare_candidate({"build_time_ms": 120.0, "apk_size_bytes": 1000.0}, baseline)["accepted"])
        self.assertFalse(self.gate.compare_candidate({"build_time_ms": float("nan"), "apk_size_bytes": 900.0}, baseline)["accepted"])

    def test_missing_or_boolean_candidate_measurement_is_not_a_pass(self):
        base = {"build_time_ms": 100.0, "apk_size_bytes": 1000.0}
        result = self.gate.compare_candidate({"build_time_ms": 90.0}, base)
        self.assertFalse(result["accepted"])
        self.assertIn("apk_size_bytes: candidate measurement missing", result["regressions"])
        self.assertFalse(self.gate.compare_candidate({"build_time_ms": True, "apk_size_bytes": 900.0}, base)["accepted"])

    def test_missing_baseline_is_never_fabricated(self):
        result = self.gate.compare_candidate({"voice_response_latency_ms": 100.0})
        self.assertFalse(result["accepted"])
        self.assertEqual(result["status"], "NO_VERIFIED_BASELINE")

    def test_regression_is_rejected_and_improvement_accepted(self):
        baseline = {"voice_response_latency_ms": 100.0}
        regressed = self.gate.compare_candidate({"voice_response_latency_ms": 110.0}, baseline)
        self.assertFalse(regressed["accepted"])
        self.assertEqual(regressed["status"], "MEASURED_REJECT")
        improved = self.gate.compare_candidate({"voice_response_latency_ms": 90.0}, baseline)
        self.assertTrue(improved["accepted"])
        self.assertEqual(improved["status"], "MEASURED_PASS")

    def test_no_overlapping_metrics_is_rejected(self):
        result = self.gate.compare_candidate({"unknown_metric": 1.0}, {"voice_response_latency_ms": 100.0})
        self.assertEqual(result["status"], "NO_OVERLAPPING_MEASUREMENTS")

    def test_baseline_requires_measured_positive_values(self):
        with self.assertRaises(ValueError):
            self.gate.save_verified_baseline("c" * 40, {})
        with self.assertRaises(ValueError):
            self.gate.save_verified_baseline("c" * 40, {"voice_response_latency_ms": 0.0})
        self.gate.save_verified_baseline("c" * 40, {"voice_response_latency_ms": 100.0})
        self.assertEqual(self.gate.load_verified_baseline(), {"voice_response_latency_ms": 100.0})

    def test_measurement_file_flow(self):
        candidate = Path(self.tmp.name) / "candidate.json"
        candidate.write_text(json.dumps({"metrics": {"voice_response_latency_ms": 80.0}}))
        self.assertEqual(
            self.gate.evaluate_measurement_files(candidate)["status"], "NO_VERIFIED_BASELINE"
        )
        self.gate.save_verified_baseline("d" * 40, {"voice_response_latency_ms": 100.0})
        self.assertTrue(self.gate.evaluate_measurement_files(candidate)["accepted"])


class Stage5SecurityGateTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = make_repo(Path(self.tmp.name))

    def tearDown(self):
        self.tmp.cleanup()

    def test_clean_candidate_passes(self):
        result = validate_candidate(self.root, ["app/src/main/java/com/example/VoiceCore.kt"])
        self.assertTrue(result["passed"], result["violations"])

    def test_guard_tampering_is_blocked_but_bootstrap_creation_is_allowed(self):
        rel = "tools/evo/security_qa_gate.py"
        (self.root / rel).parent.mkdir(parents=True)
        (self.root / rel).write_text("# gate\n", encoding="utf-8")
        tampered = validate_candidate(self.root, [rel])
        self.assertFalse(tampered["passed"])
        created = validate_candidate(self.root, [rel], added_files=[rel])
        self.assertTrue(created["passed"], created["violations"])

    def test_hardcoded_secret_is_blocked(self):
        secret = "AIza" + "A" * 35
        (self.root / "app" / "src" / "main" / "java" / "com" / "example" / "Leak.kt").write_text(
            f'val key = "{secret}"\n', encoding="utf-8"
        )
        result = validate_candidate(self.root, ["app/src/main/java/com/example/Leak.kt"])
        self.assertFalse(result["passed"])
        self.assertTrue(any("Secret material" in v for v in result["violations"]))

    def test_removed_microphone_protections_are_blocked(self):
        manifest = self.root / "app" / "src" / "main" / "AndroidManifest.xml"
        manifest.write_text("<manifest/>", encoding="utf-8")
        result = validate_candidate(self.root, ["app/src/main/AndroidManifest.xml"])
        self.assertFalse(result["passed"])
        self.assertTrue(any("RECORD_AUDIO" in v for v in result["violations"]))

    def test_missing_protected_voice_component_is_blocked(self):
        core = self.root / "app" / "src" / "main" / "java" / "com" / "example" / "VoiceCore.kt"
        core.write_text("class OnlineBackgroundVoiceService\n", encoding="utf-8")
        result = validate_candidate(self.root, [])
        self.assertFalse(result["passed"])
        self.assertTrue(any("MicLease" in v for v in result["violations"]))


class Stage7TeluguReportTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.reporter = EvolutionMemoryAndReporter(state_dir=Path(self.tmp.name))
        self.nine_am_ist = datetime(2026, 12, 6, 3, 30, tzinfo=timezone.utc)  # 09:00 Asia/Kolkata

    def tearDown(self):
        self.tmp.cleanup()

    def test_daily_report_due_only_after_schedule_once(self):
        self.assertFalse(self.reporter.is_daily_report_due(datetime(2026, 12, 6, 3, 0, tzinfo=timezone.utc)))
        self.assertTrue(self.reporter.is_daily_report_due(self.nine_am_ist))
        self.reporter.emit_daily_report_payload(self.nine_am_ist)
        self.assertFalse(self.reporter.is_daily_report_due(self.nine_am_ist))

    def test_telugu_report_uses_real_daily_metrics(self):
        self.reporter.record_event("INSPECTED", {"count": 240}, now_utc=self.nine_am_ist)
        self.reporter.record_event("BUG_FOUND", {}, now_utc=self.nine_am_ist)
        self.reporter.record_event("REPAIR_LOCAL_PASS", {}, now_utc=self.nine_am_ist)
        evidence = {"commit_sha": "a" * 40, "event_id": "repair-1"}
        self.reporter.record_event("BUG_FIXED_VERIFIED", evidence, now_utc=self.nine_am_ist)
        self.reporter.record_event("BUG_FIXED_VERIFIED", evidence, now_utc=self.nine_am_ist)
        self.reporter.record_event("FEATURE_TESTING", {"title": "Offline calculator"}, now_utc=self.nine_am_ist)
        payload = self.reporter.emit_daily_report_payload(self.nine_am_ist)
        text = payload["spoken_telugu_text"]
        self.assertIn("బాస్", text)
        self.assertIn("240", text)
        self.assertIn("ఒక కొత్త ఫీచర్", text)
        self.assertIn("సురక్షితంగా", text)
        self.assertEqual(payload["verified_metrics"]["bugs_fixed"], 1)
        self.assertTrue(
            (Path(self.tmp.name) / "reports" / "latest_telugu_report.json").exists()
        )

    def test_local_pass_never_counts_as_verified(self):
        self.reporter.record_event("REPAIR_LOCAL_PASS", {}, now_utc=self.nine_am_ist)
        payload = self.reporter.emit_daily_report_payload(self.nine_am_ist, queue_counts={"PENDING": 3})
        self.assertEqual(0, payload["verified_metrics"]["bugs_fixed"])
        self.assertEqual(3, payload["verified_metrics"]["pending_tasks"])
        with self.assertRaises(ValueError):
            self.reporter.record_event("BUG_FIXED_VERIFIED", {}, now_utc=self.nine_am_ist)

    def test_event_counters_accumulate_and_are_bounded(self):
        for _ in range(3):
            self.reporter.record_event("REPAIR_FAILED", {}, now_utc=self.nine_am_ist)
        memory = self.reporter.load_memory()
        day = memory["daily_metrics"]["2026-12-06"]
        self.assertEqual(day["failed_repairs"], 3)
        self.assertEqual(len(memory["history"]), 3)


if __name__ == "__main__":
    unittest.main()
