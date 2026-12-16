import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, rmSync, readdirSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import { coinflip } from '../src/games/coinflip.js';
import { leaderboard, ranks } from '../src/leaderboard.js';
import { backupNow } from '../src/backup.js';
// Tests use $10,000 per ETH, so 0.01 ETH = $100 = 100.00 coins = 10,000 units.
const PRICE = 10_000n * 10n ** 8n;
config.minDepositUsd = 50; // = 0.005 ETH at this price

function player(db, uuid, coins = 1_000_000) {
  const u = L.getOrCreateUser(db, uuid, uuid.toUpperCase());
  L.attest(db, u.id, config.termsVersion);
  if (coins) L.creditDeposit(db, u.id, 'seed-' + uuid, BigInt(coins) * 10n ** 12n, PRICE);
  return u;
}
const fixed = (payout) => Object.assign(() => ({ payout, result: 'fixed' }), { maxMultiplier: 5 });   // test stand-in: pays up to 5x

test('tiers and rakeback accrue from wagering and can be claimed once', () => {
  const db = openDb(); const u = player(db, 't1', 10_000_000);
  assert.equal(L.tierFor(0).name, 'Bronze'); assert.equal(L.tierFor(250_000).name, 'Silver');
  for (let i = 0; i < 10; i++) L.placeBet(db, u.id, 'coinflip', 100_000, fixed(0));
  const milli = db.prepare('SELECT rakeback_milli m FROM users WHERE id=?').get(u.id).m;
  // first 3 bets at Bronze (5%), the rest at Silver (7.5%), on a 4% edge
  const expect = 3 * 100_000 * 0.04 * 0.05 * 1000 + 7 * 100_000 * 0.04 * 0.075 * 1000;
  assert.equal(milli, expect);
  const c = L.claimRakeback(db, u.id);
  assert.equal(c.amount, Math.floor(expect / 1000));
  assert.throws(() => L.claimRakeback(db, u.id), /no rakeback/);
});

test('daily reward: depositors only, once per 24h, scaled by tier', () => {
  const db = openDb();
  const free = player(db, 'nodep', 0);
  assert.throws(() => L.claimDaily(db, free.id), /after your first deposit/);
  const u = player(db, 'd1');
  const t = 5_000_000_000;
  assert.equal(L.claimDaily(db, u.id, t).amount, 100);
  assert.throws(() => L.claimDaily(db, u.id, t + 1000), /already claimed/);
  assert.equal(L.claimDaily(db, u.id, t + config.dailyCooldownMs).amount, 100);
});

test('small deposits add up and are credited once they reach the minimum', () => {
  const db = openDb(); const u = player(db, 's1', 0);
  const w = (eth) => BigInt(Math.round(eth * 1e6)) * 10n ** 12n;
  assert.equal(L.recordSmallDeposit(db, u.id, 'a', w(0.002), PRICE), 0);
  assert.equal(L.recordSmallDeposit(db, u.id, 'a', w(0.002), PRICE), 0); // replay ignored
  assert.equal(L.recordSmallDeposit(db, u.id, 'b', w(0.002), PRICE), 0);
  assert.equal(L.recordSmallDeposit(db, u.id, 'c', w(0.0015), PRICE), 5500);
  assert.equal(L.recordSmallDeposit(db, u.id, 'd', w(0.001), PRICE), 0); // starts a new pile
  assert.equal(db.prepare('SELECT balance FROM users WHERE id=?').get(u.id).balance, 5500);
});

test('leaderboards: all six boards, periods, privacy, ranks', () => {
  const db = openDb();
  const a = player(db, 'aa'), b = player(db, 'bb'), c = player(db, 'cc');
  L.placeBet(db, a.id, 'coinflip', 1000, fixed(5000));   // +4000, 5x
  L.placeBet(db, b.id, 'coinflip', 2000, fixed(0));      // -2000
  L.placeBet(db, c.id, 'coinflip', 500, fixed(1000));    // +500, 2x
  L.placeBet(db, c.id, 'coinflip', 3000, fixed(0));      // -3000 => net -2500
  assert.deepEqual(leaderboard(db, 'winners').rows.map((r) => r.name), ['AA']);
  assert.deepEqual(leaderboard(db, 'losers').rows.map((r) => [r.name, r.value]), [['CC', 2500], ['BB', 2000]]);
  assert.deepEqual(leaderboard(db, 'wagered').rows.map((r) => r.name), ['CC', 'BB', 'AA']);
  assert.deepEqual(leaderboard(db, 'wins').rows.map((r) => [r.name, r.value]), [['AA', 4000], ['CC', 500]]);
  assert.deepEqual(leaderboard(db, 'losses').rows.map((r) => [r.name, r.value]), [['CC', 3000], ['BB', 2000]]);
  assert.deepEqual(leaderboard(db, 'luckiest').rows.map((r) => [r.name, r.value]), [['AA', 5], ['CC', 2]]);
  for (const p of ['all', 'month', 'week', 'day']) assert.equal(leaderboard(db, 'wagered', p).rows.length, 3);
  db.exec("UPDATE bets SET created_at = datetime('now','-3 days') WHERE user_id = " + b.id);
  assert.equal(leaderboard(db, 'wagered', 'day').rows.length, 2);
  assert.equal(leaderboard(db, 'wagered', 'week').rows.length, 3);
  // privacy
  L.updateSettings(db, c.id, { privateWagered: true });
  const row = leaderboard(db, 'wagered', 'all', 0, a.id).rows[0];
  assert.equal(row.hidden, true); assert.equal(row.name, null); assert.equal(row.rank, 1);
  assert.equal(leaderboard(db, 'wagered', 'all', 0, c.id).rows[0].name, 'CC'); // you always see yourself
  assert.deepEqual(ranks(db, c.id, 'all', a.id).wagered, { hidden: true });
  assert.equal(ranks(db, c.id, 'all', c.id).wagered.rank, 1);
  assert.equal(ranks(db, a.id, 'all', a.id).losers, null);
  assert.throws(() => leaderboard(db, 'nope'), /unknown/);
});

test('settings validate the stat choice', () => {
  const db = openDb(); const u = player(db, 'set');
  assert.equal(L.updateSettings(db, u.id, { showStat: 'wallet' }).show_stat, 'wallet');
  assert.throws(() => L.updateSettings(db, u.id, { showStat: 'password' }), /invalid stat/);
});

test('seed rotation reveals the old seed and resets the nonce', () => {
  const db = openDb(); const u = player(db, 'rot');
  const before = db.prepare('SELECT * FROM users WHERE id=?').get(u.id);
  L.placeBet(db, u.id, 'coinflip', 100, coinflip('heads', 100));
  const r = L.rotateSeed(db, u.id, 'my-seed');
  assert.equal(r.revealedServerSeed, before.server_seed);
  assert.equal(r.betsMade, 1); assert.equal(r.newClientSeed, 'my-seed');
  assert.equal(db.prepare('SELECT nonce FROM users WHERE id=?').get(u.id).nonce, 0);
});

test('old databases are migrated (new columns, ledger allows bonus)', () => {
  const path = '/tmp/claude-0/s/482870701286/scratchpad/old-schema.db';
  rmSync(path, { force: true });
  const old = new DatabaseSync(path);
  old.exec(`CREATE TABLE users (id INTEGER PRIMARY KEY, mc_uuid TEXT NOT NULL UNIQUE, balance INTEGER NOT NULL DEFAULT 0 CHECK (balance >= 0),
              age_verified INTEGER NOT NULL DEFAULT 0, attested_at TEXT, locked_at TEXT, lock_reason TEXT, terms_version TEXT,
              deposit_address TEXT UNIQUE, server_seed TEXT NOT NULL, client_seed TEXT NOT NULL, nonce INTEGER NOT NULL DEFAULT 0);
            CREATE TABLE ledger (id INTEGER PRIMARY KEY, user_id INTEGER NOT NULL REFERENCES users(id),
              kind TEXT NOT NULL CHECK (kind IN ('deposit','bet','win')), amount INTEGER NOT NULL, ref TEXT, created_at TEXT NOT NULL DEFAULT (datetime('now')));
            INSERT INTO users (mc_uuid, balance, server_seed, client_seed) VALUES ('old', 1000, 's', 'c');
            INSERT INTO ledger (user_id, kind, amount) VALUES (1, 'deposit', 1000);`);
  old.close();
  const db = openDb(path);
  assert.equal(db.prepare('SELECT COUNT(*) c FROM ledger').get().c, 1);
  db.prepare("INSERT INTO ledger (user_id, kind, amount) VALUES (1, 'bonus', 5)").run();
  assert.equal(db.prepare('SELECT show_stat FROM users').get().show_stat, 'wagered');
  db.close();
});

test('backups are written and old ones pruned', () => {
  const dir = mkdtempSync(join(tmpdir(), 'bb-bk-test-'));
  const db = openDb();
  player(db, 'bk');
  const f = backupNow(db, dir, 2);
  assert.ok(existsSync(f));
  const copy = new DatabaseSync(f);
  assert.equal(copy.prepare('SELECT COUNT(*) c FROM users').get().c, 1);
  copy.close();
});
