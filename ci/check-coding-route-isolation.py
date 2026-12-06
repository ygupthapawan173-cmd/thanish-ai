#!/usr/bin/env python3
"""Verify that no coding request can reach Gemini on any route.

Routes covered: foreground chat, background voice (answerBackgroundQuestion),
Live routed input and the Vision path (which carries an image and is
intentionally excluded from the text coding ban).

This gate is static: it proves the guard exists and precedes provider calls in
the central conversation entry points, and that no Gemini coding adapter or
Gemini coding provider is present. Behavioural evidence comes from the unit
tests and the live free-coding run.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MAIN = ROOT / "app/src/main/java/com/example"
FAIL_MARKERS = ("geminiHttpError", "generateContent", "masterBrain", "MasterAiBrain.ask")

failures: list[str] = []


def fail(message: str) -> None:
    failures.append(message)


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def function_body(source: str, signature: str) -> str | None:
    """Return the source from the signature to the next top-level member."""
    start = source.find(signature)
    if start < 0:
        return None
    boundary = re.compile(r"\n    (?:internal |private |public )?(?:suspend )?fun ")
    match = boundary.search(source, start + len(signature))
    return source[start:match.start() if match else len(source)]


repository = read(MAIN / "ai/PanduAiRepository.kt")
foreground = function_body(repository, "internal suspend fun sendInteractiveMessage(")
background = function_body(repository, "suspend fun answerBackgroundQuestion(")

for label, body, guard_text in (
    ("foreground", foreground, "CodingRequestPolicy.isCodingRequest(userMessage)"),
    ("background voice", background, "CodingRequestPolicy.isCodingRequest(prompt)"),
):
    if body is None:
        fail(f"{label} conversation entry point not found")
        continue
    guard = body.find(guard_text)
    if "engineeringReply(" not in body:
        fail(f"{label} coding guard must dispatch, not only refuse")
    if guard < 0:
        fail(f"{label} coding guard missing ({guard_text})")
        continue
    for marker in FAIL_MARKERS:
        position = body.find(marker)
        if position >= 0 and position < guard:
            fail(f"{label} provider call {marker} precedes the coding guard")

route = function_body(repository, "internal fun requiresCommandRouting(") or ""
if "CodingRequestPolicy.selfCodingAction(prompt)" not in route or "CodingRequestPolicy.isCodingRequest(prompt)" not in route:
    fail("Live confirmed coding requests are not routed to the engineering path")
engineering = function_body(repository, "private suspend fun engineeringReply(") or ""
for marker in ("codingDispatch.submit(", "codingDispatch.refresh(", "codingDispatch.cancel(", "evolutionActionsToken", "foregroundActionAllowed()"):
    if marker not in engineering:
        fail("missing authorized engineering dispatch marker: " + marker)

vm = read(MAIN / "ui/PanduViewModel.kt")
if vm.count("repository.sendMessage(") != 1:
    fail("unexpected direct repository.sendMessage calls; review every conversation route")
if "onRoutedInput = { command -> askAssistant(command" not in vm:
    fail("Live routed input no longer funnels through askAssistant")
if "allowedProvider = {" not in vm:
    fail("foreground Live provider gate missing")

for path in ROOT.rglob("*"):
    if not path.is_file() or ".git" in path.parts or path.suffix not in {".kt", ".py"}:
        continue
    if path.name.lower() in {"ai_adapter.py", "gemini_coding_adapter.py"}:
        fail(f"Gemini coding adapter present: {path.relative_to(ROOT)}")
    # Gate scripts mention the deleted adapter only to assert its absence.
    if path.suffix == ".kt" and "GeminiCodingAdapter" in read(path):
        fail(f"GeminiCodingAdapter referenced in {path.relative_to(ROOT)}")

network = read(ROOT / "tools/evo/coding_network.py")
if "generativelanguage.googleapis.com" in network:
    fail("coding_network.py contains a Gemini endpoint")
if 'FORBIDDEN_MODEL_MARKERS: Tuple[str, ...] = ("gemini",)' not in network:
    fail("coding_network.py lost its Gemini model ban")
if ":free" not in network:
    fail("coding_network.py lost its free-only model filtering")

catalog = read(MAIN / "ai/CodingProviderCatalog.kt")
if 'forbiddenModelMarkers = listOf("gemini")' not in catalog:
    fail("CodingProviderCatalog must keep the Gemini model ban")
if "generativelanguage" in catalog.lower():
    fail("CodingProviderCatalog contains a Gemini endpoint")

policy = read(MAIN / "ai/CodingRequestPolicy.kt")
if "const val GEMINI_CODING_PROHIBITED = true" not in policy:
    fail("CodingRequestPolicy marker removed")

ban_test = ROOT / "app/src/test/java/com/example/CodingProviderNetworkTest.kt"
tests = read(ban_test) if ban_test.exists() else ""
for sample in ("write a kotlin function", "నాకు ఒక కోడ్ రాయి", "fix this bug"):
    if sample not in tests:
        fail(f"coding ban test sample missing: {sample}")

# The Android bridge delegates to a workflow, not only the Kotlin router.
dispatch_policy = read(MAIN / "autonomous/CodingDispatchPolicy.kt")
workflow = read(ROOT / ".github/workflows/autonomous-self-upgrade.yml")
if 'WORKFLOW = "autonomous-self-upgrade.yml"' not in dispatch_policy:
    fail("coding dispatch target changed; audit the new workflow")
if "generativelanguage.googleapis.com" in workflow or "GEMINI_FREE_API_KEY" in workflow:
    fail("legacy Gemini coding route remains in the dispatched workflow")
if "network.generate(" not in workflow or "CodingNetwork(" not in workflow:
    fail("dispatched workflow does not use the free coding network")
if failures:
    print("CODING_ROUTE_ISOLATION_FAILED")
    for item in failures:
        print(f"- {item}")
    sys.exit(1)

print("CODING_ROUTE_ISOLATION_OK foreground+background+live guards, no Gemini coding adapter")
