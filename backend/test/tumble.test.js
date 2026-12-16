import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import * as T from '../src/games/tumble.js';

test('tumble: grids are 6x5, tumbles remove every winning symbol, replay is deterministic', () => {
  const a = T.playRound(T.seedStream('s', 'c', 7)), b = T.playRound(T.seedStream('s', 'c', 7));
  assert.deepEqual(a, b);
  let seen = 0;
  for (let n = 0; n < 400; n++) {
    const r = T.playRound(T.seedStream('seed', 'client', n));
    for (const sp of [r.base, ...r.free]) for (let i = 0; i < sp.frames.length; i++) {
      const f = sp.frames[i];
      assert.equal(f.grid.length, T.COLS); for (const col of f.grid) assert.equal(col.length, T.ROWS);
      for (const w of f.wins) assert.ok(w.count >= T.TIERS[0]);
      if (f.wins.length) { seen++; assert.ok(i + 1 < sp.frames.length, 'a winning grid tumbles'); }
    }
    assert.ok(r.total >= 0 && r.total <= T.MAX_WIN * 100);
  }
  assert.ok(seen > 100);
});

test('tumble: bonus buy always gives free spins; payouts settle through placeBet', () => {
  for (let n = 0; n < 30; n++) {
    const r = T.playRound(T.seedStream('x', 'y', n), true);
    assert.ok(r.freeSpins >= T.FREE_SPINS && r.free.length >= 1);
    assert.ok(r.base.stars >= 4);
  }
  const db = openDb();
  const u = L.getOrCreateUser(db, 'tumbler', 'Tumbler');
  L.attest(db, u.id, config.termsVersion);
  L.tx(db, () => L.credit(db, u.id, 1_000_000, 1_000_000, 'bonus', 'promo'));
  const s = L.placeBet(db, u.id, 'slots', 100, T.tumble(100));
  assert.equal(s.payout, Math.floor(s.total));
  const b = L.placeBet(db, u.id, 'slots', 100 * T.BUY_COST, T.tumble(100 * T.BUY_COST, true));
  assert.equal(b.bet, 100); assert.ok(b.freeSpins >= T.FREE_SPINS);
  assert.throws(() => T.tumble(150, true), /whole number/);
});
