"""Gemini conversation/diagnostic probe. Never a coding path.

Coding requests are routed exclusively through :mod:`tools.evo.coding_network`
so that Gemini quota is reserved for the voice/conversation pipeline.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.request
from dataclasses import dataclass
from typing import Dict, List, Optional


class GeminiCallError(RuntimeError):
    """API failure carrying a status code and a sanitized detail string."""

    def __init__(self, message: str, status_code: Optional[int] = None, detail: str = "") -> None:
        super().__init__(message)
        self.status_code = status_code
        self.detail = detail


@dataclass
class ModelResponse:
    model_used: str
    text: str
    prompt_tokens: int
    candidate_tokens: int
    latency_ms: float


class GeminiCodingAdapter:
    BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"

    def __init__(
        self,
        api_key: Optional[str] = None,
        primary_model: Optional[str] = None,
        fallback_model: Optional[str] = None,
        timeout_sec: int = 60,
    ) -> None:
        self.api_key = api_key or os.environ.get("GEMINI_API_KEY", "").strip()
        self.primary_model = primary_model or os.environ.get("CODING_MODEL_PRIMARY", "gemini-2.5-flash")
        self.fallback_model = fallback_model or os.environ.get("CODING_MODEL_FALLBACK", "gemini-2.5-flash-lite")
        self.timeout_sec = timeout_sec
        self._cooldown_until: Dict[str, float] = {}

    def candidate_models(self) -> List[str]:
        now = time.time()
        ordered = [self.primary_model, self.fallback_model]
        deduped: List[str] = []
        for m in ordered:
            if m and m not in deduped:
                deduped.append(m)
        available = [m for m in deduped if self._cooldown_until.get(m, 0.0) <= now]
        return available if available else deduped

    def generate(
        self,
        system_instruction: str,
        user_prompt: str,
        temperature: float = 0.15,
        max_output_tokens: int = 4096,
    ) -> ModelResponse:
        if not self.api_key:
            raise RuntimeError("GEMINI_API_KEY is not configured in runner environment.")

        last_err: Optional[Exception] = None
        status_code: Optional[int] = None
        detail = ""
        for model_name in self.candidate_models():
            for attempt in range(2):
                try:
                    return self._call_model(
                        model_name=model_name,
                        system_instruction=system_instruction,
                        user_prompt=user_prompt,
                        temperature=temperature,
                        max_output_tokens=max_output_tokens,
                    )
                except urllib.error.HTTPError as exc:
                    last_err = exc
                    status_code = exc.code
                    detail = self._read_error_detail(exc)
                    if exc.code in (429, 503):
                        self._cooldown_until[model_name] = time.time() + (30 * (attempt + 1))
                        time.sleep(2 * (attempt + 1))
                        continue
                    if exc.code == 404:
                        self._cooldown_until[model_name] = time.time() + 3600
                        break
                    raise GeminiCallError(
                        f"Gemini model {model_name} rejected the request ({exc.code})",
                        status_code=exc.code,
                        detail=detail,
                    ) from exc
                except (urllib.error.URLError, TimeoutError) as exc:
                    last_err = exc
                    detail = type(exc).__name__
                    time.sleep(2 * (attempt + 1))

        raise GeminiCallError(
            f"All configured Gemini coding models failed: {last_err}",
            status_code=status_code,
            detail=detail,
        )

    @staticmethod
    def _read_error_detail(exc: urllib.error.HTTPError) -> str:
        try:
            body = exc.read().decode("utf-8", errors="ignore")
        except Exception:  # noqa: BLE001 - diagnostics must never raise
            return ""
        return body[:300]

    def list_models(self) -> List[str]:
        """Return the model ids this credential can actually use (diagnostic only)."""
        if not self.api_key:
            return []
        req = urllib.request.Request(
            url="https://generativelanguage.googleapis.com/v1beta/models?pageSize=50",
            headers={"x-goog-api-key": self.api_key},
            method="GET",
        )
        try:
            with urllib.request.urlopen(req, timeout=self.timeout_sec) as resp:
                payload = json.loads(resp.read().decode("utf-8"))
        except Exception:  # noqa: BLE001
            return []
        return [
            str(item.get("name", "")).removeprefix("models/")
            for item in payload.get("models", [])
            if isinstance(item, dict)
        ][:25]

    def probe_live(self) -> Dict[str, object]:
        """Perform one real, minimal API call to prove credentials and routing work.

        Returns structured status; never includes the key or raw error bodies.
        """
        if not self.api_key:
            return {"live": False, "status": "NO_CREDENTIALS", "detail": "GEMINI_API_KEY is not set."}
        try:
            response = self.generate(
                system_instruction="Reply with the single word OK.",
                user_prompt="ping",
                temperature=0.0,
                max_output_tokens=8,
            )
        except GeminiCallError as exc:
            result: Dict[str, object] = {
                "live": False,
                # 401/403 means the provided credential itself is unusable: the
                # integration cannot be blamed and only the owner can fix the secret.
                "status": "CREDENTIAL_REJECTED" if exc.status_code in (401, 403) else "PROBE_FAILED",
                "http_status": exc.status_code,
                "detail": exc.detail,
            }
            if exc.status_code in (400, 403, 404):
                # Surface which models the credential really has, without the key.
                result["available_models"] = self.list_models()
            return result
        except (RuntimeError, urllib.error.URLError, urllib.error.HTTPError) as exc:
            return {"live": False, "status": "PROBE_FAILED", "detail": type(exc).__name__}
        return {
            "live": True,
            "status": "LIVE_OK",
            "model_used": response.model_used,
            "latency_ms": response.latency_ms,
            "prompt_tokens": response.prompt_tokens,
        }

    def _call_model(
        self,
        model_name: str,
        system_instruction: str,
        user_prompt: str,
        temperature: float,
        max_output_tokens: int,
    ) -> ModelResponse:
        url = f"{self.BASE_URL}/{model_name}:generateContent"
        payload = {
            "systemInstruction": {
                "parts": [{"text": system_instruction}],
            },
            "contents": [
                {
                    "role": "user",
                    "parts": [{"text": user_prompt}],
                }
            ],
            "generationConfig": {
                "temperature": temperature,
                "maxOutputTokens": max_output_tokens,
            },
        }
        body = json.dumps(payload).encode("utf-8")
        req = urllib.request.Request(
            url=url,
            data=body,
            headers={
                "Content-Type": "application/json",
                "x-goog-api-key": self.api_key,
            },
            method="POST",
        )
        t0 = time.monotonic()
        with urllib.request.urlopen(req, timeout=self.timeout_sec) as resp:
            raw = resp.read().decode("utf-8")
        latency_ms = (time.monotonic() - t0) * 1000.0

        parsed = json.loads(raw)
        candidates = parsed.get("candidates", [])
        if not candidates:
            raise RuntimeError(f"Gemini model {model_name} returned empty candidates: {raw[:400]}")

        parts = candidates[0].get("content", {}).get("parts", [])
        text = "".join(str(p.get("text", "")) for p in parts).strip()
        usage = parsed.get("usageMetadata", {})
        return ModelResponse(
            model_used=model_name,
            text=text,
            prompt_tokens=int(usage.get("promptTokenCount", 0)),
            candidate_tokens=int(usage.get("candidatesTokenCount", 0)),
            latency_ms=round(latency_ms, 2),
        )


def main() -> None:
    parser = argparse.ArgumentParser(description="JARVIS V1000 Live Gemini Coding Adapter Probe")
    parser.add_argument("--probe", action="store_true", help="Perform one real minimal generation call")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()

    if not args.probe:
        parser.error("nothing to do; pass --probe")

    adapter = GeminiCodingAdapter()
    result = adapter.probe_live()
    print(json.dumps(result, indent=2))
    if result.get("live"):
        return
    if result.get("status") == "CREDENTIAL_REJECTED":
        print(
            "::warning::Gemini rejected the configured credential; live repair/feature generation "
            "stays credential-blocked until the owner sets a valid GEMINI_API_KEY secret."
        )
        return
    if result.get("status") == "NO_CREDENTIALS":
        print("::notice::GEMINI_API_KEY is not configured; live verification is blocked.")
        return
    # Anything else is a genuine integration failure and must stay fatal.
    sys.exit(1)


if __name__ == "__main__":
    main()
