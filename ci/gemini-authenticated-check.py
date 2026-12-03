"""Seven-model free text QA; isolated branch, no tools or paid fallback."""
import json
import os
import time
import re
import urllib.request
import urllib.error
import urllib.parse

KEY = os.environ.get("JARVIS_CI_GEMINI_KEY", "").strip()
if not KEY or os.environ.get("JARVIS_CI_GEMINI_FREE_TIER", "").strip().lower() != "true":
    raise SystemExit("BLOCKED: CI secret and unbilled free-tier confirmation required")
BASE = "https://generativelanguage.googleapis.com/v1beta"
MODELS = (
    "gemini-3.5-flash-lite",
    "gemini-3.1-flash-lite",
    "gemma-4-31b-it",
    "gemma-4-26b-a4b-it",
    "gemini-4-hydrogen",
    "gemini-3.8-flash",
    "gemini-3.6-flash",
)
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None
opener = urllib.request.build_opener(NoRedirect())
def call(path, body=None):
    req = urllib.request.Request(BASE + path,
        data=None if body is None else json.dumps(body).encode(),
        headers={"x-goog-api-key": KEY, "Content-Type": "application/json"})
    try:
        with opener.open(req, timeout=20) as response:
            return json.loads(response.read(4_000_000))
    except urllib.error.HTTPError as exc:
        # Only standard provider status and numeric HTTP code, never raw error body.
        status = ""
        try:
            raw = json.loads(exc.read(32768)).get("error", {}).get("status", "")
            if re.fullmatch(r"[A-Z_]{1,50}", raw):
                status = " " + raw
        except Exception:
            pass
        raise RuntimeError("HTTP " + str(exc.code) + status) from None
    except Exception:
        raise RuntimeError("transport or JSON error") from None

catalog = {}
page = ""
for _ in range(10):
    query = {"pageSize": 100}
    if page:
        query["pageToken"] = page
    data = call("/models?" + urllib.parse.urlencode(query))
    for m in data.get("models", []):
        catalog[m.get("name", "")] = m.get("supportedGenerationMethods", [])
    page = data.get("nextPageToken", "")
    if not page:
        break
else:
    raise SystemExit("Catalog pagination incomplete")
print("CATALOG_COUNT " + str(len(catalog)), flush=True)
print("CATALOG_TEXT_IDS " + json.dumps(sorted(n for n, methods in catalog.items()
      if n.startswith(("models/gemini-", "models/gemma-")) and "generateContent" in methods)), flush=True)

results = {m: [] for m in MODELS}
for round_no, question, expected in [
    (1, "What is 2 + 2? Reply with only the single digit.", "4"),
    (2, "తెలుగులో ప్రశ్న: 3 + 4 ఎంత? సమాధానం ఒక్క అంకెతో మాత్రమే ఇవ్వు.", "7")
]:
    for model in MODELS:
        row = {"round": round_no, "model": model}
        if "generateContent" not in catalog.get("models/" + model, []):
            row["status"] = "NOT_AVAILABLE"
        elif round_no == 2 and results[model][0]["status"] != "PASS":
            row["status"] = "SKIP_AFTER_FAILURE"
        else:
            start = time.monotonic()
            try:
                data = call("/models/" + model + ":generateContent", {
                    "contents": [{"parts": [{"text": question}]}],
                    "generationConfig": {"maxOutputTokens": 512, "temperature": 0}
                })
                text = "".join(p.get("text", "") for cand in data.get("candidates", [])
                               for p in cand.get("content", {}).get("parts", [])
                               if not p.get("thought", False)).strip()
                row["status"] = "PASS" if text in (expected, "౪" if expected == "4" else "౭") else "UNEXPECTED_ANSWER"
                row["ms"] = round((time.monotonic() - start)*1000)
                usage = data.get("usageMetadata", {})
                row["tokens"] = usage.get("totalTokenCount", 0)
            except RuntimeError as exc:
                row["status"] = str(exc)
                row["ms"] = round((time.monotonic() - start)*1000)
        results[model].append(row)
        print("FREE_MODEL_RESULT " + json.dumps(row), flush=True)
        time.sleep(1)
passed = [m for m, rows in results.items() if len(rows) == 2 and all(r["status"] == "PASS" for r in rows)]
print("DOUBLE_PASS_MODELS " + json.dumps(passed), flush=True)
print("NO_SEARCH_TOOLS_NO_PAID_FALLBACK", flush=True)
if len(passed) != len(MODELS):
    raise SystemExit("Partial qualification: not all seven models passed both rounds")
