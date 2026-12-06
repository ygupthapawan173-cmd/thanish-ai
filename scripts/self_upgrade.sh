#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
BRANCH="v115-omega-brain"
CMD="${1:-help}"

case "$CMD" in
  inspect)
    git status -s
    git diff --stat || true
    ;;
  push)
    MSG="${2:-chore: self-upgrade patch on v115-omega-brain}"
    git add -A
    if git diff --cached --quiet; then
      echo "NO_CHANGES_TO_PUSH"
      exit 0
    fi
    git commit -m "$MSG"
    git push origin "$BRANCH"
    echo "PUSHED_TO_${BRANCH}"
    ;;
  status)
    gh run list -b "$BRANCH" -L 3 --json databaseId,status,conclusion,displayTitle,url
    ;;
  watch)
    RUN_ID="$(gh run list -b "$BRANCH" -L 1 --json databaseId -q '.[0].databaseId')"
    gh run watch "$RUN_ID"
    ;;
  rollback)
    echo "Automatic destructive rollback disabled. Use the reviewed Evolution recovery workflow or a reviewed revert commit." >&2
    exit 1
    ;;
  *)
    echo "Usage: $0 {inspect|push \"commit msg\"|status|watch|rollback}"
    ;;
esac
