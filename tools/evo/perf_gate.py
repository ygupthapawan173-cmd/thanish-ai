"""PATCH 4: Measured Baseline vs. Candidate Performance & Quota Gate."""

from __future__ import annotations

import argparse
import json
import math
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional


@dataclass(frozen=True)
class MetricRule:
    key: str
    lower_is_better: bool
    max_regression_ratio: float
    min_improvement_ratio: float = 0.02


V1000_METRIC_RULES: Dict[str, MetricRule] = {
    "build_time_ms": MetricRule("build_time_ms", True, 0.05),
    "apk_size_bytes": MetricRule("apk_size_bytes", True, 0.03),
    "voice_response_latency_ms": MetricRule("voice_response_latency_ms", True, 0.05),
    "wake_word_reaction_ms": MetricRule("wake_word_reaction_ms", True, 0.05),
    "gemini_live_connect_ms": MetricRule("gemini_live_connect_ms", True, 0.05),
    "first_audio_response_ms": MetricRule("first_audio_response_ms", True, 0.05),
    "microphone_recovery_ms": MetricRule("microphone_recovery_ms", True, 0.05),
    "network_reconnect_ms": MetricRule("network_reconnect_ms", True, 0.05),
    "api_tokens_per_turn": MetricRule("api_tokens_per_turn", True, 0.05),
    "api_quota_utilization_pct": MetricRule("api_quota_utilization_pct", True, 0.05),
    "ram_peak_mb": MetricRule("ram_peak_mb", True, 0.05),
    "cpu_avg_pct": MetricRule("cpu_avg_pct", True, 0.05),
    "battery_mah_per_hour": MetricRule("battery_mah_per_hour", True, 0.05),
    "app_startup_cold_ms": MetricRule("app_startup_cold_ms", True, 0.05),
    "compose_frame_jank_pct": MetricRule("compose_frame_jank_pct", True, 0.03),
    "task_routing_latency_ms": MetricRule("task_routing_latency_ms", True, 0.05),
}


class PerformanceGate:
    def __init__(self, state_dir: Path, rules: Dict[str, MetricRule] = V1000_METRIC_RULES) -> None:
        self.state_dir = state_dir
        self.state_dir.mkdir(parents=True, exist_ok=True)
        self.baseline_file = self.state_dir / "v1000_verified_baseline_metrics.json"
        self.rules = rules

    def save_verified_baseline(self, commit_sha: str, measured_metrics: Dict[str, float]) -> None:
        clean = {
            k: float(v)
            for k, v in measured_metrics.items()
            if k in self.rules and isinstance(v, (int, float)) and not isinstance(v, bool) and math.isfinite(float(v)) and float(v) > 0.0
        }
        if not clean:
            raise ValueError("Cannot store empty or non-positive baseline measurements.")
        payload = {"baseline_version": "V1000", "commit_sha": commit_sha, "metrics": clean}
        self.baseline_file.write_text(json.dumps(payload, indent=2, sort_keys=True), encoding="utf-8")

    def load_verified_baseline(self) -> Dict[str, float]:
        if not self.baseline_file.exists():
            return {}
        data = json.loads(self.baseline_file.read_text(encoding="utf-8"))
        return dict(data.get("metrics", {}))

    def compare_candidate(
        self,
        candidate_metrics: Dict[str, float],
        baseline_metrics: Dict[str, float] | None = None,
        require_improvement: bool = True,
    ) -> Dict[str, object]:
        base = baseline_metrics if baseline_metrics is not None else self.load_verified_baseline()
        if not base:
            return {
                "accepted": False,
                "status": "NO_VERIFIED_BASELINE",
                "improvements": [],
                "regressions": ["Missing measured V1000 baseline metrics; cannot fabricate benchmarks."],
            }

        improvements: List[str] = []
        regressions: List[str] = []
        compared_count = 0

        for key, rule in self.rules.items():
            if key not in base:
                continue
            if key not in candidate_metrics:
                regressions.append(f"{key}: candidate measurement missing")
                continue
            b_raw, c_raw = base[key], candidate_metrics[key]
            if any(isinstance(v, bool) or not isinstance(v, (int, float)) for v in (b_raw, c_raw)):
                regressions.append(f"{key}: invalid measurement type")
                continue
            b_val = float(b_raw)
            c_val = float(c_raw)
            if not math.isfinite(b_val) or not math.isfinite(c_val) or b_val <= 0.0 or c_val <= 0.0:
                regressions.append(f"{key}: invalid measurement")
                continue
            compared_count += 1

            if rule.lower_is_better:
                delta_ratio = (c_val - b_val) / b_val
                if delta_ratio > rule.max_regression_ratio:
                    regressions.append(f"{key}: {b_val:.2f} -> {c_val:.2f} (+{delta_ratio:.1%})")
                elif delta_ratio <= -rule.min_improvement_ratio:
                    improvements.append(f"{key}: {b_val:.2f} -> {c_val:.2f} ({delta_ratio:.1%})")
            else:
                delta_ratio = (b_val - c_val) / b_val
                if delta_ratio > rule.max_regression_ratio:
                    regressions.append(f"{key}: {b_val:.2f} -> {c_val:.2f} (-{delta_ratio:.1%})")
                elif delta_ratio <= -rule.min_improvement_ratio:
                    improvements.append(f"{key}: {b_val:.2f} -> {c_val:.2f} (+{-delta_ratio:.1%})")

        if compared_count == 0:
            return {
                "accepted": False,
                "status": "NO_OVERLAPPING_MEASUREMENTS",
                "improvements": [],
                "regressions": ["Candidate supplied zero overlapping measured metrics."],
            }

        accepted = len(regressions) == 0 and (len(improvements) > 0 if require_improvement else True)
        return {
            "accepted": accepted,
            "status": "MEASURED_PASS" if accepted else "MEASURED_REJECT",
            "compared_metrics": compared_count,
            "improvements": improvements,
            "regressions": regressions,
        }

    def evaluate_measurement_files(
        self,
        candidate_file: Path,
        baseline_file: Optional[Path] = None,
        require_improvement: bool = True,
    ) -> Dict[str, object]:
        """Compare real on-device measurements. Never invents missing numbers."""
        if not candidate_file.exists():
            return {
                "accepted": False,
                "status": "NO_CANDIDATE_MEASUREMENTS",
                "improvements": [],
                "regressions": [f"Missing candidate measurement file: {candidate_file}"],
            }
        candidate = json.loads(candidate_file.read_text(encoding="utf-8"))
        candidate_metrics = candidate.get("metrics", candidate)
        baseline_metrics = None
        source = baseline_file or self.baseline_file
        if source.exists():
            data = json.loads(source.read_text(encoding="utf-8"))
            baseline_metrics = data.get("metrics", data)
        return self.compare_candidate(
            candidate_metrics=candidate_metrics,
            baseline_metrics=baseline_metrics,
            require_improvement=require_improvement,
        )


def main() -> None:
    parser = argparse.ArgumentParser(description="JARVIS V1000 Measured Performance Gate")
    parser.add_argument("--state-dir", required=True)
    parser.add_argument("--candidate", required=True)
    parser.add_argument("--baseline", default=None)
    parser.add_argument("--allow-without-improvement", action="store_true")
    args = parser.parse_args()

    gate = PerformanceGate(state_dir=Path(args.state_dir))
    result = gate.evaluate_measurement_files(
        candidate_file=Path(args.candidate),
        baseline_file=Path(args.baseline) if args.baseline else None,
        require_improvement=not args.allow_without_improvement,
    )
    print(json.dumps(result, indent=2))
    if not result["accepted"]:
        sys.exit(1)


if __name__ == "__main__":
    main()
