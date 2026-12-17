# BlockBetDonate

A second Paper plugin (Paper 26.4, Java 25) for donating paid coins to the server. Donated coins are **burned**:
they are removed from the player's balance and nothing is paid out to anyone. Requires the BlockBet plugin.

## How it works
1. The player messages the donation bot on Telegram and says how much (e.g. `5` or `2.50`).
2. The bot replies with a one-use command, e.g. `/donate K7F2QXPA 5.00`. The code works once, only for that amount,
   for 30 minutes. Asking again replaces the chat's unused code.
3. In Minecraft the player runs it. The plugin checks the code and their paid coins, then asks them to confirm
   (`[Confirm]` or `/donate confirm` within 30 seconds).
4. The backend burns exactly that many **paid** coins and uses up the code in one transaction (`POST /donate`).
   Promo coins can't be donated. If anything is wrong (not enough paid coins, wrong amount, used or expired code,
   locked or staff account) nothing changes and the player sees why.
5. Within a few seconds the bot thanks the Telegram chat that asked for the code.

Every donation is a `donation` row in the ledger (negative amount, promo 0, ref `donation:<code>`) and a used row in
`donation_codes` (who, when). The ETH behind burned coins stays with the house: the reserve's liabilities drop and house
capital grows by the same amount.

## Setup
1. Create a bot with @BotFather on Telegram. It must be a different bot from the owners' `TELEGRAM_BOT_TOKEN` one.
2. Add `DONATE_BOT_TOKEN=<token>` to `/etc/blockbet/backend.env`, then `systemctl restart blockbet-backend`.
   Without it the bot is off and no codes can be made.
3. Optional: put the bot's `@username` in `plugins/BlockBetDonate/config.yml` (`telegram-bot`) so `/donate` shows a link to it.

The plugin uses BlockBet's own backend connection (`api-url`, `plugin-key` in `plugins/BlockBet/config.yml`) and
refuses to start if `api-url` isn't on this machine (127.0.0.1). `deploy/update.sh` builds and installs it.

## Settings (backend.env, amounts in hundredths of a coin)
| Variable | Default | |
|---|---|---|
| `DONATE_BOT_TOKEN` | (off) | the donation bot's token |
| `DONATE_MIN` | 100 | smallest donation per code (1.00 coin) |
| `DONATE_MAX` | 1000000 | largest donation per code (10,000.00 coins) |
| `DONATE_CODE_TTL_MIN` | 30 | minutes a code stays valid |
