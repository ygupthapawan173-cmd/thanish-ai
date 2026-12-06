"""PATCH 8: Autonomous Future Intelligence and Controlled Feature Discovery."""

from __future__ import annotations

import hashlib
import json
import re
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Dict, List, Optional, Set

from tools.evo.coding_network import CodingNetwork
from tools.evo.intelligence_engine import sanitize_untrusted_text

RESTRICTED_KEYWORDS = re.compile(
    r"\b(keystore|signing|AndroidManifest|RECORD_AUDIO|SYSTEM_ALERT_WINDOW|"
    r"v1000-final-master|security_qa_gate|bypass|disable\s+guard)\b",
    re.IGNORECASE,
)


@dataclass
class FeatureProposal:
    proposal_id: str
    title: str
    rationale: str
    acceptance_criteria: List[str]
    from_owner_command: bool
    usefulness: float
    feasibility: float
    quota_cost_penalty: float

    def score(self) -> float:
        base = (self.usefulness * 0.45) + (self.feasibility * 0.40) - (self.quota_cost_penalty * 0.15)
        return round(base + (10.0 if self.from_owner_command else 0.0), 4)


class FutureIntelligenceEngine:
    def __init__(self, state_dir: Path, adapter: Optional[object] = None) -> None:
        self.state_dir = state_dir
        self.state_dir.mkdir(parents=True, exist_ok=True)
        self.proposals_file = self.state_dir / "feature_proposals.json"
        # Feature implementation is coding: it must never consume Gemini quota.
        self.adapter = adapter or CodingNetwork(state_dir=state_dir)

    def load_proposals(self) -> List[FeatureProposal]:
        if not self.proposals_file.exists():
            return []
        raw = json.loads(self.proposals_file.read_text(encoding="utf-8"))
        return [FeatureProposal(**item) for item in raw]

    def save_proposals(self, proposals: List[FeatureProposal]) -> None:
        self.proposals_file.write_text(
            json.dumps([asdict(p) for p in proposals], indent=2, ensure_ascii=False),
            encoding="utf-8",
        )

    def register_owner_command(self, command_text: str) -> FeatureProposal:
        clean_cmd, injection_findings = sanitize_untrusted_text(command_text, max_chars=2000)
        # Restricted tokens must be checked on the raw command too: sanitization redacts
        # some of them, and a redacted command must be refused rather than accepted.
        if injection_findings or RESTRICTED_KEYWORDS.search(command_text):
            raise PermissionError(
                "Owner command touches restricted security, permission, signing, or protected-branch controls; requires manual human execution."
            )
        pid = "owner-" + hashlib.sha256(clean_cmd.lower().encode("utf-8")).hexdigest()[:12]
        proposal = FeatureProposal(
            proposal_id=pid,
            title=clean_cmd[:120],
            rationale="Explicit owner feature directive on V1000 baseline.",
            acceptance_criteria=[
                "Compiles cleanly on V1000 candidate branch",
                "Unit tests added and passing",
                "Protected voice, mic, and wake-word invariants remain intact",
            ],
            from_owner_command=True,
            usefulness=1.0,
            feasibility=0.85,
            quota_cost_penalty=0.1,
        )
        existing = [p for p in self.load_proposals() if p.proposal_id != pid]
        existing.append(proposal)
        self.save_proposals(existing)
        return proposal

    def discover_proactive_candidates(self, codebase_summary: Dict[str, object]) -> List[FeatureProposal]:
        sys_prompt = (
            "You are the JARVIS V1000 Principal Feature Architect. "
            "Propose at most 2 high-value, low-risk improvements strictly compatible with V1000. "
            "Never propose resurrecting removed voice engines, changing permissions, or altering signing/security guards. "
            "Return ONLY a JSON array of objects with keys: title, rationale, acceptance_criteria (list), usefulness (0-1), feasibility (0-1), quota_cost_penalty (0-1)."
        )
        user_prompt = (
            f"V1000 Kotlin file count: {codebase_summary.get('kotlin_file_count', 0)}\n"
            f"Sample modules: {json.dumps(list(codebase_summary.get('symbols', {}).keys())[:40])}"
        )
        resp = self.adapter.generate(system_instruction=sys_prompt, user_prompt=user_prompt, temperature=0.2, max_output_tokens=1500)
        clean_json, _ = sanitize_untrusted_text(resp.text, max_chars=6000)
        clean_json = re.sub(r"^```(?:json)?\s*", "", clean_json.strip())
        clean_json = re.sub(r"\s*```$", "", clean_json)
        try:
            parsed = json.loads(clean_json)
        except (json.JSONDecodeError, TypeError):
            return []
        if not isinstance(parsed, list):
            return []

        discovered: List[FeatureProposal] = []
        for item in parsed[:2]:
            title = str(item.get("title", "")).strip()
            if not title or RESTRICTED_KEYWORDS.search(title):
                continue
            pid = "auto-" + hashlib.sha256(title.lower().encode("utf-8")).hexdigest()[:12]
            discovered.append(
                FeatureProposal(
                    proposal_id=pid,
                    title=title[:120],
                    rationale=str(item.get("rationale", ""))[:500],
                    acceptance_criteria=[str(x) for x in item.get("acceptance_criteria", [])][:5],
                    from_owner_command=False,
                    usefulness=max(0.0, min(1.0, float(item.get("usefulness", 0.5)))),
                    feasibility=max(0.0, min(1.0, float(item.get("feasibility", 0.5)))),
                    quota_cost_penalty=max(0.0, min(1.0, float(item.get("quota_cost_penalty", 0.2)))),
                )
            )
        return discovered

    def find_proposal(self, proposal_id: str) -> Optional[FeatureProposal]:
        for proposal in self.load_proposals():
            if proposal.proposal_id == proposal_id:
                return proposal
        return None

    def implement_feature(self, proposal: FeatureProposal, codebase_summary: Dict[str, object]) -> str:
        """Ask the coding model for a reviewable unified diff that implements one proposal."""
        if RESTRICTED_KEYWORDS.search(proposal.title):
            raise PermissionError(
                "Proposal touches restricted security, permission, signing, or protected-branch controls."
            )
        files = list(codebase_summary.get("prioritized_files", []))[:60]
        sys_prompt = (
            "You are a Principal Android & Kotlin Engineer on JARVIS V1000. "
            "Return ONLY a minimal unified git diff (`diff --git ...`) implementing the requested feature. "
            "Rules: use only existing V1000 classes and APIs, add or update unit tests, "
            "never restore retired voice providers, never change permissions or signing, "
            "never weaken tests or CI guards."
        )
        user_prompt = (
            f"Feature: {proposal.title}\nRationale: {proposal.rationale}\n"
            "Acceptance criteria:\n- " + "\n- ".join(proposal.acceptance_criteria or ["Compiles and tests pass"]) + "\n\n"
            "Repository Kotlin files:\n" + "\n".join(files)
        )
        resp = self.adapter.generate(system_instruction=sys_prompt, user_prompt=user_prompt, temperature=0.1, max_output_tokens=4096)
        clean, _ = sanitize_untrusted_text(resp.text, max_chars=24000)
        idx = clean.find("diff --git ")
        return clean[idx:] if idx >= 0 else clean

    def select_daily_candidates(
        self,
        existing_titles: Set[str],
        max_daily_candidates: int = 2,
    ) -> List[FeatureProposal]:
        normalized_existing = {t.strip().lower() for t in existing_titles}
        proposals = self.load_proposals()
        filtered: List[FeatureProposal] = []
        seen: Set[str] = set()
        for p in proposals:
            norm = p.title.strip().lower()
            if norm in normalized_existing or norm in seen:
                continue
            if p.feasibility < 0.45 or RESTRICTED_KEYWORDS.search(p.title):
                continue
            seen.add(norm)
            filtered.append(p)
        filtered.sort(key=lambda p: p.score(), reverse=True)
        return filtered[:max_daily_candidates]
