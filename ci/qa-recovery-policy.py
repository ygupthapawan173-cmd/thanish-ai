"""Classify failed current-run QA jobs without changing tests, signing, security or evidence.
Only explicitly transient infrastructure failures may cause an unchanged-source retry.
No model output, raw logs, or secret values are written to the recovery report.
"""
import json
import os
import pathlib
import re
import subprocess

TECH = {"build-and-verify", "code-security"}
def classify(name, log):
    log = re.sub(r"\x1b\[[0-9;?]*[ -/]*[@-~]", "", log)
    low = log.lower()
    if name == "final-verification":
        return "acceptance_evidence_required"
    if re.search(r"\b(?:fail(?:ed)? http|http)\s+(?:401|402|403|429)\b", low):
        return "provider_credentials_billing_or_quota"
    if name == "provider-api":
        if re.search(r"\b(?:fail http|http)\s+(?:502|503|504)\b", low):
            return "transient_infrastructure"
        return "provider_contract_or_unverified"
    if name in TECH:
        if re.search(r"(?m)^.*?e:\s+file://[^\n]*app/src/main/java/com/example/[^\n]+\.kt:", log) or "Ack playback did not start or took more than 2 seconds" in log:
            return "bounded_source_repair"
        if any(x in low for x in ("signature mismatch", "signing certificate mismatch", "certificate sha256 mismatch", "keystore password was incorrect", "signer mismatch", "missing owner keystore")):
            return "signing_or_security_blocker"
        # Never treat assertion failures, explicit test failures, or crashes as flaky infrastructure.
        if re.search(r"assertionerror|failures!!!|\bFAIL\b|app crashed|process crashed|compilation error|test failed", log, re.I):
            return "technical_failure_needs_diagnosis"
        if any(x in low for x in ("could not resolve host", "temporary failure in name resolution", "connection reset by peer", "502 bad gateway", "503 service unavailable", "504 gateway timeout", "emulator failed to boot", "device offline")):
            return "transient_infrastructure"
        return "technical_failure_needs_diagnosis"
    if name=="regression-and-dependencies": return "regression_needs_diagnosis"
    if name=="candidate-provenance": return "provenance_or_integrity_blocker"
    if name=="upgrade-review": return "review_or_security_blocker"
    return "manual_diagnosis"

def decision(rows):
    kinds={x["category"] for x in rows if x["category"]!="acceptance_evidence_required"}
    if "bounded_source_repair" in kinds and kinds <= {"bounded_source_repair","provider_credentials_billing_or_quota","transient_infrastructure"}: return "repair"
    if kinds == {"transient_infrastructure"}: return "retry"
    return "report"

def gh(*args):
    return subprocess.check_output(["gh","api",*args],text=True,errors="replace",timeout=90)
def main():
    repo=os.environ["GITHUB_REPOSITORY"]
    run=os.environ["GITHUB_RUN_ID"]
    jobs=json.loads(gh(f"repos/{repo}/actions/runs/{run}/jobs?per_page=100"))["jobs"]
    rows=[]
    for job in jobs:
        if job["conclusion"]!="failure": continue
        name=job["name"]
        try:
            log=gh(f"repos/{repo}/actions/jobs/{job['id']}/logs") if name!="final-verification" else ""
            category=classify(name,log)
        except (OSError,subprocess.SubprocessError,ValueError):
            category="logs_unavailable"
        rows.append({"job":name,"category":category})
    action=decision(rows)
    pathlib.Path("recovery-report.json").write_text(json.dumps({"run":run,"action":action,"failures":rows},indent=2)+"\n")
    with open(os.environ["GITHUB_STEP_SUMMARY"],"a") as f:
        f.write("## All QA failure recovery\n\n")
        for row in rows: f.write(row["job"]+": "+row["category"]+"\n\n")
        f.write("Recovery action: "+action+". Unverified acceptance remains blocked.\n")
    with open(os.environ["GITHUB_OUTPUT"],"a") as f: f.write("action="+action+"\n")
if __name__=="__main__": main()
