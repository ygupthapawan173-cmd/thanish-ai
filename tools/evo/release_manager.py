"""PATCH 6: Autonomous DevOps, Atomic Candidate Commits, CI SHA Verification, and Safe Rollback."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import subprocess
import time
import urllib.request
from pathlib import Path
from typing import Dict, List, Optional

FORBIDDEN_STAGING_SUFFIXES = (
    ".jks",
    ".keystore",
    ".p12",
    ".pem",
    ".key",
    ".env",
)
FORBIDDEN_STAGING_NAMES = {"local.properties", "evo.env", "google-services.json"}

FAILED_CI_CONCLUSIONS = {"failure", "cancelled", "timed_out", "action_required", "stale"}
PENDING_CI_STATUSES = {"queued", "in_progress", "pending", "waiting", "requested"}


class ReleaseManager:
    def __init__(
        self,
        repo_root: Path,
        state_dir: Path,
        stable_branch: str = "v113-final-master-single-phase",
        dev_branch: str = "v113-autonomous-evolution",
        api_base: Optional[str] = None,
    ) -> None:
        self.repo_root = repo_root
        self.state_dir = state_dir
        self.state_dir.mkdir(parents=True, exist_ok=True)
        self.stable_branch = stable_branch
        self.dev_branch = dev_branch
        self.lkg_file = self.state_dir / "v1000_last_known_good.json"
        # Overridable only for isolated tests; production always talks to the real API.
        self.api_base = (api_base or os.environ.get("EVO_GITHUB_API_BASE", "https://api.github.com")).rstrip("/")

    def assert_push_target(self) -> str:
        """Refuse to ever push a candidate onto the protected stable history."""
        target = self.dev_branch.strip()
        if not target:
            raise RuntimeError("Refusing to push: dev branch is empty.")
        if target in {self.stable_branch, "main", "master", "v115-omega-brain"} or target.startswith("v113-final-master") or target.startswith("v1000-final-master"):
            raise RuntimeError(f"Refusing to push: '{target}' is a protected stable branch.")
        return target

    def _git(self, *args: str) -> str:
        res = subprocess.run(
            ["git", *args],
            cwd=self.repo_root,
            capture_output=True,
            text=True,
            check=True,
        )
        return res.stdout.strip()

    def current_head_sha(self) -> str:
        return self._git("rev-parse", "HEAD")

    def is_clean_worktree(self) -> bool:
        return not self._git("status", "--porcelain")

    def ensure_isolated_dev_branch(self) -> None:
        self.assert_push_target()
        branch = self._git("rev-parse", "--abbrev-ref", "HEAD")
        if branch == self.stable_branch:
            raise RuntimeError(
                f"Refusing autonomous operation on protected stable branch '{self.stable_branch}'."
            )
        if branch != self.dev_branch:
            if os.environ.get("EVO_ALLOW_BRANCH_SWITCH", "").lower() != "true":
                raise RuntimeError(
                    f"Autonomous operation must stay on '{self.dev_branch}', found '{branch}'. "
                    "Set EVO_ALLOW_BRANCH_SWITCH=true to permit switching."
                )
            self._git("checkout", self.dev_branch)

    def changed_files_since(self, base_sha: str) -> List[str]:
        """Return tracked files modified/added/deleted since base_sha plus untracked files."""
        diff = self._git("diff", "--name-only", base_sha)
        untracked = self._git("ls-files", "--others", "--exclude-standard")
        files = {line.strip() for line in diff.splitlines() if line.strip()}
        files.update(line.strip() for line in untracked.splitlines() if line.strip())
        ignored_prefixes = ("app/build/", ".gradle/", ".kotlin/", "build/")
        return sorted(f for f in files if f and not f.startswith(ignored_prefixes))

    def _assert_stageable(self, paths: List[str]) -> None:
        blocked = []
        for rel in paths:
            name = Path(rel).name
            if name in FORBIDDEN_STAGING_NAMES or rel.lower().endswith(FORBIDDEN_STAGING_SUFFIXES):
                blocked.append(rel)
        if blocked:
            raise RuntimeError(
                "Refusing to stage credential/signing material: " + ", ".join(sorted(blocked))
            )

    def commit_candidate_atomically(self, task_id: str, summary: str) -> str:
        self.ensure_isolated_dev_branch()
        status = self._git("status", "--porcelain")
        if not status:
            return self.current_head_sha()
        paths = [
            line[3:].split(" -> ")[-1].strip()
            for line in status.splitlines()
            if line[3:].strip()
        ]
        self._assert_stageable(paths)
        self._git("add", "-A")
        msg = f"evo({task_id}): {summary}"
        self._git("commit", "-m", msg)
        return self.current_head_sha()

    def rollback_candidate_commit(self, target_sha: str) -> str:
        self.ensure_isolated_dev_branch()
        self._git("reset", "--hard", target_sha)
        # Only generated source trees; provisioned assets/res must survive a rollback.
        self._git("clean", "-fd", "app/src/main/java", "app/src/test")
        return self.current_head_sha()

    def push_candidate(self) -> None:
        target = self.assert_push_target()
        self.ensure_isolated_dev_branch()
        self._git("push", "origin", f"HEAD:refs/heads/{target}")

    def rollback_to_last_known_good(self) -> Dict[str, object]:
        """Return the worktree to the recorded last-known-good commit, if it still exists."""
        self.ensure_isolated_dev_branch()
        if not self.lkg_file.exists():
            return {"rolled_back": False, "reason": "no last-known-good manifest recorded"}
        manifest = json.loads(self.lkg_file.read_text(encoding="utf-8"))
        sha = str(manifest.get("last_known_good_commit_sha") or "").strip()
        if not sha:
            return {"rolled_back": False, "reason": "last-known-good manifest has no commit SHA"}
        exists = subprocess.run(
            ["git", "cat-file", "-e", f"{sha}^{{commit}}"],
            cwd=self.repo_root,
            capture_output=True,
            text=True,
        )
        if exists.returncode != 0:
            return {"rolled_back": False, "reason": f"last-known-good commit {sha} is not present locally"}
        self._git("reset", "--hard", sha)
        self._git("clean", "-fd", "app/src/main/java", "app/src/test")
        return {"rolled_back": True, "commit_sha": sha, "restored_head": self.current_head_sha()}

    @staticmethod
    def sha256_file(path: Path) -> str:
        h = hashlib.sha256()
        with open(path, "rb") as f:
            for chunk in iter(lambda: f.read(65536), b""):
                h.update(chunk)
        return h.hexdigest()

    @staticmethod
    def verify_apk_signature(apksigner_bin: str, apk_path: Path) -> bool:
        if not apk_path.exists() or not Path(apksigner_bin).exists():
            return False
        res = subprocess.run(
            [apksigner_bin, "verify", "--verbose", str(apk_path)],
            capture_output=True,
            text=True,
        )
        return res.returncode == 0

    @staticmethod
    def is_exact_commit_ci_green(
        runs: List[Dict[str, str]],
        expected_sha: str,
        expected_workflow: str,
    ) -> bool:
        matching = [
            r
            for r in runs
            if r.get("head_sha") == expected_sha and r.get("workflow_name") == expected_workflow
        ]
        if not matching:
            return False
        if any(r.get("status") in PENDING_CI_STATUSES for r in matching):
            return False
        completed = [r for r in matching if r.get("status") == "completed"]
        if not completed:
            return False
        if any(r.get("conclusion") in FAILED_CI_CONCLUSIONS for r in completed):
            return False
        return all(r.get("conclusion") == "success" for r in completed)

    def fetch_github_workflow_runs(self, repo_slug: str, commit_sha: str) -> List[Dict[str, str]]:
        token = os.environ.get("GITHUB_TOKEN", "").strip()
        if not token:
            raise RuntimeError("GITHUB_TOKEN is required to query exact commit CI run status.")
        url = f"{self.api_base}/repos/{repo_slug}/actions/runs?head_sha={commit_sha}&per_page=50"
        req = urllib.request.Request(
            url=url,
            headers={
                "Authorization": f"Bearer {token}",
                "Accept": "application/vnd.github+json",
                "X-GitHub-Api-Version": "2022-11-28",
            },
        )
        with urllib.request.urlopen(req, timeout=30) as resp:
            payload = json.loads(resp.read().decode("utf-8"))
        return [
            {
                "id": str(r.get("id", "")),
                "head_sha": str(r.get("head_sha", "")),
                "workflow_name": str(r.get("name", "")),
                "status": str(r.get("status", "")),
                "conclusion": str(r.get("conclusion") or ""),
                "event": str(r.get("event", "")),
            }
            for r in payload.get("workflow_runs", [])
        ]

    def required_jobs_green(self, repo_slug: str, run_id: str, required_jobs: tuple[str, ...]) -> bool:
        if not run_id.isdigit():
            return False
        token = os.environ.get("GITHUB_TOKEN", "").strip()
        if not token:
            return False
        url = f"{self.api_base}/repos/{repo_slug}/actions/runs/{run_id}/jobs?filter=latest&per_page=100"
        req = urllib.request.Request(url, headers={
            "Authorization": f"Bearer {token}",
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
        })
        with urllib.request.urlopen(req, timeout=30) as resp:
            payload = json.loads(resp.read().decode("utf-8"))
        jobs = payload.get("jobs", [])
        return all(any(j.get("name") == name and j.get("status") == "completed"
                       and j.get("conclusion") == "success" for j in jobs)
                   for name in required_jobs)

    def wait_for_ci_green(
        self,
        repo_slug: str,
        commit_sha: str,
        workflow_name: str,
        timeout_sec: int = 2400,
        poll_sec: int = 30,
        required_jobs: tuple[str, ...] = (),
    ) -> bool:
        """Block until the exact commit SHA has a completed, fully successful workflow run."""
        deadline = time.monotonic() + max(60, timeout_sec)
        while time.monotonic() < deadline:
            runs = self.fetch_github_workflow_runs(repo_slug, commit_sha)
            matching = [
                r
                for r in runs
                if r.get("head_sha") == commit_sha and r.get("workflow_name") == workflow_name
            ]
            if any(
                r.get("status") == "completed" and r.get("conclusion") in FAILED_CI_CONCLUSIONS
                for r in matching
            ):
                return False
            if self.is_exact_commit_ci_green(runs, commit_sha, workflow_name):
                if not required_jobs:
                    return True
                return all(self.required_jobs_green(repo_slug, r["id"], required_jobs) for r in matching)
            time.sleep(max(10, poll_sec))
        return False

    def record_last_known_good(
        self,
        commit_sha: str,
        version_code: int,
        apk_path: Optional[Path] = None,
        output_file: Optional[Path] = None,
    ) -> Dict[str, object]:
        manifest = {
            "baseline": "V1000",
            "last_known_good_commit_sha": commit_sha,
            "last_known_good_version_code": version_code,
            "apk_path": str(apk_path) if apk_path else None,
            "apk_sha256": self.sha256_file(apk_path) if apk_path and apk_path.exists() else None,
            "android_rollback_note": (
                "Android enforces versionCode >= installed versionCode and matching signing certificate; "
                "production signing remains exclusively with the owner."
            ),
        }
        target = output_file or self.lkg_file
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(manifest, indent=2, sort_keys=True), encoding="utf-8")
        return manifest


def main() -> None:
    parser = argparse.ArgumentParser(description="JARVIS V1000 Release & Artifact Checksum Manager")
    parser.add_argument("--repo-root", required=True)
    parser.add_argument("--apk-dir", required=True)
    parser.add_argument("--commit-sha", required=True)
    parser.add_argument("--state-file", required=True)
    parser.add_argument("--version-code", type=int, default=1000)
    args = parser.parse_args()

    apk_dir = Path(args.apk_dir)
    apks = sorted(apk_dir.glob("*.apk")) if apk_dir.exists() else []
    apk_path = apks[0] if apks else None
    rm = ReleaseManager(repo_root=Path(args.repo_root), state_dir=Path(args.state_file).parent)
    manifest = rm.record_last_known_good(
        commit_sha=args.commit_sha,
        version_code=args.version_code,
        apk_path=apk_path,
        output_file=Path(args.state_file),
    )
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    main()
