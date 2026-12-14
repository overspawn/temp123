# BlockBet design: buy-only coins, no withdrawals

## The one rule
ETH goes in. Coins can never come out with value. No withdrawals, no cash-out, no player-to-player transfer, no gifting, no sell-back, no coin-to-item conversion that players could resell.

Enforced in code, not just policy:
- `ledger.kind` is restricted by a DB CHECK to `deposit | bet | win`.
- The API has three routes, and `backend/test/no-withdrawal.test.js` fails if a withdraw/transfer-style route appears.
- Any new feature touching coins must be checked against this rule first.

## Components
| Piece | Status |
|---|---|
| Ledger, provably-fair rolls, coinflip, HTTP API (`backend/`) | Built, tested |
| ETH deposit watcher | TODO (see below) |
| Minecraft plugin (Paper, Java) calling the API | TODO |
| Website at blockbet.club (deposit address, fairness verifier, terms) | TODO |
| More games (crash, roulette, slots, jackpot) | TODO |

## Deposits (TODO)
1. Derive a unique deposit address per user from an HD wallet **xpub**. The server holds only the public key. Keep the seed offline.
2. A watcher polls an Ethereum RPC (Alchemy, Infura or your own node) for incoming transfers to known addresses.
3. After `CONFIRMATIONS` blocks, call `creditDeposit(db, userId, txHash, wei)`. It is idempotent on `tx_hash`.
4. Sweep collected ETH to cold storage or a multisig on a schedule.
5. Consider USDC or an L2 for cheaper small deposits. Pin the ETH/USD price at deposit time if you price packs in dollars.

### Deposit setup (implemented in `backend/src/hd.js` and `watcher.js`)
1. Generate a wallet **offline** (hardware wallet or air-gapped machine). Export only the account-level **xpub** for `m/44'/60'/0'` and set it as `DEPOSIT_XPUB`. Never put the seed or any private key on the server.
2. Set `RPC_URL` to an Ethereum mainnet RPC (Alchemy, Infura, or your own node). Optionally tune `CONFIRMATIONS` (default 12) and `MIN_DEPOSIT_WEI` (default 0.001 ETH).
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
- **Responsible-play tools:** deposit limits, cooldowns, self-exclusion.
- **Replace the shared `PLUGIN_KEY`** with real per-server auth, add rate limits, and put the API behind HTTPS.

## Next steps
1. Deposit watcher and HD address derivation.
2. Paper plugin with `/bet`, `/balance`, `/fair` and a coinflip GUI.
3. Website with deposit page, terms and fairness verifier.
4. Add games (crash, roulette), each with an RTP test like the coinflip one.
5. Legal review, then soft launch.
