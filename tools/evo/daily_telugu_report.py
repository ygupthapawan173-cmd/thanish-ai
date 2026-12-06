"""PATCH 7: Evolution Memory and Daily Telugu Reporting (Asia/Kolkata)."""

from __future__ import annotations

import json
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Dict, List, Optional
from zoneinfo import ZoneInfo

try:
    IST = ZoneInfo("Asia/Kolkata")
except Exception:  # noqa: BLE001 - minimal runners may ship without the tz database
    IST = timezone(timedelta(hours=5, minutes=30), "IST")


class EvolutionMemoryAndReporter:
    def __init__(self, state_dir: Path) -> None:
        self.state_dir = state_dir
        self.state_dir.mkdir(parents=True, exist_ok=True)
        self.memory_file = self.state_dir / "evolution_memory.json"
        self.outbox_file = self.state_dir / "reports" / "latest_telugu_report.json"
        self.outbox_file.parent.mkdir(parents=True, exist_ok=True)

    def load_memory(self) -> Dict[str, object]:
        if not self.memory_file.exists():
            return {
                "version_baseline": "V1000",
                "last_reported_date_ist": None,
                "daily_metrics": {},
                "history": [],
            }
        return json.loads(self.memory_file.read_text(encoding="utf-8"))

    def save_memory(self, data: Dict[str, object]) -> None:
        tmp = self.memory_file.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(data, indent=2, sort_keys=True, ensure_ascii=False), encoding="utf-8")
        tmp.replace(self.memory_file)

    def record_event(self, event_type: str, details: Dict[str, object], now_utc: Optional[datetime] = None) -> None:
        now = (now_utc or datetime.now(IST)).astimezone(IST)
        day_key = now.strftime("%Y-%m-%d")
        mem = self.load_memory()
        daily = mem.setdefault("daily_metrics", {}).setdefault(
            day_key,
            {
                "files_inspected": 0,
                "bugs_found": 0,
                "bugs_fixed": 0,
                "failed_repairs": 0,
                "features_discovered": 0,
                "features_in_testing": [],
                "security_findings": 0,
                "recovery_events": 0,
                "stable_protected": True,
                "commit_shas": [],
            },
        )

        if event_type == "INSPECTED":
            daily["files_inspected"] = max(int(daily["files_inspected"]), int(details.get("count", 0)))
        elif event_type == "BUG_FOUND":
            daily["bugs_found"] = int(daily["bugs_found"]) + 1
        elif event_type == "BUG_FIXED":
            daily["bugs_fixed"] = int(daily["bugs_fixed"]) + 1
        elif event_type == "REPAIR_FAILED":
            daily["failed_repairs"] = int(daily["failed_repairs"]) + 1
        elif event_type == "FEATURE_DISCOVERED":
            daily["features_discovered"] = int(daily["features_discovered"]) + 1
        elif event_type == "FEATURE_TESTING":
            title = str(details.get("title", "")).strip()
            if title and title not in daily["features_in_testing"]:
                daily["features_in_testing"].append(title)
        elif event_type == "SECURITY_FINDING":
            daily["security_findings"] = int(daily["security_findings"]) + 1
        elif event_type == "RECOVERY":
            daily["recovery_events"] = int(daily["recovery_events"]) + 1

        sha = details.get("commit_sha")
        if sha and sha not in daily["commit_shas"]:
            daily["commit_shas"].append(str(sha))

        mem.setdefault("history", []).append(
            {"ts_ist": now.isoformat(), "event_type": event_type, "details": details}
        )
        mem["history"] = mem["history"][-500:]
        self.save_memory(mem)

    def is_daily_report_due(self, now_utc: Optional[datetime] = None, schedule_hour_ist: int = 9) -> bool:
        ist_now = (now_utc or datetime.now(IST)).astimezone(IST)
        today_str = ist_now.strftime("%Y-%m-%d")
        mem = self.load_memory()
        return ist_now.hour >= schedule_hour_ist and mem.get("last_reported_date_ist") != today_str

    def format_telugu_report(self, day_metrics: Dict[str, object]) -> str:
        inspected = int(day_metrics.get("files_inspected", 0))
        found = int(day_metrics.get("bugs_found", 0))
        fixed = int(day_metrics.get("bugs_fixed", 0))
        testing_features: List[str] = list(day_metrics.get("features_in_testing", []))
        stable_ok = bool(day_metrics.get("stable_protected", True))

        if len(testing_features) == 1:
            feature_clause = "ఒక కొత్త ఫీచర్‌ను పరీక్షిస్తున్నాను."
        elif len(testing_features) > 1:
            feature_clause = f"{len(testing_features)} కొత్త ఫీచర్‌లను పరీక్షిస్తున్నాను."
        else:
            feature_clause = "ప్రస్తుతం కొత్త ఫీచర్ పరీక్ష ఏదీ పెండింగ్‌లో లేదు."

        stable_clause = (
            "నా V1000 స్టేబుల్ వెర్షన్ సురక్షితంగా ఉంది."
            if stable_ok
            else "V1000 స్టేబుల్ వెర్షన్ స్థితిని వెంటనే తనిఖీ చేయాలి."
        )
        return (
            f"బాస్, ఈరోజు నా V1000 కోడ్‌బేస్‌ను ({inspected} ఫైళ్లు) పరిశీలించాను. "
            f"{found} సమస్యలను గుర్తించాను. "
            f"{fixed} సమస్యలను విజయవంతంగా పరిష్కరించాను. "
            f"{feature_clause} "
            f"{stable_clause}"
        )

    def emit_daily_report_payload(self, now_utc: Optional[datetime] = None) -> Dict[str, object]:
        ist_now = (now_utc or datetime.now(IST)).astimezone(IST)
        today_str = ist_now.strftime("%Y-%m-%d")
        mem = self.load_memory()
        day_metrics = mem.get("daily_metrics", {}).get(
            today_str,
            {
                "files_inspected": 0,
                "bugs_found": 0,
                "bugs_fixed": 0,
                "features_in_testing": [],
                "stable_protected": True,
            },
        )
        telugu_text = self.format_telugu_report(day_metrics)
        payload = {
            "date_ist": today_str,
            "generated_at_ist": ist_now.isoformat(),
            "spoken_telugu_text": telugu_text,
            "voice_route": "JARVIS_V1000_VERIFIED_TTS_PIPELINE",
            "verified_metrics": day_metrics,
        }
        self.outbox_file.write_text(
            json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8"
        )
        mem["last_reported_date_ist"] = today_str
        self.save_memory(mem)
        return payload
