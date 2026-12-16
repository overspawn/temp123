import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import { dice, diceMultiplier, limbo, limboPoint, slots, SYMBOLS, WEIGHTS, slotsMultiplier } from '../src/games/instant.js';
import { settleRace, raceView, weekStart, setReferrer, claimReferral, referralView, rainDrop } from '../src/social.js';
import { grantPromo } from '../src/promo.js';

const PRICE = 10_000n * 10n ** 8n;
function player(db, name, units = 10_000_000) {
  const u = L.getOrCreateUser(db, 'uuid-' + name, name);
  L.attest(db, u.id, config.termsVersion);
  if (units) L.creditDeposit(db, u.id, 'dep-' + name, BigInt(units) * 10n ** 12n, PRICE);
  return u;
}
const get = (db, u) => db.prepare('SELECT * FROM users WHERE id = ?').get(u.id);
const fixed = (payout) => Object.assign(() => ({ payout, result: 'fixed' }), { maxMultiplier: 5 });   // test stand-in: pays up to 5x

test('slots return just under 96% (exact, over every reel combination)', () => {
  const T = WEIGHTS.reduce((a, b) => a + b, 0);
  let rtp = 0, hit = 0;
  for (let a = 0; a < 6; a++) for (let b = 0; b < 6; b++) for (let c = 0; c < 6; c++) {
    const p = WEIGHTS[a] * WEIGHTS[b] * WEIGHTS[c] / T ** 3;
    const m = slotsMultiplier([SYMBOLS[a], SYMBOLS[b], SYMBOLS[c]]);
    rtp += p * m; if (m > 0) hit += p;
  }
  assert.ok(rtp <= 0.96 && rtp > 0.95, 'slots rtp ' + rtp);
  assert.ok(hit > 0.3, 'hit rate ' + hit);
});

test('dice and limbo: fair multipliers carry the 4% edge, and simulated play returns about 96%', () => {
  assert.equal(diceMultiplier(50, 'under'), 1.92);
  assert.equal(diceMultiplier(90, 'over'), 9.6);
  for (let x = 0; x < 1; x += 0.01) assert.ok(limboPoint(x) >= 1);
  // P(point >= t) = 0.96 / t
  let n = 0; const N = 200_000;
  for (let i = 0; i < N; i++) if (limboPoint(i / N) >= 2) n++;
  assert.ok(Math.abs(n / N - 0.48) < 0.005, 'limbo P(>=2x) ' + n / N);
  const db = openDb();
  const u = player(db, 'Sim', 100_000_000);
  let staked = 0, paid = 0;
  for (let i = 0; i < 4000; i++) {
    const r = L.placeBet(db, u.id, 'dice', 1000, dice(25, i % 2 ? 'under' : 'over', 1000)); staked += 1000; paid += r.payout;
    const s = L.placeBet(db, u.id, 'limbo', 1000, limbo(2, 1000)); staked += 1000; paid += s.payout;
    const t = L.placeBet(db, u.id, 'slots', 1000, slots(1000)); staked += 1000; paid += t.payout;
  }
  assert.ok(paid / staked > 0.85 && paid / staked < 1.07, 'rtp ' + paid / staked);
  assert.throws(() => dice(1, 'under', 100), /target/);
  assert.throws(() => dice(50, 'sideways', 100), /under or over/);
  assert.throws(() => limbo(1, 100), /target/);
  assert.doesNotThrow(() => dice(12.34, 'under', 100));
  assert.doesNotThrow(() => limbo(2.07, 100));
});

test('weekly race: paid wagering only, 0.5% pool, real coins tip-locked, paid once', () => {
  const db = openDb();
  const now = Date.now();
  const a = player(db, 'Ace'), b = player(db, 'Bob'), c = player(db, 'Cyd', 0);
  grantPromo(db, config, c.mc_uuid, 'Cyd', 1_000_000, 'test');
  for (let i = 0; i < 10; i++) { L.placeBet(db, a.id, 'dice', 50_000, fixed(0)); L.placeBet(db, b.id, 'dice', 20_000, fixed(0)); L.placeBet(db, c.id, 'dice', 90_000, fixed(0)); }
  const v = raceView(db, a.id, now);
  assert.equal(v.pool, Math.floor(700_000 * 0.005));        // Cyd's promo wagering doesn't count
  assert.deepEqual(v.top.map((r) => r.name), ['Ace', 'Bob']);
  assert.equal(v.me.rank, 1);
  // pretend the week is over: settle as of next Monday
  const next = weekStart(now) + 7 * 86_400_000 + 1000;
  const before = get(db, a).balance;
  const r = settleRace(db, next);
  assert.equal(r.pool, 3500);
  assert.equal(get(db, a).balance - before, Math.floor(3500 * 0.40));
  assert.equal(get(db, a).tip_lock, Math.floor(3500 * 0.40));
  assert.equal(get(db, a).promo_balance, 0);                    // real coins
  assert.equal(settleRace(db, next + 5000), null);                // only once
  assert.equal(raceView(db, b.id, next).lastWeek.length, 2);
});

test('referrals: 10% of the house edge on paid wagers, set before the first deposit, claimable and tip-locked', () => {
  const db = openDb();
  const ref = player(db, 'Streamer');
  const kid = player(db, 'Viewer', 0);
  assert.throws(() => setReferrer(db, kid.id, 'Viewer'), /yourself/);
  assert.throws(() => setReferrer(db, kid.id, 'Nobody'), /no player/);
  setReferrer(db, kid.id, 'streamer');
  assert.throws(() => setReferrer(db, kid.id, 'Streamer'), /already/);
  L.creditDeposit(db, kid.id, 'dep-kid', 10n ** 18n, PRICE);
  grantPromo(db, config, kid.mc_uuid, 'Viewer', 100_000, 'test');
  L.placeBet(db, kid.id, 'dice', 100_000, fixed(0));               // all promo: earns nothing
  assert.equal(referralView(db, get(db, ref)).pending, 0);
  L.placeBet(db, kid.id, 'dice', 100_000, fixed(0));               // paid: 100000 * 4% * 10% = 400
  assert.equal(referralView(db, get(db, ref)).pending, 400);
  assert.equal(referralView(db, get(db, ref)).referred, 1);
  const late = player(db, 'Late');
  assert.throws(() => setReferrer(db, late.id, 'Streamer'), /before your first deposit/);
  const c = claimReferral(db, ref.id);
  assert.equal(c.amount, 400);
  assert.equal(get(db, ref).tip_lock, 400);
  assert.throws(() => claimReferral(db, ref.id), /nothing|no referral/);
});

test('rain: promo coins split between depositors who chatted, at most once per interval', () => {
  const db = openDb();
  const now = Date.now();
  const a = player(db, 'Rin'), b = player(db, 'Ron'), alt = player(db, 'Alt', 0);
  const r = rainDrop(db, [a.mc_uuid, b.mc_uuid, alt.mc_uuid, a.mc_uuid, 'nobody'], now);
  assert.equal(r.players.length, 2);                                // the alt never deposited
  assert.equal(r.each, Math.floor(config.rain.amount / 2));
  assert.equal(get(db, a).promo_balance, r.each);
  assert.throws(() => rainDrop(db, [a.mc_uuid], now + 60_000), /recently/);
  assert.equal(rainDrop(db, [a.mc_uuid], now + config.rain.everyMs).each, config.rain.amount);
});
