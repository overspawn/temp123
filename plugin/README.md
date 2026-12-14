# BlockBet Minecraft plugin

Paper 26.4 (Java 25). Players can join from 1.8.9 to 26.4 through ViaVersion + ViaBackwards + ViaRewind.

## What it does
- **18+ / terms popup** a couple of seconds after join, until the player accepts the current terms.
  Clients 1.21.6+ get the dialog screen; older clients get a chest menu with the same text and buttons.
  "I'm under 18" asks to confirm, then permanently locks the account.
- `/casino` lobby with all five games plus Leaderboards, Rewards & VIP, Deposit, Settings and Provably fair.
- Games, each with a Minecraft skin (looks only; odds and payouts are the backend's):
  - `/coinflip` gold block (heads) vs iron block (tails).
  - `/crash` a firework climbs; cash out before it pops. Optional auto cash-out keeps working if you close the menu.
  - `/mines` mine stone; safe tiles show ores that get richer as the multiplier grows; mines are TNT. Unfinished rounds resume.
  - `/roulette` European wheel as redstone (red), coal (black) and emerald (green) blocks; the strip scrolls in wheel order.
  - `/jackpot` everyone throws coins into one loot chest; your chance = your share. Players in the round are told who won.
  Every game settles on the backend first; animations only reveal the real result.
- `/leaderboard` (`/lb`) High Scores: All Time / Last Month / Last Week / Last 24 Hours, six boards, podium, pages, your ranks, search by name (`/lb <name>`).
- `/rewards` (`/vip`) daily reward (after a first deposit), rakeback, tier progress and the tier ladder. Also `/daily`, `/rakeback`.
- `/settings` pick the stat under your name (wallet, wagered, profit or nothing) and make each stat private.
- `/deposit` personal ETH address (click to copy on 1.15+, click-to-chat-box on older clients).
- `/balance`, `/fair` and `/fair rotate [seed]`, `/terms`, `/selfexclude` (asks for `/selfexclude confirm`).
- `/bbadmin user|stats|locked` read-only, for the console and UUIDs in `admins` only.
- Huge-win chat broadcast above `big-win-profit` (net profit). Play reminders every `reminder-minutes`; no play limits.
- Wager-gated worlds via `world-access` (bypass permission `blockbet.worldbypass`).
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
