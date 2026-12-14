#!/usr/bin/env bash
# Pull the latest code, rebuild, and restart. Run as root: bash /opt/blockbet/deploy/update.sh
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
[ "$(id -u)" -eq 0 ] || { echo "run as root"; exit 1; }
cd "$REPO"
sudo -u blockbet git pull --ff-only
(cd backend && sudo -u blockbet npm ci --omit=dev --no-audit --no-fund --loglevel=error)
(cd plugin && sudo -u blockbet ./mvnw -q -B package)
install -o blockbet -g blockbet -m 644 plugin/target/BlockBet.jar /opt/mc/plugins/BlockBet.jar
systemctl restart blockbet-backend
echo "Backend restarted. Restarting Minecraft (players are kicked for ~30 seconds)..."
systemctl restart blockbet-mc
echo "Done."
