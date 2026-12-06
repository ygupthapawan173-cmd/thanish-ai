#!/usr/bin/env bash
set -euo pipefail

# JARVIS V1000 External Autonomous Evolution Runner Bootstrap
# Does NOT touch production signing keys or the protected V1000 stable branch.

EVO_BASE_DIR="${EVO_BASE_DIR:-/opt/jarvis-evo}"
EVO_REPO_DIR="${EVO_REPO_DIR:-${EVO_BASE_DIR}/thanish-ai}"
EVO_STATE_DIR="${EVO_STATE_DIR:-${EVO_BASE_DIR}/state}"
EVO_LOCK_PATH="${EVO_LOCK_PATH:-${EVO_STATE_DIR}/supervisor.lock}"
EVO_STABLE_BRANCH="${EVO_STABLE_BRANCH:-v113-final-master-single-phase}"
EVO_DEV_BRANCH="${EVO_DEV_BRANCH:-v113-autonomous-evolution}"
GITHUB_REPO_URL="${GITHUB_REPO_URL:-https://github.com/ygupthapawan173-cmd/thanish-ai.git}"

if [[ "$EVO_DEV_BRANCH" == "$EVO_STABLE_BRANCH" || "$EVO_DEV_BRANCH" == main || "$EVO_DEV_BRANCH" == master || "$EVO_DEV_BRANCH" == v115-omega-brain || "$EVO_DEV_BRANCH" == v113-final-master* || "$EVO_DEV_BRANCH" == v1000-final-master* ]]; then
  echo "ERROR: Refusing protected runner target." >&2
  exit 1
fi

echo "[1/5] Creating isolated runner directories under ${EVO_BASE_DIR}..."
mkdir -p "${EVO_BASE_DIR}" "${EVO_STATE_DIR}" "${EVO_STATE_DIR}/logs" "${EVO_STATE_DIR}/reports"
chmod 700 "${EVO_STATE_DIR}"

echo "[2/5] Checking required system tools (git, python3, java 17)..."
for bin in git python3 java gradle; do
  if ! command -v "${bin}" >/dev/null 2>&1; then
    echo "ERROR: Required binary '${bin}' is not installed."
    exit 1
  fi
done

echo "[3/5] Cloning or updating repository without mutating ${EVO_STABLE_BRANCH}..."
if [ ! -d "${EVO_REPO_DIR}/.git" ]; then
  git clone "${GITHUB_REPO_URL}" "${EVO_REPO_DIR}"
fi

cd "${EVO_REPO_DIR}"
git fetch origin --prune
if [[ -n "$(git status --porcelain)" ]]; then
  echo "ERROR: Runner checkout contains local work; refusing reset." >&2
  exit 1
fi

if git show-ref --verify --quiet "refs/remotes/origin/${EVO_DEV_BRANCH}"; then
  git checkout -B "${EVO_DEV_BRANCH}" "origin/${EVO_DEV_BRANCH}"
else
  git checkout -B "${EVO_DEV_BRANCH}" "origin/${EVO_STABLE_BRANCH}"
fi

echo "[4/5] Writing systemd unit template (disabled by default until human activation)..."
cat <<EOF > "${EVO_BASE_DIR}/jarvis-evo.service"
[Unit]
Description=JARVIS V1000 Autonomous Evolution Supervisor
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
WorkingDirectory=${EVO_REPO_DIR}
Environment=EVO_REPO_ROOT=${EVO_REPO_DIR}
Environment=EVO_STATE_DIR=${EVO_STATE_DIR}
Environment=EVO_LOCK_PATH=${EVO_LOCK_PATH}
Environment=EVO_STABLE_BRANCH=${EVO_STABLE_BRANCH}
Environment=EVO_DEV_BRANCH=${EVO_DEV_BRANCH}
Environment=EVO_EMERGENCY_STOP=false
Environment=EVO_MAX_REPAIR_ATTEMPTS=3
Environment=EVO_DAILY_REPORT_TZ=Asia/Kolkata
Environment=EVO_EIGHT_PATCH_QUEUE=true
Environment=EVO_REPO_SLUG=ygupthapawan173-cmd/thanish-ai
EnvironmentFile=-${EVO_BASE_DIR}/evo.env
ExecStart=/usr/bin/python3 -m tools.evo.supervisor --daemon --interval 120
Restart=always
RestartSec=15
NoNewPrivileges=true
ProtectSystem=full

[Install]
WantedBy=multi-user.target
EOF

if [ ! -f "${EVO_BASE_DIR}/evo.env" ]; then
  cat <<'EOF' > "${EVO_BASE_DIR}/evo.env"
# Populate secrets locally; never commit this file.
KILO_API_KEY=
NVIDIA_API_KEY=
AIHUBMIX_API_KEY=
OPENCODE_ZEN_API_KEY=
# Optional explicitly authorized free-model allowlist (provider:model,provider:model).
EVO_FREE_MODEL_ALLOWLIST=
# Owner-controlled HTTPS report PUT endpoint and its server-only bearer credential.
# Configure the matching public read URL as repository variable EVO_REPORT_URL.
EVO_REPORT_PUBLISH_URL=
EVO_REPORT_PUBLISH_TOKEN=
# A fine-grained token scoped to this repository with actions:write, issues:read and contents:write.
GITHUB_TOKEN=
EOF
  chmod 600 "${EVO_BASE_DIR}/evo.env"
fi

echo "[5/5] Verifying Python module imports..."
PYTHONPATH="${EVO_REPO_DIR}" python3 -c "
import tools.evo.supervisor
import tools.evo.intelligence_engine
import tools.evo.repair_engine
import tools.evo.perf_gate
import tools.evo.security_qa_gate
import tools.evo.release_manager
import tools.evo.daily_telugu_report
import tools.evo.future_intelligence
print('Runner verification succeeded.')
"
