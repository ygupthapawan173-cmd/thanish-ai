"""Measurement-driven, bounded, revertible performance optimization.

The optimizer never invents numbers: it only acts when real baseline and candidate
measurement files are present and a metric with a known safe lever actually regressed.
Every mutation is a single allow-listed Gradle property, journaled with its previous
value so it can be reverted byte-for-byte.
"""

from __future__ import annotations

import argparse
import json
import math
import os
import statistics
import subprocess
import sys
import time
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Dict, List, Optional

from tools.evo.perf_gate import PerformanceGate

OPTIMIZER_METRICS: Dict[str, float] = {
    "build_time_ms": 0.05,
    "apk_size_bytes": 0.03,
}


@dataclass(frozen=True)
class OptimizationLever:
    lever_id: str
    target_file: str
    property_key: str
    property_value: str
    targets_metrics: tuple[str, ...]
    rationale: str


# Bounded catalog: only build-level flags that cannot change runtime behaviour,
# permissions, signing, or the protected voice/mic pipeline.
LEVERS: List[OptimizationLever] = [
    OptimizationLever(
        lever_id="gradle-configuration-cache",
        target_file="gradle.properties",
        property_key="org.gradle.configuration-cache",
        property_value="true",
        targets_metrics=("build_time_ms",),
        rationale="Reuse configuration phase across builds to cut build_time_ms.",
    ),
    OptimizationLever(
        lever_id="gradle-build-cache",
        target_file="gradle.properties",
        property_key="org.gradle.caching",
        property_value="true",
        targets_metrics=("build_time_ms",),
        rationale="Enable the local Gradle build cache to cut rebuild time.",
    ),
    OptimizationLever(
        lever_id="gradle-parallel",
        target_file="gradle.properties",
        property_key="org.gradle.parallel",
        property_value="true",
        targets_metrics=("build_time_ms",),
        rationale="Execute independent Gradle tasks in parallel.",
    ),
    OptimizationLever(
        lever_id="kotlin-incremental",
        target_file="gradle.properties",
        property_key="kotlin.incremental",
        property_value="true",
        targets_metrics=("build_time_ms",),
        rationale="Compile only changed Kotlin modules.",
    ),
    OptimizationLever(
        lever_id="non-transitive-r-class",
        target_file="gradle.properties",
        property_key="android.nonTransitiveRClass",
        property_value="true",
        targets_metrics=("build_time_ms", "apk_size_bytes"),
        rationale="Generate per-module R classes to shrink and speed the build.",
    ),
]

LEVER_INDEX: Dict[str, OptimizationLever] = {lever.lever_id: lever for lever in LEVERS}


class PerformanceOptimizer:
    def __init__(
        self,
        repo_root: Path,
        state_dir: Path,
        max_levers_per_cycle: int = 1,
        levers: Optional[List[OptimizationLever]] = None,
    ) -> None:
        self.repo_root = repo_root
        self.state_dir = state_dir
        self.state_dir.mkdir(parents=True, exist_ok=True)
        self.journal_file = self.state_dir / "v1000_perf_lever_journal.json"
        self.max_levers_per_cycle = max(1, max_levers_per_cycle)
        self.levers = levers if levers is not None else LEVERS
        self._index = {lever.lever_id: lever for lever in self.levers}

    # ---------------------------------------------------------------- journal
    def _load_journal(self) -> List[Dict[str, object]]:
        if not self.journal_file.exists():
            return []
        try:
            raw = json.loads(self.journal_file.read_text(encoding="utf-8"))
        except (json.JSONDecodeError, OSError):
            return []
        return raw if isinstance(raw, list) else []

    def _save_journal(self, entries: List[Dict[str, object]]) -> None:
        tmp = self.journal_file.with_suffix(".json.tmp")
        with open(tmp, "w", encoding="utf-8") as handle:
            handle.write(json.dumps(entries[-200:], indent=2, sort_keys=True))
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(tmp, self.journal_file)

    # ------------------------------------------------------------ properties
    def _properties_path(self, lever: OptimizationLever) -> Path:
        return self.repo_root / lever.target_file

    @staticmethod
    def _read_property(text: str, key: str) -> Optional[str]:
        for line in text.splitlines():
            stripped = line.strip()
            if not stripped or stripped.startswith("#") or "=" not in stripped:
                continue
            name, value = stripped.split("=", 1)
            if name.strip() == key:
                return value.strip()
        return None

    @staticmethod
    def _write_property(text: str, key: str, value: Optional[str]) -> str:
        lines = text.splitlines()
        out: List[str] = []
        replaced = False
        for line in lines:
            stripped = line.strip()
            if stripped and not stripped.startswith("#") and "=" in stripped:
                name = stripped.split("=", 1)[0].strip()
                if name == key:
                    replaced = True
                    if value is not None:
                        out.append(f"{key}={value}")
                    continue
            out.append(line)
        if value is not None and not replaced:
            out.append(f"{key}={value}")
        return "\n".join(out) + "\n"

    def is_applied(self, lever: OptimizationLever) -> bool:
        path = self._properties_path(lever)
        if not path.exists():
            return False
        current = self._read_property(path.read_text(encoding="utf-8"), lever.property_key)
        return (current or "").lower() == lever.property_value.lower()

    def apply_lever(self, lever: OptimizationLever) -> Dict[str, object]:
        path = self._properties_path(lever)
        if not path.exists():
            return {"lever_id": lever.lever_id, "applied": False, "reason": "target file missing"}
        if self.is_applied(lever):
            return {"lever_id": lever.lever_id, "applied": False, "reason": "already applied"}
        original = path.read_text(encoding="utf-8")
        previous = self._read_property(original, lever.property_key)
        updated = self._write_property(original, lever.property_key, lever.property_value)
        path.write_text(updated, encoding="utf-8")
        entries = self._load_journal()
        entries.append(
            {
                "lever_id": lever.lever_id,
                "target_file": lever.target_file,
                "property_key": lever.property_key,
                "property_value": lever.property_value,
                "previous_value": previous,
                "status": "APPLIED",
                "applied_at": time.time(),
            }
        )
        self._save_journal(entries)
        return {"lever_id": lever.lever_id, "applied": True, "previous_value": previous}

    def revert_last(self) -> Dict[str, object]:
        entries = self._load_journal()
        for entry in reversed(entries):
            if entry.get("status") != "APPLIED":
                continue
            lever = self._index.get(str(entry.get("lever_id")))
            if lever is None:
                continue
            path = self.repo_root / str(entry.get("target_file"))
            if not path.exists():
                entry["status"] = "REVERT_SKIPPED"
                continue
            current_text = path.read_text(encoding="utf-8")
            current_value = self._read_property(current_text, str(entry.get("property_key")))
            if (current_value or "").lower() != lever.property_value.lower():
                # A hard reset or a later edit already changed the file; restoring the old
                # value here would corrupt an unrelated worktree state.
                entry["status"] = "REVERT_SKIPPED_STALE"
                continue
            previous = entry.get("previous_value")
            updated = self._write_property(
                current_text,
                str(entry.get("property_key")),
                str(previous) if previous is not None else None,
            )
            path.write_text(updated, encoding="utf-8")
            entry["status"] = "REVERTED"
            entry["reverted_at"] = time.time()
            self._save_journal(entries)
            return {"lever_id": lever.lever_id, "reverted": True, "restored_value": previous}
        return {"reverted": False, "reason": "no applied lever in journal"}

    # ---------------------------------------------------------------- decision
    @staticmethod
    def _regressed_metrics(candidate: Dict[str, float], baseline: Dict[str, float]) -> Dict[str, float]:
        regressed: Dict[str, float] = {}
        for key, tolerance in OPTIMIZER_METRICS.items():
            if key not in candidate or key not in baseline:
                continue
            try:
                cand = float(candidate[key])
                base = float(baseline[key])
            except (TypeError, ValueError):
                continue
            if not math.isfinite(base) or not math.isfinite(cand) or base <= 0.0 or cand <= 0.0:
                continue
            delta = (cand - base) / base
            if delta > tolerance:
                regressed[key] = round(delta, 4)
        return regressed

    @staticmethod
    def _read_metrics(path: Path) -> Optional[Dict[str, float]]:
        if not path.exists():
            return None
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
        except (json.JSONDecodeError, OSError):
            return None
        payload = raw.get("metrics", raw) if isinstance(raw, dict) else None
        if not isinstance(payload, dict):
            return None
        metrics: Dict[str, float] = {}
        for key, value in payload.items():
            if isinstance(value, (int, float)) and not isinstance(value, bool):
                metrics[str(key)] = float(value)
        return metrics or None

    def plan(self, candidate_file: Path, baseline_file: Optional[Path] = None) -> Dict[str, object]:
        candidate = self._read_metrics(candidate_file)
        baseline = self._read_metrics(baseline_file or self._baseline_path())
        if not candidate:
            return {"status": "NO_CANDIDATE_MEASUREMENTS", "regressed_metrics": [], "levers": []}
        if not baseline:
            return {"status": "NO_VERIFIED_BASELINE", "regressed_metrics": [], "levers": []}
        regressed = self._regressed_metrics(candidate, baseline)
        if not regressed:
            return {"status": "NO_OPTIMIZATION_NEEDED", "regressed_metrics": {}, "levers": []}

        # Never stack a second lever on the same measurement sample: a tuned build must
        # be re-measured before further changes, so effects stay attributable.
        pending = [e for e in self._load_journal() if e.get("status") == "APPLIED"]
        if pending:
            try:
                sample_time = candidate_file.stat().st_mtime
            except OSError:
                sample_time = 0.0
            latest_apply = max(float(e.get("applied_at", 0.0)) for e in pending)
            if sample_time <= latest_apply:
                return {
                    "status": "AWAITING_REMEASUREMENT",
                    "regressed_metrics": regressed,
                    "levers": [],
                }
        candidates = [
            lever
            for lever in self.levers
            if any(metric in regressed for metric in lever.targets_metrics) and not self.is_applied(lever)
        ]
        return {
            "status": "OPTIMIZATION_AVAILABLE" if candidates else "NO_SAFE_LEVER_FOR_REGRESSION",
            "regressed_metrics": regressed,
            "levers": candidates[: self.max_levers_per_cycle],
        }

    def optimize(self, candidate_file: Path, baseline_file: Optional[Path] = None) -> Dict[str, object]:
        decision = self.plan(candidate_file, baseline_file)
        applied: List[Dict[str, object]] = []
        for lever in decision["levers"]:
            result = self.apply_lever(lever)
            if result["applied"]:
                applied.append(result)
        if applied:
            return {
                "status": "OPTIMIZATION_APPLIED",
                "applied": applied,
                "regressed_metrics": decision["regressed_metrics"],
                "requires_remeasurement": True,
            }
        return {
            "status": decision["status"],
            "applied": [],
            "regressed_metrics": decision["regressed_metrics"],
            "requires_remeasurement": False,
        }

    def measure_build(self, gradle_command: List[str], destination: Path) -> Optional[Dict[str, float]]:
        """Measure actual repeatable local builds; never infer device or runtime metrics."""
        # Never leave a stale measurement available after an unsuccessful sample.
        destination.unlink(missing_ok=True)
        durations = []
        sizes = []
        # Warm once, then measure two identical incremental build invocations.
        # Keep Gradle configuration/build-cache flags governed by the source properties.
        for sample in range(3):
            start = time.monotonic()
            try:
                result = subprocess.run([*gradle_command, ":app:assembleDebug", "--no-daemon",
                                         "--console=plain"],
                                        cwd=self.repo_root, capture_output=True, timeout=1200)
            except (OSError, subprocess.SubprocessError):
                return None
            if result.returncode:
                return None
            apks = list((self.repo_root / "app/build/outputs/apk/debug").glob("*.apk"))
            if len(apks) != 1 or not apks[0].is_file() or apks[0].is_symlink() or apks[0].stat().st_size <= 0:
                return None
            if sample > 0:
                durations.append((time.monotonic() - start) * 1000)
                sizes.append(apks[0].stat().st_size)
        metrics = {"build_time_ms": statistics.median(durations), "apk_size_bytes": statistics.median(sizes)}
        tmp = destination.with_suffix(".json.tmp")
        with tmp.open("w", encoding="utf-8") as handle:
            json.dump({"metrics": metrics, "samples": 2, "measured_at": time.time(),
                       "method": "local-gradle-warm-incremental"}, handle, sort_keys=True, allow_nan=False)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(tmp, destination)
        return metrics

    def _baseline_path(self) -> Path:
        return self.state_dir / "v1000_verified_baseline_metrics.json"

    def evaluate_after_optimization(self, candidate_file: Path, baseline_file: Optional[Path] = None) -> Dict[str, object]:
        """Full gate evaluation for the wired supervisor path."""
        gate = PerformanceGate(state_dir=self.state_dir)
        return gate.evaluate_measurement_files(candidate_file, baseline_file)

    def lever_manifest(self) -> List[Dict[str, object]]:
        return [asdict(lever) for lever in self.levers]


def main() -> None:
    parser = argparse.ArgumentParser(description="JARVIS V1000 Measurement-Driven Performance Optimizer")
    parser.add_argument("--repo-root", required=True)
    parser.add_argument("--state-dir", required=True)
    parser.add_argument("--candidate", required=True)
    parser.add_argument("--baseline", default=None)
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--revert-last", action="store_true")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()

    optimizer = PerformanceOptimizer(repo_root=Path(args.repo_root), state_dir=Path(args.state_dir))
    if args.revert_last:
        result = optimizer.revert_last()
    elif args.apply:
        result = optimizer.optimize(Path(args.candidate), Path(args.baseline) if args.baseline else None)
    else:
        result = optimizer.plan(Path(args.candidate), Path(args.baseline) if args.baseline else None)
    print(json.dumps(result, indent=2, default=str))
    if result.get("status") in {"NO_VERIFIED_BASELINE", "NO_CANDIDATE_MEASUREMENTS"} and not args.revert_last:
        sys.exit(2)


if __name__ == "__main__":
    main()
