"""PATCH 3: Autonomous Bug Detection, Root-Cause Analysis, and Bounded Self-Repair."""

from __future__ import annotations

import os
import re
import shutil
import subprocess
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional, Tuple

from tools.evo.coding_network import CodingNetwork
from tools.evo.intelligence_engine import RepoIntelligenceEngine, sanitize_untrusted_text

ERROR_TAXONOMY: List[Tuple[str, re.Pattern[str]]] = [
    ("KOTLIN_UNRESOLVED_REF", re.compile(r"Unresolved reference[:\s]+([A-Za-z0-9_]+)")),
    ("KOTLIN_TYPE_MISMATCH", re.compile(r"(Type mismatch|Argument type mismatch|None of the following functions can be called)")),
    ("KOTLIN_NULL_SAFETY", re.compile(r"(Only safe \(\?\.\) or non-null asserted \(\!\!\) calls are allowed|Smart cast to .* is impossible)")),
    ("COROUTINE_LIFECYCLE", re.compile(r"(CancellationException|JobCancellationException|lifecycleScope|viewModelScope|CoroutineScope)")),
    ("CONCURRENCY_LEAK", re.compile(r"(ConcurrentModificationException|Deadlock|StrictMode|Leaked|close\(\) was never invoked)")),
    ("MIC_VOICE_GEMINI_LIVE", re.compile(r"(AudioRecord|MicLease|OnlineBackgroundVoiceService|GeminiLiveDuplexEngine|WebSocket|429|RESOURCE_EXHAUSTED)")),
    ("GRADLE_DEPENDENCY", re.compile(r"(Could not resolve|Duplicate class|Execution failed for task ':app:)")),
    ("CRASH_ANR", re.compile(r"(FATAL EXCEPTION|ANR in |Application Not Responding)")),
]

FORBIDDEN_DIFF_PATTERNS = [
    re.compile(r"@Ignore\b"),
    re.compile(r"check-v1000-master-source\.py"),
    re.compile(r"check-v113-master-source\.py"),
    re.compile(r"security_qa_gate\.py"),
    re.compile(r"assertTrue\s*\(\s*true\s*\)", re.IGNORECASE),
    re.compile(r"assertFalse\s*\(\s*false\s*\)", re.IGNORECASE),
]

FILE_LINE_REGEX = re.compile(r"(app/src/[^\s:]+\.kt):(\d+)")


@dataclass
class FailureDiagnosis:
    category: str
    matched_token: str
    target_file: Optional[str]
    target_line: Optional[int]
    reproduction_cmd: str
    sanitized_excerpt: str


class AutonomousRepairEngine:
    def __init__(
        self,
        repo_root: Path,
        intelligence: RepoIntelligenceEngine,
        adapter: Optional[object] = None,
    ) -> None:
        self.repo_root = repo_root
        self.intelligence = intelligence
        # Coding always routes through the free provider network; Gemini is conversation-only.
        self.adapter = adapter or CodingNetwork()

    def diagnose(self, raw_log: str) -> FailureDiagnosis:
        clean_log, _ = sanitize_untrusted_text(raw_log, max_chars=20000)
        category = "UNKNOWN_BUILD_OR_RUNTIME_FAILURE"
        token = "unclassified"
        for cat, pat in ERROR_TAXONOMY:
            m = pat.search(clean_log)
            if m:
                category = cat
                token = m.group(1)
                break

        target_file: Optional[str] = None
        target_line: Optional[int] = None
        fm = FILE_LINE_REGEX.search(clean_log)
        if fm:
            target_file = fm.group(1)
            target_line = int(fm.group(2))

        gradle = self.gradle_command()
        repro_cmd = (
            f"{' '.join(gradle)} testDebugUnitTest --stacktrace"
            if category.startswith("KOTLIN_") or category in {"COROUTINE_LIFECYCLE", "CONCURRENCY_LEAK"}
            else f"{' '.join(gradle)} assembleDebug testDebugUnitTest --stacktrace"
        )
        excerpt = "\n".join(clean_log.splitlines()[-80:])
        return FailureDiagnosis(
            category=category,
            matched_token=token,
            target_file=target_file,
            target_line=target_line,
            reproduction_cmd=repro_cmd,
            sanitized_excerpt=excerpt,
        )

    def gradle_command(self) -> List[str]:
        """Use the repository wrapper when present, otherwise the installed Gradle."""
        wrapper = self.repo_root / "gradlew"
        if wrapper.is_file() and os.access(wrapper, os.X_OK):
            return ["./gradlew"]
        on_path = shutil.which("gradle")
        return [on_path] if on_path else ["gradle"]

    @staticmethod
    def validate_unified_diff(diff_text: str) -> Optional[str]:
        if not diff_text.strip() or "--- " not in diff_text or "+++ " not in diff_text:
            return "Model output did not contain a valid unified diff."
        for pat in FORBIDDEN_DIFF_PATTERNS:
            if pat.search(diff_text):
                return f"Diff rejected by safety policy ({pat.pattern}); disabling tests or guards is prohibited."
        return None

    def run_command(self, cmd: List[str], timeout_sec: int = 600) -> Tuple[int, str]:
        try:
            proc = subprocess.run(
                cmd,
                cwd=self.repo_root,
                capture_output=True,
                text=True,
                timeout=timeout_sec,
            )
        except FileNotFoundError as exc:
            return 127, f"Required build tool not found: {cmd[0]} ({exc})"
        except subprocess.TimeoutExpired as exc:
            return 124, f"Command timed out after {timeout_sec}s: {' '.join(cmd)} ({exc})"
        combined = (proc.stdout or "") + "\n" + (proc.stderr or "")
        return proc.returncode, combined

    def apply_unified_diff(self, diff_text: str) -> Tuple[bool, str]:
        policy_err = self.validate_unified_diff(diff_text)
        if policy_err:
            return False, policy_err
        apply_proc = subprocess.run(
            ["git", "apply", "--whitespace=nowarn", "-"],
            input=diff_text,
            cwd=self.repo_root,
            capture_output=True,
            text=True,
        )
        if apply_proc.returncode != 0:
            return False, f"git apply failed: {apply_proc.stderr.strip()}"
        return True, "applied"

    def attempt_repair_cycle(self, failure_log: str, commit_sha: Optional[str] = None) -> Dict[str, object]:
        # DETECT -> REPRODUCE -> RCA -> GENERATE FIX -> REVIEW DIFF -> BUILD -> TEST -> VALIDATE
        diag = self.diagnose(failure_log)
        signature = f"{diag.category}:{diag.matched_token}"
        prior_fixes = self.intelligence.lookup_verified_fixes(signature)

        target_context = ""
        if diag.target_file:
            target_path = self.repo_root / diag.target_file
            if target_path.exists():
                lines = target_path.read_text(encoding="utf-8", errors="ignore").splitlines()
                start = max(0, (diag.target_line or 1) - 45)
                end = min(len(lines), (diag.target_line or 1) + 45)
                numbered = [f"{idx + 1}: {lines[idx]}" for idx in range(start, end)]
                target_context = f"File: {diag.target_file}\n" + "\n".join(numbered)

        sys_prompt = (
            "You are a Principal Android & Kotlin Engineer repairing JARVIS V1000. "
            "Produce ONLY a minimal, repository-compatible unified git diff (`diff --git ...`). "
            "Rules: Use only existing V1000 classes/APIs. Never restore retired voice providers. "
            "Never disable tests, add @Ignore, weaken assertions, or modify CI guard scripts."
        )
        user_prompt = (
            f"Failure Category: {diag.category}\n"
            f"Matched Token: {diag.matched_token}\n"
            f"Prior Verified Fixes for Signature: {prior_fixes}\n\n"
            f"Target Source Context:\n{target_context}\n\n"
            f"Sanitized Build/Test Failure Log:\n{diag.sanitized_excerpt}"
        )

        response = self.adapter.generate(system_instruction=sys_prompt, user_prompt=user_prompt)
        diff_text = self._extract_diff(response.text)
        applied, reason = self.apply_unified_diff(diff_text)
        if not applied:
            stage = "REVIEW_DIFF" if reason.startswith("Diff rejected") else "APPLY_DIFF"
            self.intelligence.record_outcome(signature, reason, verified_green=False, commit_sha=commit_sha)
            return {"repaired": False, "stage": stage, "reason": reason, "diagnosis": diag.category}

        rc, build_out = self.run_command(
            [*self.gradle_command(), "assembleDebug", "testDebugUnitTest", "--no-daemon", "--stacktrace"]
        )
        if rc != 0:
            subprocess.run(["git", "checkout", "--", "."], cwd=self.repo_root, check=False)
            subprocess.run(["git", "clean", "-fd", "app/src"], cwd=self.repo_root, check=False)
            self.intelligence.record_outcome(signature, "Candidate build/test still red", verified_green=False, commit_sha=commit_sha)
            return {
                "repaired": False,
                "stage": "BUILD_AND_TEST",
                "reason": build_out[-2000:],
                "diagnosis": diag.category,
            }

        summary = f"Repaired {signature} via {response.model_used}"
        self.intelligence.record_outcome(signature, summary, verified_green=True, commit_sha=commit_sha)
        return {
            "repaired": True,
            "stage": "VALIDATED",
            "summary": summary,
            "model_used": response.model_used,
            "diagnosis": diag.category,
        }

    @staticmethod
    def _extract_diff(text: str) -> str:
        cleaned = text.strip()
        cleaned = re.sub(r"^```(?:diff|patch)?\s*", "", cleaned)
        cleaned = re.sub(r"\s*```$", "", cleaned)
        idx = cleaned.find("diff --git ")
        return cleaned[idx:] if idx >= 0 else cleaned
