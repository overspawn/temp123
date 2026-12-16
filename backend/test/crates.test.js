import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import * as R from '../src/reserve.js';
import * as CR from '../src/games/crates.js';

const PRICE = 10_000n * 10n ** 8n;
function player(db, name, paid = 0) {
  const u = L.getOrCreateUser(db, 'uuid-' + name, name);
  L.attest(db, u.id, config.termsVersion);
  db.prepare("UPDATE attestations SET created_at = datetime('now', '-48 hours') WHERE user_id = ?").run(u.id);
  if (paid) L.creditDeposit(db, u.id, 'dep-' + name, BigInt(paid) * 10n ** 12n, PRICE);
  return u;
}
const bal = (db, u) => db.prepare('SELECT balance FROM users WHERE id = ?').get(u.id).balance;
const sum = (db) => db.prepare('SELECT SUM(balance) b FROM users').get().b;

test('every crate returns 95.5% to 96% and pays its listed values', () => {
  for (const c of Object.values(CR.CRATES)) {
    const ev = CR.expected(c);
    assert.ok(ev > 0.955 && ev <= 0.9601, `${c.name}: ${ev}`);
  }
  const v = CR.cratesView();
  assert.equal(v.crates.length, 4);
  for (const c of v.crates) assert.ok(Math.abs(c.items.reduce((a, it) => a + it.chance, 0) - 1) < 1e-9);
});

test('solo opens and bot battles settle through placeBet; bot battle returns match solo crates', () => {
  const db = openDb();
  const u = player(db, 'solo', 1_000_000);
  const r = L.placeBet(db, u.id, 'crates', CR.soloWager('wood', 3), CR.openCrates('wood', 3));
  assert.equal(r.items.length, 3);
  assert.equal(r.payout, r.items.reduce((a, it) => a + it.value, 0));
  const b = L.placeBet(db, u.id, 'crates', CR.battleCost('iron', 2), CR.botBattle('iron', 4, 2));
  assert.equal(b.pulls.length, 4); assert.equal(b.pulls[0].length, 2);
  assert.equal(b.payout, b.winners.includes(0) ? b.share : 0);
  assert.throws(() => CR.openCrates('wood', 6), /1 to 5/);
  assert.throws(() => CR.botBattle('wood', 5, 1), /seats/);
  // simulated return of a 3-seat bot battle: the winner-takes-all split keeps the crate's return
  const c = CR.CRATES.wood; let paid = 0, got = 0, seed = 1;
  const rnd = () => { seed = (seed * 16807) % 2147483647; return seed / 2147483647; };
  for (let i = 0; i < 200_000; i++) {
    const tot = [0, 1, 2].map(() => CR.pick(c, rnd())[2]);
    const best = Math.max(...tot), w = tot.filter((t) => t === best).length;
    paid += 1; if (tot[0] === best) got += tot.reduce((a, x) => a + x, 0) / w;
  }
  assert.ok(Math.abs(got / paid - 0.96) < 0.02, String(got / paid));
});

test('player battle: paid coins only, exposure held while open, winner paid, books balance', () => {
  const db = openDb();
  const a = player(db, 'ann', 100_000), b = player(db, 'bob', 100_000), c = player(db, 'cat');
  L.tx(db, () => L.credit(db, c.id, 50_000, 50_000, 'bonus', 'promo'));
  const before = sum(db);
  const v = CR.createBattle(db, a.id, 'wood', 2, 3);
  assert.equal(v.status, 'open'); assert.equal(v.seed, null);
  assert.ok(R.reserveState(db).exposure >= 2 * 300 * 25);
  assert.throws(() => CR.joinBattle(db, c.id, v.id), /paid coins/);
  assert.throws(() => CR.joinBattle(db, a.id, v.id), /already/);
  const done = CR.joinBattle(db, b.id, v.id);
  assert.equal(done.status, 'done'); assert.ok(done.seed);
  assert.equal(R.reserveState(db).exposure, 0);
  const paidOut = done.result.winners.length * done.result.share;
  assert.equal(sum(db), before - 600 + paidOut);
  for (const [i, u] of [a, b].entries()) assert.equal(bal(db, u), 100_000 - 300 + (done.result.winners.includes(i) ? done.result.share : 0));
});

test('player battle: bots fill seats, cancel and timeout refund', () => {
  const db = openDb();
  const a = player(db, 'dan', 100_000), b = player(db, 'eve', 100_000);
  const v = CR.createBattle(db, a.id, 'wood', 3, 1);
  assert.throws(() => CR.fillWithBots(db, b.id, v.id), /only the player/);
  const done = CR.fillWithBots(db, a.id, v.id);
  assert.deepEqual(done.players.map((p) => p.bot), [false, true, true]);
  const w = CR.createBattle(db, a.id, 'wood', 2, 1);
  CR.cancelBattle(db, a.id, w.id);
  const x = CR.createBattle(db, b.id, 'wood', 2, 2, 1000);
  assert.equal(bal(db, b), 100_000 - 200);
  CR.expireBattles(db, 1000 + config.crates.battleTimeoutSec * 1000 + 1);
  assert.equal(bal(db, b), 100_000);
  assert.equal(CR.battleView(db, x.id).status, 'refunded');
  assert.equal(R.reserveState(db).exposure, 0);
});
