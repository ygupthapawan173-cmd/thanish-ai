"""Compare measured QA evidence to a previous successful candidate and query OSV."""
import hashlib,json,os,pathlib,re,subprocess,urllib.request,urllib.error
out=pathlib.Path("regression-report"); out.mkdir(exist_ok=True)
def gh(*args):
    return subprocess.run(["gh",*args],capture_output=True,text=True)
def load(p):
    try: return json.loads(p.read_text())
    except (OSError,ValueError): return {}
def tests(p):
    result={}
    if p.is_file():
        for line in p.read_text(errors="replace").splitlines():
            m=re.fullmatch(r"(PASS|FAIL) (.+)",line)
            if m: result[m[2]]=m[1]
    return result
repo=os.environ["GITHUB_REPOSITORY"]; run=os.environ["GITHUB_RUN_ID"]; branch=os.environ["GITHUB_REF_NAME"]
r=gh("api","-X","GET",f"repos/{repo}/actions/runs","-f","branch="+("v112-master-intelligence-test" if branch=="v113-premium-voice-refinement-test" else branch),"-f","status=success","-f","per_page=30")
baseline=None
if r.returncode==0:
    for candidate in json.loads(r.stdout).get("workflow_runs",[]):
        if str(candidate["id"])==run or candidate.get("name")!="JARVIS ULTIMATE QA": continue
        a=gh("api",f"repos/{repo}/actions/runs/{candidate['id']}/artifacts")
        if a.returncode: continue
        names={x["name"] for x in json.loads(a.stdout).get("artifacts",[]) if not x.get("expired")}
        if {"JARVIS-INFINITY-V112-INFINITY-ABSOLUTE-MASTER-INTELLIGENCE-CORE","JARVIS-V112-ANDROID16-RUNTIME-REPORT"}<=names:
            baseline={"id":candidate["id"],"sha":candidate["head_sha"],"url":candidate["html_url"]}
            gh("run","download",str(candidate["id"]),"--name","JARVIS-V112-ANDROID16-RUNTIME-REPORT","--dir","baseline/runtime")
            gh("run","download",str(candidate["id"]),"--name","JARVIS-UPGRADE-QUALITY-REPORT","--dir","baseline/quality")
            break
current=tests(pathlib.Path("current/runtime/test-results.txt")); prior=tests(pathlib.Path("baseline/runtime/test-results.txt"))
regressions=[k for k,v in prior.items() if v=="PASS" and current.get(k)=="FAIL"]
missing=[k for k,v in prior.items() if v=="PASS" and k not in current]
screens=[]
for p in sorted(pathlib.Path("current/runtime").glob("*.png")):
    old=pathlib.Path("baseline/runtime")/p.name
    if old.is_file():
        screens.append({"file":p.name,"byte_identical":hashlib.sha256(p.read_bytes()).digest()==hashlib.sha256(old.read_bytes()).digest(),"scope":"PNG comparison; visual differences require review"})
current_quality=load(pathlib.Path("current/quality/quality-report/quality-summary.json")) or load(pathlib.Path("current/quality/quality-summary.json"))
prior_quality=load(pathlib.Path("baseline/quality/quality-report/quality-summary.json")) or load(pathlib.Path("baseline/quality/quality-summary.json"))
report={"baseline":baseline,"regressions":regressions,"previous_pass_now_missing":missing,"screenshots":screens,
        "current_performance":current_quality,"previous_performance":prior_quality,
        "recovery":"Previous successful candidate reference only; no automatic rollback or release.",
        "dependency_scan":{"status":"NOT_TESTED"}}
files=list(pathlib.Path("current/static").rglob("dependencies.txt")) or list(pathlib.Path("current/quality").rglob("dependencies.txt"))
if files:
    coords=set()
    for line in files[0].read_text(errors="replace").splitlines():
        m=re.search(r"(?:---|\+---|\\---)\s+([\w.-]+):([\w.-]+):([^\s(]+)(?:\s+->\s+([^\s(]+))?",line)
        if m:
            g,a,v,selected=m.groups(); v=selected or v
            if re.fullmatch(r"[0-9][A-Za-z0-9._+-]*",v) and "+" not in v:
                coords.add((g+":"+a,v))
    all_coords=sorted(coords); selected=all_coords[:150]
    if selected:
        try:
            payload={"queries":[{"package":{"ecosystem":"Maven","name":name},"version":v} for name,v in selected]}
            req=urllib.request.Request("https://api.osv.dev/v1/querybatch",data=json.dumps(payload).encode(),headers={"Content-Type":"application/json"})
            with urllib.request.urlopen(req,timeout=45) as response: data=json.loads(response.read(4000000))
            results=data["results"]
            if len(results)!=len(selected): raise ValueError()
            findings=[{"package":name,"version":v,"ids":[x.get("id") for x in res.get("vulns",[])]} for (name,v),res in zip(selected,results) if res.get("vulns")]
            report["dependency_scan"]={"status":"FINDINGS" if findings else "NO_KNOWN_FINDINGS_IN_SCANNED_SET","scanned":len(selected),"parsed":len(all_coords),"truncated":len(selected)<len(all_coords),"findings":findings,"scope":"Resolved Maven coordinates parsed from Gradle report only; vendored AARs not covered"}
        except (OSError,ValueError,KeyError,TypeError):
            report["dependency_scan"]={"status":"NOT_TESTED","reason":"OSV query unavailable"}
(out/"report.json").write_text(json.dumps(report,indent=2)+"\n")
with open(os.environ["GITHUB_STEP_SUMMARY"],"a") as f:
    f.write("## Regression and dependency diagnostics\n\nPrevious successful candidate: "+(baseline["sha"] if baseline else "NOT_TESTED")+"\n\nRuntime regressions: "+str(len(regressions))+"; previously passed checks missing: "+str(len(missing))+"\n\nOSV: "+report["dependency_scan"]["status"]+"\n\nPNG differences and performance metrics are advisory; no physical battery or pixel-level threshold claim.\n")
