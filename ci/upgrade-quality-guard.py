"""Check newly added text and sensitive filenames; never print matched values."""
import os
import pathlib
import re
import subprocess

def git(*args):
    return subprocess.check_output(["git", *args])
base=os.environ.get("QA_BEFORE","")
head=git("rev-parse","HEAD").decode().strip()
patterns=[
    ("Google API credential",re.compile(r"AIza[0-9A-Za-z_-]{35}")),
    ("GitHub token",re.compile(r"(?:gh[pousr]_[0-9A-Za-z]{30,}|github_pat_[0-9A-Za-z_]{40,})")),
    ("OpenAI/Anthropic credential",re.compile(r"sk-(?:proj-|ant-)?[0-9A-Za-z_-]{30,}")),
    ("AWS access credential",re.compile(r"(?:AKIA|ASIA)[A-Z0-9]{16}")),
    ("private key",re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH |ENCRYPTED )?PRIVATE KEY-----")),
]
suffixes={".kt",".java",".kts",".gradle",".py",".sh",".yml",".yaml",".json",".xml",".properties",".toml",".js",".ts",".env",".md",".txt"}
def sensitive(p):
    name=p.name.lower()
    return (name in {".env","local.properties","credentials.json","secrets.json","google-services.json"}
            or p.suffix.lower() in {".jks",".keystore",".p12",".pfx",".key",".pem"})
def relevant(p):
    return p.suffix.lower() in suffixes or p.name==".env"
valid=bool(re.fullmatch(r"[0-9a-f]{40}",base)) and base!="0"*40
if valid:
    valid=subprocess.run(["git","cat-file","-e",base+"^{commit}"],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL).returncode==0
findings=set()
if valid:
    paths=git("diff","--name-only","-z","--diff-filter=ACMR",base,head).decode(errors="replace").split("\0")
    added=set(git("diff","--name-only","-z","--diff-filter=A",base,head).decode(errors="replace").split("\0"))
else:
    paths=git("ls-files","-z","--","app/src/main","ci",".github","app/build.gradle.kts","build.gradle.kts","settings.gradle.kts","gradle.properties").decode(errors="replace").split("\0")
    added=set()
for rel in filter(None,paths):
    p=pathlib.Path(rel)
    if rel in added and sensitive(p):
        findings.add((rel,"new sensitive filename"))
    if not relevant(p) or not p.is_file() or p.is_symlink():
        continue
    if valid:
        lines=(x[1:] for x in git("diff","--no-ext-diff","--no-color","--unified=0",base,head,"--",rel).decode(errors="replace").splitlines() if x.startswith("+") and not x.startswith("+++"))
    else:
        if p.stat().st_size>2_000_000:
            continue
        lines=p.read_text(errors="replace").splitlines()
    for line in lines:
        for label,pattern in patterns:
            if pattern.search(line):
                findings.add((rel,label))
if findings:
    for rel,label in sorted(findings):
        print(f"Potential committed credential: {rel} ({label}); value suppressed.")
    raise SystemExit("Credential guard failed; investigate and rotate real exposed keys.")
print("PASS: credential pattern guard ("+("upgrade diff" if valid else "tracked source fallback")+")")
