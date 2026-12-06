import unittest
from upgrade_review_response import parse_findings, run_codex_json, authorized_codex
from unittest.mock import patch

class ReviewResponseTest(unittest.TestCase):
    def setUp(self):
        self.finding = {"severity": "high", "description": "Lifecycle bug"}
    def test_object(self):
        self.assertEqual(parse_findings({"findings": [self.finding]}), [self.finding])
    def test_array(self):
        self.assertEqual(parse_findings([self.finding]), [self.finding])
    def test_empty(self):
        self.assertEqual(parse_findings({"findings": []}), [])
        self.assertEqual(parse_findings([]), [])
    def test_malformed(self):
        for value in (None, 1, "error", {}, {"findings": None}, {"findings": {}}, ["error"], [{}], [{"severity": "high", "description": ""}]):
            with self.subTest(value=value):
                with self.assertRaises(ValueError):
                    parse_findings(value)
    def test_unauthorized_runner_never_executes(self):
        with patch.dict("os.environ", {"JARVIS_CODEX_RUNNER": "false"}), patch("subprocess.run") as run:
            with self.assertRaisesRegex(RuntimeError, "not authorized"):
                run_codex_json("test", {})
            run.assert_not_called()
    def test_api_key_login_is_rejected(self):
        from subprocess import CompletedProcess
        with patch.dict("os.environ", {"JARVIS_CODEX_RUNNER": "true"}), patch("shutil.which", return_value="/usr/bin/codex"), patch("subprocess.run", return_value=CompletedProcess([], 0, "Logged in using an API key", "")) as run:
            with self.assertRaisesRegex(RuntimeError, "ChatGPT-authenticated"):
                run_codex_json("test", {})
            self.assertEqual(run.call_count, 1)
    def test_auth_probe_does_not_execute_generation_or_pass_secret_env(self):
        from subprocess import CompletedProcess
        with patch.dict("os.environ", {"JARVIS_CODEX_RUNNER": "true", "OPENAI_API_KEY": "test-only", "GH_TOKEN": "test-only"}), patch("shutil.which", return_value="/usr/bin/codex"), patch("subprocess.run", return_value=CompletedProcess([], 0, "Logged in using ChatGPT", "")) as run:
            cli, env = authorized_codex()
            self.assertEqual(cli, "/usr/bin/codex")
            self.assertNotIn("OPENAI_API_KEY", env)
            self.assertNotIn("GH_TOKEN", env)
            self.assertEqual(run.call_count, 1)
            self.assertEqual(run.call_args.args[0], [cli, "login", "status"])
    def test_limit(self):
        self.assertEqual(len(parse_findings([self.finding] * 6)), 5)

class RepairGuardTest(unittest.TestCase):
    def exercise(self, file_name, patches):
        import os
        import pathlib
        import runpy
        import sys
        import tempfile
        from subprocess import CompletedProcess
        script = pathlib.Path(__file__).resolve().with_name("immediate-qa-repair.py")
        old_cwd = pathlib.Path.cwd()
        with tempfile.TemporaryDirectory() as directory:
            try:
                os.chdir(directory)
                source = pathlib.Path("app/src/main/java/com/example/ai") / file_name
                source.parent.mkdir(parents=True)
                original = 'fun answer(): Int = "42"\n'
                source.write_text(original)
                log = pathlib.Path("build.log")
                log.write_text("e: file:///checkout/" + source.as_posix() + ":1: Type mismatch\n")
                result_path = pathlib.Path("repair-output.txt")
                result_path.touch()
                with patch.dict(os.environ, {
                    "JARVIS_CODEX_RUNNER": "true", "JARVIS_CODEX_REPAIR": "true",
                    "JARVIS_REPAIR_NARROW_SCOPE": "false",
                    "GITHUB_STEP_SUMMARY": os.devnull, "GITHUB_OUTPUT": str(result_path)
                }), patch.object(sys, "argv", [str(script), str(log)]), patch(
                    "upgrade_review_response.run_codex_json", return_value={"patches": patches}
                ) as provider, patch("subprocess.run", return_value=CompletedProcess([], 0)):
                    try:
                        runpy.run_path(str(script), run_name="__main__")
                    except SystemExit as exc:
                        self.assertEqual(exc.code, 0)
                    return source.read_text(), result_path.read_text(), provider.call_count
            finally:
                os.chdir(old_cwd)

    def test_bounded_repair_changes_only_exact_source(self):
        path = "app/src/main/java/com/example/ai/Example.kt"
        source, output, calls = self.exercise("Example.kt", [{
            "path": path, "old": 'fun answer(): Int = "42"', "new": "fun answer(): Int = 42"
        }])
        self.assertEqual(source, "fun answer(): Int = 42\n")
        self.assertIn("changed=true", output)
        self.assertEqual(calls, 1)

    def test_protected_file_never_reaches_provider(self):
        source, output, calls = self.exercise("MicLease.kt", [])
        self.assertEqual(source, 'fun answer(): Int = "42"\n')
        self.assertEqual(output, "")
        self.assertEqual(calls, 0)

    def test_nonmatching_patch_cannot_change_source(self):
        source, output, calls = self.exercise("Example.kt", [{
            "path": "app/src/main/java/com/example/ai/Example.kt",
            "old": "not present", "new": "fun answer(): Int = 42"
        }])
        self.assertEqual(source, 'fun answer(): Int = "42"\n')
        self.assertEqual(output, "")
        self.assertEqual(calls, 1)

if __name__ == "__main__":
    unittest.main()
