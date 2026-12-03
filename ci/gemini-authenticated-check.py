"""Free-only retest; no paid models, redirects, or fallback."""
import os, json, urllib.request, urllib.error, re, time
KEY = os.environ.get("JARVIS_CI_GEMINI_KEY", "").strip()
if not KEY or os.environ.get("JARVIS_CI_GEMINI_FREE_TIER", "").strip().lower() != "true":
    raise SystemExit("BLOCKED: free tier confirmation required")
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None
opener = urllib.request.build_opener(NoRedirect())
def request(path, payload=None):
    req = urllib.request.Request("https://generativelanguage.googleapis.com/v1beta" + path,
        headers={"x-goog-api-key": KEY, "Content-Type": "application/json"},
        data=None if payload is None else json.dumps(payload).encode())
    try:
        with opener.open(req, timeout=20) as r:
            return json.loads(r.read(4000000))
    except urllib.error.HTTPError as e:
        label = "HTTP " + str(e.code)
        try:
            err = json.loads(e.read(32768)).get("error", {})
            msg = str(err.get("message", "")).lower()
            status = str(err.get("status", ""))
            if re.fullmatch("[A-Z_]{1,50}", status):
                label += " " + status
            if any(t in msg for t in ("new users", "new projects", "previously", "existing users", "existing projects")):
                label += " PROJECT_ELIGIBILITY_RESTRICTION"
            elif "quota" in msg:
                label += " QUOTA_RESTRICTION"
            elif "billing" in msg:
                label += " BILLING_RESTRICTION"
        except Exception:
            pass
        raise RuntimeError(label) from None
    except Exception:
        raise RuntimeError("TRANSPORT_OR_RESPONSE_ERROR") from None
def generate(model, prompt, grounded):
    body = {"contents": [{"parts": [{"text": prompt}]}], "generationConfig": {"maxOutputTokens": 512}}
    if grounded:
        body["tools"] = [{"google_search": {}}]
    return request("/models/" + model + ":generateContent", body)
def verify(data):
    for c in data.get("candidates", []):
        md = c.get("groundingMetadata", {})
        valid = {i for i, x in enumerate(md.get("groundingChunks", [])) if str(x.get("web", {}).get("uri", "")).startswith("https://")}
        linked = any(any(i in valid for i in s.get("groundingChunkIndices", [])) for s in md.get("groundingSupports", []))
        if valid and linked and md.get("webSearchQueries") and any(p.get("text") for p in c.get("content", {}).get("parts", [])):
            return len(valid)
    raise RuntimeError("NO_LINKED_SEARCH_EVIDENCE")
model = "gemini-2.5-flash-lite"
try:
    meta = request("/models/" + model)
    print("MODEL_DISCOVERY", meta.get("name") == "models/" + model, flush=True)
    generate(model, "Reply only 4: 2+2", False)
    print("TEXT_CONTROL PASS", flush=True)
except RuntimeError as e:
    print("TEXT_CONTROL FAIL", str(e), flush=True)
results = []
for i, prompt in enumerate(["Use Google Search to find a recent ISRO announcement with date and sources.",
                           "Google Search ద్వారా తాజా ఆంధ్రప్రదేశ్ అధికారిక వార్త ఒకటి తేదీతో చెప్పు."], 1):
    try:
        data = generate(model, prompt, True)
        n = verify(data)
        print("SEARCH_ROUND", i, "PASS", n, "linked sources", flush=True)
        results.append(True)
    except RuntimeError as e:
        print("SEARCH_ROUND", i, "FAIL", str(e), flush=True)
        results.append(False)
        # No further calls on billing, quota or permission failure.
        if any(x in str(e) for x in ("HTTP 429", "HTTP 403", "HTTP 401", "BILLING")):
            break
    time.sleep(2)
print("FREE_SEARCH_DOUBLE_PASS", results == [True, True], flush=True)
if results != [True, True]:
    raise SystemExit("NOT QUALIFIED")
