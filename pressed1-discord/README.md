# pressed1: Discord pfp and banner

| File | Size | Use |
|---|---|---|
| `pfp.gif` | 512 × 512, 3 s loop | Animated server icon |
| `pfp.png` | 512 × 512 | Still server icon |
| `banner.gif` | 960 × 540, 4 s loop | Animated server banner |
| `banner.png` | 1920 × 1080 | Still server banner |

Upload them in **Server Settings → Server Profile** (icon and banner).
Discord shows an animated icon from Boost Level 1, a banner from Level 2 and an animated banner from Level 3.
Below those levels, use the PNGs.

Colours: ink `#05080A`, mint `#2EF2A0`, gold `#F4C65A`, white `#EEF5F1`. Type: Inter Display Black.

## Re-rendering

`src/` draws both images on a canvas, frame by frame, and every animation loops without a seam.
To change something, edit `src/scenes.js` and run:

```
node src/render.cjs
```

This needs Playwright with Chromium, ffmpeg and the Inter Display font.
