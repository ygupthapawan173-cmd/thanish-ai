"""Consolidate current-run evidence, without promoting provider success to app E2E."""
import json, os, pathlib
runtime=json.loads(pathlib.Path("combined-runtime/master-feature-report.json").read_text())
assert runtime["commit"] == os.environ["GITHUB_SHA"]
assert runtime["run"] == os.environ["GITHUB_RUN_ID"]
provider=json.loads(pathlib.Path("combined-provider/provider-results.json").read_text())
by_name={r["feature"]:r for r in provider}
mapping={"Gemini REST chat":"Gemini chat","Gemini REST Telugu TTS":"Gemini Telugu TTS"}
for row in runtime["features"]:
    if row["feature"] in mapping:
        evidence=by_name.get(mapping[row["feature"]])
        if evidence:
            assert evidence["status"] in ("PASS","FAIL","NOT_TESTED")
            row.update(status=evidence["status"],scope="Same-run authenticated provider endpoint only; "+evidence["scope"],evidence="provider-results.json: "+evidence["feature"])
runtime["provider_endpoint_evidence"]=provider
counts={s:sum(r["status"]==s for r in runtime["features"]) for s in ("PASS","FAIL","NOT_TESTED")}
runtime["counts"]=counts
out=pathlib.Path("combined-qualification")
out.mkdir(exist_ok=True)
(out/"master-feature-report.json").write_text(json.dumps(runtime,indent=2))
lines=["# Combined master qualification (scope-limited)","",str(counts),"","| Feature | Status | Scope |","|---|---|---|"]
lines.extend("| "+r["feature"]+" | "+r["status"]+" | "+r["scope"]+" |" for r in runtime["features"])
lines.extend(["","## Separate provider endpoint results (not in-app E2E)","","| Feature | Status | Scope |","|---|---|---|"])
lines.extend("| "+r["feature"]+" | "+r["status"]+" | "+r["scope"]+" |" for r in provider)
body="\n".join(lines)+"\n"
(out/"master-feature-report.md").write_text(body)
with open(os.environ["GITHUB_STEP_SUMMARY"],"a") as f:f.write(body)
print(body)
