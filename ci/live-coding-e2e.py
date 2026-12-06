#!/usr/bin/env python3
"""End-to-end proof for an authorized free-provider coding task.

Discovery -> generation -> real execution -> one bounded repair -> re-execution.
Only free models on the single authorised coding path are used; a blocked
provider is reported as a blocker, never as success. Evidence is JSON on stdout
and the exit code is non-zero unless the generated tests actually pass.
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from tools.evo import coding_network  # noqa: E402

SYSTEM = (
    "You are an offline coding unit. Reply with one JSON object only, no Markdown. "
    'Shape: {"code": "<python source>", "test": "<python unittest source>"}. '
    "code must define safe_div(a, b) returning None when b == 0 and a / b otherwise. "
    "test must contain `import unittest` and `from solution import safe_div` and assert "
    "normal division, zero divisor returning None, and negative input."
)


def extract_json(text: str) -> dict:
    cleaned = re.sub(r"```(?:json)?", "", text).strip()
    start, end = cleaned.find("{"), cleaned.rfind("}")
    if start < 0 or end <= start:
        raise ValueError("no JSON object in model reply")
    payload = json.loads(cleaned[start:end + 1])
    if not isinstance(payload, dict):
        raise ValueError("reply is not an object")
    code, test = payload.get("code"), payload.get("test")
    if not isinstance(code, str) or not isinstance(test, str) or not code.strip() or not test.strip():
        raise ValueError("reply is missing code/test strings")
    return {"code": code, "test": test}


NETWORK = None


def network():
    global NETWORK
    if NETWORK is None:
        NETWORK = coding_network.CodingNetwork(state_dir=ROOT / ".soak-state")
        provider = coding_network.PROVIDERS_BY_SLUG["kilo"]
        if not NETWORK.free_models(provider):
            NETWORK.discover_models(provider)
    return NETWORK


def run(task_prompt: str):
    started = time.time()
    response = network().generate(SYSTEM, task_prompt, temperature=0.1, max_output_tokens=1200)
    return response, round(time.time() - started, 2)


def execute(workdir: Path, payload: dict) -> tuple[bool, str]:
    (workdir / "solution.py").write_text(payload["code"], encoding="utf-8")
    (workdir / "test_solution.py").write_text(payload["test"], encoding="utf-8")
    result = subprocess.run(
        [sys.executable, "-m", "unittest", "test_solution", "-v"],
        cwd=workdir, capture_output=True, text=True, timeout=90,
    )
    return result.returncode == 0, (result.stdout + result.stderr)[-3000:]


def main() -> None:
    workdir = Path(tempfile.mkdtemp(prefix="jarvis-live-coding-", dir=ROOT))
    evidence: dict = {"workdir": str(workdir)}
    try:
        prompt = (
            "Write safe_div for the attached requirement and a unittest file. "
            f"nonce={int(time.time() * 1000)}"
        )
        response, elapsed = run(prompt)
        evidence.update({
            "provider": response.provider,
            "model": response.model_used,
            "cached": response.cached,
            "generation_latency_s": elapsed,
            "reply_sha256": hashlib.sha256(response.text.encode()).hexdigest(),
        })
        payload = extract_json(response.text)
        passed, output = execute(workdir, payload)
        evidence.update({"initial_tests_passed": passed, "initial_output_tail": output[-1500:]})
        if not passed:
            feedback = (
                "The previous files failed. Fix only what the failure shows and reply with the same "
                "JSON shape.\nPrevious code:\n" + payload["code"][:2500] +
                "\nPrevious test:\n" + payload["test"][:2500] +
                "\nFailure output:\n" + output[-2500:]
            )
            repair, repair_elapsed = run(feedback)
            evidence.update({
                "repair_provider": repair.provider,
                "repair_model": repair.model_used,
                "repair_latency_s": repair_elapsed,
            })
            payload = extract_json(repair.text)
            passed, output = execute(workdir, payload)
            evidence["repaired_tests_passed"] = passed
            evidence["repaired_output_tail"] = output[-1500:]
        print(json.dumps(evidence, indent=2))
        if not passed:
            print("LIVE_CODING_E2E_FAILED: generated tests did not pass")
            sys.exit(1)
        print("LIVE_CODING_E2E_OK: generated, executed and verified on a free provider")
    except (coding_network.CodingBlocked, coding_network.CodingDisabled) as exc:
        evidence["blocked"] = str(exc)
        print(json.dumps(evidence, indent=2))
        print("LIVE_CODING_E2E_BLOCKED: " + str(exc))
        sys.exit(2)
    finally:
        for name in ("solution.py", "test_solution.py"):
            try:
                (workdir / name).unlink()
            except OSError:
                pass
        try:
            workdir.rmdir()
        except OSError:
            pass


if __name__ == "__main__":
    main()
