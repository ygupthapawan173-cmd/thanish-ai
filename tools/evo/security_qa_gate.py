"""PATCH 5: Independent Security, Supply-Chain, and Protected Voice/Mic Invariant Gate."""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path
from typing import Dict, List, Optional

SECRET_PATTERNS = [
    re.compile(r"AIza[0-9A-Za-z\-_]{35}"),
    re.compile(r"ghp_[0-9A-Za-z]{36}"),
    re.compile(r"github_pat_[0-9A-Za-z_]{22,}"),
    re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----"),
    re.compile(r"(?i)(?:api_key|secret_key|keystore_password|storePassword|keyPassword)\s*=\s*[\"'][^\"']{6,}[\"']"),
]

PROTECTED_V1000_COMPONENTS = [
    "OnlineBackgroundVoiceService",
    "MicLease",
    "WakeOrbActivity",
    "GeminiLiveDuplexEngine",
]

FORBIDDEN_RETIRED_IMPORTS = [
    re.compile(r"com\.k2fsa\.sherpa", re.IGNORECASE),
    re.compile(r"\b(syspin|kokoro|kitten)\b", re.IGNORECASE),
]

IMMUTABLE_SELF_FILES = {
    "tools/evo/security_qa_gate.py",
    "ci/check-v1000-master-source.py",
    "ci/check-v113-master-source.py",
}


def _normalize(rel: str) -> str:
    norm = rel.strip()
    while norm.startswith("./"):
        norm = norm[2:]
    return norm


def validate_candidate(
    repo_root: Path,
    changed_files: List[str],
    allow_gate_updates: bool = False,
    added_files: Optional[List[str]] = None,
) -> Dict[str, object]:
    violations: List[str] = []
    added = {_normalize(p) for p in (added_files or [])}

    if not allow_gate_updates:
        for rel in changed_files:
            norm = _normalize(rel)
            # A first-time creation of the guard is bootstrap, not tampering.
            if norm in IMMUTABLE_SELF_FILES and norm not in added:
                violations.append(f"Unauthorized modification of protected security/guard file: {norm}")

    for rel in changed_files:
        norm = _normalize(rel)
        if not norm:
            continue
        target = repo_root / norm
        if not target.exists() or not target.is_file():
            continue
        content = target.read_text(encoding="utf-8", errors="ignore")

        for pat in SECRET_PATTERNS:
            if pat.search(content):
                violations.append(f"Secret material detected in {norm} matching {pat.pattern}")

        if norm.endswith(".kt") or norm.endswith(".kts"):
            for rpat in FORBIDDEN_RETIRED_IMPORTS:
                if rpat.search(content):
                    violations.append(f"Retired voice provider reference in {norm}: {rpat.pattern}")

        if norm == "app/src/main/AndroidManifest.xml":
            if "android.permission.RECORD_AUDIO" not in content:
                violations.append("AndroidManifest.xml removed required RECORD_AUDIO permission")
            if "OnlineBackgroundVoiceService" not in content:
                violations.append("AndroidManifest.xml missing OnlineBackgroundVoiceService registration")

    main_dir = repo_root / "app" / "src" / "main"
    if main_dir.exists():
        combined_kt = "\n".join(
            kt.read_text(encoding="utf-8", errors="ignore")
            for kt in main_dir.rglob("*.kt")
        )
        for comp in PROTECTED_V1000_COMPONENTS:
            if comp not in combined_kt:
                violations.append(f"Protected V1000 voice/mic/wake component missing: {comp}")

    manifest_path = main_dir / "AndroidManifest.xml"
    if manifest_path.exists():
        m_txt = manifest_path.read_text(encoding="utf-8", errors="ignore")
        if 'android:debuggable="true"' in m_txt:
            violations.append("Hardcoded android:debuggable=\"true\" in AndroidManifest.xml")

    return {
        "passed": len(violations) == 0,
        "violation_count": len(violations),
        "violations": violations,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description="JARVIS V1000 Independent Security & QA Gate")
    parser.add_argument("--repo-root", required=True)
    parser.add_argument("--changed-files", default="")
    parser.add_argument("--added-files", default="")
    parser.add_argument("--allow-gate-updates", action="store_true")
    args = parser.parse_args()

    changed = [line.strip() for line in args.changed_files.splitlines() if line.strip()]
    added = [line.strip() for line in args.added_files.splitlines() if line.strip()]
    result = validate_candidate(
        repo_root=Path(args.repo_root),
        changed_files=changed,
        allow_gate_updates=args.allow_gate_updates,
        added_files=added,
    )
    print(json.dumps(result, indent=2))
    if not result["passed"]:
        sys.exit(1)


if __name__ == "__main__":
    main()
