import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openDb } from '../src/db.js';
import { getOrCreateUser, creditDeposit, placeBet } from '../src/ledger.js';
import { coinflip } from '../src/games/coinflip.js';
import { hashSeed, roll } from '../src/fair.js';

const ONE_ETH = 10n ** 18n;

test('deposit credits coins once, replays are ignored', () => {
  const db = openDb();
  const u = getOrCreateUser(db, 'uuid-1');
  assert.equal(creditDeposit(db, u.id, '0xabc', ONE_ETH / 100n), 10_000);
  assert.equal(creditDeposit(db, u.id, '0xabc', ONE_ETH / 100n), 0);
  assert.equal(db.prepare('SELECT balance FROM users WHERE id=?').get(u.id).balance, 10_000);
});

test('bets require age verification and sufficient balance', () => {
  const db = openDb();
  const u = getOrCreateUser(db, 'uuid-2');
  creditDeposit(db, u.id, '0x1', ONE_ETH / 100n);
  assert.throws(() => placeBet(db, u.id, 'coinflip', 100, coinflip('heads', 100), hashSeed), /age/);
  db.prepare('UPDATE users SET age_verified=1 WHERE id=?').run(u.id);
  assert.throws(() => placeBet(db, u.id, 'coinflip', 100_000, coinflip('heads', 100_000), hashSeed), /insufficient/);
});

test('balance equals the sum of the ledger and results are verifiable', () => {
  const db = openDb();
  const u = getOrCreateUser(db, 'uuid-3');
  db.prepare('UPDATE users SET age_verified=1 WHERE id=?').run(u.id);
  creditDeposit(db, u.id, '0x2', ONE_ETH / 10n); // 100k coins
  for (let i = 0; i < 50; i++) placeBet(db, u.id, 'coinflip', 100, coinflip('heads', 100), hashSeed);
  const bal = db.prepare('SELECT balance FROM users WHERE id=?').get(u.id).balance;
  const sum = db.prepare('SELECT SUM(amount) s FROM ledger WHERE user_id=?').get(u.id).s;
  assert.equal(bal, sum);
  const fresh = db.prepare('SELECT * FROM users WHERE id=?').get(u.id);
  const last = db.prepare('SELECT * FROM bets ORDER BY id DESC LIMIT 1').get();
  assert.equal(last.server_seed_hash, hashSeed(fresh.server_seed));
  const again = roll(fresh.server_seed, last.client_seed, last.nonce) < 0.5 ? 'heads' : 'tails';
  assert.equal(again, last.result);
});

test('house edge is roughly 4% over many flips', () => {
  const db = openDb();
  const u = getOrCreateUser(db, 'uuid-4');
  db.prepare('UPDATE users SET age_verified=1, balance=100000000 WHERE id=?').run(u.id);
  let wagered = 0, paid = 0;
  for (let i = 0; i < 5000; i++) {
    const r = placeBet(db, u.id, 'coinflip', 1000, coinflip('heads', 1000), hashSeed);
    wagered += 1000; paid += r.payout;
  }
  const rtp = paid / wagered;
  assert.ok(rtp > 0.92 && rtp < 1.0, `rtp ${rtp}`);
});
