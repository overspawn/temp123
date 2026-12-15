# BlockBet design: buy-only coins, no withdrawals

## The one rule
ETH goes in. Coins can never come out with value. No withdrawals, no cash-out, no player-to-player transfer, no gifting, no sell-back, no coin-to-item conversion that players could resell.

Enforced in code, not just policy:
- `ledger.kind` is restricted by a DB CHECK to `deposit | bet | win | bonus | refund`.
- `backend/test/no-withdrawal.test.js` fails if a withdraw/transfer/grant-style route appears, if any `/admin` route is not GET, if `admin.js` writes to the database, or if any code outside the allowed functions (deposit credit, bet settlement, daily reward, rakeback, jackpot) adds to a balance.
- Any new feature touching coins must be checked against this rule first.

## Components
| Piece | Status |
|---|---|
| Ledger, provably-fair rolls, HTTP API (`backend/`) | Built, tested |
| Games: coinflip, crash, mines, roulette, jackpot, plinko | Built, tested (backend + bots on 1.8.8 to 26.1) |
| ETH deposit watcher, HD addresses, minimum deposit, sweep CLI | Built, tested |
| Leaderboards, ranks, VIP tiers, daily reward, rakeback, settings/privacy | Built, tested |
| Minecraft plugin (Paper 26.4 + Via, 1.8.9+) | Built, tested |
| Physical stations for all six games (`/bbstation`) | Built, tested (bots on 1.8.8, 1.20.4, 26.1) |
| Live admin-dealt blackjack event | Later |
| Website at blockbet.club | Later |

## Physical stations
In-world versions of every game, built by the plugin (`/bbstation`, permission `blockbet.stations`). Placing,
removing or rebuilding a station never touches coins: all bets live in the backend (`games/table.js`,
`table_rounds` / `table_bets`), and rounds settle or refund on the backend's own 1 s timer even if a station
is removed or the server restarts.
- **Shared rounds** for roulette and crash: one round per station, its own server seed. The seed hash is shown
  while betting is open and the seed is revealed afterwards; result = `roll(seed, game, roundId)`.
- **Coinflip** is player vs player at a table: the challenger's coins are held, the taker gets the other side,
  and an untaken challenge is refunded after `TABLE_COINFLIP_EXPIRE_SEC` seconds (default 300).
- **Mines** reuses the normal mines round, marked physical; one player per board.
- **Jackpot** pedestals each have their own pot (`jackpot_rounds.station`).
- **Rows**: `/bbstation row <game> <count>` places several stations of one game side by side. Each is a normal
  station with its own id, so three roulette rings run three independent rounds, and ten mines boards seat ten
  players. The one-game-at-a-time rule per player is unchanged.
- **Plinko** is a one-shot bet (menu or board): 8 bounces, each `roll(seed, client, nonce, i+1) >= 0.5` = right; bin = number
  of rights. Multiplier tables per risk are fitted to just under 96% RTP (`games/plinko.js`, checked in `plinko.test.js`).
- **Payout rounding:** every multiplier payout goes through `payoutAt(wager, m)` (exact integer math), so 100 at 0.29x pays 29 (all amounts here and in the backend are in units of 0.01 coin: 100 units = 1 coin = $1),
  not the 28 that floating point would give.
- **One game at a time per player** is enforced by the backend, not the plugin: a menu game is refused while the
  player has an open table bet or physical mines round, and the other way round.

## Staff account guardrails
Goal: even if an owner's or staff Minecraft account is hijacked, it cannot create or move coins.
- **No route can grant coins.** Coins only enter through confirmed on-chain deposits, game settlement, the daily reward and rakeback. There is no "give", "set balance" or "refund player" command anywhere, so OP or any permission gives nothing. Enforced by `no-withdrawal.test.js`. The one exception is free test coins on a test server (`docs/TESTING.md`): a root-only command-line script that refuses unless `TEST_SERVER=1`, and the backend won't start on a database holding test coins without that flag.
- **Admin is read-only.** `/bbadmin user|stats|locked` only reads. It is allowed for the console and for UUIDs listed in `config.yml` `admins` (a file on the server, not a permission), and every use is logged.
- **The API only listens on 127.0.0.1** and needs `PLUGIN_KEY`; nothing in-game can reach it directly.
- **The deposit seed is never on the server.** Only the xpub is; sweeping needs the seed typed in by hand on the owner's PC.
- **What owners still must do:** Microsoft 2FA on every staff account, don't give OP to accounts that don't need it, keep `.env`, the server login and the VPS panel behind 2FA. Server/VPS access is the real master key: whoever can edit files there can change code. Use separate logins for the two owners.
- If coins ever need fixing by hand (a bug), do it as a reviewed database script on the server, never as an in-game command.

## Responsible play (owner decision)
No play or deposit limits. Players get a chat reminder every `reminder-minutes` (default 60) with time played, amount wagered and net result. `/selfexclude` permanently locks the account. Minimum deposit $10 (`MIN_DEPOSIT_USD`); smaller transfers add up and credit once their total value reaches it; below 0.0001 ETH is ignored as dust.

## Deposits (TODO)
1. Derive a unique deposit address per user from an HD wallet **xpub**. The server holds only the public key. Keep the seed offline.
2. A watcher uses an Alchemy Ethereum RPC to find incoming transfers (direct and internal) to known addresses.
3. After `CONFIRMATIONS` blocks, call `creditDeposit(db, userId, txHash, wei)`. It is idempotent on `tx_hash`.
4. Sweep collected ETH to cold storage or a multisig on a schedule.
5. Consider USDC or an L2 for cheaper small deposits. Pin the ETH/USD price at deposit time if you price packs in dollars.

### Deposit setup (implemented in `backend/src/hd.js` and `watcher.js`)
1. Generate a wallet **offline** (hardware wallet or air-gapped machine). Export only the account-level **xpub** for `m/44'/60'/0'` and set it as `DEPOSIT_XPUB`. Never put the seed or any private key on the server.
2. Set `RPC_URL` to an **Alchemy** Ethereum mainnet URL. Optionally tune `CONFIRMATIONS` (default 12) and `MIN_DEPOSIT_USD` (default 10). Deposits are valued in USD at the Chainlink ETH/USD feed (`CHAINLINK_ETH_USD`, read through the same RPC); 1 coin = $1. If the feed is down, stale (over `PRICE_MAX_AGE_SEC`, default 2h) or outside `PRICE_MIN_USD`..`PRICE_MAX_USD`, deposits wait and credit once it recovers.
3. `GET /deposit` assigns the user's address (derived from their user id) after they accept the terms. Every ~20s the watcher reads each address's balance at head minus confirmations; when it changed, it asks Alchemy (`alchemy_getAssetTransfers`) for all ETH transfers into that address, **including internal transfers from contracts** (Coinbase and most exchanges send this way), checks the transaction succeeded, and credits each transfer once.
4. Sweep funds with `backend/scripts/sweep.js`. It defaults to a dry run. With `--send` it asks you to confirm the safe address and type the deposit seed (hidden, never stored), checks the seed against every address, then moves each balance minus gas to `SAFE_ADDRESS`.
5. `RPC_URL` must be an **Alchemy** Ethereum mainnet URL (the transfers API is Alchemy-specific). The first check of an address looks back `LOOKBACK_BLOCKS` (default 50,000, about 7 days); set `WATCHER_START_BLOCK` to rescan from a specific block.

## Before launch (not optional)
- **Terms of service** stating coins have no cash value, are non-transferable and non-refundable, and are for entertainment only.
- **18+ gate (self-attestation, no KYC).** The in-game popup calls `POST /attest` with `confirm18: true` and the current `termsVersion`. The server stores the time and version, logs it in `attestations`, and refuses bets until the user has accepted the current terms. Bumping `TERMS_VERSION` forces everyone to re-accept. Note this is a checkbox, not verification: it documents that players agreed but does not stop a minor from clicking it. Consider cheap add-ons: block accounts that report being under 18, and limit deposits for new accounts.
- **Geoblocking** for restricted regions. Social-casino-style products have been sued in several US states (e.g. Washington).
- **Short consult with a gambling attorney** on the no-cash-out model in your target countries.
- **Mojang rules.** Re-read the current EULA and commercial usage guidelines for paid randomized mechanics. If they conflict, consider running the games on the website and keeping Minecraft as a lobby, or dropping the Minecraft branding.
- **Prevent secondary markets.** Players will try to sell coins or accounts on Discord. Ban it in the terms, detect and punish it, and never add a way to move coins between players.
- **Permanent lock.** `POST /lock` with reason `under18` or `self_exclude` locks the account forever: no bets, no re-attesting, later deposits are recorded but credit nothing. Remaining coins are forfeited (decision: no refunds). Expose it in the plugin as `/selfexclude` and an "I'm under 18" button on the popup. Be aware that forfeiting a minor's paid deposit is the hardest part of this model to defend; revisit with your attorney.
- **Replace the shared `PLUGIN_KEY`** with real per-server auth, add rate limits, and put the API behind HTTPS.

## Next steps
1. Pick hosting (VPS), install Paper + Via + the backend there, run the launch checklist above.
2. Test a real sweep with a small deposit.
3. Live blackjack event (admin deals; coins still settle through the backend).
4. Website with terms and a fairness verifier.
