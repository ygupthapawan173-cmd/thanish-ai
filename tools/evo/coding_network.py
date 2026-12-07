"""Provider-neutral free coding network: discovery, quota, health, fallback.

This module is the single authorised coding path. Gemini is deliberately absent:
conversation/voice keeps its own pipeline, while every coding request is routed
here. Only providers with a documented, official automation
interface are contacted, and only models proven to be free are selectable.

Nothing in this module purchases credits, bypasses rate limits, scrapes chat
UIs, or enables a paid model. When no free provider is available the call is
raised as :class:`CodingBlocked`, which callers checkpoint instead of guessing.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
import sys
import time
import urllib.error
import urllib.request
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Callable, Dict, List, Optional, Sequence, Tuple

UTC_DAY = "%Y-%m-%d"
# Bound live diagnostics even when a gateway advertises a large catalogue.
PROBE_MAX_MODELS = 6
PROBE_OUTPUT_TOKENS = 1024


class CodingBlocked(RuntimeError):
    """No eligible free provider exists; the task must checkpoint, not retry blindly."""

    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason
        self.checkpoint_required = True


class CodingDisabled(RuntimeError):
    """The requested operation is not permitted by policy (e.g. Gemini coding)."""


class CredentialFormatError(ValueError):
    """A configured token is not a valid bearer header value."""


class CatalogFormatError(ValueError):
    """The provider did not return a documented model catalogue."""


class AccessMode:
    OPENAI_COMPATIBLE = "openai_compatible"
    CLI = "cli"
    MANUAL_ONLY = "manual_only"


class SupportLevel:
    DOCUMENTED = "documented"
    UNVERIFIED = "unverified"
    MANUAL_ONLY = "manual_only"


@dataclass(frozen=True)
class FreeProvider:
    slug: str
    name: str
    access: str
    support: str
    base_url: str = ""
    auth_env: str = ""
    docs_url: str = ""
    keyless: bool = False
    free_model_suffixes: Tuple[str, ...] = ()
    note: str = ""
    models_url: str = ""

    @property
    def automated(self) -> bool:
        return self.access in (AccessMode.OPENAI_COMPATIBLE, AccessMode.CLI)

    @property
    def requires_key(self) -> bool:
        return self.automated and not self.keyless


# Official free model IDs. An environment allowlist cannot widen CLI eligibility.
OPENCODE_FREE_MODELS = (
    "opencode/deepseek-v4.1-flash-free",
    "opencode/mimo-v2.6-flash-free",
    "opencode/nemotron-3.5-lightning-free",
)

# The four audited cloud engines. "documented" means the official documentation
# publishes an automation interface; it is not a claim that a free quota exists.
PROVIDERS: Tuple[FreeProvider, ...] = (
    FreeProvider(
        slug="kilo",
        name="Kilo Code / Kilo Gateway",
        access=AccessMode.OPENAI_COMPATIBLE,
        support=SupportLevel.DOCUMENTED,
        base_url="https://ai-gateway.kilo.ai/api/v1",
        auth_env="KILO_API_KEY",
        docs_url="https://kilo.ai/docs/gateway/api-reference",
        keyless=True,
        free_model_suffixes=(":free",),
        note="Free models are tagged ':free'; anonymous access is IP rate-limited.",
    ),
    FreeProvider(
        slug="nvidia_nim",
        name="NVIDIA NIM",
        access=AccessMode.OPENAI_COMPATIBLE,
        support=SupportLevel.DOCUMENTED,
        base_url="https://integrate.api.nvidia.com/v1",
        auth_env="NVIDIA_API_KEY",
        docs_url="https://docs.nvidia.com/nim/large-language-models/latest/api-reference.html",
        note="OpenAI-compatible endpoint; only explicitly allowlisted free models are used.",
    ),
    FreeProvider(
        slug="aihubmix",
        name="AIHubMix",
        access=AccessMode.OPENAI_COMPATIBLE,
        support=SupportLevel.DOCUMENTED,
        base_url="https://aihubmix.com/v1",
        auth_env="AIHUBMIX_API_KEY",
        docs_url="https://docs.aihubmix.com/en/api/reference/openai-compatible/create-a-chat-completion",
        note="Pay-per-use gateway: blocked unless a model is explicitly allowlisted as free.",
    ),
    FreeProvider(
        slug="opencode_zen",
        name="OpenCode CLI",
        access=AccessMode.CLI,
        support=SupportLevel.DOCUMENTED,
        docs_url="https://opencode.ai/docs/cli/commands",
        keyless=True,
        note="Official keyless CLI; only the pinned free model IDs are eligible.",
    ),
)

PROVIDERS_BY_SLUG: Dict[str, FreeProvider] = {p.slug: p for p in PROVIDERS}

# Coding must never consume Gemini quota, even through a third-party gateway.
FORBIDDEN_MODEL_MARKERS: Tuple[str, ...] = ("gemini",)

CACHE_TTL_SEC = 900.0
MAX_CACHE_ENTRIES = 32


def _utc_day(now: float) -> str:
    return time.strftime(UTC_DAY, time.gmtime(now))


def _atomic_write(path: Path, payload: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(payload, encoding="utf-8")
    tmp.replace(path)


def _read_json(path: Path) -> dict:
    if not path.exists():
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}
    return data if isinstance(data, dict) else {}


def allowlisted_free_models() -> Dict[str, List[str]]:
    """Read ``EVO_FREE_MODEL_ALLOWLIST=provider:model,provider:model``.

    An allowlist is the only way to use a gateway whose free tier is not
    provable from the model id alone. Nothing is assumed free by default.
    """
    result: Dict[str, List[str]] = {}
    raw = os.environ.get("EVO_FREE_MODEL_ALLOWLIST", "").strip()
    for item in raw.split(","):
        item = item.strip()
        if not item or ":" not in item:
            continue
        slug, model = item.split(":", 1)
        slug, model = slug.strip(), model.strip()
        if slug in PROVIDERS_BY_SLUG and model and not is_forbidden_model(model):
            result.setdefault(slug, []).append(model)
    return result


def is_forbidden_model(model: str) -> bool:
    lowered = model.lower()
    return any(marker in lowered for marker in FORBIDDEN_MODEL_MARKERS)


def is_free_model(provider: FreeProvider, model: str, allowlist: Optional[Dict[str, List[str]]] = None) -> bool:
    """A model is eligible only when its free status is provable, never guessed."""
    if not provider.automated or is_forbidden_model(model):
        return False
    if provider.access == AccessMode.CLI:
        return model in OPENCODE_FREE_MODELS
    allow = (allowlist if allowlist is not None else allowlisted_free_models()).get(provider.slug, [])
    if model in allow:
        return True
    return any(model.endswith(suffix) for suffix in provider.free_model_suffixes)


@dataclass
class CodingResponse:
    provider: str
    model_used: str
    text: str
    latency_ms: float
    prompt_tokens: int = 0
    candidate_tokens: int = 0
    cached: bool = False


@dataclass
class QuotaState:
    window_day: str = ""
    used: int = 0
    limit: int = 40
    exhausted_until: float = 0.0
    last_reset: float = 0.0


class QuotaLedger:
    """Per-provider daily request budget with reset detection."""

    def __init__(self, path: Optional[Path] = None, default_limit: int = 40) -> None:
        self.path = path
        self.default_limit = default_limit
        self._state: Dict[str, QuotaState] = {}
        if path is not None:
            for slug, raw in _read_json(path).items():
                if isinstance(raw, dict):
                    self._state[slug] = QuotaState(
                        window_day=str(raw.get("window_day", "")),
                        used=int(raw.get("used", 0)),
                        limit=int(raw.get("limit", default_limit)),
                        exhausted_until=float(raw.get("exhausted_until", 0.0)),
                        last_reset=float(raw.get("last_reset", 0.0)),
                    )

    def _persist(self) -> None:
        if self.path is None:
            return
        payload = {slug: asdict(state) for slug, state in self._state.items()}
        _atomic_write(self.path, json.dumps(payload, indent=2, sort_keys=True))

    def _state_for(self, provider: FreeProvider, now: float) -> QuotaState:
        state = self._state.get(provider.slug) or QuotaState(limit=self.default_limit)
        day = _utc_day(now)
        if state.window_day != day:
            # A new UTC day is a real reset, not an inference.
            state = QuotaState(window_day=day, used=0, limit=state.limit or self.default_limit, last_reset=now)
            self._state[provider.slug] = state
            self._persist()
        return state

    def can_spend(self, provider: FreeProvider, now: float) -> bool:
        state = self._state_for(provider, now)
        return now >= state.exhausted_until and state.used < state.limit

    def remaining(self, provider: FreeProvider, now: float) -> int:
        state = self._state_for(provider, now)
        return max(0, state.limit - state.used)

    def spend(self, provider: FreeProvider, now: float) -> None:
        state = self._state_for(provider, now)
        state.used = min(state.limit, state.used + 1)
        self._persist()

    def observe_retry_after(self, provider: FreeProvider, seconds: float, now: float) -> None:
        state = self._state_for(provider, now)
        state.exhausted_until = max(state.exhausted_until, now + max(1.0, min(seconds, 86_400.0)))
        self._persist()

    def observe_headers(self, provider: FreeProvider, headers: Dict[str, str], now: float) -> None:
        remaining = headers.get("x-ratelimit-remaining-requests") or headers.get("x-ratelimit-remaining")
        if remaining is not None:
            try:
                state = self._state_for(provider, now)
                state.used = max(state.used, state.limit - int(float(remaining)))
                self._persist()
            except (TypeError, ValueError):
                pass
        reset = headers.get("x-ratelimit-reset-requests")
        if reset:
            seconds = _parse_retry_after(reset)
            if seconds is not None:
                self.observe_retry_after(provider, seconds, now)

    def snapshot(self, now: float) -> Dict[str, dict]:
        return {
            slug: {
                "remaining": self.remaining(PROVIDERS_BY_SLUG[slug], now),
                "limit": self._state_for(PROVIDERS_BY_SLUG[slug], now).limit,
                "window_day": self._state_for(PROVIDERS_BY_SLUG[slug], now).window_day,
            }
            for slug in PROVIDERS_BY_SLUG
            if PROVIDERS_BY_SLUG[slug].automated
        }


def _parse_retry_after(value: str) -> Optional[float]:
    try:
        return max(0.0, float(value.strip()))
    except (TypeError, ValueError):
        return None


@dataclass
class HealthState:
    ema_latency_ms: float = 0.0
    successes: int = 0
    failures: int = 0
    consecutive_failures: int = 0
    open_until: float = 0.0
    invalid_credential: bool = False
    last_detail: str = ""
    # Per-model malformed bodies are tracked separately from provider failures.
    model_defects: int = 0


class ProviderHealth:
    """Circuit breakers plus a deterministic latency/reliability score."""

    def __init__(self, path: Optional[Path] = None) -> None:
        self.path = path
        self._state: Dict[str, HealthState] = {}
        if path is not None:
            for slug, raw in _read_json(path).items():
                if isinstance(raw, dict):
                    self._state[slug] = HealthState(
                        ema_latency_ms=float(raw.get("ema_latency_ms", 0.0)),
                        successes=int(raw.get("successes", 0)),
                        failures=int(raw.get("failures", 0)),
                        consecutive_failures=int(raw.get("consecutive_failures", 0)),
                        open_until=float(raw.get("open_until", 0.0)),
                        invalid_credential=bool(raw.get("invalid_credential", False)),
                        last_detail=str(raw.get("last_detail", ""))[:200],
                        model_defects=int(raw.get("model_defects", 0)),
                    )

    def _persist(self) -> None:
        if self.path is None:
            return
        _atomic_write(self.path, json.dumps({k: asdict(v) for k, v in self._state.items()}, indent=2, sort_keys=True))

    def get(self, provider: FreeProvider) -> HealthState:
        return self._state.setdefault(provider.slug, HealthState())

    def available(self, provider: FreeProvider, now: float) -> bool:
        state = self.get(provider)
        return not state.invalid_credential and now >= state.open_until

    def score(self, provider: FreeProvider, now: float) -> float:
        state = self.get(provider)
        total = state.successes + state.failures + state.model_defects
        reliability = (state.successes + 1.0) / (total + 2.0)
        latency = state.ema_latency_ms if state.ema_latency_ms > 0 else 4_000.0
        latency_score = 1.0 / (1.0 + latency / 2_000.0)
        penalty = 0.35 if state.open_until > now else 0.0
        return round(reliability * 0.8 + latency_score * 0.2 - penalty, 4)

    def record_success(self, provider: FreeProvider, latency_ms: float) -> None:
        state = self.get(provider)
        state.successes += 1
        state.consecutive_failures = 0
        state.open_until = 0.0
        state.invalid_credential = False
        state.ema_latency_ms = latency_ms if state.ema_latency_ms <= 0 else (state.ema_latency_ms * 3 + latency_ms) / 4
        state.last_detail = "ok"
        self._persist()

    def record_failure(self, provider: FreeProvider, now: float, status: Optional[int], detail: str) -> None:
        state = self.get(provider)
        state.failures += 1
        state.consecutive_failures += 1
        state.last_detail = (detail or f"HTTP {status}")[:200]
        if status in (401, 403):
            state.invalid_credential = True
        if status == 429:
            state.open_until = now + 60.0
        elif status is None or status >= 500:
            state.open_until = now + 30.0 * (2 ** min(state.consecutive_failures - 1, 4))
        self._persist()

    def record_model_defect(self, provider: FreeProvider, detail: str) -> None:
        """A malformed body from one model must not open the provider circuit.

        The gateway itself may still be healthy: retrying the next proven-free
        model is correct, and the whole provider must not be blacked out for
        minutes because a single catalogue entry returns bad JSON.
        """
        state = self.get(provider)
        state.model_defects += 1
        state.last_detail = ("model defect: " + (detail or "malformed"))[:200]
        self._persist()

    def reset(self, provider: FreeProvider) -> None:
        self._state[provider.slug] = HealthState()
        self._persist()


class ResponseCache:
    """Session-local, prompt-free coding response cache.

    Keys are hashes; prompts and credentials are never written. Requests that
    look like they carry a secret bypass the cache entirely.
    """

    def __init__(self, capacity: int = MAX_CACHE_ENTRIES, ttl_sec: float = CACHE_TTL_SEC) -> None:
        self.capacity = capacity
        self.ttl_sec = ttl_sec
        self._entries: Dict[str, Tuple[float, CodingResponse]] = {}

    @staticmethod
    def _looks_sensitive(text: str) -> bool:
        lowered = text.lower()
        return any(marker in lowered for marker in ("api_key", "apikey", "password", "secret", "sk-", "aiza"))

    def key(self, system_instruction: str, user_prompt: str, temperature: float, max_tokens: int) -> Optional[str]:
        if self._looks_sensitive(system_instruction) or self._looks_sensitive(user_prompt):
            return None
        digest = hashlib.sha256()
        for part in (system_instruction, user_prompt, f"{temperature:.4f}", str(max_tokens)):
            digest.update(part.encode("utf-8"))
            digest.update(b"\x00")
        return digest.hexdigest()

    def get(self, key: Optional[str], now: float) -> Optional[CodingResponse]:
        if not key:
            return None
        entry = self._entries.get(key)
        if entry is None:
            return None
        stored_at, response = entry
        if now - stored_at > self.ttl_sec:
            self._entries.pop(key, None)
            return None
        return CodingResponse(**{**asdict(response), "cached": True})

    def put(self, key: Optional[str], response: CodingResponse, now: float) -> None:
        if not key:
            return
        self._entries[key] = (now, response)
        while len(self._entries) > self.capacity:
            oldest = min(self._entries, key=lambda k: self._entries[k][0])
            self._entries.pop(oldest, None)


class SingleFlight:
    """Cross-process guard enforcing one active coding inference request."""

    def __init__(self, path: Optional[Path], stale_after_sec: int = 1_800) -> None:
        self.path = path
        self.stale_after_sec = stale_after_sec

    def acquire(self, now: float) -> bool:
        if self.path is None:
            return True
        self.path.parent.mkdir(parents=True, exist_ok=True)
        try:
            fd = os.open(str(self.path), os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
        except FileExistsError:
            try:
                age = now - self.path.stat().st_mtime
            except OSError:
                return False
            if age < self.stale_after_sec:
                return False
            try:
                self.path.unlink()
            except OSError:
                return False
            return self.acquire(now)
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(str(now))
        return True

    def release(self) -> None:
        if self.path is None:
            return
        try:
            self.path.unlink()
        except OSError:
            pass


class UrllibTransport:
    def post_json(self, url: str, headers: Dict[str, str], payload: dict, timeout: int) -> Tuple[int, Dict[str, str], str]:
        request = urllib.request.Request(
            url=url,
            data=json.dumps(payload).encode("utf-8"),
            headers={"Content-Type": "application/json", **headers},
            method="POST",
        )
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return response.status, dict(response.headers.items()), response.read().decode("utf-8", "ignore")

    def get_json(self, url: str, headers: Dict[str, str], timeout: int) -> Tuple[int, Dict[str, str], str]:
        request = urllib.request.Request(url=url, headers=headers, method="GET")
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return response.status, dict(response.headers.items()), response.read().decode("utf-8", "ignore")


class CodingNetwork:
    """The one coding entry point. Gemini is unreachable from this class."""

    def __init__(
        self,
        state_dir: Optional[Path] = None,
        transport: Optional[object] = None,
        providers: Sequence[FreeProvider] = PROVIDERS,
        clock: Callable[[], float] = time.time,
        timeout_sec: int = 90,
    ) -> None:
        state_dir = Path(state_dir) if state_dir is not None else None
        self.providers = tuple(providers)
        self.transport = transport or UrllibTransport()
        self.clock = clock
        self.timeout_sec = timeout_sec
        self.quota = QuotaLedger(state_dir / "coding_quota.json" if state_dir else None)
        self.health = ProviderHealth(state_dir / "coding_health.json" if state_dir else None)
        self.cache = ResponseCache()
        self.flight = SingleFlight(state_dir / "coding_inference.lock" if state_dir else None)
        self.models_file = state_dir / "coding_models.json" if state_dir else None
        self._models: Dict[str, List[str]] = _read_json(self.models_file) if self.models_file else {}
        self._discovery_after: Dict[str, float] = {}

    # -- credentials -----------------------------------------------------
    @staticmethod
    def credential(provider: FreeProvider) -> str:
        raw = os.environ.get(provider.auth_env, "").strip() if provider.auth_env else ""
        # Accept a copied bearer prefix and matching outer quote wrappers only.
        # Never remove interior whitespace, guess a missing token, or print it.
        if len(raw) >= 2 and (raw[0], raw[-1]) in (('"', '"'), ("'", "'"), ("\u201c", "\u201d"), ("\u2018", "\u2019")):
            raw = raw[1:-1].strip()
        if raw.lower() == "bearer":
            return ""
        if raw[:7].lower() == "bearer ":
            raw = raw[7:].strip()
        return raw

    def _authorization_headers(self, provider: FreeProvider) -> Dict[str, str]:
        key = self.credential(provider)
        if not key:
            if provider.requires_key or (provider.auth_env and os.environ.get(provider.auth_env, "").strip()):
                raise CredentialFormatError("missing or invalid bearer token")
            return {}
        if re.fullmatch(r"[A-Za-z0-9._~+/-]+=*", key) is None:
            raise CredentialFormatError("invalid credential format; paste the raw ASCII API key")
        return {"Authorization": f"Bearer {key}"}

    # -- model catalogue -------------------------------------------------
    def models(self, provider: FreeProvider) -> List[str]:
        if provider.access == AccessMode.CLI:
            return list(OPENCODE_FREE_MODELS) if shutil.which("opencode") else []
        stored = self._models.get(provider.slug, [])
        if isinstance(stored, list):
            return [m for m in stored if isinstance(m, str) and not is_forbidden_model(m)]
        return []

    def _save_models(self) -> None:
        if self.models_file is not None:
            _atomic_write(self.models_file, json.dumps(self._models, indent=2, sort_keys=True))

    def free_models(self, provider: FreeProvider) -> List[str]:
        allowlist = allowlisted_free_models()
        return [m for m in self.models(provider) if is_free_model(provider, m, allowlist)]

    def discover_models(self, provider: FreeProvider) -> List[str]:
        """Fetch /models over the provider's documented interface."""
        if not provider.automated:
            raise CodingDisabled(f"{provider.name} is manual-only; no API discovery is permitted.")
        if provider.access == AccessMode.CLI:
            return self.models(provider)
        key = self.credential(provider)
        if not key and not provider.keyless:
            raise CodingBlocked(f"{provider.auth_env} is not configured for {provider.name}.")
        headers = self._authorization_headers(provider)
        url = provider.models_url or provider.base_url.rstrip("/") + "/models"
        try:
            status, _headers, text = self.transport.get_json(url, headers, self.timeout_sec)
        except urllib.error.HTTPError as exc:
            raise CodingBlocked(f"{provider.name} model discovery failed with HTTP {exc.code}.") from exc
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            raise CodingBlocked(f"{provider.name} model discovery unreachable ({type(exc).__name__}).") from exc
        if status != 200:
            raise CodingBlocked(f"{provider.name} model discovery failed with HTTP {status}.") from urllib.error.HTTPError(url, status, "model discovery failed", _headers, None)
        try:
            payload = json.loads(text)
        except (ValueError, TypeError):
            raise CatalogFormatError("provider returned invalid model catalogue JSON") from None
        data = payload.get("data") if isinstance(payload, dict) else None
        if not isinstance(data, list):
            raise CatalogFormatError("provider returned an invalid model catalogue shape")
        discovered = []
        for item in data:
            if not isinstance(item, dict) or not isinstance(item.get("id"), str):
                continue
            discovered.append(item["id"].strip())
        self._models[provider.slug] = sorted({m for m in discovered if m and not is_forbidden_model(m)})
        self._save_models()
        return self._models[provider.slug]

    def register_model(self, provider: FreeProvider, model: str) -> None:
        if not provider.automated or not model or is_forbidden_model(model):
            raise CodingDisabled("Only non-Gemini automated-provider models may be registered.")
        current = set(self._models.get(provider.slug, []))
        current.add(model)
        self._models[provider.slug] = sorted(current)
        self._save_models()

    def remove_model(self, provider: FreeProvider, model: str) -> None:
        current = [m for m in self._models.get(provider.slug, []) if m != model]
        self._models[provider.slug] = current
        self._save_models()

    # -- routing ---------------------------------------------------------
    def candidates(self, now: Optional[float] = None) -> List[Tuple[FreeProvider, List[str]]]:
        now = self.clock() if now is None else now
        allowlist = allowlisted_free_models()
        ranked: List[Tuple[float, FreeProvider, List[str]]] = []
        for provider in self.providers:
            if not provider.automated:
                continue
            if provider.requires_key and not self.credential(provider):
                continue
            if not self.health.available(provider, now):
                continue
            if not self.quota.can_spend(provider, now):
                continue
            models = [m for m in self.models(provider) if is_free_model(provider, m, allowlist)]
            if not models:
                continue
            ranked.append((self.health.score(provider, now), provider, models))
        ranked.sort(key=lambda item: (item[1].access == AccessMode.CLI, item[0]), reverse=True)
        return [(provider, models) for _score, provider, models in ranked]

    def discover_missing_models(self) -> None:
        """Initialize eligible free catalogs before inference, with bounded retries."""
        for provider in self.providers:
            now = self.clock()
            if (not provider.automated or (provider.requires_key and not self.credential(provider))
                    or not self.health.available(provider, now) or not self.quota.can_spend(provider, now)
                    or self.free_models(provider) or now < self._discovery_after.get(provider.slug, 0.0)):
                continue
            self._discovery_after[provider.slug] = now + 300.0
            try:
                self.discover_models(provider)
            except (CodingBlocked, CodingDisabled, OSError, ValueError, TypeError):
                # Failed or empty discovery is not permission to guess a free model.
                continue

    def generate(
        self,
        system_instruction: str,
        user_prompt: str,
        temperature: float = 0.1,
        max_output_tokens: int = 4096,
    ) -> CodingResponse:
        if not system_instruction.strip() and not user_prompt.strip():
            raise ValueError("empty coding request")
        now = self.clock()
        cache_key = self.cache.key(system_instruction, user_prompt, temperature, max_output_tokens)
        cached = self.cache.get(cache_key, now)
        if cached is not None:
            return cached

        if not self.flight.acquire(now):
            raise CodingBlocked("Another coding inference is already active; checkpoint and retry later.")
        try:
            errors: List[str] = []
            self.discover_missing_models()
            now = self.clock()
            for provider, models in self.candidates(now):
                for model in models:
                    attempt_now = self.clock()
                    if not self.health.available(provider, attempt_now) or not self.quota.can_spend(provider, attempt_now):
                        break
                    try:
                        response = self._call(provider, model, system_instruction, user_prompt, temperature, max_output_tokens)
                    except urllib.error.HTTPError as exc:
                        errors.append(f"{provider.slug}:{exc.code}")
                        if exc.code in (401, 403):
                            self._record_http_failure(provider, exc.code, exc.headers.get("Retry-After", "") if exc.headers else "")
                            break
                        if exc.code == 429 or exc.code >= 500:
                            self._record_http_failure(provider, exc.code, exc.headers.get("Retry-After", "") if exc.headers else "")
                            # A provider-level cooldown applies to all its models, not only this one.
                            break
                        # 400/404/422 and similar are model or request defects. Trying the
                        # next proven-free model is correct and must not black out the gateway.
                        self.health.record_model_defect(provider, f"HTTP {exc.code}")
                        continue
                    except (urllib.error.URLError, TimeoutError, OSError) as exc:
                        errors.append(f"{provider.slug}:{type(exc).__name__}")
                        self.health.record_failure(provider, self.clock(), None, type(exc).__name__)
                        break
                    except (ValueError, KeyError, TypeError) as exc:
                        # A malformed successful response may still consume provider quota.
                        self.quota.spend(provider, self.clock())
                        # Model-level defect: try the next model without tripping the provider circuit.
                        errors.append(f"{provider.slug}:malformed")
                        self.health.record_model_defect(provider, type(exc).__name__)
                        continue
                    self.quota.spend(provider, now)
                    self.health.record_success(provider, response.latency_ms)
                    self.cache.put(cache_key, response, now)
                    return response
            raise CodingBlocked(
                "No eligible free coding provider is available"
                + (f" ({', '.join(errors[:6])})" if errors else " (configure credentials or run model discovery)")
                + "; task checkpointed without paid fallback."
            )
        finally:
            self.flight.release()

    def _record_http_failure(self, provider: FreeProvider, status: int, retry_after: str) -> None:
        now = self.clock()
        seconds = _parse_retry_after(retry_after or "")
        if status == 429:
            # Kilo documents a per-IP hourly free-model limit; a 429 without
            # Retry-After is not permission to retry another model on that IP.
            self.quota.observe_retry_after(provider, seconds if seconds is not None else (3600.0 if provider.slug == "kilo" else 60.0), now)
        self.health.record_failure(provider, now, status, f"HTTP {status}")

    def _call(
        self,
        provider: FreeProvider,
        model: str,
        system_instruction: str,
        user_prompt: str,
        temperature: float,
        max_output_tokens: int,
    ) -> CodingResponse:
        if provider.access == AccessMode.CLI:
            return self._call_opencode(provider, model, system_instruction, user_prompt)
        headers = self._authorization_headers(provider)
        payload = {
            "model": model,
            "messages": [
                {"role": "system", "content": system_instruction},
                {"role": "user", "content": user_prompt},
            ],
            "temperature": max(0.0, min(1.5, temperature)),
            "max_tokens": max(1, min(16_384, max_output_tokens)),
            "stream": False,
        }
        started = time.monotonic()
        status, response_headers, text = self.transport.post_json(
            provider.base_url.rstrip("/") + "/chat/completions", headers, payload, self.timeout_sec
        )
        latency_ms = (time.monotonic() - started) * 1000.0
        if status >= 400:
            raise urllib.error.HTTPError(provider.base_url, status, f"HTTP {status}", response_headers, None)  # type: ignore[arg-type]
        self.quota.observe_headers(provider, {k.lower(): v for k, v in response_headers.items()}, self.clock())
        parsed = json.loads(text)
        choices = parsed.get("choices") if isinstance(parsed, dict) else None
        if not choices:
            raise ValueError("provider returned no choices")
        choice = choices[0] if isinstance(choices, list) else None
        if not isinstance(choice, dict):
            raise ValueError("provider returned malformed choice")
        message = choice.get("message")
        if not isinstance(message, dict):
            raise ValueError("provider returned malformed message")
        content = message.get("content")
        if not isinstance(content, str) or not content.strip():
            if choice.get("finish_reason") == "length":
                raise ValueError("provider exhausted output token budget before final answer")
            if message.get("reasoning_content") or message.get("reasoning"):
                raise ValueError("provider returned reasoning without final answer")
            raise ValueError("provider returned empty content")
        reported_model = str(parsed.get("model") or model)
        if is_forbidden_model(reported_model):
            raise ValueError("provider returned a prohibited coding model")
        usage = parsed.get("usage", {}) if isinstance(parsed, dict) else {}
        return CodingResponse(
            provider=provider.slug,
            model_used=reported_model,
            text=content.strip(),
            latency_ms=round(latency_ms, 2),
            prompt_tokens=int(usage.get("prompt_tokens", 0) or 0),
            candidate_tokens=int(usage.get("completion_tokens", 0) or 0),
        )

    def _call_opencode(
        self, provider: FreeProvider, model: str, system_instruction: str, user_prompt: str
    ) -> CodingResponse:
        # The CLI generates inert text; existing review and CI are the only
        # way to modify or publish repository files.
        executable = shutil.which("opencode")
        if not executable:
            raise OSError("OpenCode CLI is not installed")
        if model not in OPENCODE_FREE_MODELS:
            raise ValueError("provider model is not on the CLI free list")
        prompt = system_instruction + "\n\n" + user_prompt
        if len(prompt.encode("utf-8")) > 100_000:
            raise ValueError("provider request exceeds CLI input limit")
        started = time.monotonic()
        with tempfile.TemporaryDirectory(prefix="evo-cli-") as directory:
            root = Path(directory)
            home = root / "home"
            home.mkdir()
            project = root / "project"
            project.mkdir()
            # Explicit deny rules remain in force even with --auto.
            # Fresh project and home; never inherit runner credentials.
            config = {
                "model": model,
                "agents": {"title": {"model": model}},
                "permissions": [{"action": "*", "resource": "*", "effect": "deny"}],
                "policies": [
                    {"action": "provider.use", "resource": "*", "effect": "deny"},
                    {"action": "provider.use", "resource": "opencode", "effect": "allow"},
                    {"action": "tool.use", "resource": "*", "effect": "deny"},
                ],
            }
            global_config = home / "config" / "opencode"
            global_config.mkdir(parents=True)
            (global_config / "opencode.json").write_text(json.dumps({"update": "disable"}), encoding="utf-8")
            (project / "opencode.json").write_text(json.dumps(config), encoding="utf-8")
            env = {k: os.environ[k] for k in ("PATH", "LANG", "LC_ALL", "SSL_CERT_FILE", "SSL_CERT_DIR")
                   if k in os.environ}
            env.update({"HOME": str(home), "XDG_CONFIG_HOME": str(home / "config"),
                        "XDG_DATA_HOME": str(home / "data"), "XDG_CACHE_HOME": str(home / "cache"),
                        "XDG_STATE_HOME": str(home / "state"), "CI": "true", "NO_COLOR": "1",
                        "OPENCODE_DISABLE_AUTOUPDATE": "1"})
            try:
                result = subprocess.run(
                    [executable, "run", "--standalone", "--auto", "--format", "json",
                     "--model", model, "Coding request:\n" + prompt],
                    cwd=project, env=env, stdin=subprocess.DEVNULL,
                    capture_output=True, text=True, encoding="utf-8", errors="replace",
                    timeout=max(30, min(self.timeout_sec, 90)), check=False,
                )
            except subprocess.TimeoutExpired:
                raise TimeoutError("OpenCode CLI timed out") from None
        # Never print raw CLI output: it may contain code or diagnostics.
        if result.returncode != 0:
            diagnostic = (result.stderr or "") + "\n" + result.stdout
            raise ValueError(self._opencode_failure(diagnostic, result.returncode))
        if len(result.stdout) > 2_000_000:
            raise ValueError("provider CLI response exceeded limit")
        parts = []
        for line in result.stdout.splitlines():
            try:
                event = json.loads(line)
            except ValueError:
                continue
            if not isinstance(event, dict):
                continue
            if event.get("type") == "error":
                raise ValueError(self._opencode_failure(json.dumps(event), 0))
            if event.get("type") == "text":
                part = event.get("part")
                content = part.get("text") if isinstance(part, dict) else event.get("text")
                if isinstance(content, str):
                    parts.append(content)
        content = "\n".join(parts).strip()
        if not content:
            raise ValueError("provider CLI returned no final text")
        return CodingResponse(provider=provider.slug, model_used=model, text=content,
                              latency_ms=round((time.monotonic() - started) * 1000.0, 2))

    @staticmethod
    def _opencode_failure(diagnostic: str, exit_code: int) -> str:
        # Report only fixed classifications, never CLI text, keys or prompts.
        text = diagnostic.lower()
        if re.search(r"\b429\b|rate.limit|too many requests|quota exceeded", text):
            return "provider CLI rate limited"
        if re.search(r"\b401\b|\b403\b|unauthorized|forbidden|authentication|sign.in|not logged in|credential", text):
            return "provider CLI authentication or access rejected"
        if re.search(r"model.{0,40}(unavailable|not found|unknown)|unknown model|modelnotfound", text):
            return "provider CLI model unavailable"
        if re.search(r"config.{0,60}(invalid|error|schema)|invalid.{0,40}config|unrecognized key", text):
            return "provider CLI configuration rejected"
        if re.search(r"unknown (option|argument)|unexpected argument|unrecognized (option|argument)", text):
            return "provider CLI arguments rejected"
        if re.search(r"postinstall|binary.{0,40}(missing|not found)|cannot find module|enoent", text):
            return "provider CLI installation incomplete"
        return f"provider CLI execution failed (exit {exit_code})"

    # -- diagnostics -----------------------------------------------------
    def probe(self, provider: FreeProvider, coding_check=None) -> Dict[str, object]:
        """Bounded real requests; require a final acknowledgement, not reasoning alone."""
        if not provider.automated:
            return {"provider": provider.slug, "status": "MANUAL_ONLY", "live": False}
        if provider.requires_key and not os.environ.get(provider.auth_env, "").strip():
            return {"provider": provider.slug, "status": "NO_CREDENTIALS", "live": False}
        try:
            self._authorization_headers(provider)
        except CredentialFormatError:
            return {"provider": provider.slug, "status": "PROBE_FAILED", "detail": "invalid credential format; paste the raw ASCII API key", "live": False}
        models = self.free_models(provider)
        if not models and (not provider.requires_key or self.credential(provider)):
            # Keyless providers (Kilo) must be discovered before they can be probed.
            try:
                self.discover_models(provider)
            except (CodingBlocked, CodingDisabled) as exc:
                cause = exc.__cause__
                if isinstance(cause, urllib.error.HTTPError):
                    status = cause.code
                    result = "CREDENTIAL_REJECTED" if status in (401, 403) else "PROBE_FAILED"
                    if status == 429:
                        self._record_http_failure(provider, status, cause.headers.get("Retry-After", "") if cause.headers else "")
                    return {"provider": provider.slug, "status": result, "http_status": status, "detail": "model discovery failed", "live": False}
                return {"provider": provider.slug, "status": "PROBE_FAILED", "live": False, "detail": "model discovery unavailable"}
            except CatalogFormatError as exc:
                return {"provider": provider.slug, "status": "PROBE_FAILED", "detail": str(exc), "live": False}
            except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError, OSError, ValueError) as exc:
                return {"provider": provider.slug, "status": "PROBE_FAILED", "detail": type(exc).__name__, "live": False}
            models = self.free_models(provider)
        if not models:
            return {"provider": provider.slug, "status": "NO_FREE_MODEL", "live": False,
                    "catalog_model_count": len(self.models(provider)),
                    "allowlist_configured": bool(allowlisted_free_models().get(provider.slug))}
        last: Dict[str, object] = {"provider": provider.slug, "status": "PROBE_FAILED", "detail": "no free model answered", "live": False}
        for model in models[:PROBE_MAX_MODELS]:
            if not self.quota.can_spend(provider, self.clock()):
                return {"provider": provider.slug, "status": "PROBE_FAILED", "detail": "local request budget exhausted", "live": False}
            try:
                # Reasoning models may consume completion tokens before emitting content.
                # Never count reasoning alone as a successful response.
                system, task = coding_check[:2] if coding_check else ("Return only the word OK as your final answer.", "Reply OK.")
                response = self._call(provider, model, system, task, 0.0, PROBE_OUTPUT_TOKENS)
            except urllib.error.HTTPError as exc:
                if exc.code in (401, 403):
                    return {"provider": provider.slug, "status": "CREDENTIAL_REJECTED", "http_status": exc.code, "live": False}
                # A stale/removed model id must not fail the whole provider probe.
                last = {"provider": provider.slug, "status": "PROBE_FAILED", "http_status": exc.code, "live": False}
                if exc.code == 429:
                    self._record_http_failure(provider, exc.code, exc.headers.get("Retry-After", "") if exc.headers else "")
                    return last
                continue
            except (urllib.error.URLError, TimeoutError, OSError) as exc:
                return {"provider": provider.slug, "status": "PROBE_FAILED", "detail": type(exc).__name__, "live": False}
            except (ValueError, KeyError, TypeError) as exc:
                self.quota.spend(provider, self.clock())
                self.health.record_model_defect(provider, type(exc).__name__)
                # Do not print arbitrary provider response bodies or exception payloads.
                detail = str(exc) if isinstance(exc, ValueError) and str(exc).startswith("provider ") else type(exc).__name__
                last = {"provider": provider.slug, "status": "PROBE_FAILED", "detail": detail[:120], "live": False}
                continue
            self.quota.spend(provider, self.clock())
            valid = coding_check[2](response.text) if coding_check else response.text.strip().rstrip(".!").upper() == "OK"
            if not valid:
                detail = "independent coding cases failed" if coding_check else "final acknowledgement mismatch"
                self.health.record_model_defect(provider, detail)
                last = {"provider": provider.slug, "status": "PROBE_FAILED", "detail": detail, "live": False}
                continue
            self.health.record_success(provider, response.latency_ms)
            return {
                "provider": provider.slug,
                "status": "LIVE_OK",
                "live": True,
                "model_used": response.model_used,
                "latency_ms": response.latency_ms,
                "coding_cases_verified": bool(coding_check),
            }
        return last

    def probe_all(self, coding_check=None) -> List[Dict[str, object]]:
        """Probe every automated provider that has credentials; never invent a result."""
        results = []
        for provider in self.providers:
            if not provider.automated:
                continue
            result = self.probe(provider, coding_check)
            if provider.slug == "nvidia_nim":
                # Catalogue discovery alone never authorizes inference or spending.
                # Emit only bounded, conventional public model identifiers.
                ids = [m for m in self.models(provider)
                       if re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._:/-]{0,199}", m)
                       and m != self.credential(provider)]
                result["catalog_model_ids"] = ids[:128]
                result["eligible_free_model_ids"] = [m for m in ids if is_free_model(provider, m)][:128]
            results.append(result)
        return results

    def status(self) -> Dict[str, object]:
        now = self.clock()
        return {
            "providers": [
                {
                    "slug": p.slug,
                    "name": p.name,
                    "access": p.access,
                    "support": p.support,
                    "requires_key": p.requires_key,
                    "credential_present": bool(self.credential(p)) if p.requires_key else p.keyless,
                    "free_models": self.free_models(p) if p.automated else [],
                    "quota": self.quota.snapshot(now).get(p.slug, {}),
                    "health_score": self.health.score(p, now) if p.automated else 0.0,
                    "circuit_open": (not self.health.available(p, now)) if p.automated else False,
                }
                for p in self.providers
            ],
            "gemini_coding_enabled": False,
            "paid_fallback_enabled": False,
        }


def main() -> None:
    parser = argparse.ArgumentParser(description="JARVIS V1000 free coding provider network")
    parser.add_argument("--status", action="store_true")
    parser.add_argument("--discover", metavar="PROVIDER")
    parser.add_argument("--probe", metavar="PROVIDER")
    parser.add_argument("--probe-all", action="store_true", help="Probe each automated provider with a configured key")
    parser.add_argument("--coding-e2e", action="store_true", help="Verify generated code against independent bounded arithmetic cases")
    parser.add_argument("--state-dir", default=os.environ.get("EVO_STATE_DIR", ""))
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()

    if not (args.status or args.discover or args.probe or args.probe_all):
        parser.error("pass --status, --discover PROVIDER, --probe PROVIDER or --probe-all")

    network = CodingNetwork(Path(args.state_dir) if args.state_dir else None,
                            timeout_sec=20 if args.probe or args.probe_all else 90)
    if args.status:
        print(json.dumps(network.status(), indent=2))
        return
    if args.coding_e2e and not (args.probe_all or args.probe):
        parser.error("--coding-e2e requires --probe-all or --probe")
    coding_check = None
    if args.coding_e2e:
        import runpy
        check = runpy.run_path(str(Path(__file__).resolve().parents[2] / "ci/live-coding-e2e.py"))
        coding_check = (check["SYSTEM"], check["TASK"], check["verify_generated_code"])
    if args.probe_all:
        results = network.probe_all(coding_check) if coding_check else network.probe_all()
        print(json.dumps({"probes": results}, indent=2))
        failures = [r for r in results if r.get("status") == "PROBE_FAILED"]
        for result in results:
            status = result.get("status")
            if status == "NO_CREDENTIALS":
                print(f"::notice::{result['provider']} has no configured credential; connectivity is BLOCKED.")
            elif status == "MANUAL_ONLY":
                print(f"::notice::{result['provider']} is manual-only.")
            elif status == "NO_FREE_MODEL":
                print(f"::warning::{result['provider']} exposes no provably free model after discovery.")
            elif status == "CREDENTIAL_REJECTED":
                print(f"::warning::{result['provider']} rejected its credential (HTTP {result.get('http_status')}).")
        if failures:
            print(f"::error::Live provider probe failed for {len(failures)} provider(s).")
            sys.exit(1)
        if not any(r.get("live") and (not args.coding_e2e or r.get("coding_cases_verified")) for r in results):
            print("::error::No free coding provider was live-verified; coding remains blocked.")
            sys.exit(1)
        return
    slug = args.discover or args.probe
    provider = PROVIDERS_BY_SLUG.get(slug or "")
    if provider is None:
        parser.error(f"unknown provider: {slug}")
    if args.discover:
        models = network.discover_models(provider)
        print(json.dumps({"provider": provider.slug, "models": models}, indent=2))
        return
    result = network.probe(provider, coding_check)
    print(json.dumps(result, indent=2))
    if args.coding_e2e and not (result.get("live") and result.get("coding_cases_verified")):
        sys.exit(1)
    if result.get("status") == "MANUAL_ONLY":
        print(f"::notice::{provider.name} has no documented automation API; manual handoff only.")
    elif result.get("status") == "NO_CREDENTIALS":
        print(f"::notice::{provider.auth_env} is not configured; {provider.name} stays blocked.")
    elif result.get("status") == "NO_FREE_MODEL":
        print(f"::warning::No proven-free model is registered for {provider.name}; discovery required.")
    elif result.get("status") == "CREDENTIAL_REJECTED":
        print(f"::warning::{provider.name} rejected the configured credential.")
    elif not result.get("live"):
        sys.exit(1)


if __name__ == "__main__":
    main()
