#!/usr/bin/env python3
"""Real runtime soak for the free coding network and repository policy gates.

Each cycle performs an actual keyless/free provider round-trip through the
single authorised coding path, records measured latency and resource use, and
periodically re-runs the coding-route isolation gate. Every observation is
appended as JSONL; nothing is simulated.

Exit status is non-zero only for genuine invariant violations:
  * a policy gate regression,
  * an unhandled exception,
  * unbounded process growth above the configured factor,
  * failure to complete any cycle before the deadline.
Provider throttling or a temporarily blocked provider is recorded as `blocked`
and is not reported as verified success.
"""
from __future__ import annotations

import argparse
import json
import os
import resource
import statistics
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from tools.evo import coding_network  # noqa: E402


def rss_kb() -> int:
    return resource.getrusage(resource.RUSAGE_SELF).ru_maxrss


def open_fds() -> int:
    try:
        return len(os.listdir("/proc/self/fd"))
    except OSError:
        return -1


def gate(command: list[str]) -> dict:
    started = time.time()
    result = subprocess.run(command, cwd=ROOT, capture_output=True, text=True, timeout=300)
    return {
        "command": " ".join(command),
        "exit_code": result.returncode,
        "duration_s": round(time.time() - started, 2),
        "output": (result.stdout or result.stderr).strip()[-400:],
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--minutes", type=float, default=10.0, help="measured duration of this segment")
    parser.add_argument("--interval", type=float, default=20.0, help="seconds between live cycles")
    parser.add_argument("--report", default="soak-report.jsonl")
    parser.add_argument("--max-growth", type=float, default=0.5, help="allowed RSS growth factor")
    parser.add_argument("--gate-every", type=int, default=6, help="cycles between policy gates")
    args = parser.parse_args()

    report = Path(args.report)
    report.parent.mkdir(parents=True, exist_ok=True)
    evidence = report.open("a", encoding="utf-8")

    network = coding_network.CodingNetwork(state_dir=ROOT / ".soak-state")
    provider = coding_network.PROVIDERS_BY_SLUG["kilo"]
    deadline = time.time() + args.minutes * 60.0
    baseline_rss = 0  # measured after the interpreter/provider warm-up cycle
    latencies: list[float] = []
    outcomes: dict[str, int] = {}
    gate_failures: list[dict] = []
    models: list[str] = []
    cycles = 0

    def record(payload: dict) -> None:
        payload["at"] = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
        evidence.write(json.dumps(payload, sort_keys=True) + "\n")
        evidence.flush()
        print(json.dumps(payload, sort_keys=True), flush=True)

    record({"event": "soak_start", "minutes": args.minutes, "interval": args.interval,
            "baseline_rss_kb": baseline_rss, "pid": os.getpid()})

    try:
        while time.time() < deadline:
            cycles += 1
            cycle_started = time.time()
            try:
                if not models or cycles % 10 == 1:
                    models = [m for m in network.discover_models(provider)
                              if coding_network.is_free_model(provider, m)]
                if not models:
                    raise coding_network.CodingBlocked("kilo exposes no provably free model")
                # A unique nonce guarantees a real provider round-trip instead of a cache hit.
                nonce = f"{os.getpid()}-{cycles}-{time.time_ns()}"
                response = network.generate(
                    "You are a soak probe. Reply with exactly: PONG",
                    f"Reply with exactly: PONG. nonce={nonce}",
                    temperature=0.0,
                    max_output_tokens=16,
                )
                latency = round(time.time() - cycle_started, 3)
                if response.cached:
                    outcomes["cached"] = outcomes.get("cached", 0) + 1
                    record({"event": "cycle", "cycle": cycles, "status": "cached",
                            "detail": "cache hit is not a live provider proof"})
                else:
                    latencies.append(latency)
                    outcomes["live_ok"] = outcomes.get("live_ok", 0) + 1
                    if baseline_rss == 0:
                        baseline_rss = rss_kb()
                    record({"event": "cycle", "cycle": cycles, "status": "live_ok", "latency_s": latency,
                            "provider": response.provider,
                            "model": response.model_used,
                            "provider_latency_ms": round(response.latency_ms, 1),
                            "text_chars": len(response.text),
                            "rss_kb": rss_kb(), "fds": open_fds()})
            except (coding_network.CodingBlocked, coding_network.CodingDisabled) as exc:
                key = f"blocked:{str(exc)[:80]}"
                outcomes["blocked"] = outcomes.get("blocked", 0) + 1
                record({"event": "cycle", "cycle": cycles, "status": "blocked", "reason": str(exc)[:200],
                        "rss_kb": rss_kb(), "fds": open_fds()})
                runtime = gate([sys.executable, "ci/check-coding-route-isolation.py"]) if cycles % args.gate_every == 0 else None
                if runtime and runtime["exit_code"] != 0:
                    gate_failures.append(runtime)
                    record({"event": "gate", **runtime})
            except Exception as exc:  # noqa: BLE001 - soak must record, not hide, failures
                outcomes["error"] = outcomes.get("error", 0) + 1
                record({"event": "cycle", "cycle": cycles, "status": "error",
                        "error": type(exc).__name__, "detail": str(exc)[:200]})
                raise

            if cycles % args.gate_every == 0:
                result = gate([sys.executable, "ci/check-coding-route-isolation.py"])
                record({"event": "gate", **result})
                if result["exit_code"] != 0:
                    gate_failures.append(result)

            elapsed = time.time() - cycle_started
            time.sleep(max(0.0, args.interval - elapsed))
    finally:
        growth = (rss_kb() - baseline_rss) / baseline_rss if baseline_rss else 0.0
        if baseline_rss == 0:
            baseline_rss = rss_kb()
        summary = {
            "event": "soak_summary",
            "duration_s": round(args.minutes * 60 - max(0.0, deadline - time.time()), 1),
            "cycles": cycles,
            "outcomes": outcomes,
            "latency_p50_s": round(statistics.median(latencies), 3) if latencies else None,
            "latency_max_s": round(max(latencies), 3) if latencies else None,
            "rss_growth_factor": round(growth, 3),
            "gate_failures": len(gate_failures),
            "free_models": models[:5],
        }
        record(summary)
        evidence.close()

    violations = []
    if gate_failures:
        violations.append(f"{len(gate_failures)} policy gate failure(s)")
    if growth > args.max_growth:
        violations.append(f"RSS growth {growth:.2f} exceeds {args.max_growth}")
    if cycles == 0:
        violations.append("no cycle completed")
    if outcomes.get("live_ok", 0) == 0:
        violations.append("no live provider round-trip completed (cache hits or blocks only)")
    if violations:
        print("SOAK_FAILED: " + "; ".join(violations))
        sys.exit(1)
    print("SOAK_SEGMENT_OK: recorded live cycles in " + str(report))


if __name__ == "__main__":
    main()
