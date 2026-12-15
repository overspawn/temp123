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
  - `/blackjack` (`/bj`) against the house: 6 decks, blackjack pays 6:5, dealer hits soft 17, double on two cards, one split.
  - `/dice` roll 0.00-99.99 under or over a target; `/limbo` pick a target multiplier; `/slots` three ore reels (3 diamonds 500x); `/keno` pick 1-10 of 40 numbers, 10 drawn, low/medium/high risk, up to 1000x. 4% edge each.
  - Name tags: `[Tier] Name $12,345.67` on every client version: the VIP tier coloured, then the chosen stat (wallet $, wagered W, or profit) with commas and decimals, coloured by size (grey, white, green, aqua, purple, gold, red past 10M).
  - `/race` the weekly wager race: 0.5% of the week's paid bets shared by the top 10 (real coins, wager once before tipping).
  - `/ref` your referral code (your name), `/ref <code>` before your first deposit, `/ref claim`: referrers earn 10% of the house edge on their players' paid bets.
  - Rain: every 30 minutes, 10 promo coins are split between depositors who chatted in the last 10 minutes.
  - `/plinko` drop a ball through 16 rows of pegs into 17 bins; low / medium / high risk (edges pay up to 15.5x / 107x / 970x, 4% house edge).
  Every game settles on the backend first; animations only reveal the real result.
- **Physical stations**: every game also has an in-world version that the plugin builds (see below).
- `/leaderboard` (`/lb`) High Scores: All Time / Last Month / Last Week / Last 24 Hours, six boards, podium, pages, your ranks, search by name (`/lb <name>`).
- `/rewards` (`/vip`) daily reward (after a first deposit), rakeback, tier progress and the tier ladder. Also `/daily`, `/rakeback`.
- `/settings` pick the stat under your name (wallet, wagered, profit or nothing) and make each stat private.
- `/deposit` personal ETH address (click to copy on 1.15+, click-to-chat-box on older clients). 1 coin = $1: a deposit is credited at the ETH/USD price (Chainlink) when it confirms, minimum $10.
- **Amounts** are coins with 2 decimals. Every game's wager row has -10 -1 ½ x2 +1 +10 (shift-click for x10); click the middle to type an exact bet like `2.50`. In `config.yml` the wager limits, `big-win-profit` and `world-access` are in coins; the backend counts hundredths of a coin (`UNITS_PER_COIN`).
- `/balance`, `/fair` and `/fair rotate [seed]`, `/terms`, `/selfexclude` (asks for `/selfexclude confirm`).
- `/bbadmin user|stats|locked` read-only, for the console and UUIDs in `admins` only.
- Huge-win chat broadcast above `big-win-profit` (net profit). Play reminders every `reminder-minutes`; no play limits.
- Wager-gated worlds via `world-access` (bypass permission `blockbet.worldbypass`).
- Colors: exact hex on 1.16+, hand-picked classic colors on older clients. Menu items only use blocks that exist back to 1.8.

## Physical stations
Owners build in-world versions of the games with `/bbstation` (permission `blockbet.stations`, default op).
Stand where players should stand, face north, south, east or west, and run:
```
/bbstation place <coinflip|roulette|crash|mines|jackpot|plinko> [id]
/bbstation row <game> <count>   (1-12 stations side by side to your right, one block apart, ids like mines-1, mines-2...)
/bbstation remove [id]      (nearest station if no id; any running round still settles on its own)
/bbstation rebuild [id]     (puts the blocks back after a layout update or griefing)
/bbstation list
```
The build appears two blocks in front of you, facing you. Build as many of each as you like, with at least
one block between stations. Station blocks can't be broken, burned, blown up or pushed by pistons.

| Station | How it plays |
|---|---|
| Coinflip | A 3x3 coin in a quartz arch between a gold podium and an iron podium. Click a podium to open a challenge; someone else clicks to take the other side. The coin flips edge-on between faces. Player vs player. |
| Roulette ring | 37 red, black and emerald pockets laid in a ring on the floor (15 blocks across), numbers floating above, players stand inside. Click any pocket to bet its colour (red/black 2x, green 36x). The first bet starts a 15 s window, then a glowing ball rolls around the pockets and slows to the result; one spin pays everyone at that ring. Several rings run their own rounds side by side. |
| Crash screen | A 5x3 screen made of map frames above a green launch pad. Click the pad to join (optional auto cash-out). One shared rocket: the curve and multiplier climb on the screen, with every player's bet beside it; click the pad again to cash out before it pops red. |
| Mines wall | A 5x5 stone wall between quartz pillars. One player per board, others watch. Click the emerald to start, stone to mine it: safe tiles turn into diamond blocks with a `+GEM! Multiplier: a -> b` chat line; the gold block cashes out. When the round ends the whole wall shows diamonds and TNT for 5 s. Leave mid-round and the round waits for you at any mines board. A row of 10 boards (`/bbstation row mines 10`) lets 10 players play at once while others use `/mines`. |
| Jackpot dais | A stepped gold dais with the loot chest, a beacon behind it and gilded pillars. Click it to throw coins in. Each dais has its own pot, separate from `/jackpot`. |
| Blackjack table | Green felt with a 5x2 card screen. Click the emerald to sit down and deal; lime hits, red stands, gold doubles, diamond splits. One player per table, others watch the cards; a hand left unfinished waits at any blackjack table. |
| Plinko board | A 5x4 screen made of map frames showing a 16-row board and the multipliers for all three risks. Click the green (low), yellow (medium) or red (high) pedestal; a gold ball bounces down the real path into its risk's row. Many balls can drop at once. |

The roulette ring needs about 15x16 blocks of floor, so pick open space for it.

Plinko and crash draw on **screens**: grids of item frames holding maps, which every client from 1.8 up shows.
Frames are not saved with the world and are hung again whenever players are near; the maps are reused across
restarts (their ids are kept in `stations.yml`). Changed parts of a screen are sent straight to players within
32 blocks, so the ball and the curve move smoothly. Floating text (roulette numbers, mines and jackpot info)
is one text display per hologram on 1.19.4+ clients and armor-stand lines on older ones; each player only sees
the kind their client draws.

### Placing stations on a map

Stand where players should stand, face north, south, east or west, and run the command. The build appears
starting 2 blocks in front of you, centred on you, at your feet level (some builds also use the layer below
your feet for floor). Stations need at least 1 empty block between them; the command refuses overlaps.
Approximate sizes (width x height x depth, depth measured away from you):

| Station | Size | Notes |
|---|---|---|
| Coinflip | 11 x 8 x 4 | |
| Crash screen | 7 x 6 x 3 | fits under a normal ceiling |
| Jackpot dais | 7 x 5 x 7 | |
| Plinko board | 7 x 7 x 3 | |
| Blackjack table | 7 x 5 x 4 | |
| Horse racing booth | 5 x 5 x 3 | not a track: it runs 5 horses down the race track set in `horse-track` (config.yml); shared races, a favourite and a long shot each race |
| Slot machine / dice / limbo / keno table | 5 x 5 x 3 | a 3x2 screen over an emerald button; results queue up |
| Leaderboard wall | 7 x 6 x 2 | not a game: a 5x3 screen cycling top wagered/winners (week) and biggest/luckiest wins; click for /leaderboard |
| Roulette ring | 15 x 2 x 16 | flat; players walk in through the gold gap on your side. A row of 3 is 47 wide |
| Mines wall | 7 x 8 x 3 | a row of 10 is 79 wide |

Build the map first, then place stations on flat floor. `/bbstation rebuild <id>` repairs a station;
`/bbstation remove <id>` then `place` moves one. Station blocks cannot be broken by players.

Clicking a station opens a small chest menu (wager, side, settings) that works on every client version; the
result then plays out in the world for everyone watching. Odds and payouts are exactly the menu games' ones.

**One game at a time:** a player with an open round at a station can't start a menu game, and the other way round
("finish your game at the casino tables first" / "finish your game in the /casino menu first").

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
