import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import * as TB from '../src/games/table.js';

const PRICE = 10_000n * 10n ** 8n;
function player(db, name) {
  const u = L.getOrCreateUser(db, 'uuid-' + name, name);
  L.attest(db, u.id, config.termsVersion);
  L.creditDeposit(db, u.id, 'dep-' + name, 10n ** 18n, PRICE);
  return u;
}
const bal = (db, u) => db.prepare('SELECT balance FROM users WHERE id = ?').get(u.id).balance;

test('horse odds: 5 lanes, chances sum to 1, every race returns 96% to a full field', () => {
  for (const id of [1, 2, 3, 77, 1000]) {
    const o = TB.horseOdds(id);
    assert.equal(o.length, 5);
    assert.ok(Math.abs(o.reduce((a, h) => a + h.chance, 0) - 1) < 1e-9);
    for (const h of o) assert.ok(h.chance * h.multiplier <= 0.96 + 1e-9 && h.chance * h.multiplier > 0.955);
  }
  assert.notDeepEqual(TB.horseOdds(1).map((h) => h.chance), TB.horseOdds(2).map((h) => h.chance));   // favourite moves between races
});

test('a race: bets while betting, winner fixed when betting closes, paid at the finish, books balance', () => {
  const db = openDb();
  const a = player(db, 'A'), b = player(db, 'B');
  const t0 = Date.now();
  TB.betTableHorses(db, a.id, 'track1', 0, 1000, t0);
  TB.betTableHorses(db, b.id, 'track1', 3, 2000, t0 + 1000);
  assert.throws(() => TB.betTableHorses(db, a.id, 'track1', 5, 100, t0), /pick a horse/);
  let v = TB.tableView(db, 'track1', 'horses', a.id, t0 + 2000);
  assert.equal(v.round.status, 'betting'); assert.equal(v.round.horses.length, 5); assert.equal(v.round.order, undefined);
  const start = t0 + config.tables.horsesBetSec * 1000;
  TB.settleTables(db, start + 10);
  v = TB.tableView(db, 'track1', 'horses', a.id, start + 500);
  assert.equal(v.round.status, 'running');
  assert.equal(new Set(v.round.order).size, 5);
  assert.throws(() => TB.betTableHorses(db, a.id, 'track1', 1, 100, start + 600), /running/);
  const winner = v.round.order[0], odds = v.round.horses;
  const before = [bal(db, a), bal(db, b)];
  TB.settleTables(db, start + config.tables.horsesRaceSec * 1000 + 10);
  const last = TB.tableView(db, 'track1', 'horses', a.id, start + config.tables.horsesRaceSec * 1000 + 20).last;
  assert.ok(last && last.result.startsWith(String(winner)));
  assert.equal(bal(db, a) - before[0], winner === 0 ? Math.floor(1000 * Math.round(odds[0].multiplier * 100) / 100) : 0);
  assert.equal(bal(db, b) - before[1], winner === 3 ? Math.floor(2000 * Math.round(odds[3].multiplier * 100) / 100) : 0);
  for (const u of [a, b]) assert.equal(db.prepare('SELECT SUM(amount) s FROM ledger WHERE user_id = ?').get(u.id).s, bal(db, u));
});

test('winners follow the odds over many races', () => {
  const db = openDb();
  const a = player(db, 'Sim');
  const wins = [0, 0, 0, 0, 0], expected = [0, 0, 0, 0, 0];
  let t = Date.now();
  for (let i = 0; i < 1500; i++) {
    const nextOdds = TB.tableView(db, 'sim', 'horses', a.id, t).next.horses;
    const r = TB.betTableHorses(db, a.id, 'sim', 0, 10, t);
    const odds = r.round.horses;
    assert.deepEqual(odds, nextOdds);                  // the odds shown before betting are the race's odds
    odds.forEach((h, lane) => { expected[lane] += h.chance; });
    t += config.tables.horsesBetSec * 1000 + 5; TB.settleTables(db, t);
    const run = TB.tableView(db, 'sim', 'horses', a.id, t + 1).round;
    wins[run.order[0]]++;
    t += config.tables.horsesRaceSec * 1000 + 5; TB.settleTables(db, t);
  }
  for (let i = 0; i < 5; i++) assert.ok(Math.abs(wins[i] - expected[i]) < 80, `lane ${i} won ${wins[i]}, expected ${expected[i].toFixed(0)}`);
});
