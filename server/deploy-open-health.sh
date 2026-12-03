#!/usr/bin/env bash
# Deploy the open_health fork (branch mazzella) on the Mac mini: pull, build, restart the dashboard.
# Usage: DEPLOY_HOST=user@host [OPEN_HEALTH_DIR=/opt/code/open_health] ./deploy-open-health.sh
set -euo pipefail
ssh "${DEPLOY_HOST:?set DEPLOY_HOST=user@host}" ". ~/.nvm/nvm.sh >/dev/null; . ~/.cargo/env
  cd '${OPEN_HEALTH_DIR:-/opt/code/open_health}' && git pull -q --ff-only
  cargo build -q --release -p oura-cli
  pm2 restart oura-dashboard >/dev/null && git log -1 --format='deployed %h %s'"
