# Marketing images (Telegram channel)

`cards.py` makes the channel pictures from the renders in `assets/` (cut-out game stations and the casino map).
Needs Pillow and the DejaVu fonts: `apt install python3-pil fonts-dejavu-core`.

```
python3 cards.py brand out/          # avatar, welcome, games, how to join, stay safe
python3 cards.py samples out/        # one of each template, stamped SAMPLE
python3 cards.py bigwin out/win.png NAME GAME MULT AMOUNT
python3 cards.py leaderboard out/top.png "Most won today" Name=1234.5 Name2=800 ...
python3 cards.py maintenance out/down.png 30
python3 cards.py update out/update.png "First change" "Second change"
```

GAME is one of roulette, crash, mines, plinko, coinflip, jackpot.

Rules for posting:
- Only post big-win and leaderboard cards built from real results on the server. Never make up wins.
- Every card carries the 18+ badge and "no cash value" line. Keep them.
- Never say coins can be cashed out or that players can make money.

The title lettering is BlockBet's own block font (defined in `cards.py`), not Minecraft's logo or font.
