import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { openDb } from '../src/db.js';
import { grantTestCoins, checkTestCoins } from '../src/testcoins.js';

const U = '0531dfb9-be11-4a1f-9b7d-d42f2639332e';

test('test coins are refused unless the server is marked TEST_SERVER=1', () => {
  const db = openDb();
  assert.throws(() => grantTestCoins(db, { testServer: false }, U, 'Skilled', 1_000_000), /not a test server/);
  assert.equal(db.prepare('SELECT COUNT(*) c FROM users').get().c, 0);
});

test('a grant adds to the balance, is in the ledger as TEST-GRANT, and the ledger still adds up', () => {
  const db = openDb();
  assert.equal(grantTestCoins(db, { testServer: true }, U, 'Skilled', 1_000_000), 1_000_000);
  assert.equal(grantTestCoins(db, { testServer: true }, U, 'Skilled', 500), 1_000_500);
  const led = db.prepare("SELECT SUM(amount) s FROM ledger WHERE ref = 'TEST-GRANT'").get().s;
  const bal = db.prepare('SELECT balance FROM users WHERE mc_uuid = ?').get(U).balance;
  assert.equal(led, bal);
  assert.equal(db.prepare('SELECT COUNT(*) c FROM test_grants').get().c, 2);
  assert.equal(db.prepare('SELECT COUNT(*) c FROM deposits').get().c, 0);   // never counted as a deposit
  assert.throws(() => grantTestCoins(db, { testServer: true }, U, 'Skilled', 0));
});

test('the backend refuses a database with test coins unless TEST_SERVER=1', () => {
  const db = openDb();
  checkTestCoins(db, false);                                   // fresh database: fine either way
  grantTestCoins(db, { testServer: true }, U, 'Skilled', 100);
  assert.throws(() => checkTestCoins(db, false), /test coin grant/);
  checkTestCoins(db, true);
});

test('nothing in the API can reach the test-coin grant', () => {
  const server = readFileSync(new URL('../src/server.js', import.meta.url), 'utf8');
  assert.doesNotMatch(server, /grantTestCoins/);
  for (const f of ['ledger.js', 'admin.js', 'watcher.js', 'leaderboard.js'])
    assert.doesNotMatch(readFileSync(new URL('../src/' + f, import.meta.url), 'utf8'), /testcoins|grantTestCoins/);
});
