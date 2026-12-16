import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import { plinko, plinkoPath, TABLES } from '../src/games/plinko.js';
// Tests use $10,000 per ETH, so 0.01 ETH = $100 = 100.00 coins = 10,000 units.
const PRICE = 10_000n * 10n ** 8n;
config.minDepositUsd = 50; // = 0.005 ETH at this price

function player(db, uuid, coins = 10_000_000) {
  const u = L.getOrCreateUser(db, uuid, uuid.toUpperCase());
  L.attest(db, u.id, config.termsVersion);
  L.creditDeposit(db, u.id, 'seed-' + uuid, BigInt(coins) * 10n ** 12n, PRICE);
  return u;
}
const C = (n, k) => { let r = 1; for (let i = 0; i < k; i++) r = r * (n - i) / (i + 1); return r; };

test('plinko: every risk table returns just under 96%, symmetric, 17 bins (16 rows)', () => {
  for (const [risk, t] of Object.entries(TABLES)) {
    assert.equal(t.length, 17);
    assert.deepEqual(t, [...t].reverse(), risk + ' symmetric');
    const rtp = t.reduce((a, m, k) => a + m * C(16, k) / 65536, 0);
    assert.ok(rtp <= 0.96 && rtp > 0.955, `${risk} RTP ${rtp}`);
  }
});

test('plinko: path is verifiable from the seeds, payout = floor(wager x bin multiplier), coins conserved', () => {
  const db = openDb(':memory:');
  const u = player(db, 'p1');
  const seed = db.prepare('SELECT server_seed, client_seed FROM users WHERE id=?').get(u.id);
  const nonce = db.prepare('SELECT nonce FROM users WHERE id=?').get(u.id).nonce;
  const r = L.placeBet(db, u.id, 'plinko', 1000, plinko('high', 1000));
  assert.deepEqual(r.path, plinkoPath(seed.server_seed, seed.client_seed, nonce));
  assert.equal(r.bin, r.path.reduce((a, b) => a + b, 0));
  assert.equal(r.payout, Math.floor(1000 * TABLES.high[r.bin]));
  const bal = db.prepare('SELECT balance FROM users WHERE id=?').get(u.id).balance;
  const sum = db.prepare('SELECT SUM(amount) s FROM ledger WHERE user_id=?').get(u.id).s;
  assert.equal(bal, sum);
  assert.throws(() => L.placeBet(db, u.id, 'plinko', 100, plinko('insane', 100)), /low, medium or high/);
});

test('plinko: simulated RTP over many drops lands near 96%', () => {
  const db = openDb(':memory:');
  const u = player(db, 'p2', 100_000_000);
  let wag = 0, paid = 0;
  const bins = Array(17).fill(0);
  for (let i = 0; i < 6000; i++) { const r = L.placeBet(db, u.id, 'plinko', 1000, plinko('medium', 1000)); wag += 1000; paid += r.payout; bins[r.bin]++; }
  const rtp = paid / wag;
  assert.ok(rtp > 0.9 && rtp < 1.02, 'rtp ' + rtp);
  assert.ok(bins[8] > 600 && bins[0] + bins[16] < 10, 'center bins far more common than edges');
});

test('payouts use exact integer math (0.29x of 100 is 29, not 28)', async () => {
  const { payoutAt } = await import('../src/fair.js');
  assert.equal(payoutAt(100, 0.29), 29);
  assert.equal(payoutAt(100, 1.15), 115);
  assert.equal(payoutAt(200, 1.15), 230);
  assert.equal(payoutAt(7, 1.5), 10);
  for (let w = 10; w <= 5000; w += 7) for (const m of [0.19, 0.29, 0.48, 1.07, 1.15, 1.36, 2.91, 8.73, 39.8, 970])
    assert.equal(payoutAt(w, m), Math.floor((w * Math.round(m * 100)) / 100));
});

test('multi-ball plinko: each ball is its own bet, stops cleanly when the balance runs out', async () => {
  const { HANDLERS } = await import('../src/server.js');
  const { openDb } = await import('../src/db.js');
  const L = await import('../src/ledger.js');
  const { config } = await import('../src/config.js');
  const db = openDb();
  const u = L.getOrCreateUser(db, 'multi-1', 'Multi');
  L.attest(db, u.id, config.termsVersion);
  L.tx(db, () => L.credit(db, u.id, 350, 350, 'bonus', 'promo'));
  const r = HANDLERS['POST /bet/plinko/multi'](db, L.userById ? L.userById(db, u.id) : db.prepare('SELECT * FROM users WHERE id = ?').get(u.id), { risk: 'low', wager: 100, count: 10 });
  assert.ok(r.balls.length >= 3);
  const nonces = r.balls.map((b) => b.nonce);
  assert.equal(new Set(nonces).size, nonces.length);
  assert.equal(db.prepare("SELECT COUNT(*) n FROM bets WHERE user_id = ? AND game = 'plinko'").get(u.id).n, r.balls.length);
  if (r.balls.length < 10) assert.match(r.error, /insufficient/);
  assert.throws(() => HANDLERS['POST /bet/plinko/multi'](db, db.prepare('SELECT * FROM users WHERE id = ?').get(u.id), { risk: 'low', wager: 100, count: 11 }), /1 to 10/);
});
