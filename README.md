# BlockBet

A Minecraft-oriented casino server. (Working name, subject to change.)

## Status

Backend, plugin, five games (menu and physical stations), rewards, leaderboards and the deposit watcher are built
and tested. See `docs/DESIGN.md` for what's left before launch, and `plugin/README.md` for commands.

## Money
1 coin = $1. ETH deposits are credited at the Chainlink ETH/USD price when they confirm (minimum $10, `MIN_DEPOSIT_USD`). The backend stores balances and bets as whole hundredths of a coin, so every amount has 2 decimals and the game math stays exact. See `docs/SPEC.md` and `docs/DESIGN.md`.

## Deposit wallet and xpub
Setup asks for an **xpub**: the public key of a separate deposit wallet, used to make a unique ETH address for each
player. Make it on your own PC, never on the server:
1. Install Node.js 22 or newer (LTS) from nodejs.org.
2. Download this branch as a ZIP from GitHub and extract it. In PowerShell, `cd` into its `backend` folder and run `npm install`.
3. Turn off Wi-Fi or unplug the network, then run `node scripts/wallet.js new`.
4. Write the 12 words on paper, type them back to check, and copy the `xpub...` line it prints. Then close the window.

The seed never goes on the server, in a chat, a photo or a password manager that syncs online. It is only needed later,
typed by hand, to sweep deposits (`scripts/sweep.js`). `node scripts/wallet.js xpub` prints the xpub again from the seed.
Wallet apps like MetaMask do not show this xpub, and a hardware wallet's seed must never be typed into a PC.

## Running it on a VPS (Ubuntu 24.04)
On a fresh VPS, as root:
```
git clone -b claude/blockbet-backend-scaffold https://github.com/overspawn/temp123.git /opt/blockbet
bash /opt/blockbet/deploy/setup.sh
```
It asks for your xpub, your Alchemy URL, whether you accept the Minecraft EULA, and the owners' Minecraft names. Then it installs everything and starts two services on boot. Never put the seed phrase on the server. `mc-console` opens the Minecraft console; `bash /opt/blockbet/deploy/update.sh` updates to the latest code.
