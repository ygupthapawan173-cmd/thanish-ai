"""Create one public issue per failed candidate SHA; no log contents or credentials."""
import json,os,subprocess
repo=os.environ["GITHUB_REPOSITORY"]; run=os.environ["GITHUB_RUN_ID"]; sha=os.environ["GITHUB_SHA"]; branch=os.environ["GITHUB_REF_NAME"]
def gh(*args):
    return subprocess.check_output(["gh",*args],text=True)
current=gh("api",f"repos/{repo}/git/ref/heads/{branch}","--jq",".object.sha").strip()
if current!=sha:
    print("Superseded failure; no issue created."); raise SystemExit(0)
jobs=json.loads(gh("api",f"repos/{repo}/actions/runs/{run}/jobs"))["jobs"]
failed=[j for j in jobs if j.get("conclusion")=="failure"]
if not failed: raise SystemExit(0)
title="JARVIS QA failure "+sha[:12]
existing=json.loads(gh("issue","list","--state","all","--search",title+" in:title","--json","title,number","--limit","50"))
if any(x["title"]==title for x in existing):
    print("Issue already exists."); raise SystemExit(0)
def classify(j):
    n=j["name"]
    if n.startswith("compatibility"): return "Android compatibility"
    if n=="provider-api": return "Provider/API"
    if n=="code-security": return "CodeQL/security"
    if n=="upgrade-review": return "Upgrade/credential review"
    if n=="immediate-repair": return "Repair infrastructure"
    if n=="candidate-provenance": return "Artifact provenance"
    steps=" ".join(s.get("name","") for s in j.get("steps",[]) if s.get("conclusion")=="failure").lower()
    if "runtime" in steps: return "Android runtime"
    if "unit test" in steps: return "Unit/regression test"
    if "build" in steps: return "Build/compile/signing"
    if "credential" in steps: return "Credential guard"
    return "CI diagnostics; review required"
body="Candidate commit: "+sha+"\n\nRun: https://github.com/"+repo+"/actions/runs/"+run+"\n\nFailed jobs:\n"+"\n".join("- "+j["name"]+": "+classify(j) for j in failed)+"\n\nNo raw logs included. Inspect actual diagnostics; do not weaken gates or release an unqualified candidate."
print(gh("issue","create","--title",title,"--body",body).strip())
