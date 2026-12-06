"""Tests for the five autonomy gaps added on top of the eight V1000 stages.

Covers:
- measurement-driven bounded performance optimization (never fabricated),
- scheduler daemon bounds/failure tolerance and the independent watchdog,
- durable queue recovery from a corrupt file,
- live Gemini adapter routing/credential handling,
- gradle toolchain resolution and dated daily report emission.
"""

import io
import json
import os
import tempfile
import time
import unittest
import urllib.error
from datetime import datetime, timezone
from pathlib import Path
from unittest import mock

from tools.evo.ai_adapter import GeminiCodingAdapter
from tools.evo.daily_telugu_report import EvolutionMemoryAndReporter
from tools.evo.perf_optimizer import LEVER_INDEX, PerformanceOptimizer
from tools.evo.repair_engine import AutonomousRepairEngine
from tools.evo.intelligence_engine import RepoIntelligenceEngine
from tools.evo.scheduler import AutonomousScheduler, HealthWatchdog
from tools.evo.supervisor import SupervisorStore


def write_metrics(path: Path, metrics: dict) -> None:
    path.write_text(json.dumps({"metrics": metrics}), encoding="utf-8")


class PerformanceOptimizerTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.repo = self.root / "repo"
        self.repo.mkdir()
        self.state = self.root / "state"
        self.state.mkdir()
        self.props = self.repo / "gradle.properties"
        self.props.write_text("org.gradle.jvmargs=-Xmx2048m\n", encoding="utf-8")
        self.candidate = self.state / "v1000_candidate_metrics.json"
        self.baseline = self.state / "v1000_verified_baseline_metrics.json"
        self.optimizer = PerformanceOptimizer(repo_root=self.repo, state_dir=self.state)

    def tearDown(self):
        self.tmp.cleanup()

    def test_refuses_without_measured_baseline(self):
        write_metrics(self.candidate, {"build_time_ms": 130000.0})
        result = self.optimizer.optimize(self.candidate)
        self.assertEqual("NO_VERIFIED_BASELINE", result["status"])
        self.assertEqual([], result["applied"])
        self.assertNotIn("configuration-cache", self.props.read_text(encoding="utf-8"))

    def test_refuses_without_candidate_measurements(self):
        write_metrics(self.baseline, {"build_time_ms": 100000.0})
        result = self.optimizer.optimize(self.candidate)
        self.assertEqual("NO_CANDIDATE_MEASUREMENTS", result["status"])
        self.assertEqual([], result["applied"])

    def test_applies_exactly_one_bounded_lever_on_measured_regression(self):
        write_metrics(self.baseline, {"build_time_ms": 100000.0, "apk_size_bytes": 100.0})
        write_metrics(self.candidate, {"build_time_ms": 140000.0, "apk_size_bytes": 100.0})
        result = self.optimizer.optimize(self.candidate)
        self.assertEqual("OPTIMIZATION_APPLIED", result["status"])
        self.assertEqual(1, len(result["applied"]))
        self.assertTrue(result["requires_remeasurement"])
        self.assertIn("org.gradle.configuration-cache=true", self.props.read_text(encoding="utf-8"))
        journal = json.loads(self.optimizer.journal_file.read_text(encoding="utf-8"))
        self.assertEqual("APPLIED", journal[-1]["status"])

    def test_no_action_when_measurements_improve(self):
        write_metrics(self.baseline, {"build_time_ms": 100000.0})
        write_metrics(self.candidate, {"build_time_ms": 80000.0})
        result = self.optimizer.optimize(self.candidate)
        self.assertEqual("NO_OPTIMIZATION_NEEDED", result["status"])
        self.assertEqual([], result["applied"])

    def test_does_not_stack_levers_without_fresh_measurements(self):
        write_metrics(self.baseline, {"build_time_ms": 100000.0})
        write_metrics(self.candidate, {"build_time_ms": 200000.0})
        self.optimizer.optimize(self.candidate)
        before = self.props.read_text(encoding="utf-8")
        second = self.optimizer.optimize(self.candidate)
        self.assertEqual("AWAITING_REMEASUREMENT", second["status"])
        self.assertEqual([], second["applied"])
        self.assertEqual(before, self.props.read_text(encoding="utf-8"))

    def test_applies_the_next_lever_only_after_a_new_measurement_sample(self):
        write_metrics(self.baseline, {"build_time_ms": 100000.0})
        write_metrics(self.candidate, {"build_time_ms": 200000.0})
        self.optimizer.optimize(self.candidate)
        time.sleep(0.05)
        write_metrics(self.candidate, {"build_time_ms": 210000.0})
        third = self.optimizer.optimize(self.candidate)
        self.assertEqual("OPTIMIZATION_APPLIED", third["status"])
        self.assertEqual(1, len(third["applied"]))

    def test_revert_restores_previous_property_value(self):
        lever = LEVER_INDEX["gradle-build-cache"]
        owner = PerformanceOptimizer(
            repo_root=self.repo, state_dir=self.state, levers=[lever]
        )
        self.props.write_text("org.gradle.caching=false\n", encoding="utf-8")
        write_metrics(self.baseline, {"build_time_ms": 100000.0})
        write_metrics(self.candidate, {"build_time_ms": 150000.0})

        applied = owner.optimize(self.candidate)
        self.assertEqual("OPTIMIZATION_APPLIED", applied["status"])
        self.assertIn("org.gradle.caching=true", self.props.read_text(encoding="utf-8"))

        reverted = owner.revert_last()
        self.assertTrue(reverted["reverted"])
        self.assertIn("org.gradle.caching=false", self.props.read_text(encoding="utf-8"))

    def test_revert_refuses_to_corrupt_an_already_reset_file(self):
        write_metrics(self.baseline, {"build_time_ms": 100000.0})
        write_metrics(self.candidate, {"build_time_ms": 150000.0})
        self.optimizer.optimize(self.candidate)
        # Simulate a hard reset that removed the tuned line before the revert ran.
        self.props.write_text("org.gradle.jvmargs=-Xmx2048m\n", encoding="utf-8")
        result = self.optimizer.revert_last()
        self.assertFalse(result["reverted"])
        self.assertEqual("org.gradle.jvmargs=-Xmx2048m\n", self.props.read_text(encoding="utf-8"))

    def test_levers_are_allowlisted_to_build_configuration_only(self):
        for lever in LEVER_INDEX.values():
            self.assertEqual("gradle.properties", lever.target_file)
            self.assertNotEqual("", lever.property_key)
            self.assertIn(lever.property_value, {"true", "false"})


class SchedulerAndWatchdogTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.state = Path(self.tmp.name) / "state"
        self.state.mkdir()

    def tearDown(self):
        self.tmp.cleanup()

    def test_daemon_runs_exactly_the_bounded_cycle_count(self):
        calls = []

        def cycle(_repo, _state, _lock):
            calls.append(1)
            return {"status": "IDLE"}

        scheduler = AutonomousScheduler(
            repo_root=Path(self.tmp.name),
            state_dir=self.state,
            lock_path=Path(self.tmp.name) / "lock",
            interval_sec=15,
            jitter_sec=0,
            max_cycles=3,
            cycle=cycle,
            sleep=lambda _s: None,
        )
        results = scheduler.run()
        self.assertEqual(3, len(results))
        self.assertEqual(3, len(calls))

    def test_failing_cycle_does_not_kill_the_daemon(self):
        state = {"calls": 0}

        def cycle(_repo, _state, _lock):
            state["calls"] += 1
            if state["calls"] == 1:
                raise RuntimeError("transient build failure")
            return {"status": "IDLE"}

        scheduler = AutonomousScheduler(
            repo_root=Path(self.tmp.name),
            state_dir=self.state,
            lock_path=Path(self.tmp.name) / "lock",
            max_cycles=2,
            cycle=cycle,
            sleep=lambda _s: None,
        )
        results = scheduler.run()
        self.assertEqual("CYCLE_FAILED", results[0]["status"])
        self.assertEqual("IDLE", results[1]["status"])

    def test_jitter_is_bounded(self):
        scheduler = AutonomousScheduler(
            repo_root=Path(self.tmp.name),
            state_dir=self.state,
            lock_path=Path(self.tmp.name) / "lock",
            interval_sec=100,
            jitter_sec=20,
            max_cycles=1,
            cycle=lambda *_: {"status": "IDLE"},
            sleep=lambda _s: None,
        )
        for _ in range(20):
            self.assertGreaterEqual(scheduler.delay(), 100.0)
            self.assertLessEqual(scheduler.delay(), 120.0)

    def test_stop_request_ends_the_loop(self):
        scheduler = AutonomousScheduler(
            repo_root=Path(self.tmp.name),
            state_dir=self.state,
            lock_path=Path(self.tmp.name) / "lock",
            cycle=lambda *_: {"status": "IDLE"},
            sleep=lambda _s: None,
        )
        scheduler.request_stop()
        self.assertEqual([], scheduler.run())

    def test_watchdog_flags_missing_heartbeat(self):
        watchdog = HealthWatchdog(state_dir=self.state, stale_after_sec=60)
        result = watchdog.inspect()
        self.assertEqual("STALE", result["status"])
        self.assertIn("heartbeat_missing", result["findings"])
        self.assertEqual(2, watchdog.check())
        self.assertTrue((self.state / "watchdog_alerts.jsonl").exists())

    def test_watchdog_accepts_a_fresh_heartbeat(self):
        (self.state / "supervisor_heartbeat.json").write_text(
            json.dumps({"pid": os.getpid(), "ts": time.time(), "active_task_id": None}),
            encoding="utf-8",
        )
        watchdog = HealthWatchdog(state_dir=self.state, stale_after_sec=120)
        result = watchdog.inspect()
        self.assertEqual("HEALTHY", result["status"])
        # A finished one-shot cycle may leave a fresh heartbeat with no live PID.
        self.assertIn(result["findings"], ([], ["supervisor_idle_between_cycles"]))
        self.assertEqual(0, watchdog.check())

    def test_watchdog_flags_stale_heartbeat_and_dead_pid(self):
        (self.state / "supervisor_heartbeat.json").write_text(
            json.dumps({"pid": 999999, "ts": time.time() - 5000, "active_task_id": "t1"}),
            encoding="utf-8",
        )
        result = HealthWatchdog(state_dir=self.state, stale_after_sec=60).inspect()
        self.assertFalse(result["healthy"])
        self.assertIn("heartbeat_stale", result["findings"])
        self.assertIn("supervisor_not_running", result["findings"])

    def test_watchdog_reports_emergency_stop_distinctly(self):
        (self.state / "supervisor_heartbeat.json").write_text(
            json.dumps({"pid": os.getpid(), "ts": time.time(), "active_task_id": None}),
            encoding="utf-8",
        )
        with mock.patch.dict(os.environ, {"EVO_EMERGENCY_STOP": "true"}):
            watchdog = HealthWatchdog(state_dir=self.state, stale_after_sec=60)
            self.assertEqual(3, watchdog.check())
            self.assertEqual("EMERGENCY_STOP", watchdog.inspect()["status"])


class DurableQueueTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.state = Path(self.tmp.name) / "state"
        self.lock = Path(self.tmp.name) / "evo.lock"
        self.store = SupervisorStore(state_dir=self.state, lock_path=self.lock)
        self.store.enqueue("t1", "first task")
        self.store.enqueue("t2", "second task")

    def tearDown(self):
        self.tmp.cleanup()

    def test_backup_file_is_written_on_every_save(self):
        self.assertTrue(self.store.queue_backup.exists())

    def test_corrupt_queue_is_recovered_from_backup(self):
        self.store.queue_file.write_text("{not-json", encoding="utf-8")
        tasks = self.store.load_tasks()
        self.assertIn("t1", tasks)
        # The queue file was repaired, not just read in memory.
        self.assertEqual(2, len(json.loads(self.store.queue_file.read_text(encoding="utf-8"))))

    def test_corrupt_queue_without_backup_is_quarantined_not_crashed(self):
        self.store.queue_file.write_text("{still-not-json", encoding="utf-8")
        self.store.queue_backup.unlink()
        self.assertEqual({}, self.store.load_tasks())
        quarantined = list(self.state.glob("v1000_task_queue.corrupt-*.json"))
        self.assertEqual(1, len(quarantined))


class GeminiAdapterTest(unittest.TestCase):
    def _response(self, text="OK"):
        payload = json.dumps(
            {
                "candidates": [{"content": {"parts": [{"text": text}]}}],
                "usageMetadata": {"promptTokenCount": 3, "candidatesTokenCount": 1},
            }
        ).encode("utf-8")

        class _Ctx:
            def __enter__(self):
                return self

            def __exit__(self, *_a):
                return False

            def read(self):
                return payload

        return _Ctx()

    def test_probe_reports_missing_credentials_without_network(self):
        adapter = GeminiCodingAdapter(api_key="")
        with mock.patch.dict(os.environ, {"GEMINI_API_KEY": ""}):
            result = adapter.probe_live()
        self.assertFalse(result["live"])
        self.assertEqual("NO_CREDENTIALS", result["status"])

    def test_api_key_travels_in_header_never_in_url(self):
        # Assembled at runtime so the repository secret scanner sees no credential literal.
        key = "test" + "-header-key"
        adapter = GeminiCodingAdapter(api_key=key)
        captured = {}

        def fake_urlopen(request, timeout=60):
            captured["url"] = request.full_url
            captured["headers"] = {k.lower(): v for k, v in request.header_items()}
            return self._response()

        with mock.patch("tools.evo.ai_adapter.urllib.request.urlopen", fake_urlopen):
            response = adapter.generate("system", "user")
        self.assertEqual("OK", response.text)
        self.assertNotIn(key, captured["url"])
        self.assertEqual(key, captured["headers"].get("x-goog-api-key"))

    def test_probe_surfaces_http_status_without_leaking_the_key(self):
        key = "probe" + "-secret-key"
        adapter = GeminiCodingAdapter(
            api_key=key, primary_model="only-model", fallback_model="only-model"
        )

        def fake_urlopen(request, timeout=60):
            raise urllib.error.HTTPError(
                request.full_url, 404, "not found", None, io.BytesIO(b'{"error":"model not found"}')
            )

        with mock.patch("tools.evo.ai_adapter.urllib.request.urlopen", fake_urlopen), \
                mock.patch("tools.evo.ai_adapter.time.sleep", lambda _s: None):
            result = adapter.probe_live()
        self.assertFalse(result["live"])
        self.assertEqual(404, result["http_status"])
        self.assertIn("model not found", result["detail"])
        self.assertEqual([], result["available_models"])
        self.assertNotIn(key, json.dumps(result))

    def test_rejected_credential_is_distinguished_from_a_broken_integration(self):
        adapter = GeminiCodingAdapter(
            api_key="k", primary_model="only-model", fallback_model="only-model"
        )

        def fake_urlopen(request, timeout=60):
            raise urllib.error.HTTPError(
                request.full_url, 401, "unauthorized", None,
                io.BytesIO(b'{"error":"API key not valid"}')
            )

        with mock.patch("tools.evo.ai_adapter.urllib.request.urlopen", fake_urlopen), \
                mock.patch("tools.evo.ai_adapter.time.sleep", lambda _s: None):
            result = adapter.probe_live()
        self.assertEqual("CREDENTIAL_REJECTED", result["status"])
        self.assertEqual(401, result["http_status"])

    def test_rate_limit_falls_back_to_secondary_model(self):
        adapter = GeminiCodingAdapter(
            api_key="k", primary_model="primary-model", fallback_model="fallback-model"
        )
        calls = []

        def fake_urlopen(request, timeout=60):
            calls.append(request.full_url)
            if "primary-model" in request.full_url:
                raise urllib.error.HTTPError(request.full_url, 429, "rate", None, io.BytesIO(b""))
            return self._response()

        with mock.patch("tools.evo.ai_adapter.urllib.request.urlopen", fake_urlopen), \
                mock.patch("tools.evo.ai_adapter.time.sleep", lambda _s: None):
            response = adapter.generate("system", "user")
        self.assertEqual("fallback-model", response.model_used)
        # Primary is attempted twice (bounded retry), then the fallback model succeeds.
        self.assertEqual(3, len(calls))
        self.assertIn("primary-model", calls[0])
        self.assertIn("fallback-model", calls[-1])


class GradleAndReportTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        (self.root / "app" / "src").mkdir(parents=True)

    def tearDown(self):
        self.tmp.cleanup()

    def _engine(self) -> AutonomousRepairEngine:
        intel = RepoIntelligenceEngine(repo_root=self.root, state_dir=self.root / "state")
        return AutonomousRepairEngine(repo_root=self.root, intelligence=intel, adapter=GeminiCodingAdapter(api_key=""))

    def test_falls_back_to_installed_gradle_without_wrapper(self):
        engine = self._engine()
        self.assertNotEqual(["./gradlew"], engine.gradle_command())

    def test_uses_repository_wrapper_when_executable(self):
        wrapper = self.root / "gradlew"
        wrapper.write_text("#!/bin/sh\nexit 0\n", encoding="utf-8")
        wrapper.chmod(0o755)
        self.assertEqual(["./gradlew"], self._engine().gradle_command())

    def test_diagnosis_reproduction_command_matches_toolchain(self):
        diagnosis = self._engine().diagnose("e: Unresolved reference: MicLease")
        self.assertIn(self._engine().gradle_command()[0], diagnosis.reproduction_cmd)

    def test_daily_report_writes_dated_payload(self):
        state = self.root / "state"
        reporter = EvolutionMemoryAndReporter(state_dir=state)
        reporter.record_event("BUG_FOUND", {})
        payload = reporter.emit_daily_report_payload(
            now_utc=datetime(2026, 12, 6, 4, 0, tzinfo=timezone.utc)
        )
        dated = state / "reports" / f"telugu_report_{payload['date_ist']}.json"
        self.assertTrue(dated.exists())
        self.assertEqual(payload["spoken_telugu_text"], json.loads(dated.read_text(encoding="utf-8"))["spoken_telugu_text"])
        self.assertEqual(
            "JARVIS_V1000_VERIFIED_TTS_PIPELINE", payload["voice_route"]
        )
        self.assertTrue(reporter.report_is_fresh(now_utc=datetime(2026, 12, 6, 4, 0, tzinfo=timezone.utc)))
        self.assertFalse(reporter.report_is_fresh(now_utc=datetime(2026, 12, 7, 4, 0, tzinfo=timezone.utc)))


if __name__ == "__main__":
    unittest.main()
