#!/usr/bin/env bash
# Deploy the open_health fork (branch mazzella) on the Mac mini: pull, build, restart the dashboard.
set -euo pipefail
ssh user@host '. ~/.nvm/nvm.sh >/dev/null; . ~/.cargo/env
  cd /opt/code/open_health && git pull -q --ff-only
  cargo build -q --release -p oura-cli
  pm2 restart oura-dashboard >/dev/null && git log -1 --format="deployed %h %s"'
