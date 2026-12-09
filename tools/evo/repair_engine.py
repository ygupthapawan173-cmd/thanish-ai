"""PATCH 3: Autonomous Bug Detection, Root-Cause Analysis, and Bounded Self-Repair."""

from __future__ import annotations

import os
import hashlib
import re
import shutil
import subprocess
import runpy
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional, Tuple

from tools.evo.coding_network import CodingNetwork, CodingBlocked, CodingDisabled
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
# Explicit non-privileged core allowlist. Voice, credentials, access control, routing authorization and CI remain outside mutation scope.
REPAIR_PATHS = frozenset({
    "app/src/main/java/com/example/ai/FinancialPulseEngine.kt",
    "app/src/main/java/com/example/ai/OfflineUnitConverter.kt",
    "app/src/main/java/com/example/ai/MasterIntelligenceCore.kt",
    "app/src/main/java/com/example/ai/ModelCatalogPolicy.kt",
    "app/src/main/java/com/example/data/RenderQuality.kt",
    "app/src/main/java/com/example/ui/SettingsSearchPolicy.kt",
    "app/src/main/java/com/example/control/VisionEncodingPolicy.kt",
})
# Expanded reviewed scope; core Live transport remains owner-reviewed only.
REVIEWED_FEATURE_PATHS = frozenset({
    "app/src/main/java/com/example/ai/FinancialPulseEngine.kt",
    "app/src/main/java/com/example/ai/OfflineUnitConverter.kt",
    "app/src/main/java/com/example/ai/MasterIntelligenceCore.kt",
    "app/src/main/java/com/example/ai/ModelCatalogPolicy.kt",
    "app/src/main/java/com/example/data/RenderQuality.kt",
    "app/src/main/java/com/example/ui/SettingsSearchPolicy.kt",
    "app/src/main/java/com/example/control/VisionEncodingPolicy.kt",
    "app/src/main/java/com/example/ai/MasterAiBrain.kt",
    "app/src/main/java/com/example/ai/CreatorIdentity.kt",
    "app/src/main/java/com/example/ai/JarvisCapabilityManifest.kt",
    "app/src/main/java/com/example/control/VisionHelper.kt",
    "app/src/main/java/com/example/control/HapticFeedbackHelper.kt",
    "app/src/main/java/com/example/ui/components/GyroscopeParallax.kt",
    "app/src/main/java/com/example/ui/components/ParticleRibbonWaveform.kt",
    "app/src/main/java/com/example/ui/components/RenderQualityProvider.kt",
    "app/src/main/java/com/example/ui/components/SapphireMicOrb.kt",
    "app/src/main/java/com/example/ui/theme/JarvisColors.kt",
    "app/src/main/java/com/example/ui/theme/OmegaTheme.kt",
    "app/src/main/java/com/example/omega/DailySchedulePolicy.kt",
    "app/src/main/java/com/example/evo/DailyTeluguReport.kt",
    "app/src/main/java/com/example/control/PhoneControlManager.kt",
    "app/src/main/java/com/example/control/PanduAccessibilityService.kt",
    "app/src/main/java/com/example/ai/DirectDeviceCommand.kt",
    "app/src/main/java/com/example/ai/LocalCommandRouter.kt",
    "app/src/main/java/com/example/ai/PanduAiRepository.kt",
    "app/src/main/java/com/example/ai/GeminiLiveDuplexEngine.kt",
    "app/src/main/java/com/example/ai/OmniWebSwarmEngine.kt",
    "app/src/main/java/com/example/ai/OmegaSupremeOrchestrator.kt",
    "app/src/main/java/com/example/ai/ModelCooldownLedger.kt",
    "app/src/main/java/com/example/ai/VoiceExpenseLedger.kt",
    "app/src/main/java/com/example/ui/components/MicPremiumPanels.kt",
    "app/src/main/java/com/example/ui/InfinityScreens.kt",
    "app/src/main/java/com/example/ui/OfflineHdVoiceSettings.kt",
    "app/src/main/java/com/example/ui/OmegaDashboardApp.kt",
    "app/src/main/java/com/example/ui/components/OmegaLiveCameraPreview.kt",
    "app/src/main/java/com/example/evo/TeluguReportScheduling.kt",
    "app/src/main/java/com/example/ai/BoundedResponse.kt",
    "app/src/main/java/com/example/evo/TeluguReportGate.kt",
    "app/src/main/java/com/example/ai/GeminiCompatibility.kt",
    "app/src/main/java/com/example/ai/CancellableHttp.kt",
    "app/src/main/java/com/example/ai/SmartModelPolicy.kt",
    "app/src/main/java/com/example/ai/ConnectionRecoveryManager.kt",
    "app/src/main/java/com/example/evo/TeluguReportStore.kt",
})

# New UI/camera/report integrations require owner-reviewed publication, not unattended compiler repair.
REPAIR_PATHS = REPAIR_PATHS | (REVIEWED_FEATURE_PATHS - {
    "app/src/main/java/com/example/ai/GeminiLiveDuplexEngine.kt",
    "app/src/main/java/com/example/ui/InfinityScreens.kt",
    "app/src/main/java/com/example/ui/OfflineHdVoiceSettings.kt",
    "app/src/main/java/com/example/ui/OmegaDashboardApp.kt",
    "app/src/main/java/com/example/ui/components/OmegaLiveCameraPreview.kt",
    "app/src/main/java/com/example/evo/TeluguReportScheduling.kt",
    "app/src/main/java/com/example/ai/BoundedResponse.kt",
    "app/src/main/java/com/example/evo/TeluguReportGate.kt",
    "app/src/main/java/com/example/ai/GeminiCompatibility.kt",
    "app/src/main/java/com/example/ai/CancellableHttp.kt",
    "app/src/main/java/com/example/ai/SmartModelPolicy.kt",
    "app/src/main/java/com/example/ai/ConnectionRecoveryManager.kt",
    "app/src/main/java/com/example/evo/TeluguReportStore.kt",
})
SOURCE_CONTEXT_BYTES = 250_000

SECRET_LIKE = re.compile(r"AIza[0-9A-Za-z_-]{30,}|gh[pousr]_[0-9A-Za-z]{20,}|github_pat_[0-9A-Za-z_]{20,}|-----BEGIN (?:[A-Z]+ )*PRIVATE KEY-----|(?i:bearer\s+[A-Za-z0-9._~+/=-]{12,})")
UNSAFE_ADDITION = re.compile(r"(?i)\b(?:java\.io|java\.net|java\.nio|kotlin\.io|okhttp3|android\.content|Runtime\.getRuntime|ProcessBuilder|Class\.forName|javaClass|System\.getenv|System\.getProperty|reflect|loadLibrary|exec\s*\(|File\s*\(|URL\s*\(|Socket\s*\()")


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
        clean_log, _ = sanitize_untrusted_text(SECRET_LIKE.sub("[REDACTED]", raw_log[-20000:]), max_chars=20000)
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
        if len(diff_text.encode()) > 500_000 or not diff_text.strip() or "--- " not in diff_text or "+++ " not in diff_text:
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
        # Reject additions, deletions, moves, mode changes, binary patches and
        # arbitrary file paths BEFORE touching the working tree.
        if re.search(r"(?m)^(?:new file mode|deleted file mode|old mode|new mode|rename |copy |GIT binary patch|Binary files)", diff_text):
            return False, "Diff rejected: structural modification"
        if SECRET_LIKE.search(diff_text) or any(UNSAFE_ADDITION.search(line[1:]) for line in diff_text.splitlines() if line.startswith("+") and not line.startswith("+++")):
            return False, "Diff rejected: sensitive or unsafe addition"
        try:
            args = dict(input=diff_text, cwd=self.repo_root, capture_output=True, text=True, timeout=15)
            stat = subprocess.run(["git", "apply", "--numstat", "-z", "-"], **args)
            if stat.returncode != 0:
                return False, "Diff rejected: invalid patch metadata"
            rows = [row.split("\t", 2) for row in stat.stdout.split("\0") if row]
            if not rows or any(len(row) != 3 or not row[0].isdigit() or not row[1].isdigit() or row[2] not in REPAIR_PATHS for row in rows):
                return False, "Diff rejected: outside approved existing utilities"
            paths = [row[2] for row in rows]
            if len(paths) != len(set(paths)):
                return False, "Diff rejected: repeated target"
            snapshots = {}
            for rel in paths:
                target = self.repo_root / rel
                tracked = subprocess.run(["git", "ls-files", "--stage", "--", rel], cwd=self.repo_root,
                                         capture_output=True, text=True, timeout=15)
                if (tracked.returncode != 0 or not tracked.stdout.startswith("100644 ") or
                        not target.is_file() or target.is_symlink() or target.resolve() != self.repo_root.resolve() / rel):
                    return False, "Diff rejected: target is not a tracked regular file"
                snapshots[rel] = target.read_bytes()
            if subprocess.run(["git", "apply", "--check", "--whitespace=error", "-"], **args).returncode:
                return False, "Diff rejected: patch check failed"
            apply_proc = subprocess.run(["git", "apply", "--whitespace=error", "-"], **args)
            if apply_proc.returncode:
                return False, "git apply failed"
            try:
                policy = runpy.run_path(str(self.repo_root / "ci/qa-recovery-policy.py"))
                old = {rel: data.decode("utf-8") for rel, data in snapshots.items()}
                new = {rel: (self.repo_root / rel).read_text(encoding="utf-8") for rel in paths}
                policy["candidate_sources"]({"files": new}, old, allowed_paths=REPAIR_PATHS)
            except (OSError, ValueError, UnicodeError, KeyError):
                for rel, data in snapshots.items():
                    (self.repo_root / rel).write_bytes(data)
                return False, "Diff rejected: utility source contract"
            return True, "applied"
        except (OSError, subprocess.SubprocessError, ValueError):
            return False, "Diff rejected: validation unavailable"

    def attempt_repair_cycle(self, failure_log: str, commit_sha: Optional[str] = None) -> Dict[str, object]:
        # DETECT -> REPRODUCE -> RCA -> GENERATE FIX -> REVIEW DIFF -> BUILD -> TEST -> VALIDATE
        diag = self.diagnose(failure_log)
        if diag.target_file not in REPAIR_PATHS or diag.category not in {"KOTLIN_UNRESOLVED_REF", "KOTLIN_TYPE_MISMATCH", "KOTLIN_NULL_SAFETY"}:
            return {"repaired": False, "stage": "BLOCKED", "reason": "Requires read-only diagnosis or owner review; not an eligible core compiler repair", "diagnosis": diag.category}
        signature = f"{diag.category}:{diag.matched_token}"
        prior_fixes = self.intelligence.lookup_verified_fixes(signature)

        target_context = ""
        if diag.target_file:
            target_path = self.repo_root / diag.target_file
            if target_path.is_file() and not target_path.is_symlink() and target_path.resolve() == self.repo_root.resolve() / diag.target_file:
                source = target_path.read_text(encoding="utf-8", errors="ignore")
                if SECRET_LIKE.search(source):
                    return {"repaired": False, "stage": "BLOCKED", "reason": "Sensitive source requires local review", "diagnosis": diag.category}
                lines = source.splitlines()
                start = max(0, (diag.target_line or 1) - 45)
                end = min(len(lines), (diag.target_line or 1) + 45)
                numbered = [f"{idx + 1}: {lines[idx]}" for idx in range(start, end)]
                safe_context, findings = sanitize_untrusted_text("\n".join(numbered), max_chars=SOURCE_CONTEXT_BYTES)
                if findings:
                    return {"repaired": False, "stage": "BLOCKED", "reason": "Untrusted source instructions require review", "diagnosis": diag.category}
                target_context = f"File: {diag.target_file}\n" + safe_context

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

        if not target_context:
            return {"repaired": False, "stage": "BLOCKED", "reason": "Target source unavailable", "diagnosis": diag.category}
        try:
            response = self.adapter.generate(system_instruction=sys_prompt, user_prompt=user_prompt)
        except (CodingBlocked, CodingDisabled):
            return {"repaired": False, "stage": "BLOCKED", "reason": "No eligible free coding provider", "diagnosis": diag.category}
        # Snapshot allowed source files; preserve unrelated worktree changes.
        originals = {rel: (self.repo_root / rel).read_bytes() for rel in REPAIR_PATHS
                     if (self.repo_root / rel).is_file() and not (self.repo_root / rel).is_symlink()}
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
            for rel, data in originals.items():
                target = self.repo_root / rel
                if target.is_file() and not target.is_symlink() and target.read_bytes() != data:
                    target.write_bytes(data)
            self.intelligence.record_outcome(signature, "Candidate build/test still red", verified_green=False, commit_sha=commit_sha)
            return {
                "repaired": False,
                "stage": "BUILD_AND_TEST",
                "reason": "Candidate build/test failed; approved source files restored",
                "diagnosis": diag.category,
            }

        summary = f"Repaired {signature} via {response.model_used}"
        # The exact candidate CI gate, not this local result, promotes repair evidence.
        evidence = {"signature": signature, "summary": summary, "path": diag.target_file,
                    "sha256": hashlib.sha256((self.repo_root / diag.target_file).read_bytes()).hexdigest()}
        return {
            "repaired": True,
            "stage": "VALIDATED",
            "summary": summary,
            "evidence": evidence,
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
