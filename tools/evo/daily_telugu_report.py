"""PATCH 7: Evolution Memory and Daily Telugu Reporting (Asia/Kolkata)."""

from __future__ import annotations

import json
import os
import re
import urllib.request
from urllib.parse import urlsplit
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
        event_id = details.get("event_id")
        if event_id and event_id in mem.setdefault("verified_event_ids", {}):
            return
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
        elif event_type == "BUG_FIXED_VERIFIED":
            if not event_id or not re.fullmatch(r"[a-f0-9]{40}", str(details.get("commit_sha", ""))):
                raise ValueError("Verified repair event requires exact commit and event identity")
            daily["verified_repairs"] = int(daily.get("verified_repairs", 0)) + 1
        elif event_type == "CANDIDATE_VERIFIED":
            if not event_id or not re.fullmatch(r"[a-f0-9]{40}", str(details.get("commit_sha", ""))):
                raise ValueError("Verified candidate event requires exact commit and event identity")
            daily["verified_candidates"] = int(daily.get("verified_candidates", 0)) + 1
            if details.get("feature"):
                daily["verified_features"] = int(daily.get("verified_features", 0)) + 1
                title = str(details.get("title", ""))
                daily["features_in_testing"] = [t for t in daily["features_in_testing"] if t != title]
        elif event_type == "REPAIR_LOCAL_PASS":
            daily["local_repair_passes"] = int(daily.get("local_repair_passes", 0)) + 1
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
        if event_id:
            mem.setdefault("verified_event_ids", {})[str(event_id)] = day_key
        self.save_memory(mem)

    def is_daily_report_due(self, now_utc: Optional[datetime] = None, schedule_hour_ist: int = 9) -> bool:
        ist_now = (now_utc or datetime.now(IST)).astimezone(IST)
        today_str = ist_now.strftime("%Y-%m-%d")
        mem = self.load_memory()
        return ist_now.hour >= schedule_hour_ist and mem.get("last_reported_date_ist") != today_str

    def format_telugu_report(self, day_metrics: Dict[str, object]) -> str:
        inspected = int(day_metrics.get("files_inspected", 0))
        found = int(day_metrics.get("bugs_found", 0))
        fixed = int(day_metrics.get("verified_repairs", 0))
        candidates = int(day_metrics.get("verified_candidates", 0))
        features = int(day_metrics.get("verified_features", 0))
        failed = int(day_metrics.get("failed_repairs", 0))
        pending = int(day_metrics.get("pending_tasks", 0))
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
            f"CI ద్వారా నిర్ధారించిన పరిష్కారాలు {fixed}. నిర్ధారించిన కాండిడేట్లు {candidates}, కొత్త ఫీచర్లు {features}. "
            f"విఫలమైన మరమ్మతు ప్రయత్నాలు {failed}. తదుపరి పని కోసం క్యూలో {pending} పనులు ఉన్నాయి. "
            f"{feature_clause} "
            f"{stable_clause}"
        )

    def emit_daily_report_payload(self, now_utc: Optional[datetime] = None, queue_counts: Optional[Dict[str, int]] = None) -> Dict[str, object]:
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
        day_metrics = dict(day_metrics)
        day_metrics["bugs_fixed"] = int(day_metrics.get("verified_repairs", 0))
        day_metrics["pending_tasks"] = int((queue_counts or {}).get("PENDING", 0))
        telugu_text = self.format_telugu_report(day_metrics)
        payload = {
            "date_ist": today_str,
            "generated_at_ist": ist_now.isoformat(),
            "spoken_telugu_text": telugu_text,
            "voice_route": "JARVIS_V1000_VERIFIED_TTS_PIPELINE",
            "verified_metrics": day_metrics,
        }
        serialized = json.dumps(payload, indent=2, ensure_ascii=False)
        self._atomic_text(self.outbox_file, serialized)
        # Dated copy: the Android delivery path rejects a report whose date is not today,
        # so yesterday's text can never be spoken again after a missed schedule.
        self._atomic_text(self.reports_dir / f"telugu_report_{today_str}.json", serialized)
        mem["last_reported_date_ist"] = today_str
        self.save_memory(mem)
        return payload

    @staticmethod
    def _atomic_text(path: Path, value: str) -> None:
        tmp = path.with_suffix(path.suffix + ".tmp")
        with tmp.open("w", encoding="utf-8") as handle:
            handle.write(value)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(tmp, path)

    def deliver_due_report(self, queue_counts: Optional[Dict[str, int]] = None,
                           now_utc: Optional[datetime] = None) -> str:
        now = now_utc or datetime.now(IST)
        if self.is_daily_report_due(now):
            self.emit_daily_report_payload(now, queue_counts=queue_counts)
        if not self.report_is_fresh(now):
            return "NOT_DUE"
        url = os.environ.get("EVO_REPORT_PUBLISH_URL", "").strip()
        token = os.environ.get("EVO_REPORT_PUBLISH_TOKEN", "").strip()
        if not url or not token:
            return "LOCAL_ONLY"
        parsed = urlsplit(url)
        if parsed.scheme != "https" or not parsed.hostname or parsed.username or parsed.password or parsed.fragment:
            raise ValueError("Report publisher requires an owner-configured HTTPS endpoint")
        payload = self.load_latest_payload()
        if not payload:
            return "NOT_DUE"
        day = payload["date_ist"]
        mem = self.load_memory()
        if mem.get("last_published_date_ist") == day:
            return "PUBLISHED"
        metrics = payload.get("verified_metrics", {})
        public_metrics = {key: int(metrics.get(key, 0)) for key in (
            "files_inspected", "bugs_found", "bugs_fixed", "verified_candidates",
            "verified_features", "failed_repairs", "pending_tasks")}
        body = {key: payload[key] for key in ("date_ist", "generated_at_ist", "spoken_telugu_text", "voice_route")}
        body["verified_metrics"] = public_metrics
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        request = urllib.request.Request(url, data=data, method="PUT", headers={
            "Authorization": "Bearer " + token, "Content-Type": "application/json; charset=utf-8",
            "Idempotency-Key": "jarvis-report-" + day,
        })
        class NoRedirect(urllib.request.HTTPRedirectHandler):
            def redirect_request(self, req, fp, code, msg, headers, newurl):
                return None
        with urllib.request.build_opener(NoRedirect()).open(request, timeout=15) as response:
            if response.status not in (200, 201, 204):
                raise RuntimeError("Report publisher did not acknowledge delivery")
        mem["last_published_date_ist"] = day
        self.save_memory(mem)
        return "PUBLISHED"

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
