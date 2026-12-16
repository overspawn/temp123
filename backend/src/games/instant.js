import { config } from '../config.js';
import { roll, payoutAt, withMax } from '../fair.js';

// One-shot games against the house, settled through placeBet like coinflip and plinko.
// Every result comes from roll(server_seed, client_seed, nonce[, i]), so it can be checked with /fair.

const edge = (g) => config.edge[g];

// ------------------------------------------------------------------ dice
// Roll 0.00-99.99. Bet "under" or "over" a target; the payout multiplier is (1 - edge) / win chance.
export function diceMultiplier(target, side) {
  const chance = side === 'under' ? target / 100 : (100 - target) / 100;
  return Math.floor((1 - edge("dice")) / chance * 100) / 100;   // 2 decimals, rounded down
}

export function dice(target, side, wager) {
  if (side !== 'under' && side !== 'over') throw new Error('bet under or over');
  if (typeof target !== 'number' || !Number.isFinite(target) || Math.abs(Math.round(target * 100) - target * 100) > 1e-6 || target < 2 || target > 98)
    throw new Error('target must be between 2.00 and 98.00');
  const m = diceMultiplier(target, side);
  return withMax(m, (u) => {
    const r = Math.floor(roll(u.server_seed, u.client_seed, u.nonce) * 10000) / 100;   // 0.00 .. 99.99
    const win = side === 'under' ? r < target : r > target;
    return { payout: win ? payoutAt(wager, m) : 0, result: `${r.toFixed(2)} ${side} ${target} (${m}x)`, roll: r, target, side, multiplier: m, win };
  });
}

// ------------------------------------------------------------------ limbo
// A crash point is drawn: P(point >= t) = (1 - edge) / t. Pick a target; win target x if the point reaches it.
export function limboPoint(x) {
  return Math.max(1, Math.min(config.limbo.max, Math.floor((1 - edge('limbo')) / (1 - x) * 100) / 100));
}

export function limbo(target, wager) {
  if (typeof target !== 'number' || !Number.isFinite(target) || target < 1.01 || target > config.limbo.max || Math.abs(Math.round(target * 100) - target * 100) > 1e-6)
    throw new Error(`target must be 1.01x to ${config.limbo.max}x (2 decimals)`);
  return withMax(target, (u) => {
    const point = limboPoint(roll(u.server_seed, u.client_seed, u.nonce));
    const win = point >= target;
    return { payout: win ? payoutAt(wager, target) : 0, result: `${point}x vs ${target}x`, point, target, multiplier: target, win };
  });
}

// ------------------------------------------------------------------ slots
// Three reels of Minecraft ores, one payline. Rarer ores pay more; returns just under 96%.
export const SYMBOLS = ['diamond', 'emerald', 'gold', 'iron', 'redstone', 'coal'];
export const WEIGHTS = [1, 2, 3, 5, 6, 7];           // out of 24 per reel
export const THREE = { diamond: 500, emerald: 90, gold: 35, iron: 14, redstone: 7, coal: 4 };
export const TWO_DIAMONDS = 5, PAIR = 1.45, ONE_DIAMOND = 1.95;   // pair = first two reels match
const TOTAL = WEIGHTS.reduce((a, b) => a + b, 0);

function stop(x) {
  let t = Math.floor(x * TOTAL);
  for (let i = 0; i < WEIGHTS.length; i++) { if (t < WEIGHTS[i]) return SYMBOLS[i]; t -= WEIGHTS[i]; }
  return SYMBOLS[SYMBOLS.length - 1];
}

export function slotsMultiplier([a, b, c]) {
  const d = [a, b, c].filter((s) => s === 'diamond').length;
  if (a === b && b === c) return THREE[a];
  if (d === 2) return TWO_DIAMONDS;
  if (a === b) return PAIR;
  if (d === 1) return ONE_DIAMOND;
  return 0;
}

export function slots(wager) {
  return withMax(Math.max(...Object.values(THREE), TWO_DIAMONDS, PAIR, ONE_DIAMOND), (u) => {
    const reels = [1, 2, 3].map((i) => stop(roll(u.server_seed, u.client_seed, u.nonce, i)));
    const m = slotsMultiplier(reels);
    return { payout: m ? payoutAt(wager, m) : 0, result: `${reels.join(' ')} ${m}x`, reels, multiplier: m, win: m > 0 };
  });
}
