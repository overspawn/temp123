import { roll, payoutAt, withMax } from '../fair.js';

// 16-row plinko: the ball bounces left or right at each row and lands in one of 17 bins.
// Bin k (number of right bounces) has probability C(16,k)/65536. Same shape as the common 16-row
// tables, scaled so the return to player is just under 96% for every risk (4% house edge).
export const ROWS = 16;
export const TABLES = {
  low: [15.5, 8.73, 1.94, 1.36, 1.36, 1.16, 1.07, 0.97, 0.48, 0.97, 1.07, 1.16, 1.36, 1.36, 1.94, 8.73, 15.5],
  medium: [107, 39.8, 9.7, 4.85, 2.91, 1.45, 0.97, 0.48, 0.29, 0.48, 0.97, 1.45, 2.91, 4.85, 9.7, 39.8, 107],
  high: [970, 126, 25.2, 8.73, 3.88, 1.94, 0.19, 0.19, 0.19, 0.19, 0.19, 1.94, 3.88, 8.73, 25.2, 126, 970],
};

// Path is provably fair: bounce i is right if roll(seed, client, nonce, i + 1) >= 0.5.
export function plinkoPath(serverSeed, clientSeed, nonce) {
  const path = [];
  for (let i = 0; i < ROWS; i++) path.push(roll(serverSeed, clientSeed, nonce, i + 1) >= 0.5 ? 1 : 0);
  return path;
}

export function plinko(risk, wager) {
  if (!(risk in TABLES)) throw new Error('risk must be low, medium or high');
  return withMax(Math.max(...TABLES[risk]), (u) => {
    const path = plinkoPath(u.server_seed, u.client_seed, u.nonce);
    const bin = path.reduce((a, b) => a + b, 0);
    const multiplier = TABLES[risk][bin];
    return { payout: payoutAt(wager, multiplier), result: `bin ${bin} ${risk} ${multiplier}x`, path, bin, risk, multiplier, table: TABLES[risk] };
  });
}
