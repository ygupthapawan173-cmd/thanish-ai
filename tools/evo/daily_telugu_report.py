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
        self.reports_dir = self.state_dir / "reports"
        self.outbox_file = self.reports_dir / "latest_telugu_report.json"
        self.reports_dir.mkdir(parents=True, exist_ok=True)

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
        serialized = json.dumps(payload, indent=2, ensure_ascii=False)
        self.outbox_file.write_text(serialized, encoding="utf-8")
        # Dated copy: the Android delivery path rejects a report whose date is not today,
        # so yesterday's text can never be spoken again after a missed schedule.
        (self.reports_dir / f"telugu_report_{today_str}.json").write_text(serialized, encoding="utf-8")
        mem["last_reported_date_ist"] = today_str
        self.save_memory(mem)
        return payload

    def load_latest_payload(self) -> Optional[Dict[str, object]]:
        if not self.outbox_file.exists():
            return None
        try:
            payload = json.loads(self.outbox_file.read_text(encoding="utf-8"))
        except (json.JSONDecodeError, OSError):
            return None
        return payload if isinstance(payload, dict) else None

    def report_is_fresh(self, now_utc: Optional[datetime] = None) -> bool:
        payload = self.load_latest_payload()
        if not payload:
            return False
        today = (now_utc or datetime.now(IST)).astimezone(IST).strftime("%Y-%m-%d")
        return str(payload.get("date_ist", "")) == today and bool(str(payload.get("spoken_telugu_text", "")).strip())


def main() -> None:
    import argparse

    parser = argparse.ArgumentParser(description="JARVIS V1000 Daily Telugu Report Emitter")
    parser.add_argument("--state-dir", required=True)
    parser.add_argument("--emit", action="store_true", help="Emit today's report payload if not already emitted")
    parser.add_argument("--force", action="store_true", help="Emit even if today was already reported")
    parser.add_argument("--print", dest="print_payload", action="store_true")
    parser.add_argument("--json-out", default=None, help="Also write the payload here")
    args = parser.parse_args()

    reporter = EvolutionMemoryAndReporter(state_dir=Path(args.state_dir))
    payload = None
    if args.emit:
        if args.force or reporter.is_daily_report_due():
            payload = reporter.emit_daily_report_payload()
        else:
            payload = reporter.load_latest_payload()
    elif args.print_payload:
        payload = reporter.load_latest_payload()

    if payload is None:
        print(json.dumps({"status": "NO_REPORT", "fresh": reporter.report_is_fresh()}, indent=2))
        raise SystemExit(2)

    if args.json_out:
        target = Path(args.json_out)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")
    print(json.dumps(payload, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
