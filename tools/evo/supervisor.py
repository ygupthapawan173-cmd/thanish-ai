"""PATCH 1: Master Autonomous Supervisor & Crash-Safe Task State Machine."""

from __future__ import annotations

import argparse
import fcntl
import hashlib
import json
import os
import signal
import time
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Dict, List, Optional

from tools.evo.daily_telugu_report import EvolutionMemoryAndReporter
from tools.evo.future_intelligence import FutureIntelligenceEngine
from tools.evo.intelligence_engine import RepoIntelligenceEngine
from tools.evo.perf_gate import PerformanceGate
from tools.evo.perf_optimizer import PerformanceOptimizer
from tools.evo.release_manager import ReleaseManager
from tools.evo.repair_engine import AutonomousRepairEngine
from tools.evo.security_qa_gate import validate_candidate

ALLOWED_TRANSITIONS: Dict[str, set[str]] = {
    "PENDING": {"ANALYZING", "QUARANTINED", "ABORTED"},
    "ANALYZING": {"IMPLEMENTING", "REPAIRING", "QUARANTINED", "ABORTED"},
    "IMPLEMENTING": {"BUILDING", "REPAIRING", "QUARANTINED", "ABORTED"},
    "BUILDING": {"TESTING", "REPAIRING", "QUARANTINED", "ABORTED"},
    "TESTING": {"VALIDATING", "REPAIRING", "QUARANTINED", "ABORTED"},
    "VALIDATING": {"AWAITING_CI", "REPAIRING", "QUARANTINED", "ABORTED"},
    "AWAITING_CI": {"GREEN", "REPAIRING", "QUARANTINED", "ABORTED"},
    "REPAIRING": {"REPAIRING", "BUILDING", "TESTING", "VALIDATING", "QUARANTINED", "ABORTED"},
    "GREEN": {"COMPLETED", "QUARANTINED"},
    "COMPLETED": set(),
    "QUARANTINED": {"PENDING"},
    "ABORTED": set(),
}

ACTIVE_STATES = {
    "ANALYZING",
    "IMPLEMENTING",
    "BUILDING",
    "TESTING",
    "VALIDATING",
    "AWAITING_CI",
    "REPAIRING",
    "GREEN",
}

DEFAULT_REQUIRED_WORKFLOW = "JARVIS V1000 Autonomous Evolution Candidate Gate"
GRADLE_BUILD_CMD = ["gradle", "assembleDebug", "--no-daemon", "--stacktrace"]
GRADLE_TEST_CMD = ["gradle", "testDebugUnitTest", "--no-daemon", "--stacktrace"]


class SupervisorLocked(RuntimeError):
    """Raised when another supervisor instance holds the state lock."""


@dataclass
class TaskRecord:
    task_id: str
    title: str
    task_type: str = "MAINTENANCE"
    priority: int = 50
    depends_on: List[str] = field(default_factory=list)
    state: str = "PENDING"
    attempts: int = 0
    max_attempts: int = 3
    source_commit_sha: Optional[str] = None
    candidate_commit_sha: Optional[str] = None
    ci_run_id: Optional[str] = None
    last_error: Optional[str] = None
    fingerprint: str = ""
    updated_at: float = field(default_factory=time.time)


class SupervisorStore:
    def __init__(self, state_dir: Path, lock_path: Path) -> None:
        self.state_dir = state_dir
        self.state_dir.mkdir(parents=True, exist_ok=True)
        self.queue_file = self.state_dir / "v1000_task_queue.json"
        self.queue_backup = self.state_dir / "v1000_task_queue.json.bak"
        self.heartbeat_file = self.state_dir / "supervisor_heartbeat.json"
        self.lock_path = lock_path
        self.lock_path.parent.mkdir(parents=True, exist_ok=True)
        self._lock_fd: Optional[int] = None

    def acquire_lock(self) -> None:
        fd = os.open(str(self.lock_path), os.O_CREAT | os.O_RDWR, 0o600)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as exc:
            os.close(fd)
            raise SupervisorLocked(f"Supervisor lock is held: {self.lock_path}") from exc
        os.ftruncate(fd, 0)
        os.write(fd, f"{os.getpid()}:{time.time()}\n".encode("utf-8"))
        self._lock_fd = fd

    def release_lock(self) -> None:
        if self._lock_fd is not None:
            fcntl.flock(self._lock_fd, fcntl.LOCK_UN)
            os.close(self._lock_fd)
            self._lock_fd = None

    def write_heartbeat(self, active_task_id: Optional[str]) -> None:
        payload = {"pid": os.getpid(), "ts": time.time(), "active_task_id": active_task_id}
        tmp = self.heartbeat_file.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(payload), encoding="utf-8")
        tmp.replace(self.heartbeat_file)

    def read_heartbeat(self) -> Dict[str, object]:
        if not self.heartbeat_file.exists():
            return {}
        try:
            return json.loads(self.heartbeat_file.read_text(encoding="utf-8"))
        except (json.JSONDecodeError, OSError):
            return {}

    def load_tasks(self) -> Dict[str, TaskRecord]:
        raw = self._read_queue_payload(self.queue_file)
        if raw is None and self.queue_file.exists():
            # Corrupt queue must never crash the daemon: restore the last durable copy.
            raw = self._read_queue_payload(self.queue_backup)
            if raw is not None:
                self.queue_file.write_text(json.dumps(raw, indent=2, sort_keys=True), encoding="utf-8")
            else:
                self._quarantine_corrupt_queue()
        if raw is None:
            return {}
        tasks: Dict[str, TaskRecord] = {}
        known = set(TaskRecord.__dataclass_fields__)
        for key, value in raw.items():
            if not isinstance(value, dict):
                continue
            payload = {k: v for k, v in value.items() if k in known}
            payload.setdefault("task_id", key)
            payload.setdefault("title", key)
            tasks[key] = TaskRecord(**payload)
        return tasks

    def _read_queue_payload(self, path: Path) -> Optional[Dict[str, object]]:
        if not path.exists():
            return None
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
        except (json.JSONDecodeError, OSError, UnicodeDecodeError):
            return None
        return raw if isinstance(raw, dict) else None

    def _quarantine_corrupt_queue(self) -> None:
        try:
            target = self.state_dir / f"v1000_task_queue.corrupt-{int(time.time())}.json"
            os.replace(self.queue_file, target)
        except OSError:
            pass

    def save_tasks(self, tasks: Dict[str, TaskRecord]) -> None:
        tmp = self.queue_file.with_suffix(".json.tmp")
        serialized = json.dumps({k: asdict(v) for k, v in tasks.items()}, indent=2, sort_keys=True)
        with open(tmp, "w", encoding="utf-8") as f:
            f.write(serialized)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, self.queue_file)
        # Mirror the durable queue into a backup so external corruption of the
        # primary file never loses the most recent committed state.
        try:
            backup_tmp = self.queue_backup.with_suffix(".bak.tmp")
            with open(self.queue_file, "rb") as src, open(backup_tmp, "wb") as dst:
                dst.write(src.read())
                dst.flush()
                os.fsync(dst.fileno())
            os.replace(backup_tmp, self.queue_backup)
        except OSError:
            pass

    @staticmethod
    def fingerprint(title: str, depends_on: List[str]) -> str:
        norm = f"{title.strip().lower()}|{'|'.join(sorted(depends_on))}"
        return hashlib.sha256(norm.encode("utf-8")).hexdigest()[:16]

    def enqueue(
        self,
        task_id: str,
        title: str,
        task_type: str = "MAINTENANCE",
        priority: int = 50,
        depends_on: Optional[List[str]] = None,
        max_attempts: Optional[int] = None,
    ) -> TaskRecord:
        deps = depends_on or []
        fp = self.fingerprint(title, deps)
        tasks = self.load_tasks()
        for existing in tasks.values():
            if existing.fingerprint == fp and existing.state not in {"COMPLETED", "ABORTED"}:
                return existing
        limit = max_attempts if max_attempts is not None else int(os.environ.get("EVO_MAX_REPAIR_ATTEMPTS", "3"))
        rec = TaskRecord(
            task_id=task_id,
            title=title,
            task_type=task_type,
            priority=priority,
            depends_on=deps,
            max_attempts=limit,
            fingerprint=fp,
        )
        tasks[task_id] = rec
        self.save_tasks(tasks)
        return rec

    def recover_interrupted_tasks(self) -> List[str]:
        tasks = self.load_tasks()
        recovered: List[str] = []
        for tid, task in tasks.items():
            # A committed candidate must retain its exact SHA and CI state across restarts.
            if task.state in {"AWAITING_CI", "GREEN"}:
                continue
            if task.state in ACTIVE_STATES:
                task.attempts += 1
                if task.attempts > task.max_attempts:
                    task.state = "QUARANTINED"
                    task.last_error = "Quarantined after interrupted runner recovery exceeded max_attempts"
                else:
                    task.state = "PENDING"
                    task.last_error = "Recovered from interrupted execution"
                task.updated_at = time.time()
                recovered.append(tid)
        if recovered:
            self.save_tasks(tasks)
        return recovered

    def transition(
        self,
        task_id: str,
        next_state: str,
        error: Optional[str] = None,
        source_sha: Optional[str] = None,
        candidate_sha: Optional[str] = None,
        ci_run_id: Optional[str] = None,
    ) -> TaskRecord:
        if os.environ.get("EVO_EMERGENCY_STOP", "").lower() == "true":
            raise RuntimeError("EVO_EMERGENCY_STOP is true; all autonomous state transitions halted.")
        tasks = self.load_tasks()
        if task_id not in tasks:
            raise KeyError(f"Unknown task: {task_id}")
        task = tasks[task_id]
        if next_state not in ALLOWED_TRANSITIONS.get(task.state, set()):
            raise ValueError(f"Illegal state transition {task.state} -> {next_state} for task {task_id}")
        task.state = next_state
        task.updated_at = time.time()
        if error is not None:
            task.last_error = error
        if source_sha:
            task.source_commit_sha = source_sha
        if candidate_sha:
            task.candidate_commit_sha = candidate_sha
        if ci_run_id:
            task.ci_run_id = ci_run_id
        if next_state == "REPAIRING":
            task.attempts += 1
            if task.attempts > task.max_attempts:
                task.state = "QUARANTINED"
                task.last_error = (error or "") + " | max repair attempts exhausted"
        self.save_tasks(tasks)
        return task

    def next_runnable(self) -> Optional[TaskRecord]:
        tasks = self.load_tasks()
        if any(t.state in ACTIVE_STATES for t in tasks.values()):
            return None
        ready = [
            t
            for t in tasks.values()
            if t.state == "PENDING"
            and all(dep in tasks and tasks[dep].state == "COMPLETED" for dep in t.depends_on)
        ]
        ready.sort(key=lambda t: (t.priority, t.updated_at))
        return ready[0] if ready else None


def _ensure_green(
    store: SupervisorStore,
    reporter: EvolutionMemoryAndReporter,
    repair_eng: AutonomousRepairEngine,
    task: TaskRecord,
    base_sha: str,
    stage_cmd: List[str],
    resume_state: str,
) -> bool:
    """Run one stage, repairing failing builds/tests up to max_attempts."""
    rc, log = repair_eng.run_command(stage_cmd)
    while rc != 0:
        reporter.record_event("BUG_FOUND", {"task_id": task.task_id})
        current = store.transition(task.task_id, "REPAIRING", error=log[-1000:])
        if current.state == "QUARANTINED":
            reporter.record_event("REPAIR_FAILED", {"task_id": task.task_id})
            return False
        outcome = repair_eng.attempt_repair_cycle(log, commit_sha=base_sha)
        if outcome.get("repaired"):
            reporter.record_event("BUG_FIXED", {"task_id": task.task_id})
        else:
            reporter.record_event("REPAIR_FAILED", {"task_id": task.task_id, "stage": outcome.get("stage")})
            if outcome.get("stage") == "BLOCKED":
                return False
        store.transition(task.task_id, resume_state)
        rc, log = repair_eng.run_command(stage_cmd)
    return True


def _resume_candidate_ci(store: SupervisorStore, reporter: EvolutionMemoryAndReporter,
                         release_mgr: ReleaseManager, task: TaskRecord) -> Dict[str, object]:
    candidate_sha = task.candidate_commit_sha
    result = {"task_id": task.task_id, "candidate_sha": candidate_sha}
    if not candidate_sha or release_mgr.current_head_sha() != candidate_sha:
        store.transition(task.task_id, "QUARANTINED", error="Candidate SHA missing or worktree HEAD changed")
        return {"status": "QUARANTINED", **result}
    if not release_mgr.is_clean_worktree():
        return {"status": "BLOCKED", "detail": "Candidate worktree is not clean", **result}
    if task.state == "AWAITING_CI":
        repo_slug = os.environ.get("EVO_REPO_SLUG", "").strip()
        token = os.environ.get("GITHUB_TOKEN", "").strip()
        if not repo_slug or not token:
            return {"status": "AWAITING_CI", **result}
        release_mgr.push_candidate()
        workflow_name = os.environ.get("EVO_REQUIRED_WORKFLOW", DEFAULT_REQUIRED_WORKFLOW)
        required_jobs = (
            "Independent Source & Security Gate",
            "Evolution Engine Module Verification",
            "Android Compilation, Unit Tests & Lint (No APK)",
            "Live Free Coding Provider Verification",
        )
        if not release_mgr.wait_for_ci_green(
            repo_slug, candidate_sha, workflow_name,
            timeout_sec=int(os.environ.get("EVO_CI_TIMEOUT_SEC", "2400")),
            required_jobs=required_jobs,
        ):
            # A pushed commit must not be reset locally and subsequently pushed over
            # the remote history. Freeze the queue until reviewed recovery instead.
            store.transition(task.task_id, "QUARANTINED", error=f"Required CI not green for {candidate_sha}")
            return {"status": "CI_FAILED", **result}
        store.transition(task.task_id, "GREEN", candidate_sha=candidate_sha)
    store.transition(task.task_id, "COMPLETED", candidate_sha=candidate_sha)
    reporter.record_event("CANDIDATE_VERIFIED", {"task_id": task.task_id, "commit_sha": candidate_sha})
    if reporter.is_daily_report_due():
        reporter.emit_daily_report_payload()
    return {"status": "COMPLETED", **result}


def run_single_cycle(repo_root: Path, state_dir: Path, lock_path: Path) -> Dict[str, object]:
    if os.environ.get("EVO_EMERGENCY_STOP", "").lower() == "true":
        return {"status": "EMERGENCY_STOP"}

    store = SupervisorStore(state_dir=state_dir, lock_path=lock_path)
    try:
        store.acquire_lock()
    except SupervisorLocked as exc:
        return {"status": "LOCKED", "detail": str(exc)}
    try:
        recovered = store.recover_interrupted_tasks()
        reporter = EvolutionMemoryAndReporter(state_dir=state_dir)
        for tid in recovered:
            reporter.record_event("RECOVERY", {"task_id": tid})

        intel = RepoIntelligenceEngine(repo_root=repo_root, state_dir=state_dir)
        release_mgr = ReleaseManager(repo_root=repo_root, state_dir=state_dir,
                                     stable_branch=os.environ.get("EVO_STABLE_BRANCH", "v113-final-master-single-phase"),
                                     dev_branch=os.environ.get("EVO_DEV_BRANCH", "v113-autonomous-evolution"))
        release_mgr.assert_push_target()
        release_mgr.ensure_isolated_dev_branch()
        repair_eng = AutonomousRepairEngine(repo_root=repo_root, intelligence=intel)
        future_eng = FutureIntelligenceEngine(state_dir=state_dir)
        perf_gate = PerformanceGate(state_dir=state_dir)
        optimizer = PerformanceOptimizer(repo_root=repo_root, state_dir=state_dir)

        # Resume a durable CI checkpoint before starting any later task.
        pending_ci = [t for t in store.load_tasks().values() if t.state in {"AWAITING_CI", "GREEN"}]
        if pending_ci:
            checkpoint = min(pending_ci, key=lambda t: t.updated_at)
            store.write_heartbeat(checkpoint.task_id)
            return _resume_candidate_ci(store, reporter, release_mgr, checkpoint)
        if any(t.state == "QUARANTINED" and t.candidate_commit_sha for t in store.load_tasks().values()):
            return {"status": "BLOCKED", "detail": "A committed candidate is quarantined; reviewed recovery required."}
        task = store.next_runnable()
        if not task:
            scan = intel.scan_repository()
            reporter.record_event("INSPECTED", {"count": scan["kotlin_file_count"]})
            if reporter.is_daily_report_due():
                reporter.emit_daily_report_payload()
            return {"status": "IDLE", "kotlin_files": scan["kotlin_file_count"]}

        if not release_mgr.is_clean_worktree():
            return {"status": "BLOCKED", "detail": "Candidate worktree is not clean; no automatic changes applied."}
        store.write_heartbeat(task.task_id)
        base_sha = release_mgr.current_head_sha()
        store.transition(task.task_id, "ANALYZING", source_sha=base_sha)
        scan = intel.scan_repository()
        reporter.record_event("INSPECTED", {"count": scan["kotlin_file_count"], "commit_sha": base_sha})

        store.transition(task.task_id, "IMPLEMENTING")
        opt_state: Dict[str, object] = {"applied": False}

        def abandon(stage: str, error: str) -> Dict[str, object]:
            """Quarantine a task and roll back any unverified performance lever."""
            if opt_state.get("applied"):
                optimizer.revert_last()
                opt_state["applied"] = False
            current = store.load_tasks()[task.task_id]
            if current.state != "QUARANTINED":
                store.transition(task.task_id, "QUARANTINED", error=error)
            return {"status": "QUARANTINED", "task_id": task.task_id, "stage": stage}

        # Measurement-driven optimization happens before the build so the candidate
        # build/test stages validate the tuned configuration. No measurements, no action.
        metrics_file = state_dir / "v1000_candidate_metrics.json"
        if metrics_file.exists():
            optimization = optimizer.optimize(metrics_file)
            opt_state["applied"] = bool(optimization.get("applied"))
            opt_state["status"] = optimization["status"]
            if optimization.get("applied"):
                reporter.record_event(
                    "PERF_OPTIMIZATION",
                    {"levers": [item["lever_id"] for item in optimization["applied"]]},
                )

        if task.task_type == "DISCOVER":
            try:
                proposals = future_eng.discover_proactive_candidates(scan)
            except Exception as exc:  # noqa: BLE001 - any failure must quarantine, not crash the daemon
                return abandon("DISCOVER", f"Feature discovery failed: {exc}")
            for proposal in proposals:
                reporter.record_event("FEATURE_DISCOVERED", {"title": proposal.title})
                store.enqueue(proposal.proposal_id, proposal.title, task_type="FEATURE", priority=40)
        elif task.task_type == "FEATURE":
            proposal = future_eng.find_proposal(task.task_id)
            if proposal is None:
                return abandon("FEATURE", "Feature proposal record is missing")
            try:
                diff_text = future_eng.implement_feature(proposal, scan)
            except Exception as exc:  # noqa: BLE001
                return abandon("FEATURE", f"Feature implementation failed: {exc}")
            applied, reason = repair_eng.apply_unified_diff(diff_text)
            if not applied:
                return abandon("FEATURE", f"Feature diff rejected: {reason}")
            reporter.record_event("FEATURE_TESTING", {"title": proposal.title})

        store.transition(task.task_id, "BUILDING")
        if not _ensure_green(store, reporter, repair_eng, task, base_sha, GRADLE_BUILD_CMD, "BUILDING"):
            return abandon("BUILDING", "Build remained red after bounded repair attempts")

        store.transition(task.task_id, "TESTING")
        if not _ensure_green(store, reporter, repair_eng, task, base_sha, GRADLE_TEST_CMD, "TESTING"):
            return abandon("TESTING", "Tests remained red after bounded repair attempts")

        store.transition(task.task_id, "VALIDATING")
        changed = release_mgr.changed_files_since(base_sha)
        sec_result = validate_candidate(repo_root=repo_root, changed_files=changed)
        if not sec_result["passed"]:
            reporter.record_event("SECURITY_FINDING", {"violations": sec_result["violations"]})
            release_mgr.rollback_candidate_commit(base_sha)
            return abandon("SECURITY", str(sec_result["violations"]))

        candidate_metrics = state_dir / "v1000_candidate_metrics.json"
        if candidate_metrics.exists():
            perf = perf_gate.evaluate_measurement_files(candidate_metrics)
            if not perf["accepted"]:
                release_mgr.rollback_candidate_commit(base_sha)
                return abandon(
                    "PERFORMANCE",
                    f"Performance gate {perf['status']}: {perf['regressions']}",
                )

        candidate_sha = release_mgr.commit_candidate_atomically(task.task_id, task.title)
        reporter.record_event("CANDIDATE_COMMITTED", {"task_id": task.task_id, "commit_sha": candidate_sha})

        checkpoint = store.transition(task.task_id, "AWAITING_CI", candidate_sha=candidate_sha)
        return _resume_candidate_ci(store, reporter, release_mgr, checkpoint)
    finally:
        store.write_heartbeat(None)
        store.release_lock()


def main() -> None:
    parser = argparse.ArgumentParser(description="JARVIS V1000 Master Autonomous Supervisor")
    parser.add_argument("--repo-root", default=os.environ.get("EVO_REPO_ROOT", "."))
    parser.add_argument("--state-dir", default=os.environ.get("EVO_STATE_DIR", "/tmp/jarvis-evo-state"))
    parser.add_argument("--lock-path", default=os.environ.get("EVO_LOCK_PATH", "/tmp/jarvis-evo.lock"))
    parser.add_argument("--daemon", action="store_true")
    parser.add_argument("--interval", type=int, default=120)
    parser.add_argument("--jitter", type=int, default=20)
    parser.add_argument("--max-cycles", type=int, default=None)
    args = parser.parse_args()

    repo_root = Path(args.repo_root).resolve()
    state_dir = Path(args.state_dir).resolve()
    lock_path = Path(args.lock_path).resolve()

    if args.daemon:
        from tools.evo.scheduler import AutonomousScheduler

        scheduler = AutonomousScheduler(
            repo_root=repo_root,
            state_dir=state_dir,
            lock_path=lock_path,
            interval_sec=args.interval,
            jitter_sec=args.jitter,
            max_cycles=args.max_cycles,
        )
        signal.signal(signal.SIGTERM, scheduler.request_stop)
        signal.signal(signal.SIGINT, scheduler.request_stop)
        for cycle_result in scheduler.iter_results():
            print(json.dumps(cycle_result), flush=True)
    else:
        print(json.dumps(run_single_cycle(repo_root=repo_root, state_dir=state_dir, lock_path=lock_path)))


if __name__ == "__main__":
    main()
