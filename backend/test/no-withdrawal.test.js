import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { ROUTES } from '../src/server.js';
import { openDb } from '../src/db.js';

// Guardrail: coins must never be able to leave the system with value.
const FORBIDDEN = /withdraw|cashout|cash_out|payout_address|transfer|gift|trade|sell|redeem|send/i;

test('no withdrawal/transfer-style routes exist', () => {
  for (const r of ROUTES) assert.doesNotMatch(r, FORBIDDEN, r);
});

test('ledger schema only allows deposit, bet and win', () => {
  const db = openDb();
  const u = db.prepare("INSERT INTO users (mc_uuid,server_seed,client_seed) VALUES ('a','s','c')").run();
  for (const kind of ['withdrawal', 'transfer', 'sell'])
    assert.throws(() => db.prepare('INSERT INTO ledger (user_id,kind,amount) VALUES (?,?,1)').run(u.lastInsertRowid, kind));
});

test('server source has no withdraw/transfer handlers', () => {
  const src = readFileSync(new URL('../src/server.js', import.meta.url), 'utf8');
  const handled = [...src.matchAll(/route === '([^']+)'/g)].map((m) => m[1]);
  assert.ok(handled.length > 0);
  for (const r of handled) assert.doesNotMatch(r, FORBIDDEN, r);
  // every handled route must be declared in ROUTES, so the check above covers them all
  for (const r of handled) assert.ok(ROUTES.includes(r), `${r} missing from ROUTES`);
});
