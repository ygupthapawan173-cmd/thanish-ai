"""Real Gemini API adapter with primary/fallback model routing, quota backoff, and sanitization."""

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
                    if exc.code in (429, 503):
                        self._cooldown_until[model_name] = time.time() + (30 * (attempt + 1))
                        time.sleep(2 * (attempt + 1))
                        continue
                    if exc.code == 404:
                        self._cooldown_until[model_name] = time.time() + 3600
                        break
                    raise
                except (urllib.error.URLError, TimeoutError) as exc:
                    last_err = exc
                    time.sleep(2 * (attempt + 1))

        raise RuntimeError(f"All configured Gemini coding models failed: {last_err}")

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
    if not result.get("live"):
        # Exit 2 separates "credentials not configured" from a genuine API failure.
        sys.exit(2 if result.get("status") == "NO_CREDENTIALS" else 1)


if __name__ == "__main__":
    main()
