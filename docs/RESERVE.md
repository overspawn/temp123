# House reserve, betting limits and the Telegram bot

## What the reserve is

All amounts are coins (1 coin = $1). Only paid coins count: promo and test coins never touch the reserve.

| Figure | Meaning |
| --- | --- |
| Total reserve | Starting reserve + adjustments + every ETH deposit credited |
| Owed to players | Paid coins in balances + unclaimed rakeback and referral earnings |
| House capital | Total reserve - owed to players |
| Exposure | The most that bets still open (crash, mines, blackjack, table rounds) could pay out |
| Available | House capital - exposure |

Only the starting reserve and adjustments are stored separately (`reserve_events`, append-only, one row per key).
Everything else is read from the same tables the games write, inside the same database transaction as each bet,
so it survives restarts and cannot drift. `scripts/reserve.js show` and the bot's alerts run a bookkeeping check
(balances = ledger, deposits = deposit entries, paid stakes = paid winnings + house profit + stakes still open).

## Limits

A paid-coin bet is refused **before** it is taken (nothing is charged) when, at its largest possible payout:

- it could cost the house more than **2%** of available capital (`RESERVE_BET_SHARE`),
- a roulette, crash or horse round as a whole could cost more than **5%** (`RESERVE_ROUND_SHARE`); bets on other
  outcomes that offset the worst case are still accepted,
- available capital would drop below `RESERVE_FLOOR` (default 0), or it could pay more than `MAX_PAYOUT`.

The check uses the bet's top payout, never its result, so odds and RTP do not change. Winnings are never cut:
crash and mines get a top multiplier the reserve covers instead (the round cashes out there, and the player is told
when the bet is placed). Blackjack doubles and splits are refused if the reserve can't cover them; hit and stand
always work. Bets are checked and taken in one database transaction, one at a time, so simultaneous bets can't
slip past a limit together.

Example: with 25,000 coins available, one bet may risk 500 coins. That allows about 540 coins on coinflip, 500 on
red/black, 1.00 coin a slots spin (500x), and 0.50 coins on high-risk plinko (970x) or 1,000x keno.

## Setting it up

In `/etc/blockbet/backend.env` (then `systemctl restart blockbet-backend`):

```
RESERVE_START=2500000          # 25,000 coins, recorded the first time; later changes to this line are ignored
```

Change it later (run as root on the server; amounts in coins, negative to take money out):

```
cd /opt/blockbet/backend && node --experimental-sqlite scripts/reserve.js show
cd /opt/blockbet/backend && node --experimental-sqlite scripts/reserve.js adjust 10000 "owner top-up"
```

The same adjust command run twice on the same day is refused the second time (duplicate protection).

## Staff accounts (admins: advertising, testing)

Staff never hold ETH-backed coins, so they have no effect on the reserve. Staff are whoever is in the `admins` list of
the plugin's `/opt/mc/plugins/BlockBet/config.yml` right now (plus any `STAFF_UUIDS=uuid,uuid` in
`/etc/blockbet/backend.env`). Both are files on the server, so nobody can make themselves staff from the game.

Every time a staff member joins, they are reset to 500 staff coins, whatever they won or lost last time. Take someone
off the admins list and they stop being reset (the backend re-reads the file when it changes, no restart needed).
To reset everyone right now without rejoining:

```
cd /opt/blockbet/backend && node --experimental-sqlite scripts/staff.js reset
```

Staff coins are promo coins: house games only, winnings stay staff coins, and the reserve never counts them. A reset
removes any paid coins and unclaimed rakeback or referral earnings the account held. Staff can't send or receive tips
and never get rakeback, race prizes or referral earnings. An account that has deposited ETH is never reset (its coins
are real). `scripts/staff.js list` shows each staff account's balance. If a staff account ever holds paid coins, the
books check and the Telegram bot flag it.

## Telegram bot

1. In Telegram, message @BotFather, send `/newbot`, and copy the token it gives you.
2. Each owner messages @userinfobot to get their numeric user id.
3. Add to `/etc/blockbet/backend.env`, then restart the backend:
   ```
   TELEGRAM_BOT_TOKEN=<token from BotFather>
   TELEGRAM_ADMIN_IDS=<id1>,<id2>
   ```
4. Staff group (optional): make a private group, add the bot, and send `/chatid` there. Put the id it answers
   (it starts with -100 or -) in `TELEGRAM_STAFF_CHAT=` and restart. Alerts then go to that group, and admins can
   use the commands there. Without it, each admin opens a private chat with the bot and sends `/start`.

Commands: `/reserve`, `/liabilities`, `/exposure`, `/profit`, `/stats`, `/chatid`. The bot answers only those ids,
only in private chats or the staff group, and stays silent for anyone else. Everyone in the staff group sees the
answers, so keep it to staff. It only reads the database and shows totals: no player names,
uuids, addresses, transaction hashes, keys or the xpub.

Alerts (checked every minute, repeated at most hourly while they last, plus a "Cleared" message):

| Alert | Setting (units) | Default |
| --- | --- | --- |
| Available capital low | `ALERT_LOW_RESERVE` | 500,000 (5,000 coins) |
| One bet wins a lot of paid money | `ALERT_BIG_PAYOUT` | 100,000 (1,000 coins) |
| Open bets could take a large share of capital | `ALERT_EXPOSURE_SHARE` | 0.25 |
| Books don't balance | always on | |

Keep the token secret like a password: anyone with it can run the bot (but still can't change any money).
