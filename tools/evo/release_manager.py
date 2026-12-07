"""PATCH 6: Autonomous DevOps, Atomic Candidate Commits, CI SHA Verification, and Safe Rollback."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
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

    def assert_push_target(self, *, verified_publication: bool = False) -> str:
        """Main is permitted only by the separate verified, owner-authorized publication job."""
        target = self.dev_branch.strip()
        if not target:
            raise RuntimeError("Refusing to push: dev branch is empty.")
        if target == "main" and verified_publication and os.environ.get("EVO_ALLOW_MAIN_PUSH") == "true":
            return target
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

    def recover_failed_candidate(self, base_sha: str, candidate_sha: str) -> str:
        """Revert one isolated candidate without rewriting remote history; restart-safe."""
        self.ensure_isolated_dev_branch()
        target = self.assert_push_target()
        if not self.is_clean_worktree():
            raise RuntimeError("Recovery requires a clean worktree")
        if not all(re.fullmatch(r"[a-f0-9]{40}", sha) for sha in (base_sha, candidate_sha)):
            raise ValueError("Invalid recovery SHA")
        if base_sha == candidate_sha or self._git("rev-list", "--parents", "-n", "1", candidate_sha).split() != [candidate_sha, base_sha]:
            raise RuntimeError("Recovery requires one candidate commit on its recorded base")
        head = self.current_head_sha()
        remote = self._git("ls-remote", "--heads", "origin", f"refs/heads/{target}").split()
        remote_sha = remote[0] if remote else ""
        if head == candidate_sha:
            if remote_sha != candidate_sha:
                raise RuntimeError("Remote candidate changed; refusing recovery")
            try:
                self._git("revert", "--no-edit", candidate_sha)
            except subprocess.CalledProcessError:
                self._git("revert", "--abort")
                raise
            head = self.current_head_sha()
        if (self._git("rev-list", "--parents", "-n", "1", head).split() != [head, candidate_sha]
                or self._git("rev-parse", f"{head}^{{tree}}") != self._git("rev-parse", f"{base_sha}^{{tree}}")
                or remote_sha not in {candidate_sha, head}):
            raise RuntimeError("Recovery commit or remote history does not match recorded candidate")
        if remote_sha != head:
            self.push_candidate()
        return head

    def _api_json(self, path: str) -> object:
        token = os.environ.get("GITHUB_TOKEN", "").strip()
        if not token:
            raise RuntimeError("GITHUB_TOKEN is required")
        request = urllib.request.Request(self.api_base + path, headers={
            "Authorization": f"Bearer {token}",
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
        })
        with urllib.request.urlopen(request, timeout=30) as response:
            return json.load(response)

    def owner_queue_requests(self, repo_slug: str) -> List[Dict[str, object]]:
        if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repo_slug):
            raise ValueError("Invalid repository slug")
        owner = repo_slug.split("/")[0]
        results = []
        for page in range(1, 101):
            rows = self._api_json(f"/repos/{repo_slug}/issues/26/comments?per_page=100&page={page}")
            if not isinstance(rows, list):
                raise RuntimeError("Invalid queue response")
            for row in rows:
                if row.get("user", {}).get("login") != "github-actions[bot]":
                    continue
                body = row.get("body") or ""
                prefix = "JARVIS_OWNER_QUEUE_V1\n"
                if not body.startswith(prefix):
                    continue
                try:
                    receipt = json.loads(body[len(prefix):])
                    run_id = receipt["run_id"]
                    task = receipt["task"]
                    if type(run_id) is not int or run_id <= 0 or not isinstance(task, str):
                        continue
                    if hashlib.sha256(task.encode()).hexdigest() != receipt.get("task_sha256"):
                        continue
                    required = ("owner_feature_intake",) if receipt.get("mode") == "feature_execute" else ("propose", "proposal_preflight", "owner_queue_intake")
                    run = self._api_json(f"/repos/{repo_slug}/actions/runs/{run_id}")
                    if (run.get("event") != "workflow_dispatch" or run.get("head_branch") != "main"
                            or run.get("path", "").split("@")[0] != ".github/workflows/autonomous-self-upgrade.yml"
                            or run.get("actor", {}).get("login") != owner
                            or run.get("conclusion") != "success"
                            or not self.required_jobs_green(repo_slug, str(run_id), required)):
                        continue
                    results.append(receipt)
                except (ValueError, KeyError, TypeError):
                    continue
            if len(rows) < 100:
                return results
        raise RuntimeError("Queue pagination limit exceeded")

    def confirmed_ci_failure(self, repo_slug: str, commit_sha: str, workflow_name: str) -> bool:
        matching = [r for r in self.fetch_github_workflow_runs(repo_slug, commit_sha)
                    if r.get("head_sha") == commit_sha and r.get("workflow_name") == workflow_name]
        latest = self.latest_completed_run(matching)
        return latest is not None and latest.get("conclusion") == "failure"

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
    def latest_completed_run(runs: List[Dict[str, str]]) -> Optional[Dict[str, str]]:
        if not runs or any(r.get("status") != "completed" for r in runs):
            return None
        # GitHub IDs increase for new runs. Missing or tied IDs in older
        # receipts are accepted only if their conclusions agree.
        def order(row):
            value = str(row.get("id", ""))
            return int(value) if value.isdigit() else 0
        newest = max(order(row) for row in runs)
        latest = [row for row in runs if order(row) == newest]
        if len({row.get("conclusion") for row in latest}) != 1:
            return None
        return latest[0]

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
        latest = ReleaseManager.latest_completed_run(matching)
        return latest is not None and latest.get("conclusion") == "success"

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
                "display_title": str(r.get("display_title", "")),
                "head_branch": str(r.get("head_branch", "")),
            }
            for r in payload.get("workflow_runs", [])
        ]

    def find_task_ci_run(self, repo_slug: str, sha: str, workflow_name: str, label: str,
                         expected_run_id: Optional[str] = None) -> Optional[Dict[str, str]]:
        runs = [r for r in self.fetch_github_workflow_runs(repo_slug, sha)
                if r["head_sha"] == sha and r["workflow_name"] == workflow_name
                and r["event"] == "workflow_dispatch" and r["head_branch"] == self.dev_branch
                and r["display_title"] == "EVO task " + label
                and r["id"].isdigit() and (expected_run_id is None or r["id"] == expected_run_id)]
        return max(runs, key=lambda r: int(r["id"])) if runs else None

    def dispatch_task_ci(self, repo_slug: str, label: str) -> None:
        target = self.assert_push_target()
        if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repo_slug) or not re.fullmatch(r"[A-Za-z0-9_.-]{1,180}", label):
            raise ValueError("Invalid CI dispatch identity")
        token = os.environ.get("GITHUB_TOKEN", "").strip()
        if not token:
            raise RuntimeError("GITHUB_TOKEN is required")
        req = urllib.request.Request(
            f"{self.api_base}/repos/{repo_slug}/actions/workflows/autonomous-evolution.yml/dispatches",
            data=json.dumps({"ref": target, "inputs": {"task_id": label,
                             "verify_live_provider": "true", "build_candidate": "true"}}).encode(),
            headers={"Authorization": f"Bearer {token}", "Accept": "application/vnd.github+json",
                     "Content-Type": "application/json", "X-GitHub-Api-Version": "2022-11-28"},
            method="POST")
        with urllib.request.urlopen(req, timeout=30) as response:
            if response.status not in {200, 201, 202, 204}:
                raise RuntimeError("CI dispatch not acknowledged")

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
            latest = self.latest_completed_run(matching)
            if latest is not None:
                if latest.get("conclusion") != "success":
                    return False
                if not required_jobs:
                    return True
                return self.required_jobs_green(repo_slug, latest["id"], required_jobs)
            time.sleep(max(10, poll_sec))
        return False

    def verify_candidate_artifact(self, apk_dir: Path, commit_sha: str,
                                  aapt: str, apksigner: str,
                                  expected_version: Optional[int] = None) -> Dict[str, object]:
        if not re.fullmatch(r"[a-f0-9]{40}", commit_sha) or self.current_head_sha() != commit_sha:
            raise ValueError("Candidate APK must match the exact checked-out commit")
        apks = sorted(apk_dir.glob("*.apk"))
        if len(apks) != 1 or apks[0].is_symlink() or not apks[0].is_file() or apks[0].stat().st_size == 0:
            raise ValueError("Expected exactly one nonempty candidate APK")
        apk = apks[0]
        signature = subprocess.run([apksigner, "verify", "--verbose", "--print-certs", str(apk)],
                                   capture_output=True, text=True, check=True, timeout=120)
        cert = re.search(r"Signer #1 certificate SHA-256 digest: ([0-9a-fA-F]{64})", signature.stdout)
        if not cert:
            raise ValueError("Candidate signer fingerprint missing")
        badging = subprocess.run([aapt, "dump", "badging", str(apk)], capture_output=True,
                                 text=True, check=True, timeout=120).stdout
        package = re.search(r"(?m)^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'", badging)
        if not package or package[1] != "com.aistudio.pandubabu.omega.v19ultra":
            raise ValueError("Candidate application ID or version metadata mismatch")
        version = int(package[2])
        if version <= 1000 or version > 2100000000 or package[3] != f"V1000.{version - 1000}":
            raise ValueError("Invalid candidate version")
        if expected_version is not None and version != expected_version:
            raise ValueError("Candidate version does not match workflow run")
        if not re.search(r"(?m)^application-debuggable\b", badging):
            raise ValueError("Only non-production debug APKs may enter this candidate channel")
        return {"commit_sha": commit_sha, "version_code": version, "version_name": package[3],
                "application_id": package[1], "apk_name": apk.name, "apk_size_bytes": apk.stat().st_size,
                "apk_sha256": self.sha256_file(apk), "signer_sha256": cert[1].lower(),
                "signature_verified": True, "production_release": False}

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
    parser.add_argument("--version-code", type=int, default=None)
    parser.add_argument("--aapt", required=True)
    parser.add_argument("--apksigner", required=True)
    args = parser.parse_args()

    rm = ReleaseManager(repo_root=Path(args.repo_root), state_dir=Path(args.state_file).parent)
    expected = args.version_code
    if expected is None and os.environ.get("GITHUB_RUN_NUMBER"):
        expected = 1000 + int(os.environ["GITHUB_RUN_NUMBER"])
    manifest = rm.verify_candidate_artifact(Path(args.apk_dir), args.commit_sha,
                                            args.aapt, args.apksigner, expected)
    target = Path(args.state_file)
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp = target.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(manifest, indent=2, sort_keys=True), encoding="utf-8")
    os.replace(tmp, target)
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    main()
