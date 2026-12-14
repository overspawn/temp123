import { roll, payoutAt } from '../fair.js';

// 8-row plinko: the ball bounces left or right at each row and lands in one of 9 bins.
// Bin k (number of right bounces) has probability C(8,k)/256. Multipliers are fitted so the
// return to player is just under 96% for every risk level (4% house edge).
export const ROWS = 8;
export const TABLES = {
  low: [5.43, 2.04, 1.07, 0.97, 0.48, 0.97, 1.07, 2.04, 5.43],
  medium: [12.6, 2.9, 1.26, 0.68, 0.39, 0.68, 1.26, 2.9, 12.6],
  high: [28.1, 3.88, 1.45, 0.29, 0.19, 0.29, 1.45, 3.88, 28.1],
};

// Path is provably fair: bounce i is right if roll(seed, client, nonce, i + 1) >= 0.5.
export function plinkoPath(serverSeed, clientSeed, nonce) {
  const path = [];
  for (let i = 0; i < ROWS; i++) path.push(roll(serverSeed, clientSeed, nonce, i + 1) >= 0.5 ? 1 : 0);
  return path;
}

export function plinko(risk, wager) {
  if (!(risk in TABLES)) throw new Error('risk must be low, medium or high');
  return (u) => {
    const path = plinkoPath(u.server_seed, u.client_seed, u.nonce);
    const bin = path.reduce((a, b) => a + b, 0);
    const multiplier = TABLES[risk][bin];
    return { payout: payoutAt(wager, multiplier), result: `bin ${bin} ${risk} ${multiplier}x`, path, bin, risk, multiplier, table: TABLES[risk] };
  };
}
