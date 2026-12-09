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
import math
import os
import re
import sys
import time
import urllib.error
import urllib.request
from dataclasses import asdict, dataclass
from email.utils import parsedate_to_datetime
from pathlib import Path
from typing import Callable, Dict, List, Optional, Sequence, Tuple

UTC_DAY = "%Y-%m-%d"
# Bound live diagnostics even when a gateway advertises a large catalogue.
PROBE_MAX_MODELS = 6
PROBE_OUTPUT_TOKENS = 1024
LIVE_CODING_OUTPUT_TOKENS = 4096
LIVE_ROUTING_MAX_MODELS = 3
NVIDIA_MAX_TIMED_OUT_MODELS = 3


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
        return self.access == AccessMode.OPENAI_COMPATIBLE

    @property
    def requires_key(self) -> bool:
        return self.automated and not self.keyless


# The three audited cloud engines. "documented" means the official documentation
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

)

PROVIDERS_BY_SLUG: Dict[str, FreeProvider] = {p.slug: p for p in PROVIDERS}

# Official developer/prototype endpoint, live verified with independent coding
# cases (workflow 47791990885). Not an unlimited or commercial production tier.
# The owner can opt out with EVO_NVIDIA_PROTOTYPE_ENABLED=false.
VERIFIED_NVIDIA_PROTOTYPE_MODEL = "z-ai/glm-5.3-flash"
NVIDIA_INFERENCE_TIMEOUT_SEC = 120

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

    The exact developer endpoint approved by the owner and live verified is
    included by default. Other gateway models still require explicit approval.
    This does not authorize paid endpoints or commercial NIM deployment.
    """
    result: Dict[str, List[str]] = {}
    if os.environ.get("EVO_NVIDIA_PROTOTYPE_ENABLED", "true").strip().lower() == "true":
        result["nvidia_nim"] = [VERIFIED_NVIDIA_PROTOTYPE_MODEL]
    raw = os.environ.get("EVO_FREE_MODEL_ALLOWLIST", "").strip()
    for item in raw.split(","):
        item = item.strip()
        if not item or ":" not in item:
            continue
        slug, model = item.split(":", 1)
        slug, model = slug.strip(), model.strip()
        if slug in PROVIDERS_BY_SLUG and model and not is_forbidden_model(model):
            entries = result.setdefault(slug, [])
            if model not in entries:
                entries.append(model)
    return result


def is_forbidden_model(model: str) -> bool:
    lowered = model.lower()
    return any(marker in lowered for marker in FORBIDDEN_MODEL_MARKERS)


def is_free_model(provider: FreeProvider, model: str, allowlist: Optional[Dict[str, List[str]]] = None) -> bool:
    """A model is eligible only when its free status is provable, never guessed."""
    if not provider.automated or is_forbidden_model(model):
        return False
    allow = (allowlist if allowlist is not None else allowlisted_free_models()).get(provider.slug, [])
    if model in allow:
        return True
    return any(model.endswith(suffix) for suffix in provider.free_model_suffixes)


def normalize_json_envelope(raw: str) -> str:
    """Unwrap only a complete final JSON object, never repair or invent its contents.

    Some compatible gateways return a single Markdown fence or a leading
    delimited reasoning block despite JSON mode. Arbitrary prose, truncated
    objects, multiple answers and reasoning-only responses stay invalid.
    """
    text = raw.strip()
    if len(text.encode("utf-8")) > 180_000:
        return text
    candidate = text
    if candidate.startswith("<think>"):
        thought, separator, final = candidate[7:].partition("</think>")
        if not separator or "<think>" in thought or not final.strip():
            return text
        candidate = final.strip()
    fence = re.fullmatch(r"```(?:json)?[ \t]*\r?\n(.*?)\r?\n```", candidate,
                         flags=re.IGNORECASE | re.DOTALL)
    if fence:
        candidate = fence[1].strip()
    try:
        value = json.loads(candidate)
    except (ValueError, TypeError, RecursionError):
        return text
    return candidate if isinstance(value, dict) else text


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
            state = QuotaState(window_day=day, used=0, limit=state.limit or self.default_limit,
                               last_reset=now, exhausted_until=state.exhausted_until)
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
        remaining_count = None
        if remaining is not None:
            try:
                remaining_count = max(0, int(float(remaining)))
                state = self._state_for(provider, now)
                state.used = max(state.used, state.limit - remaining_count)
                self._persist()
            except (TypeError, ValueError, OverflowError):
                pass
        reset = headers.get("x-ratelimit-reset-requests")
        # Reset describes the window, not a rate-limit rejection. A positive
        # remaining count must not suppress otherwise available free requests.
        # Missing/invalid remaining is handled conservatively as before.
        if reset and (remaining_count is None or remaining_count == 0):
            seconds = _parse_retry_after(reset, now)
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


def _parse_retry_after(value: str, now: float) -> Optional[float]:
    try:
        seconds = float(value.strip())
    except (AttributeError, TypeError, ValueError):
        try:
            date = parsedate_to_datetime(value)
            if date.tzinfo is None:
                return None
            seconds = date.timestamp() - now
        except (AttributeError, TypeError, ValueError, OverflowError, OSError):
            return None
    return max(0.0, seconds) if math.isfinite(seconds) else None


def _retry_after_header(headers) -> str:
    # HTTP header names are case-insensitive, including plain test dictionaries.
    if headers is not None:
        for name, value in headers.items():
            if name.lower() == "retry-after":
                return str(value)
    return ""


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
        # Preserve measured-health ranking; prefer the currently fastest verified gateway on ties.
        priority = {"aihubmix": 2, "kilo": 1, "nvidia_nim": 0}
        ranked.sort(key=lambda item: (item[0], priority.get(item[1].slug, -1)), reverse=True)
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
            except CodingBlocked as exc:
                cause = exc.__cause__
                if isinstance(cause, urllib.error.HTTPError):
                    if cause.code in (401, 403, 429) or cause.code >= 500:
                        self._record_http_failure(provider, cause.code,
                            _retry_after_header(cause.headers))
                    elif cause.code == 402:
                        self.quota.observe_retry_after(provider, 86_400, self.clock())
                continue
            except (CodingDisabled, OSError, ValueError, TypeError):
                # Failed or empty discovery is not permission to guess a free model.
                continue

    def generate(
        self,
        system_instruction: str,
        user_prompt: str,
        temperature: float = 0.1,
        max_output_tokens: int = 4096,
        *,
        response_validator: Optional[Callable[[str], bool]] = None,
        attempt_log: Optional[List[Dict[str, object]]] = None,
        validation_retry: bool = False,
        json_response: bool = False,
    ) -> CodingResponse:
        if not system_instruction.strip() and not user_prompt.strip():
            raise ValueError("empty coding request")
        now = self.clock()
        cache_key = self.cache.key(system_instruction, user_prompt, temperature, max_output_tokens)
        cached = self.cache.get(cache_key, now) if response_validator is None and not json_response else None
        if cached is not None:
            return cached

        if not self.flight.acquire(now):
            raise CodingBlocked("Another coding inference is already active; checkpoint and retry later.")
        try:
            errors: List[str] = []
            self.discover_missing_models()
            now = self.clock()
            correction_used = False
            for provider, models in self.candidates(now):
                eligible_models = models[:LIVE_ROUTING_MAX_MODELS] if validation_retry else models
                work = [(model, False) for model in eligible_models]
                timed_out_models = 0
                for index, (model, corrective) in enumerate(work):
                    attempt_now = self.clock()
                    if not self.health.available(provider, attempt_now) or not self.quota.can_spend(provider, attempt_now):
                        break
                    attempt: Dict[str, object] = {"provider": provider.slug, "model": model,
                                                  "status": "ATTEMPTED"}
                    if corrective:
                        attempt["corrective_retry"] = True
                    if attempt_log is not None:
                        attempt_log.append(attempt)
                    try:
                        prompt = system_instruction
                        if corrective:
                            prompt += ("\nThe previous answer did not pass independent validation. "
                                       "Recheck every requirement and return a complete final answer in the exact requested format, "
                                       "without explanations or extra fields.")
                        response = self._call(provider, model, prompt, user_prompt, temperature, max_output_tokens,
                                              json_response=json_response)
                    except urllib.error.HTTPError as exc:
                        attempt.update(status="HTTP_ERROR", http_status=exc.code)
                        errors.append(f"{provider.slug}:{exc.code}")
                        if exc.code in (401, 403):
                            self._record_http_failure(provider, exc.code, _retry_after_header(exc.headers))
                            break
                        if exc.code == 402:
                            # Insufficient credits: stop this gateway, never buy credits.
                            self.quota.observe_retry_after(provider, 86_400, self.clock())
                            self.health.record_failure(provider, self.clock(), exc.code, "Insufficient credits")
                            break
                        if exc.code == 429 or exc.code >= 500:
                            self._record_http_failure(provider, exc.code, _retry_after_header(exc.headers))
                            # A provider-level cooldown applies to all its models, not only this one.
                            break
                        # 400/404/422 and similar are model or request defects. Trying the
                        # next proven-free model is correct and must not black out the gateway.
                        self.health.record_model_defect(provider, f"HTTP {exc.code}")
                        continue
                    except (urllib.error.URLError, TimeoutError, OSError) as exc:
                        attempt.update(status="TRANSPORT_ERROR", detail=type(exc).__name__)
                        errors.append(f"{provider.slug}:{type(exc).__name__}")
                        # A timed-out request may still consume server-side quota.
                        self.quota.spend(provider, self.clock())
                        is_timeout = isinstance(exc, TimeoutError) or (
                            isinstance(exc, urllib.error.URLError) and isinstance(exc.reason, TimeoutError))
                        if provider.slug == "nvidia_nim" and is_timeout:
                            timed_out_models += 1
                            if timed_out_models < NVIDIA_MAX_TIMED_OUT_MODELS and index + 1 < len(work):
                                self.health.record_model_defect(provider, "model inference timeout")
                                continue
                        self.health.record_failure(provider, self.clock(), None, type(exc).__name__)
                        break
                    except (ValueError, KeyError, TypeError) as exc:
                        attempt.update(status="INVALID_RESPONSE")
                        # A malformed successful response may still consume provider quota.
                        self.quota.spend(provider, self.clock())
                        # Model-level defect: try the next model without tripping the provider circuit.
                        errors.append(f"{provider.slug}:malformed")
                        self.health.record_model_defect(provider, type(exc).__name__)
                        continue
                    self.quota.spend(provider, self.clock())
                    if response_validator is not None and not response_validator(response.text):
                        attempt.update(status="INDEPENDENT_CHECK_FAILED")
                        errors.append(f"{provider.slug}:independent-check")
                        self.health.record_model_defect(provider, "independent coding cases failed")
                        if validation_retry and not correction_used and not corrective:
                            # One additional validation attempt across the entire routing call.
                            # The same independent validator must still pass; no cached answer.
                            correction_used = True
                            work.append((model, True))
                        continue
                    if json_response:
                        try:
                            value = json.loads(response.text)
                            if not isinstance(value, dict):
                                raise ValueError("expected JSON object")
                        except (ValueError, TypeError):
                            attempt.update(status="INVALID_JSON_OBJECT")
                            errors.append(f"{provider.slug}:invalid-json-object")
                            self.health.record_model_defect(provider, "invalid JSON object")
                            if validation_retry and not correction_used and not corrective:
                                correction_used = True
                                work.append((model, True))
                            continue
                    attempt.update(status="LIVE_OK")
                    self.health.record_success(provider, response.latency_ms)
                    if response_validator is None and not json_response:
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
        seconds = _parse_retry_after(retry_after or "", now)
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
        *,
        json_response: bool = False,
    ) -> CodingResponse:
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
        # The AIHubMix GLM-5.3 coding route supports the Chat Completions
        # JSON-object response format. Do not send provider-specific options
        # to unverified models or to ordinary unified-diff requests.
        if json_response and provider.slug == "aihubmix" and model == "coding-glm-5.3-free":
            payload["response_format"] = {"type": "json_object"}
            # GLM-5.3 thinking is always enabled; low effort is documented
            # for short structured requests. Preserve ordinary coding settings.
            payload["reasoning_effort"] = "low"
        started = time.monotonic()
        status, response_headers, text = self.transport.post_json(
            provider.base_url.rstrip("/") + "/chat/completions", headers, payload,
            max(self.timeout_sec, NVIDIA_INFERENCE_TIMEOUT_SEC) if provider.slug == "nvidia_nim" else self.timeout_sec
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
            text=normalize_json_envelope(content) if json_response else content.strip(),
            latency_ms=round(latency_ms, 2),
            prompt_tokens=int(usage.get("prompt_tokens", 0) or 0),
            candidate_tokens=int(usage.get("completion_tokens", 0) or 0),
        )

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
                        self._record_http_failure(provider, status, _retry_after_header(cause.headers))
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
        timed_out_models = 0
        for model in models[:PROBE_MAX_MODELS]:
            if not self.quota.can_spend(provider, self.clock()):
                return {"provider": provider.slug, "status": "PROBE_FAILED", "detail": "local request budget exhausted", "live": False}
            try:
                # Reasoning models may consume completion tokens before emitting content.
                # Never count reasoning alone as a successful response.
                system, task = coding_check[:2] if coding_check else ("Return only the word OK as your final answer.", "Reply OK.")
                response = self._call(provider, model, system, task, 0.0,
                                      LIVE_CODING_OUTPUT_TOKENS if coding_check else PROBE_OUTPUT_TOKENS,
                                      json_response=bool(coding_check))
            except urllib.error.HTTPError as exc:
                if exc.code in (401, 403):
                    return {"provider": provider.slug, "status": "CREDENTIAL_REJECTED", "http_status": exc.code, "live": False}
                # A stale/removed model id must not fail the whole provider probe.
                last = {"provider": provider.slug, "status": "PROBE_FAILED", "http_status": exc.code, "live": False}
                if exc.code == 402:
                    self.quota.observe_retry_after(provider, 86_400, self.clock())
                    return last
                if exc.code == 429 or exc.code >= 500:
                    self._record_http_failure(provider, exc.code, _retry_after_header(exc.headers))
                    return last
                continue
            except (urllib.error.URLError, TimeoutError, OSError) as exc:
                is_timeout = isinstance(exc, TimeoutError) or (
                    isinstance(exc, urllib.error.URLError) and isinstance(exc.reason, TimeoutError)
                )
                if provider.slug == "nvidia_nim" and is_timeout:
                    # The server may have consumed quota even if no reply arrived.
                    # Try another explicitly free model once per distinct candidate.
                    # Never retry an authentication or provider-wide rate-limit error.
                    self.quota.spend(provider, self.clock())
                    self.health.record_model_defect(provider, "TimeoutError")
                    timed_out_models += 1
                    last = {"provider": provider.slug, "status": "PROBE_FAILED",
                            "detail": "TimeoutError", "live": False,
                            "timed_out_models": timed_out_models}
                    continue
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
                "timed_out_models": timed_out_models,
            }
        if timed_out_models:
            last["timed_out_models"] = timed_out_models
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
    parser.add_argument("--probe-all", action="store_true", help="Strictly probe each automated provider with a configured key")
    parser.add_argument("--verify-routing", action="store_true", help="Verify a fresh independent coding result through the actual fallback router")
    parser.add_argument("--coding-e2e", action="store_true", help="Verify generated code against independent bounded arithmetic cases")
    parser.add_argument("--state-dir", default=os.environ.get("EVO_STATE_DIR", ""))
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()

    if not (args.status or args.discover or args.probe or args.probe_all or args.verify_routing):
        parser.error("pass --status, --discover PROVIDER, --probe PROVIDER, --probe-all or --verify-routing")
    if args.verify_routing and (args.status or args.discover or args.probe or args.probe_all):
        parser.error("--verify-routing is a separate live test mode")

    timeout = 120 if args.coding_e2e and args.probe == "nvidia_nim" else (
        45 if args.coding_e2e else (20 if args.probe or args.probe_all else 90)
    )
    network = CodingNetwork(Path(args.state_dir) if args.state_dir else None,
                            timeout_sec=timeout)
    if args.status:
        print(json.dumps(network.status(), indent=2))
        return
    if args.coding_e2e and not (args.probe_all or args.probe or args.verify_routing):
        parser.error("--coding-e2e requires --probe-all, --probe or --verify-routing")
    coding_check = None
    if args.coding_e2e or args.verify_routing:
        import runpy
        check = runpy.run_path(str(Path(__file__).resolve().parents[2] / "ci/live-coding-e2e.py"))
        coding_check = (check["SYSTEM"], check["TASK"], check["verify_generated_code"])
    if args.verify_routing:
        attempts: List[Dict[str, object]] = []
        system, task, validator = coding_check
        diagnose = check["generated_code_failure"]
        def validated(text):
            valid = validator(text)
            if not valid and attempts:
                # Only fixed diagnostic categories; never log model-generated code.
                attempts[-1]["validation_reason"] = diagnose(text)
            return valid
        try:
            response = network.generate(system, task, temperature=0.0,
                                        max_output_tokens=LIVE_CODING_OUTPUT_TOKENS,
                                        response_validator=validated, attempt_log=attempts,
                                        validation_retry=True, json_response=True)
        except (CodingBlocked, CodingDisabled):
            print(json.dumps({"network_status": "BLOCKED", "live": False,
                              "coding_cases_verified": False, "attempts": attempts}, indent=2))
            sys.exit(1)
        attempted = {a["provider"] for a in attempts}
        print(json.dumps({
            "network_status": "AVAILABLE", "live": True, "coding_cases_verified": True,
            "provider": response.provider, "model_used": response.model_used,
            "latency_ms": response.latency_ms, "attempts": attempts,
            "not_attempted": [p.slug for p in network.providers if p.slug not in attempted],
        }, indent=2))
        return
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
