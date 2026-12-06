"""Manual, bounded provider endpoint tests. No user data, no secrets in output."""
import base64,json,os,pathlib,time,urllib.request,urllib.error
from urllib.parse import quote
from websockets.sync.client import connect
p=pathlib.Path("ultimate-report")
p.mkdir(exist_ok=True)
rows=[]
def result(name,status,scope,ms=None):
    rows.append(dict(feature=name,status=status,scope=scope,elapsed_ms=ms))
    print(name,status,scope,flush=True)
def request(url,headers,payload=None):
    req=urllib.request.Request(url,data=None if payload is None else json.dumps(payload).encode(),headers={**headers,"Content-Type":"application/json"})
    # One bounded retry for clearly transient provider errors; do not retry invalid keys or billing.
    for attempt in range(2):
        try:
            with urllib.request.urlopen(req,timeout=45) as r:
                raw=r.read(8_000_001)
                if len(raw)>8_000_000: raise ValueError("response too large")
                return raw,r.headers.get("Content-Type","")
        except urllib.error.HTTPError as exc:
            if attempt or exc.code not in (429,502,503,504): raise
            delay=exc.headers.get("Retry-After","15")
            try: delay=int(delay)
            except (TypeError,ValueError): raise exc
            if not 0<=delay<=60: raise
            exc.close()
            print("Provider transient HTTP",exc.code,"one bounded retry",flush=True)
            time.sleep(max(5,delay))
def j(url,headers,payload=None): return json.loads(request(url,headers,payload)[0])
def check(name,key,fn,scope):
    if not key:
        result(name,"NOT_TESTED","CI secret absent")
        return
    start=time.monotonic()
    try:
        fn(key)
        result(name,"PASS",scope,round((time.monotonic()-start)*1000))
    except urllib.error.HTTPError as e:
        result(name,"FAIL","HTTP "+str(e.code))
    except Exception as e:
        result(name,"FAIL",type(e).__name__)
gem=os.environ.get("JARVIS_CI_GEMINI_KEY","").strip()
oa=os.environ.get("JARVIS_CI_OPENAI_KEY","").strip()
gbase="https://generativelanguage.googleapis.com/v1beta"
def gh(k): return {"x-goog-api-key":k}
def parts(obj): return [p for c in obj.get("candidates",[]) for p in c.get("content",{}).get("parts",[])]
def discovery(k):
    data=j(gbase+"/models?pageSize=100",gh(k))
    assert data.get("models")
def gemchat(k):
    data=j(gbase+"/models/gemini-3.5-flash-lite:generateContent",gh(k),{"contents":[{"parts":[{"text":"Reply only with 4: what is two plus two?"}]}],"generationConfig":{"maxOutputTokens":32}})
    assert any(x.get("text","").strip()=="4" for x in parts(data))
def gemvoice(k):
    data=j(gbase+"/models/gemini-3.8-flash-lite-tts:generateContent",gh(k),{"contents":[{"parts":[{"text":"నమస్కారం బాస్!"}]}],"generationConfig":{"responseModalities":["AUDIO"],"speechConfig":{"voiceConfig":{"prebuiltVoiceConfig":{"voiceName":"Charon"}}}}})
    assert any(len(base64.b64decode(x.get("inlineData",{}).get("data","")))>2048 for x in parts(data))
def live(k):
    url="wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key="+quote(k,safe="")
    with connect(url,open_timeout=15,close_timeout=3,max_size=4_000_000) as ws:
        ws.send(json.dumps({"setup":{"model":"models/gemini-3.8-live","generationConfig":{"responseModalities":["AUDIO"]}}}))
        setup=json.loads(ws.recv(timeout=20))
        assert "setupComplete" in setup
        for text in ("Say hello.","Now say goodbye."):
            ws.send(json.dumps({"clientContent":{"turns":[{"role":"user","parts":[{"text":text}]}],"turnComplete":True}}))
            deadline=time.monotonic()+45
            audio=0
            complete=False
            while time.monotonic()<deadline:
                msg=json.loads(ws.recv(timeout=max(1,deadline-time.monotonic())))
                server=msg.get("serverContent",{})
                for part in server.get("modelTurn",{}).get("parts",[]):
                    inline=part.get("inlineData",{})
                    if inline.get("mimeType","").startswith("audio/"):
                        audio+=len(base64.b64decode(inline.get("data","")))
                if server.get("turnComplete"):
                    complete=True
                    break
            assert complete and audio>2048
def openai(k):
    data=j("https://api.openai.com/v1/chat/completions",{"Authorization":"Bearer "+k},{"model":"gpt-6.2-sol","messages":[{"role":"user","content":"Reply only with 4: what is two plus two?"}],"max_completion_tokens":64})
    assert any(c.get("message",{}).get("content","").strip()=="4" for c in data.get("choices",[]))
check("Gemini model discovery",gem,discovery,"Live endpoint model catalog")
check("Gemini chat",gem,gemchat,"Configured model, one simple exact-answer test")
check("Gemini Telugu TTS",gem,gemvoice,"Configured model returns audio bytes")
check("Gemini Live two turns",gem,live,"Actual provider websocket, text input/audio output; no app microphone")
check("OpenAI chat",oa,openai,"Configured direct endpoint and model; one simple exact-answer test")
(p/"provider-results.json").write_text(json.dumps(rows,indent=2))
md=["# Ultimate provider checks","","| Test | Status | Scope |","|---|---|---|"]
md.extend("| "+r["feature"]+" | "+r["status"]+" | "+r["scope"]+" |" for r in rows)
body="\n".join(md)+"\n"
(p/"provider-results.md").write_text(body)
if os.environ.get("GITHUB_STEP_SUMMARY"):
    with open(os.environ["GITHUB_STEP_SUMMARY"],"a") as f:f.write(body)
if any(r["status"]=="FAIL" for r in rows): raise SystemExit(1)
if all(r["status"]=="NOT_TESTED" for r in rows) and os.environ.get("JARVIS_ALLOW_NO_KEYS","").lower()!="true": raise SystemExit("No configured provider CI secrets")
