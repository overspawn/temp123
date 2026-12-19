// Shared drawing kit for the pressed1 pfp and banner.
// Every scene is a pure function of t in [0, 1): frame 0 and frame N meet, so the GIFs loop without a seam.

const C = {
  ink: '#05080A',
  grid: '#111B20',
  mint: '#2EF2A0',
  gold: '#F4C65A',
  text: '#EEF5F1',
};

const TAU = Math.PI * 2;
const DISPLAY = '"Inter Display", "Inter", sans-serif';

const clamp = (v, a = 0, b = 1) => Math.max(a, Math.min(b, v));
const lerp = (a, b, k) => a + (b - a) * k;
// 0 before a, 1 after b, a straight ramp between.
const seg = (t, a, b) => clamp((t - a) / (b - a));
// Small seeded random so every render is identical.
function rng(seed) {
  let s = seed >>> 0;
  return () => {
    s = (s * 1664525 + 1013904223) >>> 0;
    return s / 4294967296;
  };
}

function rgba(hex, a) {
  const n = parseInt(hex.slice(1), 16);
  return `rgba(${(n >> 16) & 255},${(n >> 8) & 255},${n & 255},${a})`;
}

function font(size, weight = 900) {
  return `${weight} ${size}px ${DISPLAY}`;
}

// Letter-spaced text, placed glyph by glyph.
function spacedText(ctx, text, x, y, spacing) {
  let cx = x;
  for (const ch of text) {
    ctx.fillText(ch, cx, y);
    cx += ctx.measureText(ch).width + spacing;
  }
}

function measureSpaced(ctx, text, spacing) {
  let width = 0;
  for (const ch of text) width += ctx.measureText(ch).width + spacing;
  return width - spacing;
}

// Near-black base with soft mint and gold pools and a fine grid that fades out at the edges.
function background(ctx, W, H, gridSize) {
  ctx.fillStyle = C.ink;
  ctx.fillRect(0, 0, W, H);
  const r = Math.max(W, H);
  let g = ctx.createRadialGradient(W * 0.1, H * 0.95, 0, W * 0.1, H * 0.95, r * 0.7);
  g.addColorStop(0, rgba(C.mint, 0.16));
  g.addColorStop(1, rgba(C.mint, 0));
  ctx.fillStyle = g;
  ctx.fillRect(0, 0, W, H);
  g = ctx.createRadialGradient(W * 0.95, H * 0.05, 0, W * 0.95, H * 0.05, r * 0.6);
  g.addColorStop(0, rgba(C.gold, 0.09));
  g.addColorStop(1, rgba(C.gold, 0));
  ctx.fillStyle = g;
  ctx.fillRect(0, 0, W, H);
  ctx.strokeStyle = C.grid;
  ctx.lineWidth = 1;
  ctx.beginPath();
  for (let x = gridSize; x < W; x += gridSize) {
    ctx.moveTo(Math.round(x) + 0.5, 0);
    ctx.lineTo(Math.round(x) + 0.5, H);
  }
  for (let y = gridSize; y < H; y += gridSize) {
    ctx.moveTo(0, Math.round(y) + 0.5);
    ctx.lineTo(W, Math.round(y) + 0.5);
  }
  ctx.stroke();
  const v = ctx.createRadialGradient(W / 2, H / 2, Math.min(W, H) * 0.2, W / 2, H / 2, r * 0.75);
  v.addColorStop(0, rgba(C.ink, 0));
  v.addColorStop(1, rgba(C.ink, 0.85));
  ctx.fillStyle = v;
  ctx.fillRect(0, 0, W, H);
}

// A periodic "market" curve: integer frequencies over `period`, so it scrolls forever without a seam.
function marketY(x, period, seed) {
  const r = rng(seed);
  let y = 0;
  for (let k = 1; k <= 7; k++) {
    const amp = (r() * 0.6 + 0.4) / Math.pow(k, 0.85);
    const ph = r() * TAU;
    y += amp * Math.sin((TAU * k * x) / period + ph);
  }
  return y;
}

function chartPath(ctx, x0, x1, baseY, amp, period, offset, seed, step = 4) {
  ctx.beginPath();
  for (let x = x0; x <= x1 + step; x += step) {
    const y = baseY - amp * marketY(x + offset, period, seed);
    if (x === x0) ctx.moveTo(x, y);
    else ctx.lineTo(x, y);
  }
}

function drawChart(ctx, o) {
  const { x0, x1, baseY, amp, period, offset, seed, color, width, fillTo, fade = 0.2, alpha = 1 } = o;
  ctx.save();
  ctx.globalAlpha = alpha;
  if (fillTo !== undefined) {
    chartPath(ctx, x0, x1, baseY, amp, period, offset, seed);
    ctx.lineTo(x1, fillTo);
    ctx.lineTo(x0, fillTo);
    ctx.closePath();
    const g = ctx.createLinearGradient(0, baseY - amp * 2, 0, fillTo);
    g.addColorStop(0, rgba(color, fade));
    g.addColorStop(1, rgba(color, 0));
    ctx.fillStyle = g;
    ctx.fill();
  }
  chartPath(ctx, x0, x1, baseY, amp, period, offset, seed);
  ctx.lineJoin = 'round';
  ctx.lineCap = 'round';
  ctx.strokeStyle = rgba(color, 0.35);
  ctx.lineWidth = width * 3.2;
  ctx.stroke();
  ctx.strokeStyle = color;
  ctx.lineWidth = width;
  ctx.stroke();
  ctx.restore();
}

// Tiny particles drifting upward; each makes a whole number of laps per loop, so it is seamless.
function drift(ctx, t, W, H, count, seed) {
  const r = rng(seed);
  for (let i = 0; i < count; i++) {
    const x0 = r() * W;
    const y0 = r() * H;
    const laps = Math.ceil(r() * 2);
    const size = 1.5 + r() * 2;
    const y = (((y0 - t * laps * (H + 20)) % (H + 20)) + (H + 20)) % (H + 20) - 10;
    const x = x0 + Math.sin(TAU * (t * laps + r())) * 6;
    const twinkle = 0.35 + 0.65 * (0.5 + 0.5 * Math.sin(TAU * (t * 2 + r())));
    ctx.fillStyle = rgba(r() > 0.5 ? C.mint : C.gold, 0.5 * twinkle);
    ctx.beginPath();
    ctx.arc(x, y, size, 0, TAU);
    ctx.fill();
  }
}

// Draw into an offscreen canvas, run a light band across it (pos 0 -> 1), and blit it back.
function sheenText(ctx, draw, W, H, pos, width, slope) {
  const off = sheenText._c || (sheenText._c = document.createElement('canvas'));
  if (off.width !== ctx.canvas.width || off.height !== ctx.canvas.height) {
    off.width = ctx.canvas.width;
    off.height = ctx.canvas.height;
  }
  const o = off.getContext('2d');
  o.setTransform(1, 0, 0, 1, 0, 0);
  o.clearRect(0, 0, off.width, off.height);
  o.setTransform(ctx.getTransform());
  draw(o);
  if (pos > 0 && pos < 1) {
    o.globalCompositeOperation = 'source-atop';
    const x = lerp(-W * 0.2, W * 1.2, pos);
    const g = o.createLinearGradient(x - W * width, 0, x + W * width, H * slope);
    g.addColorStop(0, 'rgba(255,255,255,0)');
    g.addColorStop(0.5, 'rgba(255,255,255,0.8)');
    g.addColorStop(1, 'rgba(255,255,255,0)');
    o.fillStyle = g;
    o.fillRect(0, 0, W, H);
    o.globalCompositeOperation = 'source-over';
  }
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.drawImage(off, 0, 0);
  ctx.restore();
}

// Mint-to-gold gradient used on the "1".
function oneGradient(ctx, top, bottom) {
  const g = ctx.createLinearGradient(0, top, 0, bottom);
  g.addColorStop(0, C.mint);
  g.addColorStop(1, C.gold);
  return g;
}

// The wordmark, centred on x: "pressed" in white, the "1" in the mint-to-gold gradient.
function wordmark(ctx, x, y, size) {
  ctx.font = font(size);
  ctx.textBaseline = 'alphabetic';
  ctx.textAlign = 'left';
  const track = -size * 0.022;
  const gap = size * 0.012;
  const ww = measureSpaced(ctx, 'pressed', track);
  const total = ww + gap + ctx.measureText('1').width;
  const x0 = x - total / 2;
  ctx.fillStyle = C.text;
  spacedText(ctx, 'pressed', x0, y, track);
  ctx.fillStyle = oneGradient(ctx, y - size * 0.75, y);
  ctx.fillText('1', x0 + ww + gap, y);
}

// The "p1" monogram, centred on x, y.
function monogram(ctx, x, y, size) {
  ctx.font = font(size);
  ctx.textBaseline = 'alphabetic';
  ctx.textAlign = 'left';
  const pw = ctx.measureText('p').width;
  const track = -size * 0.045;
  const total = pw + track + ctx.measureText('1').width;
  const x0 = x - total / 2;
  const base = y + size * 0.245;
  ctx.fillStyle = C.text;
  ctx.fillText('p', x0, base);
  ctx.fillStyle = oneGradient(ctx, base - size * 0.72, base);
  ctx.fillText('1', x0 + pw + track, base);
}
