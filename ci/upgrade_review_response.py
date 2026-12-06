"""Strict normalization of advisory review responses; never convert malformed data into a clean review."""

def parse_findings(answer):
    if isinstance(answer, dict):
        findings = answer.get("findings")
    elif isinstance(answer, list):
        findings = answer
    else:
        raise ValueError("Expected object or list")
    if not isinstance(findings, list):
        raise ValueError("Expected findings list")
    for item in findings:
        if not isinstance(item, dict):
            raise ValueError("Expected finding object")
        if not all(isinstance(item.get(k), str) and item[k].strip() for k in ("severity", "description")):
            raise ValueError("Incomplete finding")
    return [{"severity": item["severity"], "description": item["description"]} for item in findings[:5]]



def authorized_codex():
    """Check authorization without logging in or exposing any credential."""
    import os
    import shutil
    import subprocess

    if os.environ.get("JARVIS_CODEX_RUNNER") != "true":
        raise RuntimeError("Codex runner not authorized")
    cli = shutil.which("codex")
    if not cli:
        raise RuntimeError("Codex CLI unavailable")
    allowed_env = {
        "PATH", "HOME", "USER", "LOGNAME", "TMPDIR", "TMP", "TEMP", "CODEX_HOME",
        "XDG_CONFIG_HOME", "XDG_DATA_HOME", "XDG_CACHE_HOME", "LANG", "LC_ALL",
        "SSL_CERT_FILE", "SSL_CERT_DIR",
    }
    env = {k: v for k, v in os.environ.items() if k in allowed_env}
    status = subprocess.run([cli, "login", "status"], env=env, capture_output=True,
                            text=True, timeout=15, check=False)
    login_status = (status.stdout + status.stderr).lower()
    if status.returncode != 0 or "chatgpt" not in login_status or "api key" in login_status:
        raise RuntimeError("ChatGPT-authenticated Codex CLI required")
    return cli, env


def run_codex_json(prompt, schema):
    """Explicitly authorized ChatGPT runner on an isolated trusted host."""
    import json
    import pathlib
    import subprocess
    import tempfile
    cli, env = authorized_codex()
    # Only supplied snippets/diff are passed to the model. No working repository is
    # mounted in the temporary working directory; no API-key fallback or retries.
    with tempfile.TemporaryDirectory(prefix="jarvis-codex-") as tmp:
        directory = pathlib.Path(tmp)
        schema_file = directory / "schema.json"
        answer_file = directory / "answer.json"
        schema_file.write_text(json.dumps(schema), encoding="utf-8")
        result = subprocess.run(
            [cli, "exec", "--sandbox", "read-only", "--ask-for-approval", "never",
             "--skip-git-repo-check", "--output-schema", str(schema_file),
             "--output-last-message", str(answer_file), "-"],
            input=prompt, text=True, cwd=directory, env=env,
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=120, check=False,
        )
        if result.returncode != 0 or not answer_file.is_file() or answer_file.stat().st_size > 128000:
            raise RuntimeError("Codex unavailable, limited or invalid output")
        return json.loads(answer_file.read_text(encoding="utf-8"))


if __name__ == "__main__":
    import argparse
    import subprocess
    parser = argparse.ArgumentParser(description="Opt-in external Codex verification; no repository modifications.")
    parser.add_argument("mode", choices=("check-auth", "check-live"))
    args = parser.parse_args()
    try:
        if args.mode == "check-auth":
            authorized_codex()
            print("PASS: ChatGPT-authenticated Codex CLI detected. Live generation not tested.")
        else:
            answer = run_codex_json("Return only a JSON object with ok set to true.", {
                "type": "object", "properties": {"ok": {"type": "boolean"}},
                "required": ["ok"], "additionalProperties": False
            })
            if not isinstance(answer, dict) or set(answer) != {"ok"} or answer["ok"] is not True:
                raise ValueError("Unexpected live probe output")
            print("PASS: authenticated Codex JSON probe. Automatic source repair not tested.")
    except (ValueError, RuntimeError, OSError, subprocess.TimeoutExpired):
        print("NOT_TESTED: authorized ChatGPT Codex CLI or live probe unavailable.")
        raise SystemExit(1)
