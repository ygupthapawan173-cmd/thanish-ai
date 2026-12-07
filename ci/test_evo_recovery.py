"""End-to-end (isolated, non-production) CI failure detection and recovery tests.

A local HTTP server impersonates the GitHub Actions runs API, and throwaway git
repositories stand in for the candidate branch. Nothing here touches the network,
the real repository, or any production release.
"""

import json
import os
import subprocess
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from unittest import mock

from tools.evo.release_manager import ReleaseManager

WORKFLOW = "JARVIS V1000 Autonomous Evolution Candidate Gate"
DEV_BRANCH = "v113-autonomous-evolution"
STABLE_BRANCH = "v113-final-master-single-phase"


class _RunsHandler(BaseHTTPRequestHandler):
    runs = []
    requests = []
    jobs = []

    def do_GET(self):  # noqa: N802 - stdlib handler naming
        _RunsHandler.requests.append(self.path)
        payload = {"jobs": _RunsHandler.jobs} if "/jobs?" in self.path else {"workflow_runs": _RunsHandler.runs}
        body = json.dumps(payload).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_args):
        pass


class FakeCiServer:
    def __enter__(self):
        self.httpd = ThreadingHTTPServer(("127.0.0.1", 0), _RunsHandler)
        self.thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)
        self.thread.start()
        self.base = f"http://127.0.0.1:{self.httpd.server_address[1]}"
        return self

    def __exit__(self, *_exc):
        self.httpd.shutdown()
        self.httpd.server_close()
        return False


def _run(sha, status="completed", conclusion="success"):
    return {
        "id": 1,
        "head_sha": sha,
        "name": WORKFLOW,
        "status": status,
        "conclusion": conclusion,
        "event": "push",
    }


def _git(root: Path, *args: str) -> str:
    result = subprocess.run(
        ["git", "-C", str(root), "-c", "user.name=evo-test", "-c", "user.email=evo@test.local", *args],
        capture_output=True,
        text=True,
        check=True,
    )
    return result.stdout.strip()


class IsolatedRepo:
    def __init__(self, root: Path):
        self.root = root
        root.mkdir(parents=True, exist_ok=True)
        _git(root, "init", "-q")
        _git(root, "checkout", "-q", "-b", DEV_BRANCH)
        (root / "app" / "src" / "main" / "java").mkdir(parents=True, exist_ok=True)
        (root / "app" / "src" / "main" / "java" / "Main.kt").write_text("class Main\n", encoding="utf-8")
        _git(root, "add", "-A")
        _git(root, "commit", "-q", "-m", "initial")

    def head(self) -> str:
        return _git(self.root, "rev-parse", "HEAD")

    def commit_change(self, name: str = "Generated.kt", message: str = "candidate") -> str:
        target = self.root / "app" / "src" / "main" / "java" / name
        target.write_text("class Generated\n", encoding="utf-8")
        _git(self.root, "add", "-A")
        _git(self.root, "commit", "-q", "-m", message)
        return self.head()


class CiVerificationTest(unittest.TestCase):
    def setUp(self):
        self.repo_tmp = tempfile.TemporaryDirectory()
        self.state_tmp = tempfile.TemporaryDirectory()
        self.repo = IsolatedRepo(Path(self.repo_tmp.name) / "repo")
        self.sha = self.repo.head()
        self.manager = None

    def tearDown(self):
        self.repo_tmp.cleanup()
        self.state_tmp.cleanup()

    def _manager(self, base: str, dev_branch: str = DEV_BRANCH) -> ReleaseManager:
        return ReleaseManager(
            repo_root=self.repo.root,
            state_dir=Path(self.state_tmp.name),
            dev_branch=dev_branch,
            api_base=base,
        )

    def test_exact_sha_success_is_green(self):
        _RunsHandler.runs = [_run(self.sha)]
        with FakeCiServer() as server, mock.patch.dict(os.environ, {"GITHUB_TOKEN": "fake-token"}):
            manager = self._manager(server.base)
            self.assertTrue(manager.wait_for_ci_green("owner/repo", self.sha, WORKFLOW, timeout_sec=5))
            self.assertTrue(any("head_sha=" + self.sha in r for r in _RunsHandler.requests))

    def test_task_ci_cannot_reuse_another_stage(self):
        manager = self._manager("http://127.0.0.1")
        row = dict(_run(self.sha), id="20", head_sha=self.sha, workflow_name=WORKFLOW,
                   event="workflow_dispatch", head_branch=DEV_BRANCH, display_title="EVO task P1")
        with mock.patch.object(manager, "fetch_github_workflow_runs", return_value=[row]):
            self.assertIsNone(manager.find_task_ci_run("owner/repo", self.sha, WORKFLOW, "P2"))
            self.assertEqual("20", manager.find_task_ci_run("owner/repo", self.sha, WORKFLOW, "P1")["id"])
            self.assertIsNone(manager.find_task_ci_run("owner/repo", self.sha, WORKFLOW, "P1", "21"))

    def test_success_for_a_different_sha_is_not_green(self):
        _RunsHandler.runs = [_run("0" * 40)]
        with FakeCiServer() as server, mock.patch.dict(os.environ, {"GITHUB_TOKEN": "fake-token"}):
            runs = self._manager(server.base).fetch_github_workflow_runs("owner/repo", self.sha)
        self.assertFalse(
            ReleaseManager.is_exact_commit_ci_green(runs, self.sha, WORKFLOW)
        )

    def test_failed_exact_sha_stops_without_waiting_for_timeout(self):
        _RunsHandler.runs = [_run(self.sha, conclusion="failure")]
        with FakeCiServer() as server, mock.patch.dict(os.environ, {"GITHUB_TOKEN": "fake-token"}):
            manager = self._manager(server.base)
            self.assertFalse(manager.wait_for_ci_green("owner/repo", self.sha, WORKFLOW, timeout_sec=5))

    def test_newer_success_supersedes_historical_failure(self):
        first = dict(_run(self.sha, conclusion="failure"), id=1)
        second = dict(_run(self.sha), id=2)
        _RunsHandler.runs = [first, second]
        with FakeCiServer() as server, mock.patch.dict(os.environ, {"GITHUB_TOKEN": "fake-token"}):
            manager = self._manager(server.base)
            self.assertTrue(manager.wait_for_ci_green("owner/repo", self.sha, WORKFLOW))
            self.assertFalse(manager.confirmed_ci_failure("owner/repo", self.sha, WORKFLOW))

    def test_pending_and_cancelled_runs_are_not_green(self):
        for run in (_run(self.sha, status="in_progress", conclusion=""), _run(self.sha, conclusion="cancelled")):
            runs = [run]
            self.assertFalse(ReleaseManager.is_exact_commit_ci_green(runs, self.sha, WORKFLOW))

    def test_skipped_required_job_is_not_green(self):
        _RunsHandler.runs = [_run(self.sha)]
        _RunsHandler.jobs = [{"name": "required", "status": "completed", "conclusion": "skipped"}]
        with FakeCiServer() as server, mock.patch.dict(os.environ, {"GITHUB_TOKEN": "fake-token"}):
            manager = self._manager(server.base)
            self.assertFalse(manager.wait_for_ci_green("owner/repo", self.sha, WORKFLOW, required_jobs=("required",)))
            _RunsHandler.jobs[0]["conclusion"] = "success"
            self.assertTrue(manager.wait_for_ci_green("owner/repo", self.sha, WORKFLOW, required_jobs=("required",)))

    def test_only_confirmed_ci_failure_allows_recovery(self):
        with FakeCiServer() as server, mock.patch.dict(os.environ, {"GITHUB_TOKEN": "fake-token"}):
            manager = self._manager(server.base)
            _RunsHandler.runs = [_run(self.sha, conclusion="cancelled")]
            self.assertFalse(manager.confirmed_ci_failure("owner/repo", self.sha, WORKFLOW))
            _RunsHandler.runs = [_run(self.sha, conclusion="failure")]
            self.assertTrue(manager.confirmed_ci_failure("owner/repo", self.sha, WORKFLOW))
            _RunsHandler.runs.append(_run(self.sha))
            self.assertFalse(manager.confirmed_ci_failure("owner/repo", self.sha, WORKFLOW))

    def test_missing_token_is_refused_instead_of_guessing(self):
        with mock.patch.dict(os.environ, {"GITHUB_TOKEN": ""}):
            with self.assertRaises(RuntimeError):
                self._manager("https://api.github.com").fetch_github_workflow_runs("owner/repo", self.sha)


class RecoveryTest(unittest.TestCase):
    def setUp(self):
        self.repo_tmp = tempfile.TemporaryDirectory()
        self.state_tmp = tempfile.TemporaryDirectory()
        self.repo = IsolatedRepo(Path(self.repo_tmp.name) / "repo")
        self.manager = ReleaseManager(
            repo_root=self.repo.root, state_dir=Path(self.state_tmp.name)
        )

    def tearDown(self):
        self.repo_tmp.cleanup()
        self.state_tmp.cleanup()

    def test_candidate_rollback_restores_head_and_removes_generated_sources(self):
        base = self.repo.head()
        self.repo.commit_change()
        self.assertNotEqual(base, self.repo.head())
        self.manager.rollback_candidate_commit(base)
        self.assertEqual(base, self.repo.head())
        self.assertFalse((self.repo.root / "app" / "src" / "main" / "java" / "Generated.kt").exists())

    def test_last_known_good_rollback_recovers_a_bad_candidate(self):
        good = self.repo.head()
        self.manager.record_last_known_good(commit_sha=good, version_code=1000)
        self.repo.commit_change(name="Broken.kt", message="bad candidate")
        self.assertNotEqual(good, self.repo.head())

        result = self.manager.rollback_to_last_known_good()
        self.assertTrue(result["rolled_back"])
        self.assertEqual(good, self.repo.head())
        self.assertFalse((self.repo.root / "app" / "src" / "main" / "java" / "Broken.kt").exists())

    def test_last_known_good_rollback_refuses_a_missing_commit(self):
        self.manager.record_last_known_good(commit_sha="f" * 40, version_code=1000)
        result = self.manager.rollback_to_last_known_good()
        self.assertFalse(result["rolled_back"])
        self.assertIn("not present locally", result["reason"])

    def test_lkg_manifest_records_apk_checksum(self):
        apk = Path(self.state_tmp.name) / "candidate.apk"
        apk.write_bytes(b"apk-bytes")
        manifest = self.manager.record_last_known_good(
            commit_sha=self.repo.head(), version_code=1000, apk_path=apk
        )
        self.assertEqual(64, len(manifest["apk_sha256"]))
        self.assertIn("v1000_last_known_good.json", str(self.manager.lkg_file))

    def test_protected_branch_is_never_a_push_target(self):
        guard = ReleaseManager(
            repo_root=self.repo.root,
            state_dir=Path(self.state_tmp.name),
            dev_branch=STABLE_BRANCH,
        )
        with self.assertRaises(RuntimeError):
            guard.assert_push_target()

    def test_main_and_production_are_never_autonomous_push_targets(self):
        for branch in ("main", "master", "v115-omega-brain"):
            guard = ReleaseManager(self.repo.root, Path(self.state_tmp.name), dev_branch=branch)
            with self.assertRaises(RuntimeError):
                guard.assert_push_target()

    def test_main_opt_in_requires_verified_publication(self):
        guard = ReleaseManager(self.repo.root, Path(self.state_tmp.name), dev_branch="main")
        with mock.patch.dict(os.environ, {"EVO_ALLOW_MAIN_PUSH": "true"}):
            with self.assertRaises(RuntimeError):
                guard.assert_push_target()
            self.assertEqual("main", guard.assert_push_target(verified_publication=True))
        with mock.patch.dict(os.environ, {"EVO_ALLOW_MAIN_PUSH": "false"}):
            with self.assertRaises(RuntimeError):
                guard.assert_push_target(verified_publication=True)

    def test_candidate_commit_refuses_signing_material(self):
        (self.repo.root / "release.jks").write_bytes(b"fake-keystore")
        with self.assertRaises(RuntimeError):
            self.manager.commit_candidate_atomically("task-1", "attempt with signing key")

    def test_operation_on_protected_branch_is_refused(self):
        _git(self.repo.root, "checkout", "-q", "-B", STABLE_BRANCH)
        with self.assertRaises(RuntimeError):
            self.manager.ensure_isolated_dev_branch()


if __name__ == "__main__":
    unittest.main()
