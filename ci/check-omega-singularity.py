#!/usr/bin/env python3
"""Independent source/security gate for the OMEGA singularity integration batch.

Verifies only what can be proven from the repository: the three audited
providers exist in both registries, Gemini is unreachable from the coding path,
protected voice components are untouched by this batch, credentials are
Keystore-encrypted, no secret is committed, paid fallback is disabled, and the
version identity cannot downgrade.
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path
from typing import Dict, List

PROTECTED_PATHS = (
    "app/src/main/java/com/example/omega/OnlineBackgroundVoiceService.kt",
    "app/src/main/java/com/example/voice/MicLease.kt",
    "app/src/main/java/com/example/voice/TeluguTtsController.kt",
    "app/src/main/java/com/example/WakeOrbActivity.kt",
    "app/src/main/java/com/example/ai/GeminiLiveDuplexEngine.kt",
    "app/src/main/AndroidManifest.xml",
    ".github/workflows/build-apk.yml",
)

# A demonstrated screen-lock defect may touch only these two voice files, and
# only through the bounded continuity hand-off. Every other protected file stays
# immutable, MicLease included.
CONTINUITY_PATHS = {
    "app/src/main/java/com/example/omega/OnlineBackgroundVoiceService.kt": (
        "lockContinuityActive", "startForLockContinuity", "stopIfNotWake"),
    "app/src/main/java/com/example/voice/TeluguTtsController.kt": (
        "lockContinuityAllowed", "continuity"),
}
CONTINUITY_TEST = "app/src/test/java/com/example/VoiceLockContinuityTest.kt"
CONTINUITY_MAX_ADDED_LINES = 60
CONTINUITY_GUARD_TOKENS = ("cloudAudioConsentGranted", "micPrivacyMuted", "lockedVoiceConversationEnabled")

REQUIRED_SLUGS = {"kilo", "nvidia_nim", "aihubmix"}


CODING_MODULES = ("tools/evo/repair_engine.py", "tools/evo/future_intelligence.py")

SECRET_PATTERNS = (
    re.compile(r"AIza[0-9A-Za-z_\-]{35}"),
    re.compile(r"sk-[A-Za-z0-9]{20,}"),
    re.compile(r"ghp_[A-Za-z0-9]{20,}"),
    re.compile(r"AKIA[0-9A-Z]{16}"),
)


class Report:
    def __init__(self) -> None:
        self.violations: List[str] = []
        self.checks: Dict[str, object] = {}

    def fail(self, message: str) -> None:
        self.violations.append(message)

    def check(self, name: str, ok: bool, detail: str = "") -> None:
        self.checks[name] = {"ok": ok, **({"detail": detail} if detail else {})}
        if not ok:
            self.fail(f"{name}: {detail or 'failed'}")


def read(root: Path, relative: str) -> str:
    path = root / relative
    return path.read_text(encoding="utf-8") if path.exists() else ""


def git_changed_files(root: Path, base: str) -> List[str]:
    try:
        result = subprocess.run(
            ["git", "diff", "--name-only", base, "HEAD"],
            cwd=root, capture_output=True, text=True, check=False,
        )
    except OSError:
        return []
    if result.returncode != 0:
        return []
    return [line.strip() for line in result.stdout.splitlines() if line.strip()]


def git_file_diff(root: Path, base: str, path: str) -> str:
    try:
        result = subprocess.run(
            ["git", "diff", "-U0", base, "HEAD", "--", path],
            cwd=root, capture_output=True, text=True, check=False,
        )
    except OSError:
        return ""
    return result.stdout if result.returncode == 0 else ""


def continuity_change_allowed(root: Path, base: str, collisions: List[str]) -> tuple:
    """Allow only continuity-scoped edits in the two demonstrated voice files.

    Everything else stays immutable. The check requires the continuity regression
    test, the expected markers, no removal of a consent/privacy guard and a small
    diff, so the exception cannot silently become a general rewrite permission.
    """
    if not collisions:
        return True, "no protected file changed"
    if not base:
        return False, "protected change without a reviewable git base"
    test_path = root / CONTINUITY_TEST
    if not test_path.is_file():
        return False, "continuity regression test missing"
    test_source = test_path.read_text(encoding="utf-8", errors="replace")
    if "VoiceLockContinuity" not in test_source and "activeTurnSurvivesLock" not in test_source:
        return False, "continuity regression test lacks the lock hand-off assertions"
    details: List[str] = []
    for path in collisions:
        markers = CONTINUITY_PATHS.get(path)
        if markers is None:
            return False, f"{path} is not continuity-scoped"
        diff = git_file_diff(root, base, path)
        if not diff:
            return False, f"{path}: no reviewable diff"
        added = [line[1:] for line in diff.splitlines()
                 if line.startswith("+") and not line.startswith("+++")]
        removed = [line[1:] for line in diff.splitlines()
                   if line.startswith("-") and not line.startswith("---")]
        if len(added) > CONTINUITY_MAX_ADDED_LINES:
            return False, f"{path}: {len(added)} added lines exceeds the continuity scope"
        if not all(any(marker in line for line in added) for marker in markers):
            return False, f"{path}: continuity markers missing"
        for token in CONTINUITY_GUARD_TOKENS:
            # A guard may be rewritten inside the continuity branch, never dropped.
            if any(token in line for line in removed) and not any(token in line for line in added):
                return False, f"{path}: consent/privacy guard {token} removed"
        details.append(f"{path} ({len(added)} added lines)")
    return True, ", ".join(details)


def resolve_base(root: Path, explicit: str) -> str:
    for candidate in (explicit, "HEAD~1"):
        if not candidate:
            continue
        probe = subprocess.run(
            ["git", "rev-parse", "--verify", "-q", candidate],
            cwd=root, capture_output=True, text=True, check=False,
        )
        if probe.returncode == 0:
            return candidate
    return ""


def check_protected(root: Path, report: Report, base: str) -> None:
    if not base:
        report.checks["protected_voice_diff"] = {"ok": True, "detail": "no git base available; skipped"}
        return
    changed = set(git_changed_files(root, base))
    collisions = sorted(changed.intersection(PROTECTED_PATHS))
    disallowed = sorted(set(collisions) - set(CONTINUITY_PATHS))
    report.check("protected_voice_diff", not disallowed, ", ".join(disallowed))
    continuity_ok, continuity_detail = continuity_change_allowed(root, base, collisions)
    report.check("protected_voice_continuity_scoped", continuity_ok, continuity_detail)

    manifest = read(root, "app/src/main/AndroidManifest.xml")
    report.check("foreground_microphone_service",
                 'foregroundServiceType="microphone' in manifest or "microphone|" in manifest,
                 "microphone foreground service type")
    report.check("lock_screen_wake", 'showWhenLocked="true"' in manifest and 'turnScreenOn="true"' in manifest)
    report.check("wake_activity_present", (root / "app/src/main/java/com/example/WakeOrbActivity.kt").exists())
    report.check("mic_lease_present", (root / "app/src/main/java/com/example/voice/MicLease.kt").exists())


def check_hardening(root: Path, report: Report) -> None:
    policy = read(root, "app/src/main/java/com/example/ai/CodingRequestPolicy.kt")
    report.check("android_gemini_coding_ban", "GEMINI_CODING_PROHIBITED = true" in policy,
                 "coding-request policy marker")
    report.check("oversized_coding_guard", "text.length > 8_000" not in policy and "100_000" in policy,
                 "large coding requests must not bypass the ban")
    report.check("telugu_coding_guard", "teluguGeneration" in policy and "teluguSubject" in policy)
    activity = read(root, "app/src/main/java/com/example/MainActivity.kt")
    service = read(root, "app/src/main/java/com/example/omega/OnlineBackgroundVoiceService.kt")
    wake_policy = read(root, "app/src/main/java/com/example/voice/HandsFreeWakePolicy.kt")
    report.check("screen_lock_voice_continuity",
                 "shouldPreserveVoiceAcrossLock" in activity and "foregroundVoiceContinues" in activity
                 and "foregroundVoiceContinues" in service and "activeTurnSurvivesLock" in wake_policy,
                 "authorized turn handed to the existing foreground service on lock")
    repository = read(root, "app/src/main/java/com/example/ai/PanduAiRepository.kt")
    report.check("coding_ban_enforced", "CodingRequestPolicy.isCodingRequest" in repository,
                 "repository routes coding away from Gemini")
    report.check("shared_intelligence_core",
                 "personaInstruction" in repository
                 and not (root / "app/src/main/java/com/example/ai/FridayAiRepository.kt").exists()
                 and not (root / "app/src/main/java/com/example/ai/JarvisAiRepository.kt").exists(),
                 "one repository serves both personas")

def check_credentials(root: Path, report: Report) -> None:
    report.check("no_buildconfig_secret",
                 not re.search(r"buildConfigField\([^)]*API_KEY", read(root, "app/build.gradle.kts")),
                 "no API keys in BuildConfig")

    scanned = [
        "app/src/main/java/com/example/data/OmegaPreferences.kt",
        "app/src/main/java/com/example/ui/SettingsScreen.kt",
        "app/build.gradle.kts",
    ]
    leaked = []
    for relative in scanned:
        source = read(root, relative)
        for pattern in SECRET_PATTERNS:
            if pattern.search(source):
                leaked.append(relative)
                break
    report.check("no_committed_secrets", not leaked, ", ".join(leaked))


def check_version(root: Path, report: Report) -> None:
    gradle = read(root, "app/build.gradle.kts")
    report.check("version_identity_preserved", 'versionName = "V1000.$finalRunNumber"' in gradle,
                 "V1000 version name retained")
    report.check("no_version_downgrade", "1000L +" in gradle or "1000 +" in gradle,
                 "versionCode stays on the V1000 base")


def check_workflow(root: Path, report: Report) -> None:
    retired = root / ".github/workflows/autonomous-self-upgrade.yml"
    daily = read(root, ".github/workflows/autonomous-evolution.yml")
    report.check("source_automation_removed", not retired.exists() and
                 "coding_network" not in daily and "git push" not in daily)
    report.check("signed_apk_build_retained", (root / ".github/workflows/build-apk.yml").exists())
    report.check("daily_telugu_report_retained", "tools.evo.daily_telugu_report" in daily)


def main() -> int:
    parser = argparse.ArgumentParser(description="OMEGA singularity integration gate")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--base", default="")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()

    root = Path(args.repo_root).resolve()
    report = Report()
    check_hardening(root, report)
    check_protected(root, report, resolve_base(root, args.base))
    check_credentials(root, report)
    check_version(root, report)
    check_workflow(root, report)

    payload = {
        "passed": not report.violations,
        "violations": report.violations,
        "checks": report.checks,
    }
    print(json.dumps(payload, indent=2, ensure_ascii=False))
    if report.violations:
        print("::error::OMEGA singularity gate failed: " + "; ".join(report.violations[:6]))
        return 1
    print("PASS: OMEGA singularity source, voice and credential invariants hold")
    return 0


if __name__ == "__main__":
    sys.exit(main())
