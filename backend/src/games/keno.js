import { roll, payoutAt, withMax } from '../fair.js';

// Keno: 40 numbers, the player picks 1-10, 10 are drawn. Pays by risk level, picks and hits.
// Tables return 95.6-96% for every risk and pick count (4% house edge), top payout capped at 1000x.
// The draw is a Fisher-Yates shuffle of 1..40 driven by the player's seeds, like the mine positions.
export const NUMBERS = 40, DRAWN = 10;
export const TABLES = {
  low: [
    [0, 3.84],
    [0, 1.75, 4.97],
    [0, 1.21, 2.32, 8.78],
    [0, 0, 2.8, 7.13, 34.0],
    [0, 0, 1.88, 3.74, 11.9, 70.4],
    [0, 0, 1.43, 2.38, 5.99, 23.6, 169],
    [0, 0, 0, 2.97, 6.25, 19.3, 93.0, 822],
    [0, 0, 0, 2.14, 3.91, 10.1, 38.2, 226, 1000],
    [0, 0, 0, 1.66, 2.69, 6.02, 19.0, 88.5, 660, 1000],
    [0, 0, 0, 1.37, 1.99, 3.96, 10.8, 42.1, 247, 1000, 1000],
  ],
  medium: [
    [0, 3.84],
    [0, 1.53, 6.38],
    [0, 0, 4.54, 27.9],
    [0, 0, 2.26, 8.08, 68.0],
    [0, 0, 0, 6.53, 31.9, 356],
    [0, 0, 0, 3.55, 12.4, 80.9, 1000],
    [0, 0, 0, 0, 11.0, 51.4, 438, 1000],
    [0, 0, 0, 0, 6.08, 22.2, 136, 1000, 1000],
    [0, 0, 0, 0, 0, 20.0, 96.3, 783, 1000, 1000],
    [0, 0, 0, 0, 0, 11.2, 44.2, 281, 1000, 1000, 1000],
  ],
  high: [
    [0, 3.84],
    [0, 0, 16.6],
    [0, 0, 3.72, 37.1],
    [0, 0, 0, 13.0, 194],
    [0, 0, 0, 4.54, 33.8, 721],
    [0, 0, 0, 0, 20.2, 215, 1000],
    [0, 0, 0, 0, 0, 104, 1000, 1000],
    [0, 0, 0, 0, 0, 36.3, 361, 1000, 1000],
    [0, 0, 0, 0, 0, 0, 245, 1000, 1000, 1000],
    [0, 0, 0, 0, 0, 0, 73.2, 764, 1000, 1000, 1000],
  ],
};

export function kenoDraw(u) {
  const n = [...Array(NUMBERS).keys()].map((i) => i + 1);
  for (let i = 0; i < DRAWN; i++) {
    const j = i + Math.floor(roll(u.server_seed, u.client_seed, u.nonce, i + 1) * (NUMBERS - i));
    [n[i], n[j]] = [n[j], n[i]];
  }
  return n.slice(0, DRAWN);
}

export function keno(picks, risk, wager) {
  if (!(risk in TABLES)) throw new Error('risk must be low, medium or high');
  if (!Array.isArray(picks) || picks.length < 1 || picks.length > 10) throw new Error('pick 1 to 10 numbers');
  const set = new Set(picks);
  if (set.size !== picks.length || picks.some((p) => !Number.isInteger(p) || p < 1 || p > NUMBERS)) throw new Error('numbers must be 1 to 40, each once');
  const table = TABLES[risk][picks.length - 1];
  return withMax(Math.max(...table), (u) => {
    const drawn = kenoDraw(u);
    const hits = drawn.filter((d) => set.has(d)).length;
    const m = table[hits] ?? 0;
    return { payout: m ? payoutAt(wager, m) : 0, result: `${hits}/${picks.length} hits ${risk} ${m}x drawn ${drawn.join(',')}`,
             drawn, picks: [...picks].sort((a, b) => a - b), hits, multiplier: m, risk, table, win: m > 0 };
  });
}
