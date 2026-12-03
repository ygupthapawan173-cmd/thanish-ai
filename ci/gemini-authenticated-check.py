"""TinyFish isolated read-only search/fetch capability QA, no paid endpoints."""
import json
import os
import time
import urllib.request
import urllib.error
import urllib.parse

KEY = os.environ.get("TINYFISH_API_KEY", "").strip()
if not KEY:
    raise SystemExit("NOT_RUN: TINYFISH_API_KEY missing")
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None
opener = urllib.request.build_opener(NoRedirect())
def call(url, payload=None):
    req = urllib.request.Request(url, data=None if payload is None else json.dumps(payload).encode(),
        headers={"X-API-Key": KEY, "Content-Type": "application/json", "Accept": "application/json"})
    try:
        with opener.open(req, timeout=20) as res:
            return json.loads(res.read(4_000_000))
    except urllib.error.HTTPError as e:
        raise RuntimeError("HTTP " + str(e.code)) from None
    except Exception:
        raise RuntimeError("TRANSPORT_OR_JSON_ERROR") from None

def valid_url(url):
    try:
        parsed = urllib.parse.urlsplit(url)
        return parsed.scheme in ("http", "https") and bool(parsed.hostname) and not parsed.username and not parsed.password
    except (ValueError, TypeError):
        return False

cases = [
    ("english", "ISRO latest official mission news December 2026", "en"),
    ("telugu", "ఆంధ్రప్రదేశ్ తాజా వార్తలు డిసెంబర్ 3 2026", "te"),
    ("gold", "Vijayawada 22 carat gold price today 3 December 2026 per gram", "en"),
    ("tenglish", "Vijayawada lo ee roju weather forecast December 3 2026", "en"),
]
rows = []
for round_no in (1, 2):
    for label, query, language in cases:
        row = {"round": round_no, "test": label}
        start = time.monotonic()
        try:
            data = call("https://api.search.tinyfish.ai?" + urllib.parse.urlencode(
                {"query": query, "location": "IN", "language": language}))
            valid = [r for r in data.get("results", []) if valid_url(r.get("url", ""))
                     and str(r.get("title", "")).strip() and str(r.get("snippet", "")).strip()]
            hosts = sorted({urllib.parse.urlsplit(r["url"]).hostname for r in valid})
            row.update(status="PASS" if len(valid) >= 2 else "INSUFFICIENT_EVIDENCE",
                       sources=len(valid), domains=len(hosts))
            # Only public hostnames, never raw response bodies or credentials.
            row["sample_domains"] = hosts[:4]
        except RuntimeError as e:
            row["status"] = str(e)
        row["ms"] = round((time.monotonic()-start)*1000)
        rows.append(row)
        print("TINY_RESULT " + json.dumps(row), flush=True)
        if row["status"] in ("HTTP 401", "HTTP 403", "HTTP 402", "HTTP 429"):
            raise SystemExit("STOP: authorization, billing or rate limit; no fallback")
        time.sleep(2)
    start = time.monotonic()
    row = {"round": round_no, "test": "fetch"}
    try:
        data = call("https://api.fetch.tinyfish.ai", {"urls": ["https://www.isro.gov.in/"], "format": "markdown"})
        valid = [p for p in data.get("results", []) if valid_url(p.get("url", ""))
                 and isinstance(p.get("text"), str) and len(p["text"].strip()) >= 100]
        row.update(status="PASS" if valid else "NO_USABLE_PAGE_CONTENT", pages=len(valid),
                   chars=sum(len(p["text"]) for p in valid))
    except RuntimeError as e:
        row["status"] = str(e)
    row["ms"] = round((time.monotonic()-start)*1000)
    rows.append(row)
    print("TINY_RESULT " + json.dumps(row), flush=True)
    if row["status"] in ("HTTP 401", "HTTP 403", "HTTP 402", "HTTP 429"):
        raise SystemExit("STOP: authorization, billing or rate limit; no fallback")
    time.sleep(2)
passed = sum(r["status"] == "PASS" for r in rows)
print("TINY_SUMMARY " + json.dumps({"passed": passed, "total": len(rows), "paid_endpoints_called": 0}), flush=True)
if passed != 10:
    raise SystemExit("NOT QUALIFIED: all retrieval checks must pass")
print("PASS BOTH ROUNDS: retrieval structure and page content; not factual accuracy or Android voice validation", flush=True)
