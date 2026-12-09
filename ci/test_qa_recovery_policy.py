import importlib.util
import pathlib
import unittest
import subprocess
import tempfile
from unittest.mock import patch
spec=importlib.util.spec_from_file_location("qa_recovery",pathlib.Path(__file__).with_name("qa-recovery-policy.py"))
m=importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)
class RecoveryPolicyTest(unittest.TestCase):
    def test_owner_automatic_scope_is_independent_and_rejects_privileged_changes(self):
        from tools.evo.future_intelligence import reviewed_feature_sources
        self.assertTrue(m.REPAIR_FILES <= m.AUTOMATIC_FEATURE_PATHS < m.REVIEWED_FEATURE_PATHS)
        for name in ("GeminiLiveDuplexEngine.kt", "PanduAiRepository.kt", "PhoneControlManager.kt",
                     "PanduAccessibilityService.kt", "LocalCommandRouter.kt", "MicLease.kt"):
            self.assertNotIn(name, {pathlib.Path(p).name for p in m.AUTOMATIC_FEATURE_PATHS})
        old = "package com.example.ai\nfun value() = 1\n"
        safe = old.replace("= 1", "= 2")
        bad = old.replace("= 1", '= System.getenv("TOKEN")')
        self.assertEqual(m.candidate_sources({"files": {m.REPAIR_FILE: safe}},
                         {m.REPAIR_FILE: old}, m.AUTOMATIC_FEATURE_PATHS), {m.REPAIR_FILE: safe})
        with self.assertRaises(ValueError):
            m.candidate_sources({"files": {m.REPAIR_FILE: bad}},
                                {m.REPAIR_FILE: old}, m.AUTOMATIC_FEATURE_PATHS)
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            rel = next(p for p in m.AUTOMATIC_FEATURE_PATHS if p.endswith("OfflineUnitConverter.kt"))
            target = root / rel
            target.parent.mkdir(parents=True)
            target.write_text(old, encoding="utf-8")
            self.assertEqual(reviewed_feature_sources("offline calculator improvement", root,
                             automatic_paths=m.AUTOMATIC_FEATURE_PATHS), {rel: old})
            with self.assertRaises(ValueError):
                reviewed_feature_sources("Modify PanduAiRepository.kt", root,
                                         automatic_paths=m.AUTOMATIC_FEATURE_PATHS)
            with self.assertRaises(ValueError):
                reviewed_feature_sources("unrecognized feature", root,
                                         automatic_paths=m.AUTOMATIC_FEATURE_PATHS)

    def test_extended_feature_scope_is_not_authorization_scope(self):
        from tools.evo.repair_engine import REPAIR_PATHS, REVIEWED_FEATURE_PATHS
        for name in ("CreatorIdentity.kt", "OmniWebSwarmEngine.kt"):
            self.assertIn("app/src/main/java/com/example/ai/" + name, m.AUTOMATIC_FEATURE_PATHS)
        self.assertIn("app/src/main/java/com/example/ai/OmegaSupremeOrchestrator.kt", m.AUTOMATIC_FEATURE_PATHS)
        for path in ("ai/ModelCooldownLedger.kt",
                     "ai/VoiceExpenseLedger.kt", "ui/components/MicPremiumPanels.kt"):
            full = "app/src/main/java/com/example/" + path
            self.assertIn(full, REVIEWED_FEATURE_PATHS)
            self.assertIn(full, REPAIR_PATHS)
            self.assertNotIn(full, m.AUTOMATIC_FEATURE_PATHS)
        for full in (
            "app/src/main/java/com/example/ui/InfinityScreens.kt",
            "app/src/main/java/com/example/ui/OfflineHdVoiceSettings.kt",
            "app/src/main/java/com/example/ui/OmegaDashboardApp.kt",
            "app/src/main/java/com/example/ui/components/OmegaLiveCameraPreview.kt",
            "app/src/main/java/com/example/evo/TeluguReportScheduling.kt",
            "app/src/main/java/com/example/evo/TeluguReportStore.kt",
        ):
            self.assertIn(full, m.REVIEWED_FEATURE_PATHS)
            self.assertNotIn(full, REPAIR_PATHS)
            self.assertNotIn(full, m.AUTOMATIC_FEATURE_PATHS)
        for path in ("control/BiometricSafetyGate.kt", "MainActivity.kt", "security/KeystoreCryptoManager.kt",
                     "autonomous/SecureSelfUpdater.kt", "omega/OnlineBackgroundVoiceService.kt",
                     "voice/MicLease.kt", "voice/TeluguTtsController.kt"):
            full = "app/src/main/java/com/example/" + path
            self.assertNotIn(full, REVIEWED_FEATURE_PATHS)
            self.assertNotIn(full, REPAIR_PATHS)
            self.assertNotIn(full, m.AUTOMATIC_FEATURE_PATHS)

    def test_multitopic_selection_is_bounded_and_preserves_independent_scope(self):
        from tools.evo.future_intelligence import reviewed_feature_sources, MAX_REVIEW_SOURCE_FILES
        names = {"OfflineUnitConverter.kt", "FinancialPulseEngine.kt", "JarvisColors.kt",
                 "OmegaTheme.kt", "SettingsSearchPolicy.kt"}
        paths = {rel for rel in m.AUTOMATIC_FEATURE_PATHS if pathlib.Path(rel).name in names}
        self.assertEqual(len(paths), MAX_REVIEW_SOURCE_FILES)
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            for rel in paths:
                target = root / rel
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text("val fixture = 1\n", encoding="utf-8")
            result = reviewed_feature_sources("Improve calculator, finance, theme and settings search", root,
                                              automatic_paths=m.AUTOMATIC_FEATURE_PATHS)
            self.assertEqual(set(result), paths)
            named = "Improve " + ", ".join(sorted(names))
            self.assertEqual(set(reviewed_feature_sources(named, root,
                             automatic_paths=m.AUTOMATIC_FEATURE_PATHS)), paths)
            self.assertEqual(set(reviewed_feature_sources("కాలిక్యులేటర్ మరియు థీమ్", root,
                             automatic_paths=m.AUTOMATIC_FEATURE_PATHS)),
                             {p for p in paths if pathlib.Path(p).name in
                              {"OfflineUnitConverter.kt", "JarvisColors.kt", "OmegaTheme.kt"}})
            with self.assertRaisesRegex(ValueError, "at most 5"):
                reviewed_feature_sources("calculator finance theme settings search orb", root,
                                         automatic_paths=m.AUTOMATIC_FEATURE_PATHS)
            with self.assertRaisesRegex(ValueError, "Protected source"):
                reviewed_feature_sources("Improve JarvisColors.kt and PanduAiRepository.kt", root,
                                         automatic_paths=m.AUTOMATIC_FEATURE_PATHS)
            with self.assertRaises(ValueError):
                reviewed_feature_sources("community improvement", root,
                                         automatic_paths=m.AUTOMATIC_FEATURE_PATHS)
            for rel in paths:
                (root / rel).write_text("x" * 60000, encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "250 KB"):
                reviewed_feature_sources(named, root, automatic_paths=m.AUTOMATIC_FEATURE_PATHS)

    def test_expanded_reviewed_scope_preserves_automatic_and_protected_paths(self):
        from tools.evo.repair_engine import REPAIR_PATHS, REVIEWED_FEATURE_PATHS
        from tools.evo.future_intelligence import reviewed_feature_sources
        self.assertEqual(m.REVIEWED_FEATURE_PATHS, REVIEWED_FEATURE_PATHS)
        self.assertTrue(REPAIR_PATHS < REVIEWED_FEATURE_PATHS)
        for name in ('PhoneControlManager.kt', 'PanduAccessibilityService.kt', 'DirectDeviceCommand.kt', 'LocalCommandRouter.kt', 'PanduAiRepository.kt'):
            self.assertIn(name, {pathlib.Path(path).name for path in REPAIR_PATHS})
        self.assertIn('ai/GeminiLiveDuplexEngine.kt', {path.removeprefix('app/src/main/java/com/example/') for path in REVIEWED_FEATURE_PATHS})
        rel = 'app/src/main/java/com/example/ui/theme/JarvisColors.kt'
        self.assertFalse(m.checked_paths([rel]))
        self.assertTrue(m.checked_paths([rel], m.REVIEWED_FEATURE_PATHS))
        for protected in ('voice/MicLease.kt', 'security/VerifiedApkUpdater.kt', 'control/DeviceActionExecutor.kt'):
            self.assertFalse(m.checked_paths(['app/src/main/java/com/example/' + protected], m.REVIEWED_FEATURE_PATHS))
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            path = root / rel
            path.parent.mkdir(parents=True)
            old = 'package com.example.ui.theme\nval x = 1\n'
            path.write_text(old, encoding='utf-8')
            sources = reviewed_feature_sources('Improve JarvisColors.kt', root)
            self.assertEqual(sources, {rel: old})
            new = old.replace('= 1', '= 2')
            result = m.refine_proposal(sources, lambda *args: {'files': {rel: new}}, lambda diff: True, models=('free-coding-network',), allowed_paths=m.REVIEWED_FEATURE_PATHS)
            self.assertEqual(result['paths'], [rel])
            with self.assertRaises(ValueError):
                reviewed_feature_sources('Modify MicLease.kt', root)
            with self.assertRaises(ValueError):
                m.candidate_sources({'files': {rel: new}}, sources)

    def test_exact_paths_cannot_alias_reviewed_basename(self):
        from tools.evo.future_intelligence import reviewed_feature_sources
        from tools.evo.repair_engine import REPAIR_PATHS, REVIEWED_FEATURE_PATHS
        rel = "app/src/main/java/com/example/ai/OfflineUnitConverter.kt"
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            path = root / rel
            path.parent.mkdir(parents=True)
            path.write_text("package com.example.ai\n", encoding="utf-8")
            self.assertEqual(set(reviewed_feature_sources("Fix " + rel + ":12", root,
                             automatic_paths=m.AUTOMATIC_FEATURE_PATHS)), {rel})
            for bad in ("app/src/main/java/com/example/security/OfflineUnitConverter.kt",
                        "../OfflineUnitConverter.kt", "/tmp/OfflineUnitConverter.kt"):
                with self.assertRaises(ValueError):
                    reviewed_feature_sources("Fix " + bad, root, automatic_paths=m.AUTOMATIC_FEATURE_PATHS)
        for name in ("ai/BoundedResponse.kt", "evo/TeluguReportGate.kt"):
            path = "app/src/main/java/com/example/" + name
            self.assertIn(path, m.REVIEWED_FEATURE_PATHS)
            self.assertIn(path, REVIEWED_FEATURE_PATHS)
            self.assertNotIn(path, m.AUTOMATIC_FEATURE_PATHS)
            self.assertNotIn(path, REPAIR_PATHS)

    def test_discovery_restricts_models_and_generation_methods(self):
        catalog = {"models": [
            {"name": "models/gemini-2.5-flash-lite", "supportedGenerationMethods": ["generateContent"]},
            {"name": "models/gemini-3.5-flash-lite", "supportedGenerationMethods": ["generateContent"]},
            {"name": "models/gemini-2.5-pro", "supportedGenerationMethods": ["generateContent"]},
            {"name": "models/gemini-3.1-flash-lite", "supportedGenerationMethods": ["embedContent"]},
            None]}
        self.assertEqual(m.proposal_model_queue(catalog), ("gemini-3.5-flash-lite", "gemini-2.5-flash-lite"))
        self.assertEqual(m.proposal_model_queue({"models": []}), ())
        with self.assertRaises(ValueError):
            m.proposal_model_queue({"models": "invalid"})

    def test_provider_response_is_complete_structured_and_cost_checked(self):
        gateway = {"choices": [{"finish_reason": "stop", "message": {"content": '{"review":"ok"}'}}], "usage": {"cost": 0}}
        self.assertEqual(m.parse_proposal_response(gateway, True), {"review": "ok"})
        gateway["usage"]["cost"] = 0.01
        with self.assertRaises(RuntimeError):
            m.parse_proposal_response(gateway, True)
        self.assertIsNone(m.parse_proposal_response({"choices": []}, True))
        gemini = {"candidates": [{"finishReason": "STOP", "content": {"parts": [{"thought": True, "text": "hidden"}, {"text": '{"review":"ok"}'}]}}]}
        self.assertEqual(m.parse_proposal_response(gemini, False), {"review": "ok"})
        gemini["candidates"][0]["finishReason"] = "MAX_TOKENS"
        self.assertIsNone(m.parse_proposal_response(gemini, False))
        self.assertIsNone(m.parse_proposal_response(None, False))

    def test_proposal_queue_cannot_select_unapproved_model(self):
        source = {m.REPAIR_FILE: "package com.example.ai\n"}
        with self.assertRaises(ValueError):
            m.refine_proposal(source, lambda *args: None, lambda patch: True, models=("gemini-2.5-pro",))

    def test_provider_failure_actions_are_bounded(self):
        for status in (400, 401, 403, 404, 408, 422, 429, 500, 502, 503, 504, 0):
            self.assertEqual(m.proposal_failure_action("Gemini", status, True), "gateway")
            self.assertEqual(m.proposal_failure_action("LLM Gateway", status, True), "stop")
        for status in (401, 403, 429, 0):
            self.assertEqual(m.proposal_failure_action("Gemini", status, False), "stop")
        self.assertEqual(m.proposal_failure_action("Gemini", 400, False), "alternate")
        self.assertEqual(m.proposal_failure_action("Gemini", 418, True), "stop")

    def test_repository_overview_is_bounded_and_read_only(self):
        path = "app/src/main/java/com/example/ai/PanduAiRepository.kt"
        sample = {"path": path, "source": "590: test", "first_line": 590, "last_line": 590, "total_lines": 600}
        workflow = ".github/workflows/build-apk.yml"
        script = "ci/v113-expanded-runtime.sh"
        listing = (path + "\0../secret.kt\0" + workflow + "\0" + script + "\0.env\0").encode()
        with patch.object(m.subprocess, "check_output", return_value=listing), patch.object(m, "review_source_excerpt", return_value=sample):
            result = m.repository_review_context()
        self.assertEqual(result["indexed_paths"], sorted([path, workflow, script]))
        self.assertEqual(result["indexed_file_count"], 3)
        self.assertFalse(m.checked_paths([workflow], m.AUTOMATIC_FEATURE_PATHS))
        self.assertFalse(m.checked_paths([script], m.AUTOMATIC_FEATURE_PATHS))
        self.assertLessEqual(len(result["excerpts"]), 5)
        self.assertFalse(m.checked_paths([path]))

    def test_repository_static_scan_reports_parser_errors_without_source_or_secrets(self):
        files = {"ci/a.py": b"def broken(:\n", "ci/b.py": b"pass\n",
                 "ci/private.py": b"# " + b"ghp_" + b"x" * 25,
                 "app/src/main/java/com/example/Example.kt": b"package com.example\n"}
        def git(args):
            path = args[-1].removeprefix("HEAD:")
            if args[1] == "ls-tree":
                return ("100644 blob " + "a" * 40 + " " + str(len(files[path])) + "\t" + path + "\0").encode()
            return files[path]
        with patch.object(m.subprocess, "check_output", side_effect=git):
            result = m.repository_static_scan(list(files) + ["../secret.kt"])
        self.assertEqual(result["scanned_files"], 3)
        self.assertEqual(result["parser_checked_files"], 2)
        self.assertEqual(result["skipped_files"], 2)
        self.assertEqual(result["issue_count"], 1)
        self.assertEqual(result["findings"][0]["path"], "ci/a.py")
        self.assertNotIn("ghp_", str(result))
        self.assertNotIn("def broken", str(result))

    def test_repository_review_prioritizes_named_and_relevant_tracked_sources(self):
        prefix = "app/src/main/java/com/example/"
        paths = [prefix + name for name in (
            "ai/PanduAiRepository.kt", "ai/WebResearchClient.kt",
            "ai/SmartAiTaskRouter.kt", "ai/MasterAiBrain.kt",
            "autonomous/CodingDispatchBridge.kt",
            "autonomous/AutonomousEvolutionEngine.kt",
            "autonomous/CodingDispatchPolicy.kt",
            "autonomous/SecureSelfUpdater.kt",
            "security/VerifiedApkUpdater.kt",
        )]
        exact = prefix + "autonomous/CodingDispatchBridge.kt"
        result = m.repository_review_targets("Review " + exact + ":208 and queue status", paths)
        self.assertEqual(result[0], exact + ":208")
        self.assertIn(prefix + "autonomous/AutonomousEvolutionEngine.kt:124", result)
        self.assertLessEqual(len(result), 5)
        self.assertEqual(len({s.split(":")[0] for s in result}), len(result))
        self.assertTrue(all(s.split(":")[0] in paths for s in result))
        search = m.repository_review_targets("ఇంటర్నెట్ సెర్చ్ సమస్య", paths)
        self.assertEqual(search[0], prefix + "ai/WebResearchClient.kt:339")
        ambiguous = paths + ["app/src/test/java/com/example/ai/WebResearchClient.kt"]
        self.assertNotIn("app/src/test/java/com/example/ai/WebResearchClient.kt",
                         m.repository_review_targets("Review WebResearchClient.kt", ambiguous))
        self.assertNotIn("../secret.kt", m.repository_review_targets("Review ../secret.kt", paths))
        for spec in (exact, prefix + "autonomous/SecureSelfUpdater.kt",
                     prefix + "ai/WebResearchClient.kt"):
            related = m.related_review_specs(spec)
            self.assertTrue(related)
            self.assertLessEqual(len(related), 3)
            self.assertTrue(all(m.REVIEW_SPEC.fullmatch(s) for s in related))
            self.assertFalse(m.checked_paths([spec], m.AUTOMATIC_FEATURE_PATHS))

    def test_torch_review_related_sources_do_not_expand_patch_scope(self):
        path = "app/src/main/java/com/example/control/DeviceActionExecutor.kt:377"
        related = m.related_review_specs(path)
        self.assertEqual(len(related), 3)
        self.assertIn("app/src/main/java/com/example/control/PhoneControlManager.kt:96", related)
        self.assertTrue(all(m.REVIEW_SPEC.fullmatch(spec) for spec in related))
        self.assertFalse(m.checked_paths([path.split(":")[0]]))
        self.assertEqual(m.related_review_specs("../private.kt"), [])
        self.assertEqual(m.related_review_specs("app/src/main/java/com/example/voice/MicLease.kt:10"), [])
    def test_quota_is_not_code_error(self):
        self.assertEqual(m.classify("provider-api","Gemini Telugu TTS FAIL HTTP 429"),"provider_credentials_billing_or_quota")
    def test_failed_acceptance_is_never_retried_alone(self):
        self.assertEqual(m.decision([{"category":"acceptance_evidence_required"}]),"report")
    def test_retry_only_transient(self):
        self.assertEqual(m.classify("build-and-verify","temporary failure in name resolution"),"transient_infrastructure")
        self.assertEqual(m.decision([{"category":"transient_infrastructure"}]),"retry")
        self.assertEqual(m.decision([{"category":"transient_infrastructure"},{"category":"regression_needs_diagnosis"}]),"report")
    def test_retry_is_single_attempt_and_strictly_transient(self):
        transient = {"category": "transient_infrastructure"}
        self.assertTrue(m.retry_eligible([transient], 1))
        self.assertFalse(m.retry_eligible([transient], 2))
        self.assertFalse(m.retry_eligible([transient], None))
        self.assertFalse(m.retry_eligible([], 1))
        for category in ("bounded_source_repair", "provider_credentials_billing_or_quota",
                         "signing_or_security_blocker", "logs_unavailable", "acceptance_evidence_required"):
            self.assertFalse(m.retry_eligible([transient, {"category": category}], 1))

    def test_security_failure_precedes_compiler_proposal(self):
        log = "e: file:///runner/app/src/main/java/com/example/ai/FinancialPulseEngine.kt:12:4 error\nSigning certificate mismatch"
        self.assertEqual(m.classify("build", log), "signing_or_security_blocker")

    def test_assertion_not_transient(self):
        self.assertEqual(m.classify("build-and-verify","AssertionError: device offline"),"technical_failure_needs_diagnosis")
    def test_explicit_compiler_failure(self):
        self.assertEqual(m.classify("build-and-verify","e: file:///x/app/src/main/java/com/example/voice/PreloadedAckPlayer.kt:12: unresolved"),"bounded_source_repair")
    def test_signature_failure(self):
        self.assertEqual(m.classify("build-and-verify","Signing certificate mismatch"),"signing_or_security_blocker")

    def test_exact_new_source_creation_scope(self):
        path = "app/src/main/java/com/example/ai/OwnerFeatureMath.kt"
        task = "Create feature source: " + path + " | Add a square helper"
        self.assertEqual(m.new_feature_target(task), path)
        self.assertIsNone(m.new_feature_target(task.replace("OwnerFeatureMath", "MicLease")))
        self.assertIsNone(m.new_feature_target(task.replace("/ai/", "/security/")))
        code = "package com.example.ai\n\ninternal object OwnerFeatureMath { fun square(n: Int) = n * n }\n"
        patch_text, paths = m.proposal_patch({"files": {path: code}}, {path: ""}, frozenset({path}), new_target=path)
        self.assertEqual(paths, [path])
        self.assertIn("new file mode 100644", patch_text)
        self.assertIn("--- /dev/null", patch_text)
        with self.assertRaises(ValueError):
            m.candidate_sources({"files": {path: code}}, {path: ""}, frozenset({path}))
        with tempfile.TemporaryDirectory() as directory:
            event_file = pathlib.Path(directory) / "event.json"
            event = {"repository": {"owner": {"login": "owner"}}, "sender": {"login": "owner"},
                     "ref": "main", "inputs": {"proposal_task": "JARVIS_FEATURE_EXECUTE: " + task}}
            event_file.write_text(m.json.dumps(event))
            with patch.dict(m.os.environ, {"JARVIS_AUTOMATIC_SCOPE": "1", "GITHUB_EVENT_PATH": str(event_file)}):
                self.assertEqual(m.authorized_new_feature(), path)
                event["sender"]["login"] = "other"
                event_file.write_text(m.json.dumps(event))
                self.assertIsNone(m.authorized_new_feature())
        for bad in (code.replace("n * n", "System.getenv(\"KEY\")"), code.replace("OwnerFeatureMath", "Other"),
                    code.replace("n * n", "java.io.File(\"x\")")):
            with self.assertRaises(ValueError):
                m.validate_new_feature(path, bad)
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            subprocess.run(["git", "init", "-q", directory], check=True)
            subprocess.run(["git", "-C", directory, "apply", "--check", "--index", "-"],
                           input=patch_text, text=True, check=True)
            subprocess.run(["git", "-C", directory, "apply", "--index", "-"],
                           input=patch_text, text=True, check=True)
            self.assertEqual((root / path).read_text(), code)
        eligible = "app/src/main/java/com/example/ai/CreatorIdentity.kt"
        self.assertIn(eligible + ":7:2", m.repair_task([{"category": "bounded_source_repair", "locations": [(eligible, 7, 2)]}]))
        self.assertEqual(m.repair_task([{"category": "bounded_source_repair", "locations": [("app/src/main/java/com/example/voice/MicLease.kt", 7, 2)]}]), "")

    def test_actual_apk_build_compiler_diagnosis(self):
        log = "e: file:///runner/app/src/main/java/com/example/ai/FinancialPulseEngine.kt:12:4 Unresolved reference hidden"
        self.assertEqual(m.classify("build", log), "bounded_source_repair")
        locations = m.compiler_locations(log)
        self.assertEqual(locations, [(m.REPAIR_FILE, 12, 4)])
        task = m.repair_task([{"category": "bounded_source_repair", "locations": locations}])
        self.assertIn("12:4", task)
        self.assertNotIn("hidden", task)

    def test_protected_and_mixed_failures_cannot_propose(self):
        good = {"category": "bounded_source_repair", "locations": [(m.REPAIR_FILE, 3, 2)]}
        protected = {"category": "bounded_source_repair", "locations": [("app/src/main/java/com/example/voice/MicLease.kt", 3, 2)]}
        self.assertEqual(m.repair_task([protected]), "")
        self.assertEqual(m.repair_task([good, protected]), "")
        self.assertEqual(m.repair_task([good, {"category": "provider_credentials_billing_or_quota", "locations": []}]), "")
        self.assertEqual(m.repair_task([{"category": "bounded_source_repair", "locations": []}]), "")
        self.assertEqual(m.classify("build", "HTTP 429"), "provider_credentials_billing_or_quota")

    def test_read_only_diagnosis_includes_test_and_protected_sources(self):
        protected = "app/src/main/java/com/example/voice/MicLease.kt"
        test = "app/src/test/java/com/example/ExampleTest.kt"
        log = f"e: file:///runner/{protected}:12:4 private message\ne: file:///runner/{test}:9: more private text"
        locations = m.compiler_locations(log)
        self.assertEqual(locations, [(protected, 12, 4), (test, 9, 0)])
        rows = [{"category": m.classify("build", log), "locations": locations}]
        self.assertEqual(m.repair_disposition(rows), "protected_or_out_of_scope_source_review")
        self.assertEqual(m.repair_task(rows), "")
        self.assertEqual(m.repair_disposition([{"category": "bounded_source_repair", "locations": [(m.REPAIR_FILE, 3, 0)]}]), "insufficient_or_mixed_source_evidence")
        self.assertEqual(m.repair_disposition([{"category": "bounded_source_repair", "locations": [(m.REPAIR_FILE, 3, 1)]}]), "owner_reviewed_utility_proposal")

    def test_multi_file_scope_and_candidate(self):
        second = "app/src/main/java/com/example/ai/OfflineUnitConverter.kt"
        self.assertTrue(m.checked_paths([m.REPAIR_FILE, second]))
        self.assertFalse(m.checked_paths([m.REPAIR_FILE, m.REPAIR_FILE]))
        self.assertFalse(m.checked_paths(["app/src/main/java/com/example/voice/MicLease.kt"]))
        rows = [{"category": "bounded_source_repair", "locations": [(m.REPAIR_FILE, 2, 1), (second, 3, 1)]}]
        self.assertIn("OfflineUnitConverter.kt:3:1", m.repair_task(rows))
        old = "package com.example.ai\n\ninternal object Example { val x = 1 }\n"
        new = old.replace("= 1", "= 2")
        sources = {m.REPAIR_FILE: old, second: old}
        self.assertEqual(m.candidate_sources({"files": {m.REPAIR_FILE: new, second: new}}, sources), {m.REPAIR_FILE: new, second: new})
        with self.assertRaises(ValueError):
            m.candidate_sources({"files": {"MicLease.kt": new}}, sources)
        with self.assertRaises(ValueError):
            m.candidate_sources({"files": {m.REPAIR_FILE: old}}, sources)
        with self.assertRaises(ValueError):
            m.candidate_sources({"files": {m.REPAIR_FILE: new.replace("internal object", "import java.io.File\ninternal object")}}, sources)
        self.assertEqual(m.severity("signing_or_security_blocker"), "critical")
        self.assertEqual(m.severity("bounded_source_repair"), "high")

    def test_bounded_proposal_refinement_and_receipt(self):
        old = "package com.example.ai\n\ninternal object Example { val x = 1 }\n"
        new = old.replace("= 1", "= 2")
        source = {m.REPAIR_FILE: old}
        candidate = {"files": {m.REPAIR_FILE: new}}
        calls = []
        def request(model, feedback):
            calls.append((model, feedback))
            return None if len(calls) == 1 else candidate
        result = m.refine_proposal(source, request, lambda patch: True)
        self.assertEqual(result["attempts"], 2)
        self.assertEqual(result["paths"], [m.REPAIR_FILE])
        self.assertEqual(result["patch_sha256"], m.hashlib.sha256(result["patch"].encode()).hexdigest())
        self.assertTrue(calls[1][1])
        self.assertEqual(source[m.REPAIR_FILE], old)

    def test_free_coding_network_route_retains_patch_validation(self):
        old = "package com.example.ai\n\ninternal object Example { val x = 1 }\n"
        source = {m.REPAIR_FILE: old}
        candidate = {"files": {m.REPAIR_FILE: old.replace("= 1", "= 2")}}
        result = m.refine_proposal(source, lambda route, feedback: candidate, lambda patch: True,
                                   models=("free-coding-network",))
        self.assertEqual(result["model"], "free-coding-network")
        self.assertEqual(result["paths"], [m.REPAIR_FILE])

    def test_refinement_stops_on_abstention_quota_or_invalid_candidate(self):
        from unittest.mock import Mock
        old = "package com.example.ai\n\ninternal object Example { val x = 1 }\n"
        source = {m.REPAIR_FILE: old}
        request = Mock(return_value={"files": {m.REPAIR_FILE: "bad"}})
        with self.assertRaises(ValueError):
            m.refine_proposal(source, request, lambda patch: True)
        self.assertEqual(request.call_count, 3)
        request = Mock(return_value={"files": {}})
        with self.assertRaises(ValueError):
            m.refine_proposal(source, request, lambda patch: True)
        self.assertEqual(request.call_count, 1)
        request = Mock(side_effect=RuntimeError("quota"))
        with self.assertRaises(RuntimeError):
            m.refine_proposal(source, request, lambda patch: True)
        self.assertEqual(request.call_count, 1)

    def test_refinement_fallback_is_bounded_and_check_only(self):
        from unittest.mock import Mock
        old = "package com.example.ai\n\ninternal object Example { val x = 1 }\n"
        source = {m.REPAIR_FILE: old}
        candidate = {"files": {m.REPAIR_FILE: old.replace("= 1", "= 2")}}
        request = Mock(side_effect=[m.ProposalUnavailable(), candidate])
        check = Mock(return_value=True)
        result = m.refine_proposal(source, request, check)
        self.assertEqual(result["attempts"], 2)
        self.assertEqual(result["model"], "gemini-3.1-flash-lite")
        check.assert_called_once()
        request = Mock(side_effect=m.ProposalUnavailable())
        with self.assertRaises(ValueError):
            m.refine_proposal(source, request, check)
        self.assertEqual(request.call_count, 2)

    def test_read_only_review_scope_and_response(self):
        path = "app/src/main/java/com/example/voice/MicLease.kt"
        listing = ("100644 blob " + "a"*40 + "\t" + path + "\0").encode()
        data = b"package com.example.voice\n" + b"// source line\n"*180
        with patch.object(m.subprocess, "check_output", side_effect=[listing, data]):
            excerpt = m.review_source_excerpt(path + ":100")
            self.assertEqual(excerpt["first_line"], 20)
            self.assertEqual(excerpt["last_line"], 180)
            self.assertEqual(excerpt["total_lines"], 181)
        for allowed in (".github/workflows/build-apk.yml", "tools/evo/repair_engine.py",
                        "app/src/main/AndroidManifest.xml", "gradle/libs.versions.toml",
                        "app/src/main/res/values/strings.xml"):
            self.assertIsNotNone(m.REVIEW_SPEC.fullmatch(allowed + ":1"))
            self.assertFalse(m.checked_paths([allowed], m.AUTOMATIC_FEATURE_PATHS))
            entry = ("100644 blob " + "a"*40 + "\t" + allowed + "\0").encode()
            with patch.object(m.subprocess, "check_output", side_effect=[entry, b"source line\n"]):
                self.assertEqual(m.review_source_excerpt(allowed)["path"], allowed)
        script = "ci/v113-expanded-runtime.sh"
        entry = ("100755 blob " + "a"*40 + "\t" + script + "\0").encode()
        with patch.object(m.subprocess, "check_output", side_effect=[entry, b"#!/bin/sh\n"]):
            self.assertEqual(m.review_source_excerpt(script)["path"], script)
        symlink = ("120000 blob " + "a"*40 + "\t" + script + "\0").encode()
        with patch.object(m.subprocess, "check_output", return_value=symlink):
            with self.assertRaises(ValueError):
                m.review_source_excerpt(script)
        for invalid in ("../secret.kt", ".github/secrets.yml", ".env", "local.properties", path + ":0", path + ":1:2"):
            with self.assertRaises(ValueError):
                m.review_source_excerpt(invalid)
        with patch.object(m.subprocess, "check_output", side_effect=[listing, b"AIza" + b"A"*35]):
            with self.assertRaises(ValueError):
                m.review_source_excerpt(path)
        with self.assertRaises(ValueError):
            m.validated_review({"files": {path: "replacement"}})
        self.assertEqual(m.validated_review({"review": "Inspect null handling."}), "Inspect null handling.")
        self.assertFalse(m.checked_paths([path]))

    def test_real_git_patch_and_reverse_contract(self):
        # No provider, credentials, network, or production checkout required.
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            def git(*args):
                return subprocess.check_output(["git", "-C", directory, *args], stderr=subprocess.STDOUT)
            git("init", "-q")
            git("config", "user.name", "QA fixture")
            git("config", "user.email", "qa@example.invalid")
            old = "package com.example.ai\n\ninternal object Example { val x = 1 }\n"
            allowed = sorted(m.REPAIR_FILES)
            for rel in allowed + ["ci/qa-recovery-policy.py"]:
                path = root / rel
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(old, encoding="utf-8")
            git("add", ".")
            git("commit", "-qm", "fixture")
            baseline = git("rev-parse", "HEAD").strip()
            for rel in allowed:
                (root / rel).write_text(old.replace("= 1", "= 2"), encoding="utf-8")
            git("add", *allowed)
            diff = git("diff", "--cached", "--binary")
            git("reset", "--hard", baseline.decode())
            patch_file = root / "candidate.diff"
            patch_file.write_bytes(diff)
            git("apply", "--check", "--index", str(patch_file))
            git("apply", "--index", str(patch_file))
            original = subprocess.check_output
            original_run = subprocess.run
            def scoped_out(args, **kwargs):
                return original(args, cwd=directory, **kwargs)
            def scoped_run(args, **kwargs):
                kwargs.setdefault("cwd", directory)
                return original_run(args, **kwargs)
            with patch.object(m.subprocess, "check_output", scoped_out), patch.object(m.subprocess, "run", scoped_run):
                self.assertEqual(sorted(m.validate_staged()), allowed)
                (root / "ci/qa-recovery-policy.py").write_text("tampered\n", encoding="utf-8")
                original(["git", "-C", directory, "add", "ci/qa-recovery-policy.py"])
                with self.assertRaises(SystemExit):
                    m.validate_staged()
                original(["git", "-C", directory, "restore", "--staged", "--worktree", "ci/qa-recovery-policy.py"])
                (root / allowed[0]).write_text(old.replace("internal object", "import java.io.File\ninternal object"), encoding="utf-8")
                original(["git", "-C", directory, "add", allowed[0]])
                with self.assertRaises(SystemExit):
                    m.validate_staged()
            git("reset", "--hard", baseline.decode())
            git("apply", "--index", str(patch_file))
            git("commit", "-qm", "verified fixture")
            reverse = git("diff", "HEAD", "HEAD^", "--", *allowed)
            patch_file.write_bytes(reverse)
            git("apply", "--check", "--index", str(patch_file))
            git("apply", "--index", str(patch_file))
            self.assertEqual(git("write-tree").strip(), git("rev-parse", baseline.decode() + "^{tree}").strip())
