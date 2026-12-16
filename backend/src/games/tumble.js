import { roll, withMax } from '../fair.js';

// Tumble slots: a 5 x 5 grid, scatter pays. 6 or more of a symbol anywhere on the grid pay; the winning
// symbols pop, the rest fall down and new ones drop in from the top, and it repeats while something wins.
// 4+ scatters (nether stars) start 10 free spins; 3+ in free spins add 5 more. In free spins, multiplier
// orbs can land (see below). A bonus buy starts
// the free spins straight away for BUY_COST x the bet. The most one spin (with its free spins) can pay is
// MAX_WIN x the bet: a round stops there. In free spins the orbs on a grid that wins add up into a bonus
// multiplier that stays for the rest of the free spins; every winning free spin is multiplied by it.
//
// Return (scripts/slots-sim.js, 5,000,000 spins and 250,000 buys): base game 95.2% (bonus about 1 in 270
// spins), bonus buy 94.7%. About two spins in three win something.
//
// Provably fair: every cell comes from roll(server_seed, client_seed, nonce, cursor) with cursor 1, 2, 3...
// in drop order, so the whole round can be replayed from the seeds.

export const COLS = 5, ROWS = 5, CELLS = COLS * ROWS;
export const SYMBOLS = ['coal', 'redstone', 'lapis', 'iron', 'gold', 'emerald', 'diamond', 'apple', 'star'];
export const STAR = 8, ORB = 9;
// relative weight of each symbol per cell (base game; free spins add orbs, see below)
export const WEIGHTS = [18, 16, 15, 13, 12, 10, 9, 7, 2.65];
// pays in hundredths of the bet, for 6-7, 8-9 and 10+ of a symbol (the table's shape, times PAY_SCALE)
export const TIERS = [6, 8, 10];
export const PAY_SCALE = 0.25;
const SHAPE = [
  [25, 75, 200], [50, 100, 500], [80, 120, 800], [100, 150, 1000],
  [150, 200, 1200], [200, 500, 1500], [250, 1000, 2500], [1000, 2500, 5000],
];
export const PAYS = SHAPE.map((row) => row.map((p) => Math.round(p * PAY_SCALE)));
export const STAR_PAYS = { 4: 300, 5: 500, 6: 10000 };   // scatters pay once, on the first grid of a spin
export const ORB_CHANCE = 0.0184;                         // per cell, free spins only
export const ORBS = [[2, 400], [3, 250], [4, 120], [5, 80], [6, 50], [8, 40], [10, 30], [12, 15], [15, 10], [20, 3], [25, 1], [50, 0.8], [100, 0.2]];
export const FREE_SPINS = 10, RETRIGGER = 5, MAX_FREE = 50;
export const MAX_WIN = 1000;                             // x the bet
export const BUY_COST = 100;                             // x the bet
const W_TOTAL = WEIGHTS.reduce((a, b) => a + b, 0);
const ORB_TOTAL = ORBS.reduce((a, [, w]) => a + w, 0);

function drawSymbol(x, free) {
  if (free) {
    if (x < ORB_CHANCE) return ORB;
    x = (x - ORB_CHANCE) / (1 - ORB_CHANCE);
  }
  let t = x * W_TOTAL;
  for (let i = 0; i < WEIGHTS.length; i++) { if (t < WEIGHTS[i]) return i; t -= WEIGHTS[i]; }
  return WEIGHTS.length - 1;
}
function drawOrb(x) {
  let t = x * ORB_TOTAL;
  for (const [m, w] of ORBS) { if (t < w) return m; t -= w; }
  return 2;
}

// grid[c][r]: column c, row r (0 = top). A cell is a symbol index, or { orb: m }.
const sym = (cell) => (typeof cell === 'object' ? ORB : cell);

function fill(grid, rng, free) {
  for (let c = 0; c < COLS; c++) {
    const col = grid[c] ?? [];
    const missing = ROWS - col.length;
    const add = [];
    for (let i = 0; i < missing; i++) {
      const s = drawSymbol(rng(), free);
      add.push(s === ORB ? { orb: drawOrb(rng()) } : s);
    }
    grid[c] = [...add, ...col];
  }
  return grid;
}

const copy = (grid) => grid.map((col) => col.map((x) => (typeof x === 'object' ? { ...x } : x)));
const count = (grid, s) => grid.reduce((a, col) => a + col.filter((x) => sym(x) === s).length, 0);
const payFor = (s, n) => (n >= TIERS[2] ? PAYS[s][2] : n >= TIERS[1] ? PAYS[s][1] : n >= TIERS[0] ? PAYS[s][0] : 0);

/** One spin: drop a grid, tumble until nothing wins. Returns the frames and the win in hundredths of the bet. */
function spin(rng, free, forceStars = 0) {
  let grid = fill([], rng, free);
  if (forceStars) {
    // bonus buy: put the scatters on distinct cells chosen by the same roll stream
    const cells = [];
    while (cells.length < forceStars) { const k = Math.floor(rng() * CELLS); if (!cells.includes(k)) cells.push(k); }
    for (const k of cells) grid[Math.floor(k / ROWS)][k % ROWS] = STAR;
  }
  const frames = [];
  const stars = count(grid, STAR);
  let win = STAR_PAYS[Math.min(6, stars)] ?? 0;
  for (;;) {
    const wins = [];
    for (let s = 0; s < PAYS.length; s++) { const n = count(grid, s); const p = payFor(s, n); if (p) wins.push({ symbol: SYMBOLS[s], count: n, pay: p }); }
    frames.push({ grid: copy(grid), wins });
    if (!wins.length) break;
    win += wins.reduce((a, w) => a + w.pay, 0);
    const hit = new Set(wins.map((w) => SYMBOLS.indexOf(w.symbol)));
    grid = grid.map((col) => col.filter((x) => !hit.has(sym(x))));
    grid = fill(grid, rng, free);
  }
  const last = frames[frames.length - 1].grid;
  const orbs = free ? last.flat().filter((x) => typeof x === 'object').map((x) => x.orb) : [];
  return { frames, stars, win, orbs, total: win };
}

/** A whole round: the base spin (or a bonus buy), then any free spins. All amounts in hundredths of the bet. */
export function playRound(rng, buy = false) {
  const cap = MAX_WIN * 100;
  const base = buy ? null : spin(rng, false);
  let total = base ? base.total : 0;
  const free = [];
  let left = buy ? FREE_SPINS : base.stars >= 4 ? FREE_SPINS : 0;
  let intro = null;
  if (buy) { intro = spin(rng, false, 4); total += intro.total; }
  let given = left, acc = 0;            // free spins: orbs on a winning grid add to the bonus multiplier
  while (left > 0 && total < cap) {
    left--;
    const s = spin(rng, true);
    if (s.win > 0) {
      acc += s.orbs.reduce((a, b) => a + b, 0);
      if (acc > 0) s.total = s.win * acc;
    }
    s.multiplier = acc;
    if (s.stars >= 3 && given < MAX_FREE) { const more = Math.min(RETRIGGER, MAX_FREE - given); left += more; given += more; s.retrigger = more; }
    total += s.total;
    free.push(s);
  }
  const capped = total >= cap;
  return { base: base ?? intro, bought: buy, free, freeSpins: given, total: Math.min(total, cap), capped };
}

/** Roll stream for one bet: cursor 1, 2, 3, ... */
export function seedStream(serverSeed, clientSeed, nonce) {
  let cursor = 0;
  return () => roll(serverSeed, clientSeed, nonce, ++cursor);
}

/** Bet `wager` (one spin) or, with buy, pay wager (= BUY_COST x the bet) for the free spins. */
export function tumble(wager, buy = false) {
  const bet = buy ? wager / BUY_COST : wager;
  if (buy && !Number.isInteger(bet)) throw new Error('bonus buy: the bet must be a whole number of hundredths');
  return withMax(buy ? MAX_WIN / BUY_COST : MAX_WIN, (u) => {
    const r = playRound(seedStream(u.server_seed, u.client_seed, u.nonce), buy);
    const payout = Math.floor((bet * r.total) / 100);
    return { ...r, bet, payout, multiplier: r.total / 100, win: payout > wager,
             result: `${buy ? 'bonus buy ' : ''}${r.total / 100}x${r.freeSpins ? ` (${r.freeSpins} free spins)` : ''}${r.capped ? ' max win' : ''}` };
  });
}
