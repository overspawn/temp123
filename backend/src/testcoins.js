// Free coins for a TEST server. Not reachable from the API, the plugin or any command in game:
// only scripts/testcoins.js calls grantTestCoins, run by hand on the server with TEST_SERVER=1.
import { getOrCreateUser } from './ledger.js';

export function grantTestCoins(db, cfg, mcUuid, name, units) {
  if (!cfg.testServer) throw new Error('not a test server: set TEST_SERVER=1 (never on the live server)');
  if (!Number.isInteger(units) || units <= 0) throw new Error('amount must be a positive whole number of units');
  db.exec('BEGIN IMMEDIATE');
  try {
    const u = getOrCreateUser(db, mcUuid, name);
    db.prepare('UPDATE users SET balance = balance + ? WHERE id = ?').run(units, u.id);
    db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'bonus', ?, 'TEST-GRANT')").run(u.id, units);
    db.prepare('INSERT INTO test_grants (user_id, amount) VALUES (?, ?)').run(u.id, units);
    db.exec('COMMIT');
    return db.prepare('SELECT balance FROM users WHERE id = ?').get(u.id).balance;
  } catch (e) { db.exec('ROLLBACK'); throw e; }
}

// Called at startup: a database holding test coins only runs on a server marked TEST_SERVER=1.
export function checkTestCoins(db, testServer) {
  const n = db.prepare('SELECT COUNT(*) c FROM test_grants').get().c;
  if (n && !testServer)
    throw new Error(`this database has ${n} test coin grant(s) but TEST_SERVER is not 1. ` +
      'Start the live server with a fresh database (see docs/TESTING.md), or set TEST_SERVER=1 if this really is the test server.');
}
