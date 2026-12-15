# BlockBet spec (decisions so far)

## Product
- Minecraft server casino at blockbet.club. Players buy in-game coins with ETH and gamble the coins.
- **No withdrawals, cash-out, transfers, gifts or sell-back, ever.** Coins have no cash value.
- Everything happens inside Minecraft. The domain is for the server address and terms. No payment website.

## Games
- Launch: Mines, Coinflip, Crash, Roulette, Jackpot.
- Later: live blackjack, admin-dealt, run as an event.
- All games provably fair; each gets an RTP test.

## Money
- Revenue: house edge plus bonuses.
- Bonuses: daily login reward, rakeback tied to VIP ranks. (No deposit match, no referrals.)
- 1 coin = $1. Deposits are credited at the Chainlink ETH/USD price when they confirm (`backend/src/price.js`); the price used is stored on each deposit. Balances and bets are whole numbers of 0.01 coin (`UNITS_PER_COIN`), shown with 2 decimals.

## Accounts and safety
- 18+ by self-attestation popup (no KYC), versioned terms, audit log. Built.
- Permanent lock for "I'm under 18" or self-exclude. Coins forfeited. Built.
- Attorney reviewed the no-cash-out model and said it is fine (owner-reported; keep their written advice on file, and re-check if the model changes, e.g. any cash-out, transfers or new jurisdictions).

## Deposits
- `/deposit` shows the player's personal ETH address in chat. They pay from their own wallet.
- Watcher credits coins after confirmations. Funds are swept to cold storage.

## Scale and ops
- Small test (under 50 players): one Paper server, SQLite, one host.
- Automatic encrypted off-box backups of the database, `.env` and server folder; see docs/BACKUPS.md.
- Two owners run it. Needs admin commands, audit logs and a way to review locked or flagged accounts and unmatched deposits.

## Build order
1. Deposit watcher + HD address derivation + `/deposit`.
2. Paper plugin: popup (18+ / under-18 button), `/balance`, `/fair`, coinflip GUI.
3. Mines, Crash, Roulette, Jackpot.
4. Daily reward and rakeback/VIP ranks.
5. Owner admin commands and audit views.
6. Soft launch. Blackjack event later.

Progress: step 1 backend done (HD addresses, watcher, `GET /deposit`). Still needed for step 1: the `/deposit` command in the plugin.

## Minecraft server and version support
- Paper 26.4 (Java 25). ViaVersion + ViaBackwards + ViaRewind so clients from **1.8.9 up to 26.4** can join.
- The plugin reads each player's client version from ViaVersion and picks the UI for it. Every screen has a clean version for old clients, not an auto-converted one.
  - 18+/terms popup: dialog screen on 1.21.6+, chest menu with the same text and buttons on older clients.
  - Menus: chest GUIs only, max 54 slots. Items come from a per-version table so nothing appears as a substitute block on 1.8.
  - Colors: exact hex on 1.16+, hand-picked legacy colors on older clients.
  - Effects: sounds, titles, action bar with fallbacks where a client lacks a feature.
- Hosting: undecided. Test on the owner's PC; a VPS (~$10-20/month for 8 GB) later. Check the host's policy on gambling and pick one with DDoS protection.

## Games UX
- Chest GUIs, opened from `/casino`. Animated: coin spins, roulette rolls, crash multiplier ticks up live, with sounds.
- Provably fair. No fake near-misses, no hiding losses.
- Chat broadcast for huge wins only (threshold configurable).

## Brand
- BlockBet's own look in a dark, clean crypto-casino style. No copying other sites' branding.
- Palette: dark navy base, electric blue/indigo accent, green = win/profit, red = loss, gold = top 3 / huge wins.

## Player profile and privacy
- Line under the nametag (scoreboard below-name, works on all versions) showing one chosen stat: total won, current wallet, or total wagered.
- Each stat can be set public or private. Private players show as "Hidden" on leaderboards.
- Later: worlds/areas unlocked by total wagered (VIP tiers).

## Leaderboards (chest GUI, layout modeled on the reference screenshot)
- Time filters: All Time, Last Month, Last Week, Last 24 Hours.
- Boards: Biggest Winners (net profit), Biggest Losers (net loss), Top Wagers (total wagered), Biggest Wins (largest single win), Biggest Losses (largest single loss), Luckiest Wins (highest multiplier).
- Top 10 as player heads with rank, name and amount (green profit, red loss); paging.
- "Your ranks" card with your position on all six boards; search by name or `/lb <name>`.
- Amounts shown in coins with 2 decimals (1 coin = $1). Bets can be nudged with buttons or typed exactly (e.g. 2.50); the backend counts hundredths of a coin so the odds stay exact.
