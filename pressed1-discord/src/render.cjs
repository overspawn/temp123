#!/usr/bin/env node
// Renders the pressed1 pfp and banner (animated GIF + still PNG) with headless Chromium and ffmpeg.
//
//   node src/render.cjs
//
// Needs Playwright with Chromium (npm i -D playwright && npx playwright install chromium), ffmpeg,
// and the Inter Display font installed on the system.

const fs = require('fs');
const os = require('os');
const path = require('path');
const { execFileSync } = require('child_process');
const { chromium } = require('playwright');

const ROOT = path.join(__dirname, '..');
const FPS = 25;

const SPECS = [
  { out: 'pfp.gif', scene: 'pfp', w: 512, h: 512, seconds: 3 },
  { out: 'pfp.png', scene: 'pfp', w: 512, h: 512, still: 0.8 },
  { out: 'banner.gif', scene: 'banner', w: 960, h: 540, seconds: 4 },
  { out: 'banner.png', scene: 'banner', w: 960, h: 540, still: 0.7, scale: 2 },
];

function encodeGif(frameDir, out) {
  execFileSync('ffmpeg', [
    '-hide_banner', '-loglevel', 'error', '-y',
    '-framerate', String(FPS),
    '-i', path.join(frameDir, 'f%04d.png'),
    '-vf', 'split[a][b];[a]palettegen=max_colors=256:stats_mode=full[p];[b][p]paletteuse=dither=bayer:bayer_scale=3:diff_mode=rectangle',
    '-loop', '0',
    out,
  ]);
}

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage();
  await page.goto('file://' + path.join(__dirname, 'scene.html'));
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'p1-frames-'));

  for (const s of SPECS) {
    const scale = s.scale || 1;
    const frames = s.still !== undefined ? 1 : Math.round(s.seconds * FPS);
    await page.setViewportSize({ width: Math.round(s.w * scale), height: Math.round(s.h * scale) });
    await page.evaluate((spec) => window.setup(spec), { scene: s.scene, w: s.w, h: s.h, scale, frames, at: s.still });
    const out = path.join(ROOT, s.out);
    for (let i = 0; i < frames; i++) {
      const url = await page.evaluate((n) => window.frame(n), i);
      const file = frames === 1 ? out : path.join(tmp, `f${String(i).padStart(4, '0')}.png`);
      fs.writeFileSync(file, Buffer.from(url.split(',')[1], 'base64'));
    }
    if (frames > 1) encodeGif(tmp, out);
    for (const f of fs.readdirSync(tmp)) fs.rmSync(path.join(tmp, f));
    const kb = (fs.statSync(out).size / 1024).toFixed(0);
    console.log(`${s.out.padEnd(12)} ${String(frames).padStart(3)} frames  ${kb} KB`);
  }
  fs.rmSync(tmp, { recursive: true, force: true });
  await browser.close();
})().catch((e) => {
  console.error(e);
  process.exit(1);
});
