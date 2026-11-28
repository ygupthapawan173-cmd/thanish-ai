"""Current-run evidence report; unresolved acceptance is never marked PASS."""
import json, pathlib, os, collections
root=pathlib.Path("verification")
out=root/"report"
out.mkdir(parents=True,exist_ok=True)
manifest=json.loads(pathlib.Path("ci/v113-verification-targets.json").read_text())
assert [x["id"] for x in manifest]==list(range(1,101))
sha=os.environ["GITHUB_SHA"]
run=int(os.environ["GITHUB_RUN_ID"])
jobs=json.loads((root/"jobs.json").read_text())
assert jobs["workflow_run"]["head_sha"]==sha and jobs["workflow_run"]["id"]==run
paths=list((root/"runtime").rglob("master-feature-report.json"))
runtime=json.loads(paths[0].read_text()) if paths else {"features":[]}
if paths:
    assert int(runtime["run"])==run and runtime["commit"]==sha
provider_path=root/"provider/provider-results.json"
provider=json.loads(provider_path.read_text()) if provider_path.exists() else []
evidence={}
for prefix,rows in (("r",runtime["features"]),("p",provider)):
    for x in rows:
        evidence[prefix+":"+x["feature"]]=(x["status"],x["scope"])
for j in jobs["jobs"]:
    evidence["j:"+j["name"]]=("PASS" if j["conclusion"]=="success" else "FAIL" if j["conclusion"]=="failure" else "NOT_TESTED","GitHub Actions job conclusion; exact candidate")
import xml.etree.ElementTree as ET
for path in (root/"runtime").rglob("TEST-*.xml"):
    for test in ET.parse(path).getroot().iter("testcase"):
        name=test.get("classname","")+"#"+test.get("name","")
        status="FAIL" if test.find("failure") is not None or test.find("error") is not None else "NOT_TESTED" if test.find("skipped") is not None else "PASS"
        evidence["u:"+name]=(status,"Production JVM unit test; not end-to-end device execution")
results=[]
for x in manifest:
    refs=[{"test":k,"status":evidence.get(k,("NOT_TESTED","Missing evidence"))[0],"scope":evidence.get(k,("NOT_TESTED","Missing evidence"))[1]} for k in x["evidence"]]
    statuses=[r["status"] for r in refs]
    status="FAIL" if "FAIL" in statuses else "PASS" if x["full_scope"] and statuses and all(s=="PASS" for s in statuses) else "PARTIAL" if "PASS" in statuses else "NOT_TESTED"
    results.append({**x,"status":status,"observations":refs})
counts=collections.Counter(r["status"] for r in results)
report={"candidate_sha":sha,"candidate_run":run,"counts":{s:counts[s] for s in ("PASS","FAIL","PARTIAL","NOT_TESTED")},"targets":results}
(out/"100-feature-report.json").write_text(json.dumps(report,indent=2))
lines=["# V113 — 100 target verification","","Candidate: `"+report["candidate_sha"]+"` / run "+str(run),"","PASS only within stated acceptance scope. PARTIAL is not PASS. NOT_TESTED is not FAIL. No physical device connected.","",str(report["counts"]),"","| ID | Group | Target | Status | Expected test | Actual evidence |","|---|---|---|---|---|---|"]
for r in results:
    observed="; ".join(o["test"]+" "+o["status"]+" — "+o["scope"] for o in r["observations"]) or "No matching execution evidence"
    lines.append("| "+" | ".join(str(v).replace("|","/").replace("\\n"," ") for v in (r["id"],r["group"],r["name"],r["status"],r["expected"],observed))+" |")
body="\n".join(lines)+"\n"
(out/"100-feature-report.md").write_text(body)
if os.environ.get("GITHUB_STEP_SUMMARY"):
    with open(os.environ["GITHUB_STEP_SUMMARY"],"a") as f:f.write(body)
print(report["counts"])
