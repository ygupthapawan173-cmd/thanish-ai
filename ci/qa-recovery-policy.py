"""Classify failed current-run QA jobs without changing tests, signing, security or evidence.
Only explicitly transient infrastructure failures may cause an unchanged-source retry.
No model output, raw logs, or secret values are written to the recovery report.
"""
import difflib
import hashlib
import json
import os
import pathlib
import re
import subprocess

TECH = {"build", "build-and-verify", "code-security"}
REPAIR_FILE = "app/src/main/java/com/example/ai/FinancialPulseEngine.kt"
REPAIR_FILES = frozenset({REPAIR_FILE, "app/src/main/java/com/example/ai/OfflineUnitConverter.kt"})

# Independent trusted verification of the reviewed feature scope.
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

# Owner-authorized unattended execution remains limited to existing non-privileged
# modules. The broader reviewed scope is NOT an unattended publication allowlist.
AUTOMATIC_FEATURE_PATHS = frozenset(path for path in REVIEWED_FEATURE_PATHS if pathlib.Path(path).name in {
    "FinancialPulseEngine.kt", "OfflineUnitConverter.kt", "MasterIntelligenceCore.kt",
    "RenderQuality.kt", "SettingsSearchPolicy.kt", "GyroscopeParallax.kt",
    "ParticleRibbonWaveform.kt", "RenderQualityProvider.kt", "SapphireMicOrb.kt",
    "JarvisColors.kt", "OmegaTheme.kt", "HapticFeedbackHelper.kt", "DailyTeluguReport.kt",
    "CreatorIdentity.kt", "OmniWebSwarmEngine.kt", "OmegaSupremeOrchestrator.kt",
})
AUTOMATIC_UNSAFE_ADDITION = re.compile(
    r"(?i)(?:\b(?:java\.io|java\.net|java\.nio|kotlin\.io|okhttp3|android\.content|"
    r"android\.permission|com\.example\.(?:security|autonomous)|Runtime\.getRuntime|ProcessBuilder|"
    r"Class\.forName|javaClass|System\.getenv|System\.getProperty|reflect|loadLibrary|"
    r"exec\s*\(|File\s*\(|URL\s*\(|Socket\s*\(|getSystemService\s*\(|@Ignore)\b)"
)

NEW_FEATURE_PATH = r"app/src/main/java/com/example/ai/OwnerFeature[A-Z][A-Za-z0-9]{0,63}\.kt"

def new_feature_target(task):
    match = re.fullmatch(r"Create feature source: (" + NEW_FEATURE_PATH + r") \| (.{3,15000})", task, re.DOTALL)
    return match[1] if match else None

def authorized_new_feature():
    """Reconstruct exact authorization from the original owner dispatch, not a model receipt."""
    if os.environ.get("JARVIS_AUTOMATIC_SCOPE") != "1":
        return None
    event_path = os.environ.get("GITHUB_EVENT_PATH")
    if not event_path:
        return None
    event = json.loads(pathlib.Path(event_path).read_text(encoding="utf-8"))
    owner = event.get("repository", {}).get("owner", {}).get("login")
    task = event.get("inputs", {}).get("proposal_task", "")
    prefix = "JARVIS_FEATURE_EXECUTE: "
    if not owner or event.get("sender", {}).get("login") != owner or not task.startswith(prefix):
        return None
    if event.get("ref") not in ("main", "refs/heads/main") or event.get("inputs", {}).get("review_source", "").strip():
        return None
    return new_feature_target(task.removeprefix(prefix).strip())

def validate_new_feature(path, code):
    if not re.fullmatch(NEW_FEATURE_PATH, path) or not isinstance(code, str) or len(code.encode()) > 24000:
        raise ValueError("Invalid new utility source")
    name = pathlib.Path(path).stem
    if not code.startswith("package com.example.ai\n") or not re.match(
            r"package com\.example\.ai\n\s*internal object " + re.escape(name) + r"\s*\{", code):
        raise ValueError("New source must declare the exact internal utility object")
    body = code.split("\n", 1)[1]
    if (SECRET_LIKE.search(code) or AUTOMATIC_UNSAFE_ADDITION.search(body) or
            re.search(r"(?i)\b(?:import|java|javax|android|com\.example|kotlin\.io|kotlinx|System|Runtime|Process|Thread|Class|ClassLoader|reflect|init|external|native|suspend)\b|[@\x60]|::|\x00", body)):
        raise ValueError("New utility introduces disallowed code")
    return code.rstrip() + "\n"

def checked_paths(paths, allowed_paths=REPAIR_FILES):
    return bool(paths) and len(paths) == len(set(paths)) and set(paths) <= set(allowed_paths)

def validate_staged(allowed_paths=REPAIR_FILES, new_target=None):
    rows = subprocess.check_output(["git", "diff", "--cached", "--name-status", "--no-renames", "-z"]).decode("utf-8").split("\0")
    if rows[-1] != "":
        raise SystemExit("Invalid staged diff")
    rows = rows[:-1]
    if len(rows) % 2 or not checked_paths(rows[1::2], allowed_paths):
        raise SystemExit("Immutable Core Lock: source outside authorized scope.")
    pairs = list(zip(rows[::2], rows[1::2]))
    if new_target:
        if pairs != [("A", new_target)]:
            raise SystemExit("New source request must add exactly its authorized path.")
        mode = subprocess.check_output(["git", "ls-files", "-s", "--", new_target], text=True)
        if not mode.startswith("100644 ") or len(mode.splitlines()) != 1:
            raise SystemExit("New source must be a regular non-executable blob.")
    elif any(status != "M" for status, _ in pairs) or subprocess.check_output(["git", "diff", "--cached", "--summary"]).strip():
        raise SystemExit("File mode or structural change rejected.")
    if subprocess.run(["git", "diff", "--cached", "--check"], check=False).returncode:
        raise SystemExit("Patch whitespace validation failed.")
    paths = rows[1::2]
    sources = {path: "" if path == new_target else subprocess.check_output(["git", "show", "HEAD:" + path]).decode("utf-8") for path in paths}
    staged = {path: subprocess.check_output(["git", "show", ":" + path]).decode("utf-8") for path in paths}
    try:
        candidate_sources({"files": staged}, sources, allowed_paths=allowed_paths, new_target=new_target)
    except (ValueError, UnicodeError):
        raise SystemExit("Staged Kotlin source contract rejected.") from None
    return paths

def candidate_sources(value, sources, allowed_paths=REPAIR_FILES, new_target=None):
    if not isinstance(value, dict) or set(value) != {"files"} or not isinstance(value["files"], dict):
        raise ValueError("Expected files object")
    changed = value["files"]
    if not changed or not set(changed) <= set(allowed_paths) or not set(changed) <= set(sources):
        raise ValueError("Unexpected source target")
    if new_target is not None:
        if set(changed) != {new_target} or sources.get(new_target) != "":
            raise ValueError("New source must match exact authorized absent path")
        return {new_target: validate_new_feature(new_target, changed[new_target])}
    result = {}
    for path, code in changed.items():
        package = "package " + path.removeprefix("app/src/main/java/").rsplit("/", 1)[0].replace("/", ".") + "\n"
        if not isinstance(code, str) or not code.startswith(package) or len(code.encode()) > (24000 if allowed_paths == REPAIR_FILES else 250000) or "\x00" in code or chr(96)*3 in code:
            raise ValueError("Invalid Kotlin source")
        old = sources[path]
        if not isinstance(old, str) or not old.startswith(package):
            raise ValueError("Existing source is missing or has an invalid package")
        if SECRET_LIKE.search(code):
            raise ValueError("Sensitive source")
        if re.findall(r"(?m)^\s*import\s+.*$", old) != re.findall(r"(?m)^\s*import\s+.*$", code):
            raise ValueError("Import changes require manual repair")
        if allowed_paths == AUTOMATIC_FEATURE_PATHS:
            added = "\n".join(line[2:] for line in difflib.ndiff(old.splitlines(), code.splitlines())
                              if line.startswith("+ "))
            if AUTOMATIC_UNSAFE_ADDITION.search(added):
                raise ValueError("Automatic candidate introduces a privileged or unsafe operation")
        code = code.rstrip() + "\n"
        if code != old:
            result[path] = code
    if not result:
        raise ValueError("No source change")
    return result

class ProposalUnavailable(Exception):
    """Provider explicitly unavailable; eligible for one bounded model fallback."""

def proposal_patch(value, sources, allowed_paths=REPAIR_FILES, new_target=None):
    changed = candidate_sources(value, sources, allowed_paths=allowed_paths, new_target=new_target)
    if any(SECRET_LIKE.search(code) for code in changed.values()):
        raise ValueError("Sensitive source")
    patch = "".join("diff --git a/" + path + " b/" + path + "\n" +
                    ("new file mode 100644\n" if path == new_target else "") +
                    "".join(difflib.unified_diff(sources[path].splitlines(True),
                        changed[path].splitlines(True), fromfile="/dev/null" if path == new_target else "a/" + path, tofile="b/" + path))
                    for path in sorted(changed))
    if not patch or len(patch.encode()) > 500_000:
        raise ValueError("Invalid candidate size")
    return patch, sorted(changed)

PROPOSAL_MODELS = ("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-2.5-flash-lite", "gemini-2.5-flash")

def proposal_model_queue(catalog):
    """Discovery establishes availability, not billing entitlement."""
    if not isinstance(catalog, dict) or not isinstance(catalog.get("models"), list):
        raise ValueError("Invalid model catalog")
    available = set()
    for model in catalog["models"][:500]:
        if not isinstance(model, dict):
            continue
        name = model.get("name")
        methods = model.get("supportedGenerationMethods")
        if isinstance(name, str) and name.startswith("models/") and isinstance(methods, list) and "generateContent" in methods:
            available.add(name.removeprefix("models/"))
    return tuple(model for model in PROPOSAL_MODELS if model in available)

def parse_proposal_response(result, gateway):
    """Only completed structured responses are candidates; do not expose raw provider data."""
    if not isinstance(result, dict):
        return None
    try:
        if gateway:
            usage = result.get("usage") or {}
            if not isinstance(usage, dict) or usage.get("cost", 0) not in (0, 0.0, None):
                raise RuntimeError("Gateway cost policy rejected response")
            choice = result["choices"][0]
            if choice.get("finish_reason") != "stop":
                return None
            raw = choice["message"]["content"]
        else:
            choice = result["candidates"][0]
            if choice.get("finishReason") != "STOP":
                return None
            parts = choice["content"]["parts"]
            raw = "".join(part.get("text", "") for part in parts if not part.get("thought"))
        if not isinstance(raw, str) or len(raw.encode()) > 180000:
            return None
        return json.loads(raw)
    except (KeyError, IndexError, AttributeError, ValueError, TypeError):
        return None

def refine_proposal(sources, request, check_patch, models=PROPOSAL_MODELS[:2], allowed_paths=REPAIR_FILES, new_target=None):
    """At most 3 provider calls; no source writes or candidate execution."""
    if not sources or not checked_paths(list(sources), allowed_paths) or any(SECRET_LIKE.search(code) for code in sources.values()):
        raise ValueError("Invalid or sensitive source scope")
    if models != ('free-coding-network',) and (not models or len(models) > 4 or len(set(models)) != len(models) or not set(models) <= set(PROPOSAL_MODELS)):
        raise ValueError("Invalid proposal model queue")
    model_index = 0
    feedback = ""
    seen = set()
    for attempt in range(1, 4):
        try:
            value = request(models[model_index], feedback)
        except ProposalUnavailable:
            if model_index + 1 >= len(models) or attempt == 3:
                raise ValueError("No available proposal model") from None
            model_index += 1
            continue
        if value == {"files": {}}:
            raise ValueError("Model abstained; no candidate")
        try:
            patch, paths = proposal_patch(value, sources, allowed_paths=allowed_paths, new_target=new_target)
            digest = hashlib.sha256(patch.encode()).hexdigest()
            if digest in seen:
                raise ValueError("Repeated candidate")
            seen.add(digest)
            if not check_patch(patch):
                raise ValueError("Patch context rejected")
        except (ValueError, TypeError):
            feedback = ("Previous response failed structural or patch-context validation. "
                        "Return a different, minimal valid files object or abstain. "
                        "Keep exact paths, package and imports. Do not modify tests or protected files.")
            continue
        return {"patch": patch, "paths": paths, "patch_sha256": digest,
                "attempts": attempt, "model": models[model_index]}
    raise ValueError("Proposal validation exhausted; no candidate")

# Review-only mode reads tracked source/config excerpts; never grants mutation access.
REVIEW_SPEC = re.compile(
    r"(app/src/(?:main|test|androidTest)/(?:java|kotlin)/(?:[A-Za-z0-9_]+/)*[A-Za-z0-9_]+\.(?:kt|java)"
    r"|(?:ci|tools|scripts)/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-]+\.(?:py|sh|kt|kts|json)"
    r"|\.github/workflows/[A-Za-z0-9_-]+\.ya?ml"
    r"|app/src/(?:main|test|androidTest)/res/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-]+\.(?:xml|agsl|html|css|js|svg)"
    r"|(?:app/)?build\.gradle\.kts|settings\.gradle\.kts|gradle/libs\.versions\.toml"
    r"|gradle/wrapper/gradle-wrapper\.properties|app/src/main/AndroidManifest\.xml|app/proguard-rules\.pro)"
    r"(?::([1-9][0-9]{0,5}))?"
)
SECRET_LIKE = re.compile(r"AIza[0-9A-Za-z_-]{30,}|gh[pousr]_[0-9A-Za-z]{20,}|github_pat_[0-9A-Za-z_]{20,}|-----BEGIN (?:[A-Z]+ )*PRIVATE KEY-----")

def review_source_excerpt(spec):
    match = REVIEW_SPEC.fullmatch(spec) if isinstance(spec, str) and len(spec) <= 250 else None
    if match is None:
        raise ValueError("Expected tracked source path, optionally followed by :line")
    path, anchor = match[1], int(match[2] or 1)
    entry = subprocess.check_output(["git", "ls-tree", "-z", "HEAD", "--", path]).decode("utf-8")
    if not entry or not entry.startswith(("100644 blob ", "100755 blob ")) or entry.split("\t", 1)[-1] != path + "\0":
        raise ValueError("Review source must be an existing tracked regular source file")
    data = subprocess.check_output(["git", "show", "HEAD:" + path])
    if len(data) > 262144:
        raise ValueError("Source exceeds review size limit")
    code = data.decode("utf-8")
    if SECRET_LIKE.search(code):
        raise ValueError("Source may contain a credential; review locally")
    lines = code.splitlines()
    if not lines or anchor > len(lines):
        raise ValueError("Review line is outside source")
    first = max(1, anchor - 80)
    last = min(len(lines), anchor + 80)
    excerpt = "\n".join(f"{i}: {lines[i-1]}" for i in range(first, last + 1))
    if len(excerpt.encode()) > 24000:
        raise ValueError("Review excerpt too large; select a narrower source location")
    return {"path": path, "first_line": first, "last_line": last, "total_lines": len(lines), "source": excerpt}

# Fixed read-only call-chain entry points. These are never a mutation allowlist.
_REVIEW_GROUPS = (
    (r"\b(?:torch|flashlight)\b|టార్చ్|ఫ్లాష్", (
        "app/src/main/java/com/example/control/DeviceActionExecutor.kt:377",
        "app/src/main/java/com/example/control/PhoneControlManager.kt:96",
        "app/src/main/java/com/example/ai/DirectDeviceCommand.kt:618",
        "app/src/main/java/com/example/ai/LocalCommandRouter.kt:224",
    )),
    (r"\b(?:queue|dispatch|self[- ]coding|self[- ]repair|evolution|coding task)\b|కోడింగ్|క్యూ|సెల్ఫ్ రిపేర్", (
        "app/src/main/java/com/example/autonomous/CodingDispatchBridge.kt:208",
        "app/src/main/java/com/example/autonomous/AutonomousEvolutionEngine.kt:124",
        "app/src/main/java/com/example/autonomous/CodingDispatchPolicy.kt:153",
        "app/src/main/java/com/example/ai/PanduAiRepository.kt:579",
    )),
    (r"\b(?:search|grounding|web research|citations)\b|సెర్చ్|శోధన|ఇంటర్నెట్", (
        "app/src/main/java/com/example/ai/WebResearchClient.kt:339",
        "app/src/main/java/com/example/ai/PanduAiRepository.kt:493",
        "app/src/main/java/com/example/ai/SmartAiTaskRouter.kt:225",
    )),
    (r"\b(?:apk|update|install|release)\b|అప్డేట్|అప్‌డేట్|ఇన్‌స్టాల్", (
        "app/src/main/java/com/example/autonomous/SecureSelfUpdater.kt:290",
        "app/src/main/java/com/example/security/VerifiedApkUpdater.kt:31",
        "app/src/main/java/com/example/ai/SelfUpgradeManager.kt:352",
    )),
    (r"\b(?:routing|classification|reasoning|master brain)\b|రూటింగ్|మాస్టర్ బ్రెయిన్", (
        "app/src/main/java/com/example/ai/SmartAiTaskRouter.kt:225",
        "app/src/main/java/com/example/ai/MasterAiBrain.kt:153",
        "app/src/main/java/com/example/ai/PanduAiRepository.kt:579",
    )),
)

_DEFAULT_REVIEW_TARGETS = (
    "app/src/main/java/com/example/ai/PanduAiRepository.kt:579",
    "app/src/main/java/com/example/ai/SelfUpgradeManager.kt:352",
    "app/src/main/java/com/example/autonomous/CodingDispatchBridge.kt:208",
    "app/src/main/java/com/example/ai/MasterAiBrain.kt:153",
    "app/src/main/java/com/example/ai/WebResearchClient.kt:339",
)


def repository_review_targets(task, indexed_paths):
    """Prefer explicitly named indexed Kotlin paths, then relevant fixed entry points."""
    paths = set(indexed_paths)
    selected = {}
    for path in sorted(paths):
        if not REVIEW_SPEC.fullmatch(path):
            continue
        match = re.search(r"(?<![A-Za-z0-9_])" + re.escape(path) + r"(?::([1-9][0-9]{0,5}))?(?![A-Za-z0-9_])", task)
        if match:
            selected[path] = path + (":" + match[1] if match[1] else "")
    # A basename is useful only when it identifies exactly one tracked file.
    names = {}
    for path in sorted(paths):
        if REVIEW_SPEC.fullmatch(path):
            names.setdefault(path.rsplit("/", 1)[-1], []).append(path)
    for name, matching in sorted(names.items()):
        if len(matching) == 1 and re.search(r"(?<![A-Za-z0-9_])" + re.escape(name) + r"(?![A-Za-z0-9_])", task):
            selected.setdefault(matching[0], matching[0])
    for pattern, targets in _REVIEW_GROUPS:
        if re.search(pattern, task, re.IGNORECASE):
            for target in targets:
                path = target.split(":")[0]
                if path in paths:
                    selected.setdefault(path, target)
    for target in _DEFAULT_REVIEW_TARGETS:
        path = target.split(":")[0]
        if path in paths:
            selected.setdefault(path, target)
    return list(selected.values())[:5]


def repository_static_scan(paths):
    """Read bounded tracked regular sources; emit counts and parser findings, never source bytes."""
    import ast
    import tomllib
    import xml.etree.ElementTree as ET
    scanned = 0
    parsed = 0
    skipped = 0
    issues = 0
    findings = []
    total_bytes = 0
    for path in sorted(set(paths)):
        if not REVIEW_SPEC.fullmatch(path) or ":" in path:
            skipped += 1
            continue
        try:
            entry = subprocess.check_output(["git", "ls-tree", "-l", "-z", "HEAD", "--", path]).decode("utf-8")
            metadata, actual = entry.split("\t", 1)
            mode, kind, _, size = metadata.split()
            size = int(size)
            if mode not in ("100644", "100755") or kind != "blob" or actual != path + "\0" or not 0 <= size <= 262144 or total_bytes + size > 32 * 1024 * 1024:
                skipped += 1
                continue
            raw = subprocess.check_output(["git", "show", "HEAD:" + path])
            if len(raw) != size:
                skipped += 1
                continue
            total_bytes += size
            source = raw.decode("utf-8")
        except (ValueError, OSError, subprocess.SubprocessError):
            skipped += 1
            continue
        if SECRET_LIKE.search(source):
            skipped += 1
            continue
        scanned += 1
        suffix = pathlib.Path(path).suffix
        try:
            if suffix == ".py":
                ast.parse(source, filename=path)
            elif suffix == ".json":
                json.loads(source)
            elif suffix == ".xml":
                if re.search(r"<!DOCTYPE|<!ENTITY", source, re.IGNORECASE):
                    continue
                ET.fromstring(source)
            elif suffix == ".toml":
                tomllib.loads(source)
            else:
                continue
            parsed += 1
        except (ValueError, SyntaxError, ET.ParseError) as error:
            parsed += 1
            issues += 1
            line = getattr(error, "lineno", None) or getattr(error, "position", (0, 0))[0] or 0
            if len(findings) < 40:
                findings.append({"path": path, "line": line, "kind": "parse_error", "format": suffix})
    return {"scanned_files": scanned, "parser_checked_files": parsed, "skipped_files": skipped,
            "issue_count": issues, "findings": findings, "bytes_read": total_bytes,
            "limitations": "Syntax checks for Python, JSON, XML and TOML; other formats read only. Not Kotlin compilation or exhaustive bug detection."}


def repository_review_context(task=""):
    """Index tracked source files and inspect up to five task-relevant excerpts."""
    raw = subprocess.check_output(["git", "ls-tree", "-r", "--name-only", "-z", "HEAD"]).decode("utf-8")
    paths = sorted({path for path in raw.split("\0") if REVIEW_SPEC.fullmatch(path)})
    if not paths or len(paths) > 4000:
        raise ValueError("Repository source index unavailable or exceeds limit")
    index = []
    size = 0
    for path in paths:
        size += len(path.encode()) + 1
        if size > 24000:
            break
        index.append(path)
    targets = repository_review_targets(task, paths)
    if not targets:
        targets = paths[:5]
    excerpts = []
    unavailable = []
    total = 0
    for target in targets:
        try:
            item = review_source_excerpt(target)
        except (ValueError, OSError, subprocess.SubprocessError):
            unavailable.append(target)
            continue
        size = len(item["source"].encode())
        if total + size > 44000:
            unavailable.append(target)
            continue
        total += size
        excerpts.append(item)
    if not excerpts:
        raise ValueError("No representative source excerpts available")
    report = {"indexed_file_count": len(paths), "indexed_paths": index, "index_truncated": len(index) < len(paths),
              "excerpts": excerpts, "unavailable": unavailable, "scope": "repository index and task-relevant excerpts, not exhaustive audit"}
    if re.search(r"full source audit|(?:scan|audit) all source files|detect (?:your bugs|bugs in your code)|scan your code for bugs|crash diagnosis|మొత్తం సోర్స్ కోడ్ ఆడిట్", task, re.IGNORECASE):
        report["static_scan"] = repository_static_scan(paths)
    return report


def related_review_specs(spec):
    """Fixed, read-only related modules; no arbitrary filesystem traversal."""
    match = REVIEW_SPEC.fullmatch(spec) if isinstance(spec, str) else None
    if not match:
        return []
    path = match[1]
    related = {}
    for _, targets in _REVIEW_GROUPS:
        if path not in {entry.split(":")[0] for entry in targets}:
            continue
        for entry in targets:
            candidate = entry.split(":")[0]
            if candidate != path:
                related.setdefault(candidate, entry)
    return list(related.values())[:3]

def proposal_failure_action(provider, status, gateway_ready):
    """A quota/auth failure is never retried with the same credential."""
    if provider == "Gemini":
        if gateway_ready and status in (400, 401, 403, 404, 408, 422, 429, 500, 502, 503, 504, 0):
            return "gateway"
        if status in (400, 404, 500, 502, 503, 504):
            return "alternate"
    return "stop"

def validated_review(value):
    if not isinstance(value, dict) or set(value) != {"review"}:
        raise ValueError("Expected review-only response")
    review = value["review"]
    if not isinstance(review, str) or not review.strip() or len(review.encode()) > 12000 or SECRET_LIKE.search(review):
        raise ValueError("Invalid or sensitive review response")
    return review.strip()

def severity(category):
    if category in {"signing_or_security_blocker", "provenance_or_integrity_blocker", "review_or_security_blocker"}:
        return "critical"
    if category in {"bounded_source_repair", "technical_failure_needs_diagnosis", "regression_needs_diagnosis"}:
        return "high"
    return "blocked" if category in {"provider_credentials_billing_or_quota", "logs_unavailable", "acceptance_evidence_required"} else "review"

# Report source locations only, never raw compiler messages or credentials.
def compiler_locations(log):
    log = re.sub(r"\x1b\[[0-9;?]*[ -/]*[@-~]", "", log)
    found = set()
    pattern = r"(?m)\be:\s+file://[^\n]*?\b(app/src/(?:main|test|androidTest)/(?:java|kotlin)/com/example/(?:[A-Za-z0-9_]+/)*[A-Za-z0-9_]+\.kt):(\d{1,7})(?::(\d{1,7}))?"
    for match in re.finditer(pattern, log):
        found.add((match[1], int(match[2]), int(match[3] or 0)))
        if len(found) > 30:
            return []
    return sorted(found)

def repair_task(rows):
    if not rows or any(r["category"] != "bounded_source_repair" or not r["locations"] for r in rows):
        return ""
    locs = sorted({tuple(loc) for row in rows for loc in row["locations"]})
    if not locs or len(locs) > 8 or len({loc[0] for loc in locs}) > 5 or any(loc[0] not in AUTOMATIC_FEATURE_PATHS or loc[1] < 1 or loc[2] < 1 for loc in locs):
        return ""
    return "Inspect only these evidenced Kotlin compiler errors: " + ", ".join(f"{path}:{line}:{col}" for path, line, col in locs) + ". Preserve offline utility behavior. Return no changes if uncertain."

def repair_disposition(rows):
    if repair_task(rows):
        return "owner_reviewed_utility_proposal"
    if any(loc[0] not in AUTOMATIC_FEATURE_PATHS for row in rows for loc in row.get("locations", [])):
        return "protected_or_out_of_scope_source_review"
    if any(row.get("category") == "bounded_source_repair" for row in rows):
        return "insufficient_or_mixed_source_evidence"
    return "no_source_repair"

def retry_eligible(rows, run_attempt):
    # Never retry a source, security, provider, mixed or unknown failure.
    return run_attempt == 1 and bool(rows) and all(
        row.get("category") == "transient_infrastructure" for row in rows
    )

def diagnose_run():
    repo = os.environ["GITHUB_REPOSITORY"]
    run = os.environ["JARVIS_DIAGNOSE_RUN_ID"]
    if not re.fullmatch(r"[1-9][0-9]{0,19}", run):
        raise SystemExit("Invalid failed APK run ID")
    meta = json.loads(gh(f"repos/{repo}/actions/runs/{run}"))
    head = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    if (meta.get("path", "").split("@", 1)[0] != ".github/workflows/build-apk.yml" or meta.get("conclusion") != "failure"
            or meta.get("status") != "completed" or meta.get("head_sha") != head
            or meta.get("head_branch") != os.environ["JARVIS_TARGET_BRANCH"]):
        raise SystemExit("Select a failed APK workflow run on this exact source SHA and branch.")
    jobs = json.loads(gh(f"repos/{repo}/actions/runs/{run}/jobs?per_page=100"))["jobs"]
    rows = []
    for job in jobs:
        if job.get("conclusion") != "failure":
            continue
        name = job["name"]
        try:
            log = gh(f"repos/{repo}/actions/jobs/{job['id']}/logs")
            category = classify(name, log)
            locations = compiler_locations(log)
        except (OSError, subprocess.SubprocessError, ValueError):
            category, locations = "logs_unavailable", []
        rows.append({"job": name, "category": category, "severity": severity(category), "locations": locations})
    task = repair_task(rows)
    retry = retry_eligible(rows, meta.get("run_attempt"))
    report = {"run": run, "base_sha": head, "failures": rows, "proposal_eligible": bool(task),
              "retry_eligible": retry, "run_attempt": meta.get("run_attempt"),
              "repair_disposition": repair_disposition(rows)}
    path = pathlib.Path(os.environ["RUNNER_TEMP"]) / "friday-bug-diagnosis.json"
    path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    with open(os.environ["GITHUB_OUTPUT"], "a") as out:
        out.write("proposal_task=" + task + "\n")
        out.write("retry_eligible=" + str(retry).lower() + "\n")
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as out:
        out.write("## FRIDAY bug diagnosis\n\n" + ("Bounded offline utility proposal eligible." if task else "No eligible automatic patch; inspect diagnosis artifact.") + "\n")
        out.write("One unchanged-source infrastructure retry eligible.\n" if retry else "No automatic retry eligible.\n")
        out.write("Repair disposition: " + repair_disposition(rows) + "\n")
def classify(name, log):
    log = re.sub(r"\x1b\[[0-9;?]*[ -/]*[@-~]", "", log)
    low = log.lower()
    if name == "final-verification":
        return "acceptance_evidence_required"
    if re.search(r"\b(?:fail(?:ed)? http|http)\s+(?:401|402|403|429)\b", low):
        return "provider_credentials_billing_or_quota"
    if name == "provider-api":
        if re.search(r"\b(?:fail http|http)\s+(?:502|503|504)\b", low):
            return "transient_infrastructure"
        return "provider_contract_or_unverified"
    if name in TECH:
        if any(x in low for x in ("signature mismatch", "signing certificate mismatch", "certificate sha256 mismatch", "keystore password was incorrect", "signer mismatch", "missing owner keystore")):
            return "signing_or_security_blocker"
        if re.search(r"(?m)^.*?e:\s+file://[^\n]*app/src/(?:main|test|androidTest)/(?:java|kotlin)/com/example/[^\n]+\.kt:", log) or "Ack playback did not start or took more than 2 seconds" in log:
            return "bounded_source_repair"
        # Never treat assertion failures, explicit test failures, or crashes as flaky infrastructure.
        if re.search(r"assertionerror|failures!!!|\bFAIL\b|app crashed|process crashed|compilation error|test failed", log, re.I):
            return "technical_failure_needs_diagnosis"
        if any(x in low for x in ("could not resolve host", "temporary failure in name resolution", "connection reset by peer", "502 bad gateway", "503 service unavailable", "504 gateway timeout", "emulator failed to boot", "device offline")):
            return "transient_infrastructure"
        return "technical_failure_needs_diagnosis"
    if name=="regression-and-dependencies": return "regression_needs_diagnosis"
    if name=="candidate-provenance": return "provenance_or_integrity_blocker"
    if name=="upgrade-review": return "review_or_security_blocker"
    return "manual_diagnosis"

def decision(rows):
    kinds={x["category"] for x in rows if x["category"]!="acceptance_evidence_required"}
    if "bounded_source_repair" in kinds and kinds <= {"bounded_source_repair","provider_credentials_billing_or_quota","transient_infrastructure"}: return "repair"
    if kinds == {"transient_infrastructure"}: return "retry"
    return "report"

def gh(*args):
    return subprocess.check_output(["gh","api",*args],text=True,errors="replace",timeout=90)
def main():
    repo=os.environ["GITHUB_REPOSITORY"]
    run=os.environ["GITHUB_RUN_ID"]
    jobs=json.loads(gh(f"repos/{repo}/actions/runs/{run}/jobs?per_page=100"))["jobs"]
    rows=[]
    for job in jobs:
        if job["conclusion"]!="failure": continue
        name=job["name"]
        try:
            log=gh(f"repos/{repo}/actions/jobs/{job['id']}/logs") if name!="final-verification" else ""
            category=classify(name,log)
        except (OSError,subprocess.SubprocessError,ValueError):
            category="logs_unavailable"
        rows.append({"job":name,"category":category})
    action=decision(rows)
    pathlib.Path("recovery-report.json").write_text(json.dumps({"run":run,"action":action,"failures":rows},indent=2)+"\n")
    with open(os.environ["GITHUB_STEP_SUMMARY"],"a") as f:
        f.write("## All QA failure recovery\n\n")
        for row in rows: f.write(row["job"]+": "+row["category"]+"\n\n")
        f.write("Recovery action: "+action+". Unverified acceptance remains blocked.\n")
    with open(os.environ["GITHUB_OUTPUT"],"a") as f: f.write("action="+action+"\n")
if __name__=="__main__":
    if os.environ.get("JARVIS_VALIDATE_STAGED") == "1":
        scope = (AUTOMATIC_FEATURE_PATHS if os.environ.get("JARVIS_AUTOMATIC_SCOPE") == "1"
                 else REVIEWED_FEATURE_PATHS if os.environ.get("JARVIS_REVIEWED_SCOPE") == "1"
                 else REPAIR_FILES)
        new_target = authorized_new_feature()
        if new_target:
            scope = frozenset({new_target})
        validate_staged(scope, new_target)
    elif os.environ.get("JARVIS_DIAGNOSE_RUN_ID"):
        diagnose_run()
    else:
        main()
