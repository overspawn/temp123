import { config } from '../config.js';
import { roll, withMax } from '../fair.js';

// side: 'heads' | 'tails'. Win pays 2 * (1 - houseEdge) * wager.
export function coinflip(side, wager) {
  if (side !== 'heads' && side !== 'tails') throw new Error('side must be heads or tails');
  return withMax(2 * (1 - config.houseEdge), (user) => {
    const outcome = roll(user.server_seed, user.client_seed, user.nonce) < 0.5 ? 'heads' : 'tails';
    const win = outcome === side;
    return { payout: win ? Math.floor(wager * 2 * (1 - config.houseEdge)) : 0, result: outcome };
  });
}
