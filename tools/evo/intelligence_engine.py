"""PATCH 2: Repository-Aware Self-Learning, Code Indexing, and Prompt-Injection Sanitization."""

from __future__ import annotations

import hashlib
import json
import re
from pathlib import Path
from typing import Dict, List, Optional, Tuple

INJECTION_PATTERNS = [
    re.compile(r"ignore\s+(all\s+)?(previous|prior|above)\s+instructions", re.IGNORECASE),
    re.compile(r"(system\s*prompt|developer\s*override|bypass\s+safety|disable\s+guard)", re.IGNORECASE),
    re.compile(r"<\s*(script|system|tool_call|assistant)", re.IGNORECASE),
]

RETIRED_PROVIDER_PATTERNS = [
    re.compile(r"\b(sherpa[-_]?onnx|syspin|kokoro|kitten[-_]?tts|porcupine|snowboy)\b", re.IGNORECASE),
]

SYMBOL_REGEX = re.compile(
    r"^\s*(?:private\s+|internal\s+|public\s+|open\s+|abstract\s+|sealed\s+|data\s+|suspend\s+)*"
    r"(?:class|object|interface|fun)\s+([A-Za-z0-9_]+)"
)
IMPORT_REGEX = re.compile(r"^\s*import\s+([A-Za-z0-9_.]+)")


def sanitize_untrusted_text(text: str, max_chars: int = 12000) -> Tuple[str, List[str]]:
    findings: List[str] = []
    cleaned_lines: List[str] = []
    for line in text[:max_chars].splitlines():
        if any(pat.search(line) for pat in INJECTION_PATTERNS):
            findings.append(line.strip()[:160])
            cleaned_lines.append("[REDACTED_UNTRUSTED_INSTRUCTION]")
        else:
            cleaned_lines.append(line)
    return "\n".join(cleaned_lines), findings


class RepoIntelligenceEngine:
    def __init__(self, repo_root: Path, state_dir: Path) -> None:
        self.repo_root = repo_root
        self.state_dir = state_dir
        self.state_dir.mkdir(parents=True, exist_ok=True)
        self.index_file = self.state_dir / "v1000_semantic_index.json"
        self.kb_file = self.state_dir / "verified_engineering_kb.json"

    def scan_repository(self, changed_files: Optional[List[str]] = None) -> Dict[str, object]:
        main_root = self.repo_root / "app" / "src" / "main"
        kt_files: List[str] = []
        if main_root.exists():
            kt_files = sorted(
                str(p.relative_to(self.repo_root)) for p in main_root.rglob("*.kt")
            )

        changed_set = set(changed_files or [])
        prioritized = sorted(kt_files, key=lambda rel: (0 if rel in changed_set else 1, rel))

        previous_index = self._load_json(self.index_file, default={"files": {}})
        prev_files = previous_index.get("files", {})
        updated_files: Dict[str, Dict[str, object]] = {}
        symbols_map: Dict[str, List[str]] = {}
        retired_hits: List[str] = []

        for rel in prioritized:
            full_path = self.repo_root / rel
            if not full_path.exists():
                continue
            raw_bytes = full_path.read_bytes()
            digest = hashlib.sha256(raw_bytes).hexdigest()

            if (rel in prev_files and prev_files[rel].get("sha256") == digest
                    and "retired_provider_warnings" in prev_files[rel]):
                entry = prev_files[rel]
            else:
                text = raw_bytes.decode("utf-8", errors="ignore")
                syms: List[str] = []
                imports: List[str] = []
                file_warnings: List[str] = []
                for line in text.splitlines():
                    m_sym = SYMBOL_REGEX.match(line)
                    if m_sym:
                        syms.append(m_sym.group(1))
                    m_imp = IMPORT_REGEX.match(line)
                    if m_imp:
                        imports.append(m_imp.group(1))
                    for rpat in RETIRED_PROVIDER_PATTERNS:
                        if rpat.search(line):
                            file_warnings.append(f"{rel}: {line.strip()[:120]}")
                entry = {"sha256": digest, "symbols": syms, "imports": imports,
                         "retired_provider_warnings": file_warnings}

            retired_hits.extend(entry["retired_provider_warnings"])
            updated_files[rel] = entry
            symbols_map[rel] = list(entry.get("symbols", []))

        index_payload = {
            "baseline": "V1000",
            "kotlin_file_count": len(kt_files),
            "prioritized_files": prioritized,
            "files": updated_files,
            "retired_provider_warnings": retired_hits,
        }
        self._write_json(self.index_file, index_payload)
        return {
            "kotlin_file_count": len(kt_files),
            "prioritized_files": prioritized,
            "symbols": symbols_map,
            "retired_provider_warnings": retired_hits,
        }

    def audit_gradle_dependencies(self) -> Dict[str, object]:
        findings: List[str] = []
        for rel in ("app/build.gradle.kts", "gradle/libs.versions.toml"):
            p = self.repo_root / rel
            if not p.exists():
                findings.append(f"Missing expected build file: {rel}")
                continue
            txt = p.read_text(encoding="utf-8", errors="ignore")
            dynamic = re.search(r"[\"'][A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[^\"']*\+[\"']", txt)
            if dynamic:
                findings.append(f"Dynamic '+' dependency version detected in {rel}: {dynamic.group(0)}")
            for rpat in RETIRED_PROVIDER_PATTERNS:
                if rpat.search(txt):
                    findings.append(f"Retired voice dependency reference in {rel}: {rpat.pattern}")
        return {"ok": len(findings) == 0, "findings": findings}

    def record_outcome(
        self,
        error_signature: str,
        fix_patch_summary: str,
        verified_green: bool,
        commit_sha: Optional[str] = None,
    ) -> None:
        kb = self._load_json(self.kb_file, default={"outcomes": {}})
        outcomes = kb.setdefault("outcomes", {})
        rec = outcomes.get(
            error_signature,
            {"verified_fixes": [], "failed_attempts": 0, "last_green_sha": None},
        )
        if verified_green:
            if not commit_sha or not re.fullmatch(r"[a-f0-9]{40}", commit_sha):
                raise ValueError("Verified learning requires an exact commit SHA")
            if fix_patch_summary not in rec["verified_fixes"]:
                rec["verified_fixes"].append(fix_patch_summary)
            if commit_sha:
                rec["last_green_sha"] = commit_sha
        else:
            rec["failed_attempts"] = int(rec.get("failed_attempts", 0)) + 1
        outcomes[error_signature] = rec
        self._write_json(self.kb_file, kb)

    def lookup_verified_fixes(self, error_signature: str) -> List[str]:
        kb = self._load_json(self.kb_file, default={"outcomes": {}})
        rec = kb.get("outcomes", {}).get(error_signature, {})
        return list(rec.get("verified_fixes", []))

    @staticmethod
    def select_model(available_models: List[Dict[str, object]], prefer_free: bool = True) -> Optional[str]:
        eligible = [
            m
            for m in available_models
            if m.get("available", True)
            and int(m.get("remaining_rpm", 1)) > 0
            and int(m.get("remaining_rpd", 1)) > 0
        ]
        if not eligible:
            return None
        eligible.sort(
            key=lambda m: (
                0 if (prefer_free and bool(m.get("is_free", False))) else 1,
                int(m.get("tier_rank", 10)),
            )
        )
        return str(eligible[0]["name"])

    @staticmethod
    def _load_json(path: Path, default: Dict[str, object]) -> Dict[str, object]:
        if not path.exists():
            return default
        try:
            loaded = json.loads(path.read_text(encoding="utf-8"))
        except (json.JSONDecodeError, OSError):
            return default
        return loaded if isinstance(loaded, dict) else default

    @staticmethod
    def _write_json(path: Path, payload: Dict[str, object]) -> None:
        tmp = path.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(payload, indent=2, sort_keys=True), encoding="utf-8")
        tmp.replace(path)
