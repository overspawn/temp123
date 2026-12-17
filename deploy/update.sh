#!/usr/bin/env bash
# Pull the latest code, rebuild, and restart. Run as root:
#   bash /opt/blockbet/deploy/update.sh            latest version of the branch
#   bash /opt/blockbet/deploy/update.sh <commit>   exactly that release (to roll out updates one at a time)
# Everything is inside main() so bash has read the whole script before git changes this file.
set -euo pipefail
main() {
  local REPO
  REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
  [ "$(id -u)" -eq 0 ] || { echo "run as root"; exit 1; }
  cd "$REPO"
  if [ -n "${1:-}" ]; then
    sudo -u blockbet git fetch -q origin
    sudo -u blockbet git checkout -q --detach "$1"
  else
    local BR
    BR="$(sudo -u blockbet git config --get blockbet.branch || true)"
    [ -n "$BR" ] || BR="$(sudo -u blockbet git rev-parse --abbrev-ref HEAD)"
    [ "$BR" != "HEAD" ] || BR=claude/blockbet-backend-scaffold
    sudo -u blockbet git config blockbet.branch "$BR"
    sudo -u blockbet git fetch -q origin
    sudo -u blockbet git checkout -q "$BR"
    sudo -u blockbet git merge -q --ff-only "origin/$BR"
  fi
  echo "Deploying $(sudo -u blockbet git log -1 --format='%h %s')"
  (cd backend && sudo -u blockbet npm ci --omit=dev --no-audit --no-fund --loglevel=error)
  (cd plugin && sudo -u blockbet ./mvnw -q -B package)
  (cd donate-plugin && sudo -u blockbet ./mvnw -q -B package)
  install -o blockbet -g blockbet -m 644 plugin/target/BlockBet.jar /opt/mc/plugins/BlockBet.jar
  install -o blockbet -g blockbet -m 644 donate-plugin/target/BlockBetDonate.jar /opt/mc/plugins/BlockBetDonate.jar
  systemctl restart blockbet-backend
  echo "Backend restarted. Restarting Minecraft (players are kicked for ~30 seconds)..."
  systemctl restart blockbet-mc
  echo "Done."
}
main "$@"
exit
