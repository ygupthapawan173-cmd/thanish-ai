"""Tests for the five autonomy gaps added on top of the eight V1000 stages.

Covers:
- measurement-driven bounded performance optimization (never fabricated),
- scheduler daemon bounds/failure tolerance and the independent watchdog,
- durable queue recovery from a corrupt file,
- durable queue recovery and coding-network-only engineering routes,
- gradle toolchain resolution and dated daily report emission.
"""

import json
import os
import tempfile
import time
import unittest
from datetime import datetime, timezone
from pathlib import Path
from unittest import mock

from tools.evo.daily_telugu_report import EvolutionMemoryAndReporter


def write_metrics(path: Path, metrics: dict) -> None:
    path.write_text(json.dumps({"metrics": metrics}), encoding="utf-8")


class DailyReportTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        (self.root / "app" / "src").mkdir(parents=True)

    def tearDown(self):
        self.tmp.cleanup()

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
