"""Optional paid-quota-capable smoke test; only runs with an explicitly provisioned CI key."""
import os, json, urllib.request, urllib.error, base64
key=os.environ.get("JARVIS_CI_GEMINI_KEY","").strip()
if not key:
    print("NOT_RUN: configure JARVIS_CI_GEMINI_KEY to authorize authenticated API tests")
    raise SystemExit(0)
base="https://generativelanguage.googleapis.com/v1beta"
def call(path,payload=None):
    req=urllib.request.Request(base+path,data=None if payload is None else json.dumps(payload).encode(),headers={"x-goog-api-key":key,"Content-Type":"application/json"})
    try:
        with urllib.request.urlopen(req,timeout=45) as response: return json.load(response)
    except urllib.error.HTTPError as exc: raise SystemExit("Gemini test failed HTTP "+str(exc.code)) from None
    except Exception: raise SystemExit("Gemini test connection failed") from None
models=call("/models?pageSize=100").get("models",[])
chat="gemini-3.5-flash-lite"
tts="gemini-3.8-flash-lite-tts"
ids={m["name"].removeprefix("models/") for m in models}
assert chat in ids, "Configured chat model unavailable"
assert tts in ids, "Configured speech model unavailable"
data=call("/models/"+chat+":generateContent",{"contents":[{"parts":[{"text":"Reply with OK only."}]}]})
assert any(p.get("text","").strip() for c in data.get("candidates",[]) for p in c.get("content",{}).get("parts",[])), "Empty chat response"
print("PASS authenticated Gemini chat")
data=call("/models/"+tts+":generateContent",{"contents":[{"parts":[{"text":"నమస్కారం బాస్!"}]}],"generationConfig":{"responseModalities":["AUDIO"],"speechConfig":{"voiceConfig":{"prebuiltVoiceConfig":{"voiceName":"Charon"}}}}})
assert any(len(base64.b64decode(p.get("inlineData",{}).get("data","")))>2048 for c in data.get("candidates",[]) for p in c.get("content",{}).get("parts",[])), "No speech bytes"
print("PASS authenticated Gemini Telugu TTS; not an in-app live conversation test")
