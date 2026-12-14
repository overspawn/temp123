# BlockBet

A Minecraft-oriented casino server. (Working name, subject to change.)

## Status

Backend, plugin, five games (menu and physical stations), rewards, leaderboards and the deposit watcher are built
and tested. See `docs/DESIGN.md` for what's left before launch, and `plugin/README.md` for commands.

## Money
1 coin = $1. ETH deposits are credited at the Chainlink ETH/USD price when they confirm (minimum $10, `MIN_DEPOSIT_USD`). The backend stores balances and bets as whole hundredths of a coin, so every amount has 2 decimals and the game math stays exact. See `docs/SPEC.md` and `docs/DESIGN.md`.

## Running it on a VPS (Ubuntu 24.04)
On a fresh VPS, as root:
```
git clone -b claude/blockbet-backend-scaffold https://github.com/overspawn/temp123.git /opt/blockbet
bash /opt/blockbet/deploy/setup.sh
```
It asks for your xpub, your Alchemy URL, whether you accept the Minecraft EULA, and the owners' Minecraft names. Then it installs everything and starts two services on boot. Never put the seed phrase on the server. `mc-console` opens the Minecraft console; `bash /opt/blockbet/deploy/update.sh` updates to the latest code.
