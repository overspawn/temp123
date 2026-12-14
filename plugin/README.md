# BlockBet Minecraft plugin

Paper 26.4 (Java 25). Players can join from 1.8.9 to 26.4 through ViaVersion + ViaBackwards + ViaRewind.

## What it does
- **18+ / terms popup** a couple of seconds after join, until the player accepts the current terms.
  Clients 1.21.6+ get the dialog screen; older clients get a chest menu with the same text and buttons.
  "I'm under 18" asks to confirm, then permanently locks the account.
- `/casino` game lobby (Coinflip live, others marked "coming soon").
- `/coinflip` animated coinflip. The backend settles the bet first; the spin only reveals the real result.
- `/deposit` personal ETH address (click to copy on 1.15+, click-to-chat-box on older clients).
- `/balance`, `/fair` (provably-fair seeds), `/terms`, `/selfexclude` (asks for `/selfexclude confirm`).
- Huge-win chat broadcast above `big-win-profit`.
- Colors: exact hex on 1.16+, hand-picked classic colors on older clients. Menu items only use blocks that exist back to 1.8.

## Build
Needs a Java 25 JDK (no Maven install needed). From this folder:
```
mvnw.cmd package      (Windows)
./mvnw package        (Mac/Linux)
```
The jar is `target/BlockBet.jar`.

## Server setup
1. Put `paper-26.4-*.jar` in a folder, run it once, and accept the EULA in `eula.txt` (that is your agreement with Mojang).
2. Put these in `plugins/`: `BlockBet.jar`, ViaVersion, ViaBackwards, ViaRewind (versions that support 26.4).
3. Start the server once, then edit `plugins/BlockBet/config.yml`: set `plugin-key` to the same `PLUGIN_KEY` as the backend's `.env`.
4. Run the backend (`backend/`, `npm start`) on the same machine, or point `api-url` at it.
