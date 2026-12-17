#!/usr/bin/env bash
# BlockBet one-time VPS setup for Ubuntu 24.04. Run as root from the cloned repo:
#   bash /opt/blockbet/deploy/setup.sh
# Safe to run again: existing settings, database and world are kept.
#
# What it does:
#   firewall (SSH + Minecraft only), Java 25, Node 22, a 'blockbet' user that runs everything,
#   backend settings in /etc/blockbet/backend.env (asks for xpub + Alchemy URL),
#   database in /var/lib/blockbet, Paper 26.4 + ViaVersion/ViaBackwards/ViaRewind + BlockBet in /opt/mc,
#   two services that start on boot: blockbet-backend and blockbet-mc.
# The seed phrase is never asked for and never belongs on this server.
set -euo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MC=/opt/mc
DATA=/var/lib/blockbet
ENV_FILE=/etc/blockbet/backend.env
MC_VERSION=26.4
MC_MEMORY="${MC_MEMORY:-4G}"     # 8 GB VPS: 4 GB for Minecraft, the rest for the OS + backend
SKIP_SYSTEM="${SKIP_SYSTEM:-0}"  # 1 = skip firewall/systemd (used for testing in a container)

say()  { printf '\n\033[1;34m==> %s\033[0m\n' "$*"; }
ok()   { printf '    \033[32m%s\033[0m\n' "$*"; }
die()  { printf '\n\033[1;31mERROR: %s\033[0m\n' "$*" >&2; exit 1; }

[ "$(id -u)" -eq 0 ] || die "run this as root (sudo bash $0)"
grep -q 'VERSION_ID="24.04"' /etc/os-release || echo "Warning: written for Ubuntu 24.04; continuing anyway."

# ---------------------------------------------------------------- packages
say "Installing system packages"
export DEBIAN_FRONTEND=noninteractive
apt-get update -q
apt-get install -y -q git tmux curl wget gpg openssl ufw ca-certificates python3 >/dev/null
ok "base packages"

if ! command -v node >/dev/null || [ "$(node -p 'process.versions.node.split(".")[0]')" -lt 22 ]; then
  curl -fsSL https://deb.nodesource.com/setup_22.x | bash - >/dev/null
  apt-get install -y -q nodejs >/dev/null
fi
ok "node $(node -v)"

if ! command -v java >/dev/null || ! java -version 2>&1 | grep -q '"25'; then
  wget -qO - https://packages.adoptium.net/artifactory/api/gpg/key/public | gpg --dearmor --yes -o /etc/apt/trusted.gpg.d/adoptium.gpg
  echo "deb https://packages.adoptium.net/artifactory/deb $(. /etc/os-release && echo "$VERSION_CODENAME") main" > /etc/apt/sources.list.d/adoptium.list
  apt-get update -q && apt-get install -y -q temurin-25-jdk >/dev/null
fi
ok "$(java -version 2>&1 | grep -m1 version)"

# ---------------------------------------------------------------- firewall
if [ "$SKIP_SYSTEM" != 1 ]; then
  say "Firewall: only SSH and Minecraft are reachable"
  SSH_PORT="$(echo "${SSH_CONNECTION:-x x x 22}" | awk '{print $4}')"
  ufw allow "$SSH_PORT/tcp" >/dev/null
  ufw allow OpenSSH >/dev/null
  ufw allow 25565/tcp >/dev/null
  ufw --force enable >/dev/null
  ok "allowed: SSH ($SSH_PORT), Minecraft (25565). The backend API stays private on 127.0.0.1."
fi

# ---------------------------------------------------------------- user + folders
id blockbet >/dev/null 2>&1 || useradd --system --create-home --home-dir /home/blockbet --shell /bin/bash blockbet
mkdir -p "$DATA/backups" "$MC/plugins/BlockBet" /etc/blockbet
chown -R blockbet:blockbet "$DATA" "$MC"
chmod 700 "$DATA"

# ---------------------------------------------------------------- backend settings
say "Backend settings"
if [ -f "$ENV_FILE" ]; then
  ok "keeping existing $ENV_FILE"
else
  XPUB="${XPUB:-}"
  while [[ ! "$XPUB" =~ ^xpub[1-9A-HJ-NP-Za-km-z]{100,}$ ]]; do
    read -rp "Paste your xpub (starts with xpub, NOT the seed phrase): " XPUB
  done
  RPC_URL="${RPC_URL:-}"
  while [ -z "$RPC_URL" ]; do
    read -rsp "Paste your Alchemy Ethereum mainnet URL (hidden as you type): " RPC_URL; echo
  done
  HEX="$(curl -fsS -X POST -H 'content-type: application/json' \
         --data '{"jsonrpc":"2.0","id":1,"method":"eth_blockNumber","params":[]}' "$RPC_URL" \
         | python3 -c 'import json,sys; print(json.load(sys.stdin)["result"])')" \
    || die "that RPC URL did not answer. Check the Alchemy URL and try again."
  START_BLOCK=$((HEX))
  umask 077
  cat > "$ENV_FILE" <<EOF
# BlockBet backend settings. Secret: never share or screenshot this file.
PLUGIN_KEY=$(openssl rand -hex 32)
DEPOSIT_XPUB=$XPUB
RPC_URL=$RPC_URL
DB_PATH=$DATA/blockbet.db
BACKUP_DIR=$DATA/backups
ENV_PATH=$ENV_FILE
WATCHER_START_BLOCK=$START_BLOCK
# Encrypted off-box backups (docs/BACKUPS.md). Pick a long passphrase, keep it in a password manager, then uncomment:
# BACKUP_PASSPHRASE=
# BACKUP_UPLOAD_CMD=rclone copy "\$BACKUP_FILE" b2:blockbet-backups

# House reserve (docs/RESERVE.md): the house's own starting money in units (100 units = 1 coin = \$1),
# recorded once on first start. Paid-coin bets are refused until it is set. Example: 25,000 coins:
# RESERVE_START=2500000
# Staff accounts (advertising/testing): Minecraft UUIDs, comma separated. They only hold staff coins, never counted.
# STAFF_UUIDS=

# Read-only Telegram bot for the owners (docs/RESERVE.md):
# TELEGRAM_BOT_TOKEN=
# TELEGRAM_ADMIN_IDS=
# TELEGRAM_STAFF_CHAT=
# Donation bot on Telegram (donate-plugin/README.md): a different bot from the one above. Players ask it for a
# one-use /donate code; donated coins are burned, nothing is paid out.
# DONATE_BOT_TOKEN=
EOF
  umask 022
  ok "saved $ENV_FILE (only root can read it). Watching deposits from block $START_BLOCK."
fi
chmod 600 "$ENV_FILE"
PLUGIN_KEY="$(grep '^PLUGIN_KEY=' "$ENV_FILE" | cut -d= -f2)"

say "Backend dependencies"
(cd "$REPO/backend" && npm ci --omit=dev --no-audit --no-fund --loglevel=error)
chown -R blockbet:blockbet "$REPO"
ok "done"

# ---------------------------------------------------------------- minecraft
say "Downloading Paper $MC_VERSION and the Via plugins"
fetch() { # url sha-algo expected-hash dest
  local tmp; tmp="$(mktemp)"
  curl -fsSL -o "$tmp" "$1"
  echo "$3  $tmp" | "${2}sum" -c --quiet - || die "checksum mismatch for $1"
  install -o blockbet -g blockbet -m 644 "$tmp" "$4"; rm -f "$tmp"
}
read -r P_URL P_SHA < <(curl -fsS "https://fill.papermc.io/v3/projects/paper/versions/$MC_VERSION/builds/latest" \
  | python3 -c 'import json,sys; d=json.load(sys.stdin)["downloads"]["server:default"]; print(d["url"], d["checksums"]["sha256"])')
fetch "$P_URL" sha256 "$P_SHA" "$MC/paper.jar"
ok "paper: $(basename "$P_URL")"
for p in viaversion viabackwards viarewind; do
  read -r V_URL V_SHA V_NAME < <(curl -fsS -G "https://api.modrinth.com/v2/project/$p/version" --data-urlencode 'loaders=["paper"]' \
    | python3 -c 'import json,sys; v=[x for x in json.load(sys.stdin) if x["version_type"]=="release"][0]; f=v["files"][0]; print(f["url"], f["hashes"]["sha512"], f["filename"])')
  for f in "$MC"/plugins/*.jar; do   # remove the old version of this plugin
    case "$(basename "$f" | tr '[:upper:]' '[:lower:]')" in "$p"-*) rm -f "$f" ;; esac
  done
  fetch "$V_URL" sha512 "$V_SHA" "$MC/plugins/$V_NAME"
  ok "$V_NAME"
done

say "Building the BlockBet plugin"
(cd "$REPO/plugin" && sudo -u blockbet ./mvnw -q -B package)
(cd "$REPO/donate-plugin" && sudo -u blockbet ./mvnw -q -B package)
install -o blockbet -g blockbet -m 644 "$REPO/plugin/target/BlockBet.jar" "$MC/plugins/BlockBet.jar"
install -o blockbet -g blockbet -m 644 "$REPO/donate-plugin/target/BlockBetDonate.jar" "$MC/plugins/BlockBetDonate.jar"
ok "BlockBet.jar and BlockBetDonate.jar installed"

if [ ! -f "$MC/eula.txt" ] || ! grep -q 'eula=true' "$MC/eula.txt"; then
  echo
  echo "Minecraft servers require you to accept Mojang's EULA: https://aka.ms/MinecraftEULA"
  ANSWER="${AGREE_EULA:-}"
  [ -n "$ANSWER" ] || read -rp "Do you agree to the Minecraft EULA? (yes/no): " ANSWER
  [ "$ANSWER" = yes ] || die "the server can't run without accepting the EULA."
  echo "eula=true" > "$MC/eula.txt"
fi

if [ ! -f "$MC/server.properties" ]; then
  cat > "$MC/server.properties" <<EOF
motd=§f§lBlock§b§lBet §7blockbet.club
online-mode=true
enforce-secure-profile=false
server-port=25565
max-players=60
view-distance=8
simulation-distance=6
difficulty=peaceful
spawn-protection=16
EOF
fi
# Never run the real server in offline mode: anyone could log in as an owner.
sed -i 's/^online-mode=.*/online-mode=true/' "$MC/server.properties"
# Old clients (1.8 to 1.18, through ViaVersion) have no chat signing key: with secure profiles enforced
# the server turns their chat off ("Chat disabled due to missing profile public key").
sed -i 's/^enforce-secure-profile=.*/enforce-secure-profile=false/' "$MC/server.properties"

if [ ! -f "$MC/plugins/BlockBet/config.yml" ]; then
  say "Admins for /bbadmin (read-only lookups)"
  OWNERS="${OWNERS:-}"
  [ -n "$OWNERS" ] || read -rp "Owner Minecraft names, separated by spaces (or leave empty): " OWNERS
  ADMINS=""
  for n in $OWNERS; do
    id="$(curl -fsS 2>/dev/null "https://api.mojang.com/users/profiles/minecraft/$n" | python3 -c 'import json,sys; print(json.load(sys.stdin)["id"])' 2>/dev/null || true)"
    if [ -n "$id" ]; then
      u="${id:0:8}-${id:8:4}-${id:12:4}-${id:16:4}-${id:20:12}"
      ADMINS="$ADMINS\n  - \"$u\"   # $n"; ok "$n -> $u"
    else echo "    could not find Minecraft account '$n' (skipped)"; fi
  done
  python3 - "$REPO/plugin/src/main/resources/config.yml" "$MC/plugins/BlockBet/config.yml" "$PLUGIN_KEY" "$ADMINS" <<'PY'
import sys
src, dst, key, admins = sys.argv[1:]
s = open(src).read()
s = s.replace('plugin-key: change-me', 'plugin-key: ' + key)
s = s.replace('api-url: http://localhost:3000', 'api-url: http://127.0.0.1:3000')
if admins: s = s.replace('admins: []', 'admins:' + admins.replace('\\n', '\n'))
open(dst, 'w').write(s)
PY
  chmod 600 "$MC/plugins/BlockBet/config.yml"
fi
# keep the plugin key in step with the backend
sed -i "s/^plugin-key: .*/plugin-key: $PLUGIN_KEY/" "$MC/plugins/BlockBet/config.yml"

cat > "$MC/start.sh" <<EOF
#!/usr/bin/env bash
# Runs inside tmux (see 'mc-console'). Restarts the server if it crashes.
cd $MC
while true; do
  java -Xms$MC_MEMORY -Xmx$MC_MEMORY -XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=200 \\
    -XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC -XX:+AlwaysPreTouch -XX:G1NewSizePercent=30 \\
    -XX:G1MaxNewSizePercent=40 -XX:G1HeapRegionSize=8M -XX:G1ReservePercent=20 -XX:G1HeapWastePercent=5 \\
    -XX:G1MixedGCCountTarget=4 -XX:InitiatingHeapOccupancyPercent=15 -XX:G1MixedGCLiveThresholdPercent=90 \\
    -XX:SurvivorRatio=32 -XX:+PerfDisableSharedMem -XX:MaxTenuringThreshold=1 \\
    -jar paper.jar --nogui
  [ -f $MC/.stopping ] && break
  echo "Server stopped unexpectedly. Restarting in 10 seconds (Ctrl+C to cancel)."
  sleep 10
done
EOF
chmod 755 "$MC/start.sh"
chown -R blockbet:blockbet "$MC"

cat > /usr/local/bin/mc-console <<'EOF'
#!/bin/sh
# Open the Minecraft server console. Leave it running with Ctrl+B then D.
exec sudo -u blockbet tmux attach -t mc
EOF
chmod 755 /usr/local/bin/mc-console

# ---------------------------------------------------------------- services
if [ "$SKIP_SYSTEM" != 1 ]; then
  say "Installing services"
  cat > /etc/systemd/system/blockbet-backend.service <<EOF
[Unit]
Description=BlockBet backend (API, deposit watcher, backups)
After=network-online.target
Wants=network-online.target

[Service]
User=blockbet
WorkingDirectory=$REPO/backend
EnvironmentFile=$ENV_FILE
ExecStart=/usr/bin/node --experimental-sqlite src/server.js
Restart=always
RestartSec=5
NoNewPrivileges=true
ProtectSystem=strict
ProtectHome=true
PrivateTmp=true
ReadWritePaths=$DATA

[Install]
WantedBy=multi-user.target
EOF
  cat > /etc/systemd/system/blockbet-mc.service <<EOF
[Unit]
Description=BlockBet Minecraft server (console: mc-console)
After=network-online.target blockbet-backend.service
Wants=network-online.target

[Service]
Type=forking
User=blockbet
WorkingDirectory=$MC
ExecStartPre=/bin/rm -f $MC/.stopping
ExecStart=/usr/bin/tmux new-session -d -s mc $MC/start.sh
ExecStop=/bin/sh -c 'touch $MC/.stopping; /usr/bin/tmux send-keys -t mc stop Enter; for i in \$(seq 1 90); do /usr/bin/tmux has-session -t mc 2>/dev/null || exit 0; sleep 1; done'
TimeoutStopSec=120
Restart=on-failure

[Install]
WantedBy=multi-user.target
EOF
  systemctl daemon-reload
  systemctl enable --now blockbet-backend >/dev/null
  systemctl enable blockbet-mc >/dev/null
  systemctl restart blockbet-mc
  sleep 3
  systemctl is-active --quiet blockbet-backend && ok "backend running" || die "backend failed: journalctl -u blockbet-backend -n 50"
  systemctl is-active --quiet blockbet-mc && ok "minecraft starting (takes about 30 seconds)" || die "minecraft failed: journalctl -u blockbet-mc -n 50"
fi

IP="$(curl -fsS https://api.ipify.org 2>/dev/null || hostname -I | awk '{print $1}')"
cat <<EOF

$(printf '\033[1;32m')BlockBet is set up.$(printf '\033[0m')
  Join:              $IP  (then point play.blockbet.club at it)
  Minecraft console: mc-console          (leave with Ctrl+B then D)
  Backend logs:      journalctl -u blockbet-backend -f
  Update later:      bash $REPO/deploy/update.sh
  Settings:          $ENV_FILE  and  $MC/plugins/BlockBet/config.yml
  Database/backups:  $DATA
EOF
