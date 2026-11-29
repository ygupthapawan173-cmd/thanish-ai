import json, pathlib, os
p=pathlib.Path("runtime-report")
p.mkdir(exist_ok=True)
results={}
if (p/"test-results.txt").exists():
    for line in (p/"test-results.txt").read_text().splitlines():
        parts=line.split(maxsplit=1)
        if len(parts)==2 and parts[0] in ("PASS","FAIL"): results[parts[1]]=parts[0]
features=[]
def add(name,key=None,scope="",status=None):
    features.append(dict(feature=name,status=status or results.get(key,"NOT_TESTED"),scope=scope,evidence=key))
add("Install, launch, settings, resume","install-launch-settings-resume","Exact candidate APK smoke")
add("First-launch permission onboarding","onboarding-pregranted","Real setup button with already-granted runtime permissions, dismissal, navigation and persistence on relaunch; native grant/deny dialogs not exercised")
add("Native permission grant and denial",scope="Requires fresh install without pregranted permissions; not covered by the onboarding smoke")
for t in ("home","dashboard","ai-brain","voice","control","settings"): add(t+" tab","tab-"+t,"Selected UI hierarchy and screenshot; not all functions")
for n,k in (("SYSPIN Telugu","telugu"),("Kitten English","kitten"),("Kokoro English","kokoro")): add(n,k,"Actual download, native inference, non-silent WAV and playback completion")
add("Hey JARVIS","synthetic-wake","Synthetic positive and silence negative; not human speech")
add("Microphone recovery","mic","Emulated audio capture")
add("Background and screen-off wake","wake-lifecycle","Emulator service lifecycle")
add("Nested back navigation","nested-back-navigation","Android 16 emulator actual back from nested voice pack to Settings root and then Home")
add("AI Brain mode layout","brain-mode-layout","Actual Android 16 UI bounds: all three intelligence modes visible on separate rows with non-squeezed text")
add("Expanded settings persistence","expanded-settings","Production settings toggles and persistence for continuous conversation, render quality, auto-speak and screen lock")
add("Wake timestamp handoff","expanded-wake-handoff","Injected timestamp through production event bus; no acoustic detection")
add("Speaker ownership","expanded-speaker-ownership","Two independent production TTS owners; no physical audio")
add("Settings autosave","settings-persistence","Production preferences saved and reopened")
add("API switching policy","slot-policy","Dummy credentials, persisted slots, simulated HTTP 429; no network")
add("Wake acknowledgment chime","ack-chime","Actual AudioTrack start, <=2s from injected timestamp; not spoken Yes Boss")
add("Cached neural Yes Boss playback","cached-spoken-ack","Actual cached neural synthesis and playback-start measurement after injected event; not human wake or audible latency")
add("Explicit command text to device execution","explicit-local-command","Actual volume and battery via production local command router; not microphone recognition")
add("Voice waveform signal pipeline","waveform-pipeline","Production FFT data; not visual animation")
add("Media volume and battery read","volume-battery","Actual emulator system values")
add("60-second stability","stability-60s","Repeated foreground/resume and unchanged PID")
add("10-minute stability","stability-600s","Automatic Ultimate QA endurance; same app PID and repeated foreground/resume")
add("60-minute stability","stability-3600s","Opt-in extended emulator soak; not physical battery life")
add("1000 command protocol stress","stress-1000","Seeded production parser cases; not 1000 live AI requests")
add("Safety protocol bounds","safety-policy","Production parser and execution bound checks; not full security audit")
add("Network toggle survival","network-toggle-survival","Emulator Wi-Fi/data off/on and same app PID; not authenticated reconnect")
add("24-hour endurance",scope="Dedicated physical runner not connected; not tested")
gemini=(p/"gemini.txt").read_text() if (p/"gemini.txt").exists() else ""
add("Gemini REST chat",scope="Authenticated external endpoint smoke only",status="PASS" if "PASS authenticated Gemini chat" in gemini else "NOT_TESTED")
add("Gemini REST Telugu TTS",scope="Authenticated external endpoint smoke only",status="PASS" if "PASS authenticated Gemini Telugu TTS" in gemini else "NOT_TESTED")
for name in ("Spoken Yes Boss on actual wake","End-to-end wake reaction latency <500ms","Orb/aura visual reaction","Live waveform animation","Telugu + English recognition","Continuous conversation","Gemini Live duplex","OpenAI chat","Live model discovery","Network API fallback","Master AI Brain routing","Live web search","Deep thinking","Camera vision","Open apps by voice","Physical flashlight","Calls and messages","Accessibility automation","Smart notifications","Scheduled automation","Physical secure lock-screen wake","Physical microphone and speaker","Natural pronunciation","Physical battery drain"):
    if name == "Master AI Brain routing":
        add(name,"brain-routing","Production planner/router on Android; language, deep/search routing and paid authorization; no provider inference")
    elif name == "Live model discovery":
        add(name,"live-model-discovery","Authenticated Android production ModelDiscoveryService; real Gemini catalog and eligible chat models")
    elif name == "Live web search":
        add(name,"grounded-search","Android production WebResearchClient; live Google grounding and returned source references")
    elif name == "Deep thinking":
        add(name,"deep-reasoning","Production repository DEEP routing with authenticated inference and correct arithmetic answer; not broad reasoning benchmark")
    elif name == "Camera vision":
        add(name,scope="Synthetic image inference: "+results.get("image-understanding","NOT_TESTED")+"; physical camera acquisition still unverified",status="FAIL" if results.get("image-understanding")=="FAIL" else "NOT_TESTED")
    elif name == "Continuous conversation":
        add(name,scope="Authenticated two-turn text session context: "+results.get("multi-turn-text","NOT_TESTED")+"; microphone conversation still unverified",status="FAIL" if results.get("multi-turn-text")=="FAIL" else "NOT_TESTED")
    elif name == "Accessibility automation":
        add(name,"accessibility-navigation","Actual emulator accessibility service connection and global Home action; not physical Vivo persistence or all cross-app controls")
    elif name == "Smart notifications":
        add(name,"smart-notifications","Real synthetic shell notification captured by Android notification listener on emulator; inbox text verified; not real personal messages or direct reply")
    elif name == "Scheduled automation":
        add(name,scope="Schedule/create/restore/cancel: "+results.get("scheduled-lifecycle","NOT_TESTED")+"; dispatched WorkManager worker/device volume: "+results.get("scheduled-worker","NOT_TESTED")+"; real wall-clock alarm delivery still unverified",status="FAIL" if "FAIL" in (results.get("scheduled-lifecycle"),results.get("scheduled-worker")) else "NOT_TESTED")
    else:
        add(name,scope="Requires additional end-to-end, authenticated or physical-device verification")
report=dict(commit=os.environ.get("GITHUB_SHA"),run=os.environ.get("GITHUB_RUN_ID"),features=features)
(p/"master-feature-report.json").write_text(json.dumps(report,indent=2))
md=["# JARVIS Master Feature Qualification","","PASS applies only to the stated scope. NOT_TESTED is not PASS.","","| Feature | Status | Scope |","|---|---|---|"]
md.extend("| "+f["feature"]+" | "+f["status"]+" | "+f["scope"]+" |" for f in features)
body="\n".join(md)+"\n"
(p/"master-feature-report.md").write_text(body)
if os.environ.get("GITHUB_STEP_SUMMARY"):
    with open(os.environ["GITHUB_STEP_SUMMARY"],"a") as f:f.write(body)
print(body)
