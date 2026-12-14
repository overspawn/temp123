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
- Coin rate fixed server-side (`COINS_PER_ETH`).

## Accounts and safety
- 18+ by self-attestation popup (no KYC), versioned terms, audit log. Built.
- Permanent lock for "I'm under 18" or self-exclude. Coins forfeited. Built.
- Attorney reviewed the no-cash-out model and said it is fine (owner-reported; keep their written advice on file, and re-check if the model changes, e.g. any cash-out, transfers or new jurisdictions).

## Deposits
- `/deposit` shows the player's personal ETH address in chat. They pay from their own wallet.
- Watcher credits coins after confirmations. Funds are swept to cold storage.

## Scale and ops
- Small test (under 50 players): one Paper server, SQLite, one host.
- Two owners run it. Needs admin commands, audit logs and a way to review locked or flagged accounts and unmatched deposits.

## Build order
1. Deposit watcher + HD address derivation + `/deposit`.
2. Paper plugin: popup (18+ / under-18 button), `/balance`, `/fair`, coinflip GUI.
3. Mines, Crash, Roulette, Jackpot.
4. Daily reward and rakeback/VIP ranks.
5. Owner admin commands and audit views.
6. Soft launch. Blackjack event later.

Progress: step 1 backend done (HD addresses, watcher, `GET /deposit`). Still needed for step 1: the `/deposit` command in the plugin.
