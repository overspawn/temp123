// Each scene: (ctx, t, W, H) -> draws one frame. W/H are the logical size (the canvas may be scaled up).

const SCENES = {};

// ------------------------------------------------------------------ pfp / server icon (512 x 512)
SCENES.pfp = (ctx, t, W, H) => {
  const cx = W / 2, cy = H / 2;
  // full-bleed dark base with a mint pool (Discord crops it to a circle)
  let g = ctx.createRadialGradient(cx, cy * 1.1, 0, cx, cy, W * 0.72);
  g.addColorStop(0, '#0D2A20');
  g.addColorStop(0.6, '#08130F');
  g.addColorStop(1, C.ink);
  ctx.fillStyle = g;
  ctx.fillRect(0, 0, W, H);

  const R = W * 0.4;
  const pulse = 0.5 + 0.5 * Math.sin(TAU * t);

  // outer glow that breathes
  g = ctx.createRadialGradient(cx, cy, R * 0.85, cx, cy, R * 1.35);
  g.addColorStop(0, rgba(C.mint, 0.18 + 0.12 * pulse));
  g.addColorStop(1, rgba(C.mint, 0));
  ctx.fillStyle = g;
  ctx.fillRect(0, 0, W, H);

  ctx.save();
  ctx.translate(cx, cy);

  // rotating mint -> gold ring
  const cg = ctx.createConicGradient(TAU * t, 0, 0);
  cg.addColorStop(0, C.mint);
  cg.addColorStop(0.35, '#7CF7C4');
  cg.addColorStop(0.5, C.gold);
  cg.addColorStop(0.65, '#7CF7C4');
  cg.addColorStop(1, C.mint);
  ctx.beginPath();
  ctx.arc(0, 0, R, 0, TAU);
  ctx.lineWidth = W * 0.035;
  ctx.strokeStyle = cg;
  ctx.stroke();

  // reeded coin edge: ticks creep round (4 ticks per loop keeps it seamless), brightest under the gold
  const n = 72;
  const spin = (t * 4 * TAU) / n;
  ctx.lineWidth = W * 0.008;
  ctx.lineCap = 'round';
  for (let i = 0; i < n; i++) {
    const a = (i / n) * TAU + spin;
    const k = 0.5 + 0.5 * Math.cos(a - TAU * t);
    ctx.strokeStyle = rgba(C.mint, 0.18 + 0.5 * k);
    ctx.beginPath();
    ctx.moveTo(Math.cos(a) * R * 1.08, Math.sin(a) * R * 1.08);
    ctx.lineTo(Math.cos(a) * R * 1.15, Math.sin(a) * R * 1.15);
    ctx.stroke();
  }

  // coin face
  const fg = ctx.createLinearGradient(-R, -R, R, R);
  fg.addColorStop(0, '#16231F');
  fg.addColorStop(1, '#070C0B');
  ctx.beginPath();
  ctx.arc(0, 0, R * 0.93, 0, TAU);
  ctx.fillStyle = fg;
  ctx.fill();
  ctx.lineWidth = W * 0.006;
  ctx.strokeStyle = rgba(C.mint, 0.25);
  ctx.beginPath();
  ctx.arc(0, 0, R * 0.82, 0, TAU);
  ctx.stroke();
  ctx.restore();

  // p1 monogram; a light sweeps across it once per loop
  sheenText(ctx, (o) => monogram(o, cx, cy, R * 1.05), W, H, seg(t, 0.15, 0.6), 0.08, 0.6);
};

// ------------------------------------------------------------------ server banner (960 x 540)
SCENES.banner = (ctx, t, W, H) => {
  background(ctx, W, H, 48);

  // the market lines scroll one full period per loop
  const period = W;
  const baseY = H * 0.74, amp = H * 0.055;
  drawChart(ctx, { x0: -10, x1: W + 10, baseY, amp, period, offset: t * period, seed: 11, color: C.mint, width: 4, fillTo: H, fade: 0.22 });
  drawChart(ctx, { x0: -10, x1: W + 10, baseY: H * 0.66, amp: H * 0.07, period, offset: t * period * 2, seed: 5, color: C.gold, width: 2, alpha: 0.28 });

  // marker riding the line, pulsing twice per loop
  const mx = W * 0.82;
  const my = baseY - amp * marketY(mx + t * period, period, 11);
  ctx.save();
  ctx.setLineDash([6, 8]);
  ctx.strokeStyle = rgba(C.mint, 0.35);
  ctx.lineWidth = 2;
  ctx.beginPath();
  ctx.moveTo(mx, H * 0.6);
  ctx.lineTo(mx, H);
  ctx.stroke();
  ctx.restore();
  const pulse = (t * 2) % 1;
  ctx.beginPath();
  ctx.arc(mx, my, 10 + 26 * pulse, 0, TAU);
  ctx.fillStyle = rgba(C.mint, 0.35 * (1 - pulse));
  ctx.fill();
  ctx.beginPath();
  ctx.arc(mx, my, 9, 0, TAU);
  ctx.fillStyle = C.mint;
  ctx.fill();
  ctx.beginPath();
  ctx.arc(mx, my, 4, 0, TAU);
  ctx.fillStyle = C.ink;
  ctx.fill();

  drift(ctx, t, W, H, 26, 21);

  // wordmark; a light sweeps across it once per loop
  sheenText(ctx, (o) => wordmark(o, W / 2, H * 0.47, W * 0.16), W, H, seg(t, 0.05, 0.55), 0.06, 0.5);
};
