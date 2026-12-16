import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import { roll, hashSeed, payoutAt } from '../src/fair.js';
import { roulette, colorOf } from '../src/games/roulette.js';
import { crashPoint, startCrash, crashStatus, cashOutCrash, msToReach, multiplierAt, sweepCrash } from '../src/games/crash.js';
import { startMines, revealMine, cashOutMines, minesMultiplier, placeMines, openMines } from '../src/games/mines.js';
import { joinJackpot, settleJackpot, jackpotView } from '../src/games/jackpot.js';
// Tests use $10,000 per ETH, so 0.01 ETH = $100 = 100.00 coins = 10,000 units.
const PRICE = 10_000n * 10n ** 8n;
config.minDepositUsd = 50; // = 0.005 ETH at this price

function player(db, uuid, coins = 1_000_000) {
  const u = L.getOrCreateUser(db, uuid, uuid.toUpperCase());
  L.attest(db, u.id, config.termsVersion);
  if (coins) L.creditDeposit(db, u.id, 'seed-' + uuid, BigInt(coins) * 10n ** 12n, PRICE); // 1 coin = 1e12 wei
  return u;
}
const bal = (db, u) => db.prepare('SELECT balance FROM users WHERE id=?').get(u.id).balance;
const ledgerSum = (db, u) => db.prepare('SELECT SUM(amount) s FROM ledger WHERE user_id=?').get(u.id).s;

test('roulette: colors, payouts, RTP near 97.3%', () => {
  assert.equal(colorOf(0), 'green'); assert.equal(colorOf(1), 'red'); assert.equal(colorOf(2), 'black');
  const db = openDb(); const u = player(db, 'r1', 50_000_000);
  let wag = 0, paid = 0;
  for (let i = 0; i < 4000; i++) { const r = L.placeBet(db, u.id, 'roulette', 1000, roulette('red', 1000)); wag += 1000; paid += r.payout; assert.ok(r.payout === 0 || r.payout === 2000); }
  assert.ok(paid / wag > 0.92 && paid / wag < 1.02, String(paid / wag));
  assert.equal(bal(db, u), ledgerSum(db, u));
  assert.throws(() => L.placeBet(db, u.id, 'roulette', 100, roulette('purple', 100)), /red, black or green/);
});

test('crash: distribution, cash-out before crash pays, after crash loses, auto cash-out', () => {
  // P(crash >= 2x) should be about 0.96 / 2 = 0.48
  let n = 0; for (let i = 0; i < 20000; i++) if (crashPoint(Math.random()) >= 2) n++;
  assert.ok(Math.abs(n / 20000 - 0.48) < 0.02, String(n / 20000));
  assert.equal(crashPoint(0), 1); // 4% of rounds bust instantly (r < 0.04)

  const db = openDb(); const u = player(db, 'c1');
  // Find a round and steer time: cash out halfway to its crash point.
  for (let i = 0; i < 30; i++) {
    const s = startCrash(db, u.id, 1000);
    const r = L.getRound(db, s.roundId);
    const t0 = r.created_ms, crash = r.state.crash;
    assert.throws(() => startCrash(db, u.id, 1000), /already have a crash round/);
    if (crash < 1.5) { const st = crashStatus(db, s.roundId, u.id, t0 + msToReach(crash) + 1); assert.equal(st.status, 'crashed'); continue; }
    const at = t0 + msToReach(crash) / 2;
    const out = cashOutCrash(db, s.roundId, u.id, at);
    assert.equal(out.status, 'cashed');
    assert.equal(out.payout, payoutAt(1000, multiplierAt(at - t0)));   // exact integer payout, as the game does
    assert.ok(out.multiplier < crash);
    // cashing out again does nothing
    assert.equal(cashOutCrash(db, s.roundId, u.id, at + 99999).status, 'cashed');
  }
  assert.equal(bal(db, u), ledgerSum(db, u));

  // auto cash-out at 1.5x, player disconnects: sweep settles it.
  let got = null;
  for (let i = 0; i < 50 && !got; i++) {
    const s = startCrash(db, u.id, 1000, 1.5);
    const r = L.getRound(db, s.roundId);
    sweepCrash(db, r.created_ms + 10 * 60_000);
    const st = crashStatus(db, s.roundId, u.id);
    if (r.state.crash >= 1.5) { assert.equal(st.status, 'cashed'); assert.equal(st.payout, 1500); got = true; }
    else assert.equal(st.status, 'crashed');
  }
  assert.ok(got);
  assert.equal(L.stats(db, u.id).bets, db.prepare("SELECT COUNT(*) c FROM rounds WHERE status='settled'").get().c);
});

test('mines: placement is provably fair, multipliers, hit, cash-out, resume', () => {
  assert.equal(minesMultiplier(1, 1), Math.floor((25 / 24) * 0.96 * 100) / 100);
  assert.ok(minesMultiplier(24, 1) > 23); // 1 safe tile with 24 mines ~ 24x minus edge
  const db = openDb(); const u = player(db, 'm1');
  const s = startMines(db, u.id, 1000, 5);
  assert.deepEqual(openMines(db, u.id).roundId, s.roundId);
  const r = L.getRound(db, s.roundId);
  const user = db.prepare('SELECT * FROM users WHERE id=?').get(u.id);
  // recompute placement from the seed and the bet's nonce
  assert.deepEqual(placeMines({ ...user, nonce: r.nonce }, 5), r.state.mines);
  const safe = [...Array(25).keys()].filter((t) => !r.state.mines.includes(t));
  const a = revealMine(db, s.roundId, u.id, safe[0]);
  assert.equal(a.safe, true); assert.equal(a.multiplier, minesMultiplier(5, 1));
  const out = cashOutMines(db, s.roundId, u.id);
  assert.equal(out.payout, Math.floor(1000 * minesMultiplier(5, 1)));
  assert.throws(() => revealMine(db, s.roundId, u.id, safe[1]), /over/);

  const s2 = startMines(db, u.id, 1000, 3);
  const r2 = L.getRound(db, s2.roundId);
  const hit = revealMine(db, s2.roundId, u.id, r2.state.mines[0]);
  assert.equal(hit.safe, false); assert.equal(hit.payout, 0); assert.deepEqual(hit.minesAt, r2.state.mines);
  assert.throws(() => cashOutMines(db, s2.roundId, u.id), /over/);
  assert.throws(() => startMines(db, u.id, 1000, 0), /1 to 24/);
  assert.equal(bal(db, u), ledgerSum(db, u));
});

test('jackpot: countdown, weighted winner, house cut, refund when alone, coins conserved', () => {
  const db = openDb(); const a = player(db, 'ja'), b = player(db, 'jb'), c = player(db, 'jc');
  const t = 1_000_000;
  joinJackpot(db, a.id, 3000, t);
  assert.strictEqual(JSON.parse(JSON.stringify(jackpotView(db, t))).last, null); // sent as null, never left out
  assert.equal(jackpotView(db, t).round.endsInMs, null); // waits for a second player
  joinJackpot(db, b.id, 1000, t + 10);
  joinJackpot(db, a.id, 1000, t + 20); // same player adds more
  const v = jackpotView(db, t + 20);
  assert.equal(v.round.pot, 5000); assert.equal(v.round.entries.length, 2);
  assert.equal(v.round.entries[0].chance, 0.8);
  assert.ok(v.round.endsInMs > 0);
  settleJackpot(db, t + 10 + config.jackpot.countdownSec * 1000);
  const last = jackpotView(db).last;
  assert.equal(last.pot, 5000); assert.equal(last.payout, 4800);
  assert.equal(last.winnerStake, last.winner === 'JA' ? 4000 : 1000);
  assert.ok(['JA', 'JB'].includes(last.winner));
  // provably fair: hash(seed) matches, roll recomputes from the revealed seed
  assert.equal(hashSeed(last.seed), last.seedHash);
  assert.equal(roll(last.seed, 'jackpot', last.id), last.roll);
  const total = bal(db, a) + bal(db, b);
  assert.equal(total, 2_000_000 - 5000 + 4800);
  // alone in a round: refunded after the window
  joinJackpot(db, c.id, 2000, t + 100_000);
  settleJackpot(db, t + 100_000 + config.jackpot.refundAfterSec * 1000);
  assert.equal(bal(db, c), 1_000_000);
  for (const u of [a, b, c]) assert.equal(bal(db, u), ledgerSum(db, u));
});

test('a bet that could pay more than the max payout is refused up front, never paid short', () => {
  const db = openDb(); const u = player(db, 'cap');
  const before = bal(db, u);
  assert.throws(() => L.placeBet(db, u.id, 'x', 100, Object.assign(() => ({ payout: 10 ** 12, result: 'big' }), { maxMultiplier: 10 ** 10 })), /most a single bet can win/);
  assert.equal(bal(db, u), before);
  // a game paying more than it declared is a bug: refused, nothing moves
  assert.throws(() => L.placeBet(db, u.id, 'x', 100, Object.assign(() => ({ payout: 300, result: 'x' }), { maxMultiplier: 2 })), /above its declared maximum/);
  assert.equal(bal(db, u), before);
});
