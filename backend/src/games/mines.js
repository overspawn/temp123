import { payoutAt } from '../fair.js';
import { config } from '../config.js';
import { roll } from '../fair.js';
import { openRound, getRound, saveRoundState, settleRound, tx } from '../ledger.js';
import { ReserveError } from '../reserve.js';

export const TILES = 25;

// Mine positions: Fisher-Yates shuffle of 0..24 driven by the bet's provably-fair numbers.
export function placeMines(u, count) {
  const tiles = [...Array(TILES).keys()];
  for (let i = TILES - 1; i > 0; i--) {
    const j = Math.floor(roll(u.server_seed, u.client_seed, u.nonce, TILES - i) * (i + 1));
    [tiles[i], tiles[j]] = [tiles[j], tiles[i]];
  }
  return tiles.slice(0, count).sort((a, b) => a - b);
}

// Fair multiplier after k safe picks, minus the house edge.
export function minesMultiplier(mines, k) {
  let m = 1;
  for (let i = 0; i < k; i++) m *= (TILES - i) / (TILES - mines - i);
  return k === 0 ? 1 : Math.floor(m * (1 - config.edge.mines) * 100) / 100;
}

const view = (r, extra = {}) => ({
  roundId: r.id, wager: r.wager, mines: r.state.count, revealed: r.state.revealed,
  physical: !!r.state.physical, maxPicks: r.state.maxPicks ?? TILES - r.state.count, multiplier: minesMultiplier(r.state.count, r.state.revealed.length),
  nextMultiplier: minesMultiplier(r.state.count, r.state.revealed.length + 1), ...extra,
});

// physical = played on an in-world mines board instead of the /mines menu (same game, same odds).
export function startMines(db, userId, wager, count, physical = false) {
  if (!Number.isInteger(count) || count < 1 || count > 24) throw new Error('mines must be 1 to 24');
  // maxPicks: the round cashes out after this many safe tiles: all of them, or fewer if the house reserve
  // only covers a lower multiplier for this bet (told to the player before the first pick).
  const r = openRound(db, userId, 'mines', wager, (u, cover) => {
    let maxPicks = 0;
    while (maxPicks < TILES - count && minesMultiplier(count, maxPicks + 1) <= cover) maxPicks++;
    if (!maxPicks) throw new ReserveError("the house can't cover that bet right now: try a smaller bet or fewer mines");
    return { count, mines: placeMines(u, count), revealed: [], maxPicks, maxMult: minesMultiplier(count, maxPicks), ...(physical ? { physical: 1 } : {}) };
  });
  return { ...view(getRound(db, r.roundId)), balance: r.balance };
}

export function openMines(db, userId, physical = false) {
  const r = db.prepare("SELECT id FROM rounds WHERE user_id = ? AND game = 'mines' AND status = 'open' AND COALESCE(json_extract(state, '$.physical'), 0) = ?").get(userId, physical ? 1 : 0);
  return r ? view(getRound(db, r.id)) : null;
}

export function revealMine(db, roundId, userId, tile) {
  return tx(db, () => {
    const r = getRound(db, roundId, userId);
    if (r.status !== 'open') throw new Error('this round is over');
    if (!Number.isInteger(tile) || tile < 0 || tile >= TILES) throw new Error('invalid tile');
    if (r.state.revealed.includes(tile)) return view(r, { safe: true });
    if (r.state.mines.includes(tile)) {
      const s = settleRound(db, r.id, 0, `mine at ${tile}`, { ...r.state, hit: tile });
      return { ...view(r), safe: false, hit: tile, minesAt: r.state.mines, payout: 0, balance: s.balance, over: true };
    }
    r.state.revealed.push(tile);
    saveRoundState(db, r.id, r.state);
    if (r.state.revealed.length >= (r.state.maxPicks ?? TILES - r.state.count)) return cashOutMines(db, roundId, userId);
    return view(r, { safe: true });
  });
}

export function cashOutMines(db, roundId, userId) {
  return tx(db, () => {
    const r = getRound(db, roundId, userId);
    if (r.status !== 'open') throw new Error('this round is over');
    const k = r.state.revealed.length;
    if (k === 0) throw new Error('reveal at least one tile first');
    const m = minesMultiplier(r.state.count, k);
    const s = settleRound(db, r.id, payoutAt(r.wager, m), `cashed ${m}x after ${k}`, r.state);
    return { ...view(r), safe: true, cashed: true, minesAt: r.state.mines, payout: s.payout, balance: s.balance, over: true };
  });
}
