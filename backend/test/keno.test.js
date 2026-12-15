import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import { keno, kenoDraw, TABLES } from '../src/games/keno.js';

const C = (n, k) => { if (k < 0 || k > n) return 0; let r = 1; for (let i = 0; i < k; i++) r = r * (n - i) / (i + 1); return r; };

test('keno: every risk and pick count returns 95.5-96% (exact, hypergeometric)', () => {
  for (const [risk, rows] of Object.entries(TABLES)) {
    assert.equal(rows.length, 10);
    rows.forEach((t, i) => {
      const n = i + 1;
      assert.equal(t.length, n + 1);
      const rtp = t.reduce((a, m, k) => a + m * C(n, k) * C(40 - n, 10 - k) / C(40, 10), 0);
      assert.ok(rtp <= 0.96 && rtp > 0.955, `${risk} ${n} picks rtp ${rtp}`);
      assert.ok(Math.max(...t) <= 1000);
    });
  }
});

test('keno: the draw is 10 distinct numbers from the seeds; picks are checked; coins add up', () => {
  const u = { server_seed: 'b'.repeat(64), client_seed: 'c', nonce: 3 };
  const d = kenoDraw(u);
  assert.equal(new Set(d).size, 10); assert.ok(d.every((x) => x >= 1 && x <= 40));
  assert.deepEqual(kenoDraw({ ...u }), d);
  assert.throws(() => keno([], 'low', 100), /1 to 10/);
  assert.throws(() => keno([1, 1], 'low', 100), /each once/);
  assert.throws(() => keno([41], 'low', 100), /1 to 40/);
  assert.throws(() => keno([1], 'extreme', 100), /risk/);
  const db = openDb();
  const p = L.getOrCreateUser(db, 'k1', 'K1');
  L.attest(db, p.id, config.termsVersion);
  L.creditDeposit(db, p.id, 'dep', 10n ** 18n, 10_000n * 10n ** 8n);
  let staked = 0, paid = 0;
  for (let i = 0; i < 3000; i++) {
    const r = L.placeBet(db, p.id, 'keno', 1000, keno([3, 7, 11, 19, 25], ['low', 'medium', 'high'][i % 3], 1000));
    staked += 1000; paid += r.payout;
    assert.equal(r.hits, r.drawn.filter((x) => [3, 7, 11, 19, 25].includes(x)).length);
  }
  // (the exact 96% return is checked above; a short simulation of 1000x prizes is too noisy to bound)
  const bal = db.prepare('SELECT balance FROM users WHERE id = ?').get(p.id).balance;
  assert.equal(db.prepare('SELECT SUM(amount) s FROM ledger WHERE user_id = ?').get(p.id).s, bal);
});
