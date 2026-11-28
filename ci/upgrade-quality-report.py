"""Summarize existing emulator evidence. Missing evidence never becomes PASS."""
import json, os, pathlib, re, statistics
p=pathlib.Path("runtime-report")
out=pathlib.Path("quality-report")
out.mkdir(exist_ok=True)
def read(name):
    f=p/name
    return f.read_text(errors="replace") if f.is_file() else ""
def times(name):
    return {k:int(v) for k,v in re.findall(r"(?m)^(TotalTime|WaitTime|ThisTime):\s*(\d+)",read(name))}
mem=read("soak-memory.txt")
pss=[int(v.replace(",","")) for v in re.findall(r"TOTAL PSS:\s*([\d,]+)",mem)]
if not pss:
    pss=[int(v.replace(",","")) for v in re.findall(r"(?m)^\s*TOTAL\s+([\d,]+)\s+\d+",mem)]
tests={}
for line in read("test-results.txt").splitlines():
    m=re.fullmatch(r"(PASS|FAIL)\s+(.+)",line)
    if m:
        tests[m[2]]=m[1]
crash_files=list(p.glob("*crash*.txt"))
pkg="com.aistudio.pandubabu.omega.v19ultra"
crash_matches=sum(sum(pkg in line for line in f.read_text(errors="replace").splitlines()) for f in crash_files)
report={"commit":os.environ.get("GITHUB_SHA"),"run":os.environ.get("GITHUB_RUN_ID"),
        "lint_step":os.environ.get("QA_LINT_OUTCOME") or "NOT_TESTED",
        "launch_ms":times("launch.txt") or None,"resume_ms":times("resume.txt") or None,
        "soak_pss_kib":({"samples":len(pss),"min":min(pss),"median":statistics.median(pss),"max":max(pss)} if pss else None),
        "crash_log_files":len(crash_files),"crash_package_line_matches":crash_matches if crash_files else None,
        "runtime_checks":{"passed":sum(v=="PASS" for v in tests.values()),"failed":sum(v=="FAIL" for v in tests.values()),"scope":"recorded checks only"},
        "physical_battery_drain":"NOT_TESTED","human_wake_latency":"NOT_TESTED","pixel_visual_regression":"NOT_TESTED",
        "dependency_vulnerability_scan":"NOT_TESTED; inventory is not a vulnerability scan"}
(out/"quality-summary.json").write_text(json.dumps(report,indent=2)+"\n")
rows=["## Upgrade quality diagnostics","","Emulator measurements only. Missing measurements are NOT_TESTED. Android lint is diagnostic until a reviewed baseline is established.","",
      "| Metric | Evidence |","|---|---|",
      "| Android lint step | "+report["lint_step"]+" |",
      "| Launch timing | "+str(report["launch_ms"] or "NOT_TESTED")+" |",
      "| Resume timing | "+str(report["resume_ms"] or "NOT_TESTED")+" |",
      "| Soak memory PSS (KiB) | "+str(report["soak_pss_kib"] or "NOT_TESTED")+" |",
      "| Crash-log package line matches | "+str(report["crash_package_line_matches"] if crash_files else "NOT_TESTED")+" (not a crash count) |",
      "| Recorded runtime checks | "+str(report["runtime_checks"])+" |",
      "| Physical battery / human wake latency / pixel baseline | NOT_TESTED |"]
body="\n".join(rows)+"\n"
(out/"quality-summary.md").write_text(body)
if os.environ.get("GITHUB_STEP_SUMMARY"):
    with open(os.environ["GITHUB_STEP_SUMMARY"],"a") as f:f.write(body)
