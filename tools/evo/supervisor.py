"""PATCH 1: Master Autonomous Supervisor & Crash-Safe Task State Machine."""

from __future__ import annotations

import argparse
import fcntl
import hashlib
import json
import os
import signal
import sys
import time
import uuid
from datetime import datetime, timedelta, timezone
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Dict, List, Optional

from tools.evo.coding_network import CodingNetwork
from tools.evo.daily_telugu_report import EvolutionMemoryAndReporter
from tools.evo.future_intelligence import FutureIntelligenceEngine
from tools.evo.intelligence_engine import RepoIntelligenceEngine
from tools.evo.perf_gate import PerformanceGate
from tools.evo.perf_optimizer import PerformanceOptimizer
from tools.evo.release_manager import ReleaseManager
from tools.evo.repair_engine import AutonomousRepairEngine, SECRET_LIKE
from tools.evo.security_qa_gate import validate_candidate

ALLOWED_TRANSITIONS: Dict[str, set[str]] = {
    "PENDING": {"ANALYZING", "QUARANTINED", "ABORTED"},
    "ANALYZING": {"IMPLEMENTING", "REPAIRING", "QUARANTINED", "ABORTED"},
    "IMPLEMENTING": {"BUILDING", "REPAIRING", "QUARANTINED", "ABORTED"},
    "BUILDING": {"TESTING", "REPAIRING", "QUARANTINED", "ABORTED"},
    "TESTING": {"VALIDATING", "REPAIRING", "QUARANTINED", "ABORTED"},
    "VALIDATING": {"AWAITING_CI", "REPAIRING", "QUARANTINED", "ABORTED"},
    "AWAITING_CI": {"GREEN", "RECOVERING_CI", "REPAIRING", "QUARANTINED", "ABORTED"},
    "RECOVERING_CI": {"QUARANTINED", "ABORTED"},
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
    "RECOVERING_CI",
    "REPAIRING",
    "GREEN",
}

DEFAULT_REQUIRED_WORKFLOW = "JARVIS V1000 Autonomous Evolution Candidate Gate"
GRADLE_BUILD_CMD = ["gradle", "assembleDebug", "--no-daemon", "--stacktrace"]
GRADLE_TEST_CMD = ["gradle", "testDebugUnitTest", "--no-daemon", "--stacktrace"]


EIGHT_PATCH_STAGES = (
    ("P1", "Supervisor and durable queue", "Stage1SupervisorTest"),
    ("P2", "Self audit and verified learning", "Stage2IntelligenceTest"),
    ("P3", "Bounded diagnosis and repair", "Stage3RepairEngineTest"),
    ("P4", "Measured performance optimization", "Stage4PerformanceGateTest"),
    ("P5", "Independent security QA", "Stage5SecurityGateTest"),
    ("P6", "Candidate artifact and recovery", "Stage6ReleaseManagerTest"),
    ("P7", "Verified daily Telugu reporting", "Stage7TeluguReportTest"),
    ("P8", "Prioritized feature discovery", "Stage8FeatureDiscoveryTest"),
)


def seed_eight_patch_queue(store: "SupervisorStore") -> List[TaskRecord]:
    """Persist ordered readiness stages without overwriting an existing checkpoint."""
    records = []
    for index, (stage, title, _) in enumerate(EIGHT_PATCH_STAGES):
        task_id = "eight-patch-" + stage
        dependencies = ["eight-patch-" + EIGHT_PATCH_STAGES[index - 1][0]] if index else []
        records.append(store.enqueue(task_id, title, task_type="PATCH_GATE",
                                     priority=index, depends_on=dependencies))
    return records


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
    ci_requested_at: float = 0.0
    ci_request_nonce: str = ""
    ci_dispatch_attempts: int = 0
    last_error: Optional[str] = None
    fingerprint: str = ""
    recovery_commit_sha: Optional[str] = None
    recovery_verified: bool = False
    local_repairs: List[Dict[str, str]] = field(default_factory=list)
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
        if task_id in tasks:
            return tasks[task_id]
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
            if task.state in {"AWAITING_CI", "GREEN", "RECOVERING_CI"}:
                continue
            if task.state in ACTIVE_STATES:
                task.attempts += 1
                if task.attempts > task.max_attempts:
                    task.state = "QUARANTINED"
                    task.last_error = "Quarantined after interrupted runner recovery exceeded max_attempts"
                else:
                    task.state = "PENDING"
                    task.local_repairs = []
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
        recovery_sha: Optional[str] = None,
        recovery_verified: bool = False,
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
        if recovery_sha:
            task.recovery_commit_sha = recovery_sha
        if recovery_verified:
            task.recovery_verified = True
        if next_state == "ANALYZING":
            task.candidate_commit_sha = None
            task.ci_run_id = None
            task.ci_request_nonce = ""
            task.ci_requested_at = 0.0
            task.ci_dispatch_attempts = 0
            task.recovery_commit_sha = None
            task.recovery_verified = False
            task.local_repairs = []
        if next_state == "REPAIRING":
            task.attempts += 1
            if task.attempts > task.max_attempts:
                task.state = "QUARANTINED"
                task.last_error = (error or "") + " | max repair attempts exhausted"
        self.save_tasks(tasks)
        return task

    def prepare_ci_request(self, task_id: str) -> TaskRecord:
        tasks = self.load_tasks()
        task = tasks[task_id]
        if task.state != "AWAITING_CI":
            raise ValueError("CI request requires AWAITING_CI")
        if not task.ci_request_nonce:
            task.ci_request_nonce = uuid.uuid4().hex
            task.ci_run_id = None
            task.ci_requested_at = 0.0
            task.ci_dispatch_attempts = 0
            self.save_tasks(tasks)
        return task

    def remember_ci_request(self, task_id: str, run_id: Optional[str] = None) -> None:
        tasks = self.load_tasks()
        task = tasks[task_id]
        if task.state != "AWAITING_CI":
            raise ValueError("CI request requires AWAITING_CI")
        if run_id:
            task.ci_run_id = run_id
        else:
            task.ci_requested_at = time.time()
            task.ci_dispatch_attempts += 1
        self.save_tasks(tasks)

    def remember_local_repair(self, task_id: str, evidence: Dict[str, str]) -> None:
        tasks = self.load_tasks()
        task = tasks[task_id]
        if task.state != "REPAIRING":
            raise ValueError("Local repair requires REPAIRING state")
        task.local_repairs = [item for item in task.local_repairs if item["signature"] != evidence["signature"]]
        task.local_repairs.append(evidence)
        self.save_tasks(tasks)

    def complete_discovery(self, task_id: str) -> None:
        if os.environ.get("EVO_EMERGENCY_STOP", "").lower() == "true":
            raise RuntimeError("Emergency stop is engaged")
        tasks = self.load_tasks()
        task = tasks[task_id]
        if task.task_type != "DISCOVER" or task.state != "IMPLEMENTING":
            raise ValueError("Only metadata discovery may complete without a candidate")
        task.state = "COMPLETED"
        task.updated_at = time.time()
        self.save_tasks(tasks)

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
            store.remember_local_repair(task.task_id, outcome["evidence"])
            reporter.record_event("REPAIR_LOCAL_PASS", {"task_id": task.task_id})
        else:
            reporter.record_event("REPAIR_FAILED", {"task_id": task.task_id, "stage": outcome.get("stage")})
            if outcome.get("stage") == "BLOCKED":
                return False
        store.transition(task.task_id, resume_state)
        rc, log = repair_eng.run_command(stage_cmd)
    return True


def enqueue_daily_discovery(store: SupervisorStore, now: Optional[datetime] = None) -> TaskRecord:
    """At most one discovery task per IST day; existing owner work keeps priority."""
    ist = timezone(timedelta(hours=5, minutes=30))
    day = (now or datetime.now(ist)).astimezone(ist).date().isoformat()
    return store.enqueue(f"discovery-{day}", f"Daily feature discovery {day}",
                         task_type="DISCOVER", priority=90)


def import_owner_requests(store: SupervisorStore, future: FutureIntelligenceEngine,
                          manager: ReleaseManager, repo_slug: str) -> int:
    """Import only authenticated queue receipts from successful owner-dispatched runs."""
    count = 0
    for receipt in manager.owner_queue_requests(repo_slug):
        task = receipt.get("task")
        if not isinstance(task, str) or not task.strip() or len(task) > 16000 or SECRET_LIKE.search(task):
            continue
        try:
            proposal = future.register_owner_command(task)
        except (PermissionError, ValueError):
            continue
        if proposal.proposal_id not in store.load_tasks():
            store.enqueue(proposal.proposal_id, proposal.title, task_type="FEATURE", priority=10)
            count += 1
    return count


REQUIRED_CANDIDATE_JOBS = (
    "Independent Source & Security Gate",
    "Evolution Engine Module Verification",
    "Android Compilation, Unit Tests & Lint (No APK)",
    "Live Free Coding Provider Verification",
    "Assemble Final Candidate APK (Explicit Request Only)",
)


def _resume_recovery(store: SupervisorStore, manager: ReleaseManager, task: TaskRecord,
                     repo_slug: str, workflow_name: str) -> Dict[str, object]:
    result = {"task_id": task.task_id, "candidate_sha": task.candidate_commit_sha}
    if not task.source_commit_sha or not task.candidate_commit_sha:
        return {"status": "BLOCKED", "detail": "Missing recovery source checkpoint", **result}
    recovery_sha = manager.recover_failed_candidate(task.source_commit_sha, task.candidate_commit_sha)
    if task.recovery_commit_sha and task.recovery_commit_sha != recovery_sha:
        return {"status": "BLOCKED", "detail": "Recovery SHA changed", **result}
    if not manager.wait_for_ci_green(repo_slug, recovery_sha, workflow_name,
                                     timeout_sec=int(os.environ.get("EVO_CI_TIMEOUT_SEC", "2400")),
                                     required_jobs=REQUIRED_CANDIDATE_JOBS):
        return {"status": "RECOVERY_AWAITING_CI", "recovery_sha": recovery_sha, **result}
    store.transition(task.task_id, "QUARANTINED", error="Failed candidate reverted; recovery CI verified",
                     recovery_sha=recovery_sha, recovery_verified=True)
    return {"status": "RECOVERED", "recovery_sha": recovery_sha, **result}


def _resume_candidate_ci(store: SupervisorStore, reporter: EvolutionMemoryAndReporter,
                         release_mgr: ReleaseManager, task: TaskRecord) -> Dict[str, object]:
    candidate_sha = task.candidate_commit_sha
    result = {"task_id": task.task_id, "candidate_sha": candidate_sha}
    repo_slug = os.environ.get("EVO_REPO_SLUG", "").strip()
    token = os.environ.get("GITHUB_TOKEN", "").strip()
    workflow_name = os.environ.get("EVO_REQUIRED_WORKFLOW", DEFAULT_REQUIRED_WORKFLOW)
    if task.state == "RECOVERING_CI":
        if not repo_slug or not token:
            return {"status": "RECOVERY_AWAITING_CI", **result}
        return _resume_recovery(store, release_mgr, task, repo_slug, workflow_name)
    if not candidate_sha or release_mgr.current_head_sha() != candidate_sha:
        store.transition(task.task_id, "QUARANTINED", error="Candidate SHA missing or worktree HEAD changed")
        return {"status": "QUARANTINED", **result}
    if not release_mgr.is_clean_worktree():
        return {"status": "BLOCKED", "detail": "Candidate worktree is not clean", **result}
    if task.state == "AWAITING_CI":
        if not repo_slug or not token:
            return {"status": "AWAITING_CI", **result}
        release_mgr.push_candidate()
        required_jobs = REQUIRED_CANDIDATE_JOBS
        if task.task_type == "PATCH_GATE" or candidate_sha == task.source_commit_sha:
            task = store.prepare_ci_request(task.task_id)
            label = f"{task.task_id}-{candidate_sha}-{task.ci_request_nonce}"
            run = release_mgr.find_task_ci_run(repo_slug, candidate_sha, workflow_name, label,
                                               expected_run_id=task.ci_run_id)
            if run is None:
                if not task.ci_run_id and time.time() - task.ci_requested_at > 180:
                    if task.ci_dispatch_attempts >= 3:
                        return {"status": "BLOCKED", "detail": "CI dispatch not observable after three attempts", **result}
                    store.remember_ci_request(task.task_id)
                    release_mgr.dispatch_task_ci(repo_slug, label)
                return {"status": "AWAITING_STAGE_CI", **result}
            if not task.ci_run_id:
                store.remember_ci_request(task.task_id, run["id"])
            if run["status"] != "completed":
                return {"status": "AWAITING_STAGE_CI", **result}
            ci_green = run["conclusion"] == "success" and release_mgr.required_jobs_green(
                repo_slug, run["id"], required_jobs)
            # Infrastructure cancellation is not proof of a defective source tree.
            ci_failed = run["conclusion"] == "failure"
            if not ci_green and not ci_failed:
                return {"status": "BLOCKED", "detail": "Stage CI did not pass all required jobs", **result}
        else:
            ci_green = release_mgr.wait_for_ci_green(
                repo_slug, candidate_sha, workflow_name,
                timeout_sec=int(os.environ.get("EVO_CI_TIMEOUT_SEC", "2400")),
                required_jobs=required_jobs,
            )
            ci_failed = not ci_green and release_mgr.confirmed_ci_failure(repo_slug, candidate_sha, workflow_name)
        if not ci_green:
            if not ci_failed:
                return {"status": "AWAITING_CI", "detail": "CI unavailable, pending or required jobs skipped", **result}
            if not task.source_commit_sha or candidate_sha == task.source_commit_sha:
                store.transition(task.task_id, "QUARANTINED", error="Unchanged baseline failed CI; no revert permitted")
                return {"status": "CI_FAILED", **result}
            checkpoint = store.transition(task.task_id, "RECOVERING_CI", error=f"CI failed for {candidate_sha}")
            return _resume_recovery(store, release_mgr, checkpoint, repo_slug, workflow_name)
        store.transition(task.task_id, "GREEN", candidate_sha=candidate_sha)
    verified = store.load_tasks()[task.task_id]
    intelligence = RepoIntelligenceEngine(repo_root=release_mgr.repo_root, state_dir=release_mgr.state_dir)
    for repair in verified.local_repairs:
        path = release_mgr.repo_root / repair["path"]
        if not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest() != repair["sha256"]:
            continue
        intelligence.record_outcome(repair["signature"], repair["summary"], verified_green=True, commit_sha=candidate_sha)
        event_id = hashlib.sha256(f"{task.task_id}:{candidate_sha}:{repair['signature']}".encode()).hexdigest()
        reporter.record_event("BUG_FIXED_VERIFIED", {"task_id": task.task_id, "commit_sha": candidate_sha, "event_id": event_id})
    reporter.record_event("CANDIDATE_VERIFIED", {"task_id": task.task_id, "commit_sha": candidate_sha,
                          "feature": task.task_type == "FEATURE", "title": task.title,
                          "event_id": f"candidate:{task.task_id}:{candidate_sha}"})
    store.transition(task.task_id, "COMPLETED", candidate_sha=candidate_sha)
    return {"status": "COMPLETED", **result}


def run_single_cycle(repo_root: Path, state_dir: Path, lock_path: Path) -> Dict[str, object]:
    if os.environ.get("EVO_EMERGENCY_STOP", "").lower() == "true":
        return {"status": "EMERGENCY_STOP"}

    store = SupervisorStore(state_dir=state_dir, lock_path=lock_path)
    try:
        store.acquire_lock()
    except SupervisorLocked as exc:
        return {"status": "LOCKED", "detail": str(exc)}
    reporter = None
    try:
        reporter = EvolutionMemoryAndReporter(state_dir=state_dir)
        recovered = store.recover_interrupted_tasks()
        for tid in recovered:
            reporter.record_event("RECOVERY", {"task_id": tid})

        intel = RepoIntelligenceEngine(repo_root=repo_root, state_dir=state_dir)
        release_mgr = ReleaseManager(repo_root=repo_root, state_dir=state_dir,
                                     stable_branch=os.environ.get("EVO_STABLE_BRANCH", "v113-final-master-single-phase"),
                                     dev_branch=os.environ.get("EVO_DEV_BRANCH", "v113-autonomous-evolution"))
        release_mgr.assert_push_target()
        release_mgr.ensure_isolated_dev_branch()
        coding_network = CodingNetwork(state_dir=state_dir)
        repair_eng = AutonomousRepairEngine(repo_root=repo_root, intelligence=intel, adapter=coding_network)
        future_eng = FutureIntelligenceEngine(state_dir=state_dir, adapter=coding_network)
        perf_gate = PerformanceGate(state_dir=state_dir)
        optimizer = PerformanceOptimizer(repo_root=repo_root, state_dir=state_dir)

        # Resume a durable CI checkpoint before starting any later task.
        pending_ci = [t for t in store.load_tasks().values() if t.state in {"AWAITING_CI", "GREEN", "RECOVERING_CI"}]
        if pending_ci:
            checkpoint = min(pending_ci, key=lambda t: t.updated_at)
            store.write_heartbeat(checkpoint.task_id)
            return _resume_candidate_ci(store, reporter, release_mgr, checkpoint)
        if any(t.state == "QUARANTINED" and t.candidate_commit_sha and not t.recovery_verified for t in store.load_tasks().values()):
            return {"status": "BLOCKED", "detail": "A committed candidate is quarantined; reviewed recovery required."}
        repo_slug = os.environ.get("EVO_REPO_SLUG", "").strip()
        if repo_slug and os.environ.get("GITHUB_TOKEN", "").strip():
            import_owner_requests(store, future_eng, release_mgr, repo_slug)
        if os.environ.get("EVO_EIGHT_PATCH_QUEUE", "false").lower() == "true":
            seed_eight_patch_queue(store)
        if os.environ.get("EVO_DAILY_DISCOVERY", "true").lower() == "true":
            enqueue_daily_discovery(store)
        stages = [t for t in store.load_tasks().values() if t.task_type == "PATCH_GATE"]
        if any(t.state in {"QUARANTINED", "ABORTED"} for t in stages):
            return {"status": "PATCH_QUEUE_BLOCKED", "detail": "An ordered patch gate failed; no later stage can bypass it."}
        task = store.next_runnable()
        if not task:
            scan = intel.scan_repository()
            reporter.record_event("INSPECTED", {"count": scan["kotlin_file_count"]})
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
            """Discard only the current cycle's uncommitted changes before quarantining."""
            if opt_state.get("applied"):
                optimizer.revert_last()
                opt_state["applied"] = False
            if release_mgr.current_head_sha() == base_sha and not release_mgr.is_clean_worktree():
                release_mgr.rollback_candidate_commit(base_sha)
            current = store.load_tasks()[task.task_id]
            if current.state != "QUARANTINED":
                store.transition(task.task_id, "QUARANTINED", error=error)
            return {"status": "QUARANTINED", "task_id": task.task_id, "stage": stage}

        if task.task_type == "DISCOVER":
            try:
                future_eng.discover_proactive_candidates(scan)
                for proposal in future_eng.select_daily_candidates(
                        {t.title for t in store.load_tasks().values()}, max_daily_candidates=2):
                    if proposal.proposal_id not in store.load_tasks():
                        store.enqueue(proposal.proposal_id, proposal.title, task_type="FEATURE", priority=40)
                        reporter.record_event("FEATURE_DISCOVERED", {"title": proposal.title})
            except Exception as exc:
                return abandon("DISCOVER", f"Feature discovery failed: {type(exc).__name__}")
            # Discovery produces metadata only; it does not fabricate a source commit.
            store.complete_discovery(task.task_id)
            return {"status": "DISCOVERY_COMPLETED", "task_id": task.task_id}

        if task.task_type == "PATCH_GATE":
            stage = next((s for s in EIGHT_PATCH_STAGES if task.task_id == "eight-patch-" + s[0]), None)
            if stage is None:
                return abandon("PATCH_GATE", "Unknown patch stage")
            rc, _ = repair_eng.run_command([sys.executable, "-m", "unittest", "ci.test_evo_engine." + stage[2]])
            if rc:
                return abandon(stage[0], "Stage regression suite failed")
        measure = task.task_id == "eight-patch-P4" or (task.task_type == "FEATURE" and
            os.environ.get("EVO_ENABLE_BUILD_BENCHMARK", "true").lower() == "true")
        baseline_sample = state_dir / "paired_build_baseline.json"
        candidate_sample = state_dir / "paired_build_candidate.json"
        baseline_metrics = None
        if measure:
            baseline_metrics = optimizer.measure_build(repair_eng.gradle_command(), baseline_sample)
            if not baseline_metrics:
                return abandon("PERFORMANCE", "Could not measure a successful baseline build")

        if task.task_type == "FEATURE":
            proposal = future_eng.find_proposal(task.task_id)
            if proposal is None:
                return abandon("FEATURE", "Feature proposal record is missing")
            try:
                diff_text = future_eng.implement_feature(proposal, scan, repo_root=repo_root)
            except Exception as exc:  # noqa: BLE001
                return abandon("FEATURE", f"Feature implementation failed: {exc}")
            applied, reason = repair_eng.apply_unified_diff(diff_text)
            if not applied:
                return abandon("FEATURE", f"Feature diff rejected: {reason}")
            reporter.record_event("FEATURE_TESTING", {"title": proposal.title})

        store.transition(task.task_id, "BUILDING")
        if not _ensure_green(store, reporter, repair_eng, task, base_sha, [*repair_eng.gradle_command(), *GRADLE_BUILD_CMD[1:]], "BUILDING"):
            return abandon("BUILDING", "Build remained red after bounded repair attempts")

        store.transition(task.task_id, "TESTING")
        if not _ensure_green(store, reporter, repair_eng, task, base_sha, [*repair_eng.gradle_command(), *GRADLE_TEST_CMD[1:]], "TESTING"):
            return abandon("TESTING", "Tests remained red after bounded repair attempts")

        store.transition(task.task_id, "VALIDATING")
        if baseline_metrics is not None:
            candidate_metrics = optimizer.measure_build(repair_eng.gradle_command(), candidate_sample)
            if candidate_metrics is None:
                release_mgr.rollback_candidate_commit(base_sha)
                return abandon("PERFORMANCE", "Candidate measurements unavailable")
            comparison = perf_gate.compare_candidate(candidate_metrics, baseline_metrics, require_improvement=False)
            if not comparison["accepted"]:
                optimization = optimizer.optimize(candidate_sample, baseline_sample)
                opt_state["applied"] = bool(optimization.get("applied"))
                if opt_state["applied"]:
                    tuned = optimizer.measure_build(repair_eng.gradle_command(), candidate_sample)
                    comparison = perf_gate.compare_candidate(tuned or {}, baseline_metrics, require_improvement=False)
                    rc, _ = repair_eng.run_command([*repair_eng.gradle_command(), "testDebugUnitTest", "--no-daemon"])
                    if rc:
                        comparison["accepted"] = False
                if not comparison["accepted"]:
                    if opt_state["applied"]:
                        optimizer.revert_last()
                        opt_state["applied"] = False
                    release_mgr.rollback_candidate_commit(base_sha)
                    return abandon("PERFORMANCE", "Measured build/APK regression remains")
            reporter.record_event("PERF_MEASURED", {"task_id": task.task_id,
                                  "baseline": baseline_metrics, "result": comparison})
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

        if task.task_type == "FEATURE" and not release_mgr.changed_files_since(base_sha):
            return abandon("FEATURE", "Feature produced no source changes")
        candidate_sha = release_mgr.commit_candidate_atomically(task.task_id, task.title)
        reporter.record_event("CANDIDATE_COMMITTED", {"task_id": task.task_id, "commit_sha": candidate_sha})

        checkpoint = store.transition(task.task_id, "AWAITING_CI", candidate_sha=candidate_sha)
        return _resume_candidate_ci(store, reporter, release_mgr, checkpoint)
    finally:
        try:
            if reporter is not None:
                counts = {}
                for record in store.load_tasks().values():
                    counts[record.state] = counts.get(record.state, 0) + 1
                reporter.deliver_due_report(queue_counts=counts)
        except (OSError, ValueError, RuntimeError):
            print("Daily report delivery unavailable; retained local outbox.", flush=True)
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
    parser.add_argument("--seed-eight-patch-queue", action="store_true")
    args = parser.parse_args()

    repo_root = Path(args.repo_root).resolve()
    state_dir = Path(args.state_dir).resolve()
    lock_path = Path(args.lock_path).resolve()

    if args.seed_eight_patch_queue:
        if os.environ.get("EVO_EMERGENCY_STOP", "").lower() == "true":
            raise SystemExit("Emergency stop is engaged")
        store = SupervisorStore(state_dir, lock_path)
        store.acquire_lock()
        try:
            print(json.dumps([asdict(record) for record in seed_eight_patch_queue(store)]))
        finally:
            store.release_lock()
        return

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
