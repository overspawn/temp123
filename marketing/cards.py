#!/usr/bin/env python3
"""BlockBet channel images.

  python3 cards.py brand OUTDIR                         avatar, welcome, games, join, safety
  python3 cards.py bigwin OUT.png NAME GAME MULT AMOUNT  e.g. bigwin win.png Steve crash 12.5 1250.00
  python3 cards.py leaderboard OUT.png TITLE NAME=AMOUNT ...
  python3 cards.py maintenance OUT.png MINUTES
  python3 cards.py update OUT.png "line one" "line two" ...
  python3 cards.py samples OUTDIR                       one of each template, stamped SAMPLE

Needs Pillow and the DejaVu fonts (apt install python3-pil fonts-dejavu-core).
Only post big-win and leaderboard cards with real results from the server.
"""
import os, sys
from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS = os.path.join(HERE, 'assets')
FONTS = '/usr/share/fonts/truetype/dejavu/'

BG_TOP, BG_BOT = (11, 14, 26), (22, 27, 48)
GOLD, GOLD_DK, GOLD_LT = (255, 200, 61), (201, 138, 18), (255, 228, 140)
GREEN, RED, BLUE = (61, 220, 132), (255, 90, 90), (90, 160, 255)
WHITE, MUTED, PANEL = (244, 246, 251), (154, 163, 184), (28, 34, 58)
SERVER = 'blockbet.club'

# ------------------------------------------------------------------ block lettering (our own 5x7 font)
G = {
 'A': ['01110', '10001', '10001', '11111', '10001', '10001', '10001'],
 'B': ['11110', '10001', '10001', '11110', '10001', '10001', '11110'],
 'C': ['01111', '10000', '10000', '10000', '10000', '10000', '01111'],
 'D': ['11110', '10001', '10001', '10001', '10001', '10001', '11110'],
 'E': ['11111', '10000', '10000', '11110', '10000', '10000', '11111'],
 'F': ['11111', '10000', '10000', '11110', '10000', '10000', '10000'],
 'G': ['01111', '10000', '10000', '10111', '10001', '10001', '01111'],
 'H': ['10001', '10001', '10001', '11111', '10001', '10001', '10001'],
 'I': ['111', '010', '010', '010', '010', '010', '111'],
 'J': ['00111', '00001', '00001', '00001', '00001', '10001', '01110'],
 'K': ['10001', '10010', '10100', '11000', '10100', '10010', '10001'],
 'L': ['10000', '10000', '10000', '10000', '10000', '10000', '11111'],
 'M': ['10001', '11011', '10101', '10101', '10001', '10001', '10001'],
 'N': ['10001', '11001', '10101', '10011', '10001', '10001', '10001'],
 'O': ['01110', '10001', '10001', '10001', '10001', '10001', '01110'],
 'P': ['11110', '10001', '10001', '11110', '10000', '10000', '10000'],
 'Q': ['01110', '10001', '10001', '10001', '10101', '10010', '01101'],
 'R': ['11110', '10001', '10001', '11110', '10100', '10010', '10001'],
 'S': ['01111', '10000', '10000', '01110', '00001', '00001', '11110'],
 'T': ['11111', '00100', '00100', '00100', '00100', '00100', '00100'],
 'U': ['10001', '10001', '10001', '10001', '10001', '10001', '01110'],
 'V': ['10001', '10001', '10001', '10001', '10001', '01010', '00100'],
 'W': ['10001', '10001', '10001', '10101', '10101', '10101', '01010'],
 'X': ['10001', '10001', '01010', '00100', '01010', '10001', '10001'],
 'Y': ['10001', '10001', '01010', '00100', '00100', '00100', '00100'],
 'Z': ['11111', '00001', '00010', '00100', '01000', '10000', '11111'],
 '0': ['01110', '10011', '10101', '10101', '10101', '11001', '01110'],
 '1': ['011', '111', '011', '011', '011', '011', '011'],
 '2': ['01110', '10001', '00001', '00110', '01000', '10000', '11111'],
 '3': ['11110', '00001', '00001', '01110', '00001', '00001', '11110'],
 '4': ['00010', '00110', '01010', '10010', '11111', '00010', '00010'],
 '5': ['11111', '10000', '11110', '00001', '00001', '10001', '01110'],
 '6': ['00110', '01000', '10000', '11110', '10001', '10001', '01110'],
 '7': ['11111', '00001', '00010', '00100', '01000', '01000', '01000'],
 '8': ['01110', '10001', '10001', '01110', '10001', '10001', '01110'],
 '9': ['01110', '10001', '10001', '01111', '00001', '00010', '01100'],
 '.': ['0', '0', '0', '0', '0', '0', '1'],
 ',': ['00', '00', '00', '00', '00', '01', '10'],
 '!': ['1', '1', '1', '1', '1', '0', '1'],
 '+': ['000', '000', '010', '111', '010', '000', '000'],
 '-': ['000', '000', '000', '111', '000', '000', '000'],
 'x': ['000', '000', '101', '010', '101', '000', '000'],
 '#': ['01010', '01010', '11111', '01010', '11111', '01010', '01010'],
 ':': ['0', '0', '1', '0', '1', '0', '0'],
 ' ': ['00', '00', '00', '00', '00', '00', '00'],
}


def _shade(c, f):
    return tuple(max(0, min(255, int(v * f))) for v in c)


def block_width(text, p):
    return sum((len(G[ch][0]) + 1) * p for ch in text.upper()) - p


def block_text(img, text, x, y, p, top=GOLD_LT, bottom=GOLD_DK, shadow=True):
    """Draw text as little bevelled blocks. p = block size in pixels."""
    d = ImageDraw.Draw(img)
    text = text.upper()
    if shadow:
        sh = Image.new('RGBA', img.size, (0, 0, 0, 0))
        block_text(sh, text, x + p // 2, y + p // 2 + p // 3, p, (0, 0, 0), (0, 0, 0), shadow=False)
        a = sh.split()[3].point(lambda v: v * 0.55)
        sh.putalpha(a)
        img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(p / 3)))
    cx = x
    for ch in text:
        rows = G[ch]
        for r, row in enumerate(rows):
            t = r / 6
            col = tuple(int(top[i] + (bottom[i] - top[i]) * t) for i in range(3))
            for c, bit in enumerate(row):
                if bit != '1': continue
                bx, by = cx + c * p, y + r * p
                e = max(1, p // 6)
                d.rectangle([bx, by, bx + p - 1, by + p - 1], fill=_shade(col, 0.72))
                d.rectangle([bx, by, bx + p - 1 - e, by + p - 1 - e], fill=_shade(col, 1.18))
                d.rectangle([bx + e, by + e, bx + p - 1 - e, by + p - 1 - e], fill=col)
        cx += (len(rows[0]) + 1) * p
    return cx


# ------------------------------------------------------------------ helpers
def font(size, bold=True, cond=False):
    name = 'DejaVuSans' + ('Condensed' if cond else '') + ('-Bold' if bold else '') + '.ttf'
    return ImageFont.truetype(FONTS + name, size)


def canvas(w, h):
    img = Image.new('RGBA', (w, h))
    d = ImageDraw.Draw(img)
    for y in range(h):
        t = y / (h - 1)
        d.line([(0, y), (w, y)], fill=tuple(int(BG_TOP[i] + (BG_BOT[i] - BG_TOP[i]) * t) for i in range(3)))
    # faint block grid
    grid = Image.new('RGBA', (w, h), (0, 0, 0, 0))
    gd = ImageDraw.Draw(grid)
    for x in range(0, w, 40): gd.line([(x, 0), (x, h)], fill=(255, 255, 255, 7))
    for y in range(0, h, 40): gd.line([(0, y), (w, y)], fill=(255, 255, 255, 7))
    img.alpha_composite(grid)
    return img


def glow(img, cx, cy, r, color=GOLD, alpha=70):
    g = Image.new('RGBA', img.size, (0, 0, 0, 0))
    ImageDraw.Draw(g).ellipse([cx - r, cy - r, cx + r, cy + r], fill=color + (alpha,))
    img.alpha_composite(g.filter(ImageFilter.GaussianBlur(r / 2.2)))


def asset(name):
    return Image.open(os.path.join(ASSETS, name + '.png')).convert('RGBA')


def place(img, im, box, align='center', shadow=True):
    """Scale im to fit inside box (x0,y0,x1,y1) and paste it."""
    x0, y0, x1, y1 = box
    s = min((x1 - x0) / im.width, (y1 - y0) / im.height)
    im = im.resize((max(1, int(im.width * s)), max(1, int(im.height * s))), Image.LANCZOS)
    x = x0 + ((x1 - x0) - im.width) // 2 if align == 'center' else (x1 - im.width if align == 'right' else x0)
    y = y0 + ((y1 - y0) - im.height) // 2
    if shadow:
        sh = Image.new('RGBA', img.size, (0, 0, 0, 0))
        ImageDraw.Draw(sh).ellipse([x + im.width * 0.08, y + im.height * 0.78, x + im.width * 0.92, y + im.height * 1.04],
                                   fill=(0, 0, 0, 150))
        img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(18)))
    img.alpha_composite(im, (x, y))
    return (x, y, x + im.width, y + im.height)


def text(img, xy, s, size, color=WHITE, bold=True, anchor='la', cond=False):
    ImageDraw.Draw(img).text(xy, s, font=font(size, bold, cond), fill=color, anchor=anchor)
    return ImageDraw.Draw(img).textlength(s, font=font(size, bold, cond))


def pill(img, x, y, s, size, fg=BG_TOP, bg=GOLD, pad=(18, 9), outline=None):
    f = font(size)
    d = ImageDraw.Draw(img)
    w = d.textlength(s, font=f)
    h = size + pad[1] * 2
    d.rounded_rectangle([x, y, x + w + pad[0] * 2, y + h], radius=h // 2, fill=bg, outline=outline, width=2)
    d.text((x + pad[0], y + h / 2), s, font=f, fill=fg, anchor='lm')
    return x + w + pad[0] * 2


def panel(img, box, radius=22, fill=PANEL + (235,), outline=(255, 255, 255, 18)):
    layer = Image.new('RGBA', img.size, (0, 0, 0, 0))
    ImageDraw.Draw(layer).rounded_rectangle(box, radius=radius, fill=fill, outline=outline, width=2)
    img.alpha_composite(layer)


def footer(img, extra=None):
    w, h = img.size
    d = ImageDraw.Draw(img)
    d.line([(0, h - 58), (w, h - 58)], fill=(255, 255, 255, 25), width=1)
    x = 40
    x = pill(img, x, h - 46, '18+', 18, fg=WHITE, bg=RED, pad=(12, 6)) + 14
    text(img, (x, h - 29), extra or 'Coins are for entertainment only and have no cash value.', 19, MUTED, False, 'lm')
    text(img, (w - 40, h - 29), SERVER, 24, GOLD, True, 'rm')


def stamp_sample(img):
    w, h = img.size
    s = Image.new('RGBA', (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(s).text((w // 2, h // 2), 'SAMPLE', font=font(int(h / 4)), fill=(255, 255, 255, 40), anchor='mm')
    img.alpha_composite(s.rotate(18, resample=Image.BICUBIC))


def save(img, path):
    img.convert('RGB').save(path, quality=92) if path.lower().endswith('.jpg') else img.convert('RGB').save(path, optimize=True)
    print(path)


def coins(amount):
    return f'{float(amount):,.2f}'


GAMES = [
    ('roulette', 'Roulette', '3 live tables in the atrium'),
    ('crash', 'Crash', 'Cash out before it pops'),
    ('mines', 'Mines', '10 boards. Find the gems'),
    ('plinko', 'Plinko', 'Drop the ball, watch it fall'),
    ('coinflip', 'Coinflip', 'Iron or gold, 1 v 1'),
    ('jackpot', 'Jackpot', 'Everyone bets, one takes the pot'),
]
GAME_NAME = {k: n for k, n, _ in GAMES}


# ------------------------------------------------------------------ brand set
def avatar():
    S = 640
    img = canvas(S, S)
    glow(img, S // 2, S // 2, 250, GOLD, 90)
    d = ImageDraw.Draw(img)
    c, r = S // 2, 230
    d.ellipse([c - r, c - r + 10, c + r, c + r + 10], fill=_shade(GOLD_DK, 0.6))        # coin edge
    d.ellipse([c - r, c - r, c + r, c + r], fill=GOLD_DK)
    d.ellipse([c - r + 18, c - r + 18, c + r - 18, c + r - 18], fill=GOLD)
    d.ellipse([c - r + 40, c - r + 40, c + r - 40, c + r - 40], outline=GOLD_DK, width=6)
    p = 34
    w = block_width('B', p)
    block_text(img, 'B', c - w // 2, c - 7 * p // 2, p, top=(120, 72, 6), bottom=(80, 46, 2), shadow=False)
    return img


def welcome():
    W, H = 1280, 720
    img = canvas(W, H)
    glow(img, 900, 330, 330, GOLD, 55)
    place(img, asset('exterior'), (610, 70, 1260, 630))
    block_text(img, 'BLOCKBET', 52, 70, 11)
    text(img, (56, 190), 'Casino games inside Minecraft', 37, WHITE, True, cond=True)
    text(img, (56, 245), 'Real tables you walk up to, not just menus.', 23, MUTED, False)
    x, y = 56, 320
    for _, name, _ in GAMES:
        if x > 470: x, y = 56, y + 54
        x = pill(img, x, y, name, 22, fg=WHITE, bg=PANEL, outline=(255, 255, 255, 40)) + 10
    panel(img, (52, 455, 540, 615))
    text(img, (80, 478), 'JOIN', 20, MUTED)
    text(img, (80, 505), SERVER, 46, GOLD)
    text(img, (80, 585), 'Java 1.8.9 up to the latest version', 20, MUTED, False, 'lm')
    footer(img)
    return img


def games():
    W, H = 1280, 1280
    img = canvas(W, H)
    w = block_width('THE GAMES', 12)
    block_text(img, 'THE GAMES', (W - w) // 2, 50, 12)
    text(img, (W // 2, 160), 'Play at a real table in the casino, or from the /casino menu', 26, MUTED, False, 'mm')
    cw, ch, gx, gy, top = 380, 470, 30, 30, 200
    x0 = (W - (3 * cw + 2 * gx)) // 2
    for i, (key, name, line) in enumerate(GAMES):
        x, y = x0 + (i % 3) * (cw + gx), top + (i // 3) * (ch + gy)
        panel(img, (x, y, x + cw, y + ch))
        glow(img, x + cw // 2, y + 180, 120, GOLD, 30)
        place(img, asset(key), (x + 30, y + 30, x + cw - 30, y + 340))
        text(img, (x + cw // 2, y + 385), name, 38, GOLD, True, 'mm')
        text(img, (x + cw // 2, y + 430), line, 21, MUTED, False, 'mm')
    footer(img)
    return img


def join():
    W, H = 1280, 720
    img = canvas(W, H)
    glow(img, 960, 360, 300, GOLD, 45)
    place(img, asset('casino'), (660, 60, 1260, 640))
    block_text(img, 'HOW TO JOIN', 52, 60, 9)
    steps = [('Add the server', SERVER), ('Any version', 'Java 1.8.9 up to the latest'), ('Open the casino', 'type  /casino')]
    y = 170
    for n, (a, b) in enumerate(steps, 1):
        block_text(img, str(n), 60, y + 6, 10, shadow=False)
        text(img, (130, y), a, 32)
        text(img, (130, y + 42), b, 26, GOLD if n != 2 else MUTED, n != 2)
        y += 110
    panel(img, (52, 515, 620, 620))
    text(img, (80, 545), '/rewards', 24, GOLD); text(img, (215, 545), 'daily reward, rakeback, VIP tiers', 21, WHITE, False)
    text(img, (80, 585), '/fair', 24, GOLD); text(img, (215, 585), 'check any round was fair', 21, WHITE, False)
    footer(img)
    return img


def safety():
    W, H = 1280, 720
    img = canvas(W, H)
    block_text(img, 'STAY SAFE', 52, 60, 10)
    rules = [
        ('Staff never DM you first', 'Anyone messaging you "from BlockBet" first is a scammer.'),
        ('Coins can\'t be sent, sold or traded', 'Nobody can give you coins. Ignore anyone selling them.'),
        ('Only deposit to your own address', 'Get it in game with /deposit. Never from a DM or a post.'),
        ('Never share your login or wallet', 'We will never ask for passwords, codes or seed phrases.'),
    ]
    y = 175
    for title, sub in rules:
        panel(img, (52, y, 1228, y + 92), radius=18)
        d = ImageDraw.Draw(img)
        d.rounded_rectangle([74, y + 22, 122, y + 70], radius=10, fill=RED)
        text(img, (98, y + 46), '!', 32, WHITE, True, 'mm')
        text(img, (148, y + 16), title, 30)
        text(img, (148, y + 56), sub, 21, MUTED, False)
        y += 108
    footer(img, 'Coins have no cash value: no withdrawals, refunds or trades. Rules: /terms')
    return img


# ------------------------------------------------------------------ templates
def bigwin(name, game, mult, amount):
    W, H = 1280, 720
    img = canvas(W, H)
    glow(img, 930, 330, 320, GOLD, 70)
    place(img, asset(game), (640, 50, 1240, 620))
    block_text(img, 'BIG WIN', 52, 70, 14)
    text(img, (56, 210), name, 64)
    text(img, (56, 300), 'on ' + GAME_NAME.get(game, game.title()), 30, MUTED, False)
    panel(img, (52, 370, 600, 590))
    text(img, (80, 395), 'MULTIPLIER', 20, MUTED)
    text(img, (80, 425), f'{float(mult):g}x', 64, GREEN)
    text(img, (330, 395), 'WON', 20, MUTED)
    amt = coins(amount)
    text(img, (330, 425), amt, 50 if len(amt) <= 9 else (40 if len(amt) <= 11 else 32), GOLD)
    text(img, (330, 490), 'coins', 22, MUTED, False)
    text(img, (80, 545), 'Every round is provably fair: /fair', 21, WHITE, False)
    footer(img)
    return img


def leaderboard(title, rows):
    W, H = 1280, 720
    img = canvas(W, H)
    block_text(img, 'TOP PLAYERS', 52, 50, 9)
    text(img, (56, 135), title, 30, MUTED, False)
    medals = [GOLD, (205, 214, 230), (214, 140, 80)]
    y = 190
    for i, (name, amt) in enumerate(rows[:5]):
        panel(img, (52, y, 1228, y + 78), radius=16, fill=(PANEL + (235,)) if i else (60, 52, 24, 235))
        c = medals[i] if i < 3 else MUTED
        block_text(img, str(i + 1), 80, y + 18, 6, top=c, bottom=_shade(c, 0.7), shadow=False)
        text(img, (140, y + 39), name, 32, WHITE, True, 'lm')
        text(img, (1200, y + 39), coins(amt) + ' coins', 30, GOLD if i == 0 else WHITE, True, 'rm')
        y += 90
    footer(img)
    return img


def maintenance(minutes):
    W, H = 1280, 720
    img = canvas(W, H)
    glow(img, W // 2, 330, 260, BLUE, 40)
    w = block_width('MAINTENANCE', 12)
    block_text(img, 'MAINTENANCE', (W - w) // 2, 170, 12, top=(170, 205, 255), bottom=(70, 120, 220))
    text(img, (W // 2, 330), f'Back in about {minutes} minutes', 48, WHITE, True, 'mm')
    text(img, (W // 2, 400), 'Your balance and progress are safe.', 28, MUTED, False, 'mm')
    footer(img)
    return img


def update(lines):
    W, H = 1280, 720
    img = canvas(W, H)
    glow(img, 1040, 360, 260, GOLD, 45)
    place(img, asset('atrium'), (760, 120, 1250, 600))
    block_text(img, 'UPDATE', 52, 60, 12)
    y = 190
    for ln in lines[:6]:
        ImageDraw.Draw(img).rectangle([60, y + 12, 76, y + 28], fill=GOLD)
        text(img, (96, y + 20), ln, 30, WHITE, True, 'lm')
        y += 66
    footer(img)
    return img


# ------------------------------------------------------------------ cli
def main(a):
    if not a: print(__doc__); return 1
    cmd = a[0]
    if cmd == 'brand':
        out = a[1]; os.makedirs(out, exist_ok=True)
        for n, f in [('avatar', avatar), ('1-welcome', welcome), ('2-games', games), ('3-join', join), ('4-safety', safety)]:
            save(f(), os.path.join(out, n + '.png'))
    elif cmd == 'samples':
        out = a[1]; os.makedirs(out, exist_ok=True)
        for n, img in [('sample-bigwin', bigwin('PlayerName', 'crash', 12.5, 1250)),
                       ('sample-leaderboard', leaderboard('Most won today', [('PlayerOne', 4210.5), ('PlayerTwo', 2875), ('PlayerThree', 1940.25), ('PlayerFour', 800), ('PlayerFive', 512.75)])),
                       ('sample-maintenance', maintenance(30)),
                       ('sample-update', update(['New: 10 mines boards upstairs', 'Roulette now has 3 tables', 'Faster crash rounds']))]:
            stamp_sample(img); save(img, os.path.join(out, n + '.png'))
    elif cmd == 'bigwin': save(bigwin(a[2], a[3].lower(), a[4], a[5]), a[1])
    elif cmd == 'leaderboard': save(leaderboard(a[2], [tuple(r.rsplit('=', 1)) for r in a[3:]]), a[1])
    elif cmd == 'maintenance': save(maintenance(a[2]), a[1])
    elif cmd == 'update': save(update(a[2:]), a[1])
    else: print(__doc__); return 1
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
