import { payoutAt } from '../fair.js';
import { config } from '../config.js';
import { roll } from '../fair.js';
import { openRound, getRound, settleRound } from '../ledger.js';
import { ReserveError } from '../reserve.js';

const G = () => config.crash.growthPerSec;

// Crash point with a 4% edge: P(crash >= m) = 0.96 / m. 4% of rounds crash instantly at 1.00x.
export function crashPoint(r) {
  const edge = config.edge.crash;
  const m = Math.floor((100 * (1 - edge)) / (1 - r)) / 100;
  return Math.min(Math.max(1, m), config.crash.maxMultiplier);
}
export const multiplierAt = (ms) => Math.floor(100 * Math.exp((G() * ms) / 1000)) / 100;
export const msToReach = (m) => (Math.log(m) / G()) * 1000;

export function startCrash(db, userId, wager, autoCashout = null) {
  if (autoCashout !== null && !(autoCashout >= 1.01 && autoCashout <= config.crash.maxMultiplier))
    throw new Error(`auto cash-out must be between 1.01x and ${config.crash.maxMultiplier}x`);
  // The round cashes out at maxMult at the latest: the player's auto cash-out, or the highest multiplier
  // the house reserve covers for this bet if that is lower (told to the player before the rocket flies).
  const r = openRound(db, userId, 'crash', wager, (u, cover) => {
    const top = Math.min(cover, config.crash.maxMultiplier);
    if (top < 1.01) throw new ReserveError("the house can't cover that bet right now: try a smaller bet");
    const auto = autoCashout ? Math.floor(autoCashout * 100) / 100 : null;
    return { crash: crashPoint(roll(u.server_seed, u.client_seed, u.nonce)), auto, maxMult: Math.min(auto ?? top, top) };
  });
  return { ...r, growthPerSec: G(), autoCashout, maxMultiplier: getRound(db, r.roundId).state.maxMult };
}

// Settle if the outcome is already decided at time `now`. Returns the public view.
export function crashStatus(db, roundId, userId, now = Date.now()) {
  const r = getRound(db, roundId, userId);
  const { crash } = r.state, auto = r.state.maxMult ?? r.state.auto;   // cashes out at the cap at the latest
  const elapsed = now - r.created_ms;
  if (r.status === 'open') {
    if (auto && auto <= crash && elapsed >= msToReach(auto)) {
      const s = settleRound(db, r.id, payoutAt(r.wager, auto), `cashed ${auto}x / crash ${crash}x`, { ...r.state, cashedAt: auto });
      return { status: 'cashed', multiplier: auto, crash, payout: s.payout, balance: s.balance };
    }
    if (elapsed >= msToReach(crash)) {
      const s = settleRound(db, r.id, 0, `crashed ${crash}x`, r.state);
      return { status: 'crashed', crash, payout: 0, balance: s.balance };
    }
    return { status: 'running', elapsedMs: elapsed, multiplier: multiplierAt(elapsed), growthPerSec: G(), autoCashout: auto };
  }
  const fin = getRound(db, roundId).state;
  return fin.cashedAt ? { status: 'cashed', multiplier: fin.cashedAt, crash, payout: payoutAt(r.wager, fin.cashedAt) }
                      : { status: 'crashed', crash, payout: 0 };
}

export function cashOutCrash(db, roundId, userId, now = Date.now()) {
  const st = crashStatus(db, roundId, userId, now);
  if (st.status !== 'running') return st; // already crashed or auto-cashed
  const r = getRound(db, roundId, userId);
  const m = multiplierAt(now - r.created_ms);
  const s = settleRound(db, r.id, payoutAt(r.wager, m), `cashed ${m}x / crash ${r.state.crash}x`, { ...r.state, cashedAt: m });
  return { status: 'cashed', multiplier: m, crash: r.state.crash, payout: s.payout, balance: s.balance };
}

// Settle rounds whose player left (auto cash-out paid if reached, otherwise lost).
export function sweepCrash(db, now = Date.now()) {
  for (const r of db.prepare("SELECT id, user_id FROM rounds WHERE game = 'crash' AND status = 'open'").all())
    crashStatus(db, r.id, r.user_id, now);
}
