"""Isolated P15 capability probe. No APK, release, token disclosure or paid fallback."""
import json
import os
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

BASE = "https://generativelanguage.googleapis.com/v1beta"
MODEL = "gemini-2.5-flash-lite"
KEY = os.environ.get("JARVIS_CI_GEMINI_KEY", "").strip()
FREE_CONFIRMED = os.environ.get("JARVIS_CI_GEMINI_FREE_TIER", "").lower() == "true"

def api(path, payload=None):
    req = urllib.request.Request(BASE + path,
        data=None if payload is None else json.dumps(payload).encode(),
        headers={"x-goog-api-key": KEY, "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=25) as response:
            return json.loads(response.read(4_000_000))
    except urllib.error.HTTPError as exc:
        raise RuntimeError("HTTP " + str(exc.code)) from None
    except Exception:
        raise RuntimeError("transport or response error") from None

def rss(query, language, edition):
    url = "https://news.google.com/rss/search?" + urllib.parse.urlencode(
        {"q": query, "hl": language, "gl": "IN", "ceid": edition})
    req = urllib.request.Request(url, headers={"Accept": "application/rss+xml, application/xml",
        "User-Agent": "JARVIS-P15-QA/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=15) as response:
            root = ET.fromstring(response.read(2_000_000))
        valid = [i for i in root.findall("./channel/item")
                 if (i.findtext("title") or "").strip()
                 and (i.findtext("link") or "").startswith("https://")
                 and (i.findtext("pubDate") or "").strip()]
        if not valid:
            raise RuntimeError("no dated linked headlines")
        return len(valid)
    except urllib.error.HTTPError as exc:
        raise RuntimeError("HTTP " + str(exc.code)) from None
    except Exception:
        raise RuntimeError("no usable RSS evidence") from None

def grounding(prompt):
    data = api("/models/" + MODEL + ":generateContent", {
        "contents": [{"parts": [{"text": prompt}]}],
        "tools": [{"google_search": {}}],
        "generationConfig": {"maxOutputTokens": 400, "temperature": 0.1}})
    candidates = data.get("candidates", [])
    for candidate in candidates:
        md = candidate.get("groundingMetadata", {})
        chunks = md.get("groundingChunks", [])
        supports = md.get("groundingSupports", [])
        queries = md.get("webSearchQueries", [])
        valid = {i for i, chunk in enumerate(chunks)
                 if str(chunk.get("web", {}).get("uri", "")).startswith("https://")}
        linked = any(any(isinstance(idx, int) and idx in valid
                         for idx in s.get("groundingChunkIndices", [])) for s in supports)
        answer = any(str(p.get("text", "")).strip()
                     for p in candidate.get("content", {}).get("parts", []))
        if answer and queries and valid and linked:
            return len(valid)
    raise RuntimeError("missing grounded text, search queries or linked citation support")

results = []
blocked = False
for round_no, query, lang, edition, prompt in [
    (1, "India latest news", "en-IN", "IN:en",
     "Use Google Search. Summarize one current official ISRO update with its date and linked source."),
    (2, "ఆంధ్రప్రదేశ్ తాజా వార్తలు", "te-IN", "IN:te",
     "Google Search ఉపయోగించి ఆంధ్రప్రదేశ్ తాజా అధికారిక వార్త ఒకటి తేదీతో తెలుగులో సంక్షిప్తంగా చెప్పు.")
]:
    print(f"ROUND {round_no}", flush=True)
    row = {"round": round_no}
    try:
        count = rss(query, lang, edition)
        row["rss"] = "PASS"
        print(f"PASS RSS: {count} dated linked headlines", flush=True)
    except RuntimeError as exc:
        row["rss"] = "FAIL"
        print("FAIL RSS: " + str(exc), flush=True)
    if not KEY:
        row["auth"] = "NOT_RUN"
        row["grounding"] = "NOT_RUN"
        print("BLOCKED: JARVIS_CI_GEMINI_KEY missing or inaccessible", flush=True)
    else:
        try:
            # Exact model GET: no generation, no quota-bearing fallback.
            metadata = api("/models/" + MODEL)
            if metadata.get("name") != "models/" + MODEL:
                raise RuntimeError("model unavailable or redirected")
            if "generateContent" not in metadata.get("supportedGenerationMethods", []):
                raise RuntimeError("generateContent unavailable")
            row["auth"] = "PASS"
            print("PASS authenticated exact model discovery: " + MODEL, flush=True)
        except RuntimeError as exc:
            row["auth"] = "FAIL"
            print("FAIL authenticated discovery: " + str(exc), flush=True)
        if not FREE_CONFIRMED:
            row["grounding"] = "NOT_RUN"
            print("BLOCKED grounding: confirm CI key belongs to an unbilled free-tier project using JARVIS_CI_GEMINI_FREE_TIER=true", flush=True)
        elif row["auth"] != "PASS" or blocked:
            row["grounding"] = "NOT_RUN"
            print("BLOCKED grounding: previous authorization, quota or availability failure", flush=True)
        else:
            try:
                count = grounding(prompt)
                row["grounding"] = "PASS"
                print(f"PASS Google grounding: {count} sources with citation support", flush=True)
            except RuntimeError as exc:
                row["grounding"] = "FAIL"
                print("FAIL grounding: " + str(exc), flush=True)
                # Stop on any failure; no repeat charge, model switch or quota bypass.
                blocked = True
    results.append(row)
print("P15_CAPABILITY_RESULT " + json.dumps(results), flush=True)
if not all(all(row[k] == "PASS" for k in ("rss", "auth", "grounding")) for row in results):
    raise SystemExit("NOT QUALIFIED: both rounds must pass; no production release")
print("PASS both provider capability rounds; not an Android or full P15 implementation test")
