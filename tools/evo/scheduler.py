"""Reliable autonomous scheduling: bounded daemon loop and heartbeat watchdog.

The scheduler keeps the supervisor running across crashes, jitters poll intervals so
runners do not stampede, and can be stopped cleanly. The watchdog is the independent
observer: it never mutates task state, it only reports staleness so cron/systemd or a
human can react.
"""

from __future__ import annotations

import argparse
import json
import os
import random
import signal
import sys
import time
from pathlib import Path
from typing import Callable, Dict, Iterator, List, Optional

from tools.evo.supervisor import run_single_cycle

DEFAULT_INTERVAL_SEC = 120
DEFAULT_STALE_AFTER_SEC = 900
MAX_ALERT_LINES = 200


class HealthWatchdog:
    """Independent liveness/integrity observer for the autonomous supervisor."""

    def __init__(
        self,
        state_dir: Path,
        stale_after_sec: int = DEFAULT_STALE_AFTER_SEC,
        lock_path: Optional[Path] = None,
    ) -> None:
        self.state_dir = state_dir
        self.stale_after_sec = max(30, int(stale_after_sec))
        self.lock_path = lock_path
        self.heartbeat_file = state_dir / "supervisor_heartbeat.json"
        self.queue_file = state_dir / "v1000_task_queue.json"
        self.queue_backup = state_dir / "v1000_task_queue.json.bak"
        self.alerts_file = state_dir / "watchdog_alerts.jsonl"

    @staticmethod
    def _pid_alive(pid: int) -> bool:
        if pid <= 0:
            return False
        try:
            os.kill(pid, 0)
        except ProcessLookupError:
            return False
        except PermissionError:
            return True
        except OSError:
            return False
        return True

    def _queue_state(self) -> Dict[str, object]:
        if not self.queue_file.exists():
            return {"present": False, "parse_ok": True, "task_count": 0, "corrupt": False}
        try:
            raw = json.loads(self.queue_file.read_text(encoding="utf-8"))
        except (json.JSONDecodeError, OSError):
            return {
                "present": True,
                "parse_ok": False,
                "task_count": 0,
                "corrupt": True,
                "backup_available": self.queue_backup.exists(),
            }
        count = len(raw) if isinstance(raw, dict) else 0
        return {"present": True, "parse_ok": True, "task_count": count, "corrupt": False}

    def inspect(self, now: Optional[float] = None) -> Dict[str, object]:
        ts_now = time.time() if now is None else now
        findings: List[str] = []
        heartbeat: Dict[str, object] = {}
        if self.heartbeat_file.exists():
            try:
                heartbeat = json.loads(self.heartbeat_file.read_text(encoding="utf-8"))
            except (json.JSONDecodeError, OSError):
                findings.append("heartbeat_unreadable")
        else:
            findings.append("heartbeat_missing")

        age: Optional[float] = None
        pid = int(heartbeat.get("pid", 0) or 0) if heartbeat else 0
        try:
            age = ts_now - float(heartbeat.get("ts", 0.0))
        except (TypeError, ValueError):
            age = None

        stale = age is None or age > self.stale_after_sec
        alive = self._pid_alive(pid)
        if stale and heartbeat:
            findings.append("heartbeat_stale")
        if heartbeat and not alive:
            findings.append("supervisor_not_running" if stale else "supervisor_idle_between_cycles")

        queue = self._queue_state()
        if queue.get("corrupt"):
            findings.append("task_queue_corrupt")

        emergency = os.environ.get("EVO_EMERGENCY_STOP", "").lower() == "true"
        if emergency:
            findings.append("emergency_stop_engaged")

        healthy = not stale and not queue.get("corrupt") and not emergency
        status = "HEALTHY" if healthy else ("EMERGENCY_STOP" if emergency else "STALE")

        result = {
            "status": status,
            "healthy": healthy,
            "heartbeat_age_sec": round(age, 2) if age is not None else None,
            "stale_after_sec": self.stale_after_sec,
            "supervisor_pid": pid,
            "supervisor_pid_alive": alive,
            "active_task_id": heartbeat.get("active_task_id") if heartbeat else None,
            "queue": queue,
            "findings": findings,
        }
        if not healthy:
            self._record_alert(result)
        return result

    def _record_alert(self, payload: Dict[str, object]) -> None:
        try:
            self.state_dir.mkdir(parents=True, exist_ok=True)
            lines: List[str] = []
            if self.alerts_file.exists():
                lines = self.alerts_file.read_text(encoding="utf-8").splitlines()[-MAX_ALERT_LINES:]
            lines.append(json.dumps({"ts": time.time(), **payload}, sort_keys=True))
            tmp = self.alerts_file.with_suffix(".jsonl.tmp")
            tmp.write_text("\n".join(lines[-MAX_ALERT_LINES:]) + "\n", encoding="utf-8")
            os.replace(tmp, self.alerts_file)
        except OSError:
            pass

    def check(self) -> int:
        result = self.inspect()
        # 0 healthy, 3 emergency stop, 2 stale/unhealthy — cron-friendly exit codes.
        if result["status"] == "HEALTHY":
            return 0
        if result["status"] == "EMERGENCY_STOP":
            return 3
        return 2


class AutonomousScheduler:
    """Bounded, jittered daemon loop around the supervisor cycle."""

    def __init__(
        self,
        repo_root: Path,
        state_dir: Path,
        lock_path: Path,
        interval_sec: int = DEFAULT_INTERVAL_SEC,
        jitter_sec: int = 20,
        max_cycles: Optional[int] = None,
        cycle: Callable[[Path, Path, Path], Dict[str, object]] = run_single_cycle,
        sleep: Callable[[float], None] = time.sleep,
        rng: Optional[random.Random] = None,
    ) -> None:
        self.repo_root = repo_root
        self.state_dir = state_dir
        self.lock_path = lock_path
        self.interval_sec = max(15, int(interval_sec))
        self.jitter_sec = max(0, int(jitter_sec))
        self.max_cycles = max_cycles
        self.cycle = cycle
        self.sleep = sleep
        self.rng = rng or random.Random()
        self.watchdog = HealthWatchdog(state_dir=state_dir, lock_path=lock_path)
        self.stop_requested = False

    def delay(self) -> float:
        base = self.interval_sec
        if self.jitter_sec <= 0:
            return float(base)
        return float(base + self.rng.uniform(0, self.jitter_sec))

    def iter_results(self) -> Iterator[Dict[str, object]]:
        """Yield each completed cycle immediately; a daemon retains no result history."""
        cycles = 0
        while not self.stop_requested:
            if self.max_cycles is not None and cycles >= self.max_cycles:
                break
            try:
                result = self.cycle(self.repo_root, self.state_dir, self.lock_path)
            except Exception as exc:  # noqa: BLE001 - a failed cycle must not kill the daemon
                result = {"status": "CYCLE_FAILED", "error": f"{type(exc).__name__}: {exc}"}
            cycles += 1
            yield result
            if self.max_cycles is not None and cycles >= self.max_cycles:
                break
            if not self.stop_requested:
                self.sleep(self.delay())
    def run(self) -> List[Dict[str, object]]:
        """Compatibility API for finite callers; daemon entry points stream instead."""
        return list(self.iter_results())

    def request_stop(self, *_args: object) -> None:
        self.stop_requested = True


def main() -> None:
    parser = argparse.ArgumentParser(description="JARVIS V1000 Autonomous Scheduler & Watchdog")
    parser.add_argument("--repo-root", default=os.environ.get("EVO_REPO_ROOT", "."))
    parser.add_argument("--state-dir", default=os.environ.get("EVO_STATE_DIR", "/tmp/jarvis-evo-state"))
    parser.add_argument("--lock-path", default=os.environ.get("EVO_LOCK_PATH", "/tmp/jarvis-evo.lock"))
    parser.add_argument("--interval", type=int, default=DEFAULT_INTERVAL_SEC)
    parser.add_argument("--jitter", type=int, default=20)
    parser.add_argument("--max-cycles", type=int, default=None)
    parser.add_argument("--check-watchdog", action="store_true")
    parser.add_argument("--stale-after", type=int, default=DEFAULT_STALE_AFTER_SEC)
    args = parser.parse_args()

    state_dir = Path(args.state_dir).resolve()
    if args.check_watchdog:
        watchdog = HealthWatchdog(state_dir=state_dir, stale_after_sec=args.stale_after)
        result = watchdog.inspect()
        print(json.dumps(result, indent=2, default=str))
        sys.exit(0 if result["status"] == "HEALTHY" else 3 if result["status"] == "EMERGENCY_STOP" else 2)

    scheduler = AutonomousScheduler(
        repo_root=Path(args.repo_root).resolve(),
        state_dir=state_dir,
        lock_path=Path(args.lock_path).resolve(),
        interval_sec=args.interval,
        jitter_sec=args.jitter,
        max_cycles=args.max_cycles,
    )
    signal.signal(signal.SIGTERM, scheduler.request_stop)
    signal.signal(signal.SIGINT, scheduler.request_stop)
    for result in scheduler.iter_results():
        print(json.dumps(result, default=str), flush=True)


if __name__ == "__main__":
    main()
