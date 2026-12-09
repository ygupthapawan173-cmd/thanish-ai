#!/usr/bin/env python3
"""Fail closed if retired self-coding execution or credential storage returns."""
from pathlib import Path

root = Path(__file__).resolve().parent.parent
main = root / "app/src/main/java/com/example"
for path in (
    ".github/workflows/autonomous-self-upgrade.yml",
    "app/src/main/java/com/example/autonomous/CodingDispatchBridge.kt",
    "app/src/main/java/com/example/autonomous/CodingDispatchPolicy.kt",
    "app/src/main/java/com/example/data/CodingKeyStore.kt",
    "app/src/main/java/com/example/ai/CodingProviderCatalog.kt",
    "tools/evo/coding_network.py",
    "tools/evo/repair_engine.py",
    "tools/evo/future_intelligence.py",
    "tools/evo/supervisor.py",
    "tools/evo/release_manager.py",
    "scripts/self_upgrade.sh",
    "scripts/setup_evo_runner.sh",
):
    assert not (root / path).exists(), f"Retired source automation returned: {path}"

repo = (main / "ai/PanduAiRepository.kt").read_text()
settings = (main / "ui/SettingsScreen.kt").read_text()
prefs = (main / "data/OmegaPreferences.kt").read_text()
updater = (main / "autonomous/SecureSelfUpdater.kt").read_text()
policy = (main / "ai/CodingRequestPolicy.kt").read_text()
assert "CodingRequestPolicy.isCodingRequest" in repo
assert "CodingRequestPolicy.refusal" in repo
assert "GEMINI_CODING_PROHIBITED = true" in policy
assert "evolutionActionsToken" not in prefs
assert "GitHub Actions token" not in settings
assert "Autonomous Evolution Hub" not in settings
assert "CodingNetworkSection" not in settings and "Coding providers" not in settings
assert "CI token" not in settings and "Self-Upgrade · Self-Repair" not in settings
assert "releaseAuthToken:" not in prefs and "releaseTokEnc" not in prefs
assert "purgeRetiredRepositoryCredentials(store)" in prefs
assert '"enc_gh_token"' in prefs and '"enc_evolution_actions_token"' in prefs
assert 'addHeader("Authorization"' not in updater
assert '"App Updates"' in settings
assert "autonomous-self-upgrade.yml" not in updater
assert "workflow_dispatch" in updater
assert "CHECK FOR UPDATE" in settings
assert "downloadVerifyAndPromptInstall" in updater
legacy = (main / "ai/SelfUpgradeManager.kt").read_text()
persona = (main / "cognitive/AssistantPersonaMode.kt").read_text()
assert "readOwnSource(" not in legacy
assert "SourceReview(" not in legacy
assert "chooseSourceFiles(" not in legacy
assert "readOwnSource(" not in repo
assert "authorized free coding dispatch" not in persona
assert "api.github.com" not in legacy and "raw.githubusercontent.com" not in legacy
service = (main / "omega/OnlineBackgroundVoiceService.kt").read_text()
activity = (main / "MainActivity.kt").read_text()
assert '"Evolution Hub"' not in service
assert 'EXTRA_OPEN_EVOLUTION' not in service
assert '"App Updates", appUpdates' in service
router = (main / "ai/SmartAiTaskRouter.kt").read_text()
assert "Self-Upgrade Center" not in router
assert '"local-self-upgrade"' not in router
assert "free coding network on an authorized runner" not in policy
assert "Signed APK updates remain available" in policy
assert 'EXTRA_OPEN_APP_UPDATES' in activity
assert 'SettingsSearchPolicy.UPDATE_PAGE' in activity
print("Retired source automation absent; signed update and coding isolation preserved.")

# Retired source automation must not be exposed as active features or restored.
assert not (main / "autonomous/AutonomousEvolutionEngine.kt").exists()
assert "codeDraftAllowed" not in policy
assert "explicitEvolutionTrigger" not in repo
assert (main / "autonomous/SignedApkUpdateEngine.kt").exists()
