import { roll, withMax } from '../fair.js';

// European wheel: 0 is green, 1-36 alternate red/black in the standard layout.
const RED = new Set([1, 3, 5, 7, 9, 12, 14, 16, 18, 19, 21, 23, 25, 27, 30, 32, 34, 36]);
export const colorOf = (n) => (n === 0 ? 'green' : RED.has(n) ? 'red' : 'black');
// Red/black pay 2x, green pays 36x. The edge comes from the zero (1/37, about 2.7%).
export const PAYOUT = { red: 2, black: 2, green: 36 };

export function roulette(color, wager) {
  if (!(color in PAYOUT)) throw new Error('pick red, black or green');
  return withMax(PAYOUT[color], (u) => {
    const number = Math.floor(roll(u.server_seed, u.client_seed, u.nonce) * 37);
    const landed = colorOf(number);
    return { payout: landed === color ? wager * PAYOUT[color] : 0, result: `${number} ${landed}`, number, color: landed };
  });
}
