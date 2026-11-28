"""Evidence-only qualification of the immutable V113 candidate. No app changes."""
import json, pathlib, os, collections
root=pathlib.Path("verification")
out=root/"report"
out.mkdir(parents=True,exist_ok=True)
manifest=json.loads(pathlib.Path("ci/v113-verification-targets.json").read_text())
assert [x["id"] for x in manifest]==list(range(1,101))
runtime=json.loads((root/"runtime/master-feature-report.json").read_text())
assert str(runtime["run"])=="46181391667" and runtime["commit"]=="e29366d0e11912c1af05d8e33dcdefcdd389cb42", "Wrong runtime candidate"
provider=json.loads((root/"provider/provider-results.json").read_text())
jobs=json.loads((root/"jobs.json").read_text())
assert jobs["workflow_run"]["head_sha"]=="e29366d0e11912c1af05d8e33dcdefcdd389cb42" and jobs["workflow_run"]["id"]==46181391667
evidence={}
for prefix,rows in (("r",runtime["features"]),("p",provider)):
    for x in rows:
        evidence[prefix+":"+x["feature"]]=(x["status"],x["scope"])
for j in jobs["jobs"]:
    evidence["j:"+j["name"]]=("PASS" if j["conclusion"]=="success" else "FAIL" if j["conclusion"]=="failure" else "NOT_TESTED","GitHub Actions job conclusion; exact candidate")
results=[]
for x in manifest:
    refs=[{"test":k,"status":evidence.get(k,("NOT_TESTED","Missing evidence"))[0],"scope":evidence.get(k,("NOT_TESTED","Missing evidence"))[1]} for k in x["evidence"]]
    statuses=[r["status"] for r in refs]
    status="FAIL" if "FAIL" in statuses else "PASS" if x["full_scope"] and statuses and all(s=="PASS" for s in statuses) else "PARTIAL" if "PASS" in statuses else "NOT_TESTED"
    results.append({**x,"status":status,"observations":refs})
counts=collections.Counter(r["status"] for r in results)
report={"candidate_sha":"e29366d0e11912c1af05d8e33dcdefcdd389cb42","candidate_run":46181391667,"counts":{s:counts[s] for s in ("PASS","FAIL","PARTIAL","NOT_TESTED")},"targets":results}
(out/"100-feature-report.json").write_text(json.dumps(report,indent=2))
lines=["# V113 — 100 target verification","","Candidate: `"+report["candidate_sha"]+"` / run 46181391667","","PASS only within stated acceptance scope. PARTIAL is not PASS. NOT_TESTED is not FAIL. No physical device connected.","",str(report["counts"]),"","| ID | Group | Target | Status | Expected test | Actual evidence |","|---|---|---|---|---|---|"]
for r in results:
    observed="; ".join(o["test"]+" "+o["status"]+" — "+o["scope"] for o in r["observations"]) or "No matching execution evidence"
    lines.append("| "+" | ".join(str(v).replace("|","/").replace("\\n"," ") for v in (r["id"],r["group"],r["name"],r["status"],r["expected"],observed))+" |")
body="\n".join(lines)+"\n"
(out/"100-feature-report.md").write_text(body)
if os.environ.get("GITHUB_STEP_SUMMARY"):
    with open(os.environ["GITHUB_STEP_SUMMARY"],"a") as f:f.write(body)
print(report["counts"])
