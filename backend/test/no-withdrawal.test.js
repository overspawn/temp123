import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { ROUTES, HANDLERS, createApp } from '../src/server.js';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import { adminUser, adminStats, adminLocked } from '../src/admin.js';

// GUARDRAILS. Coins must never leave the system with value, and nobody, including an
// admin whose Minecraft account is hacked, can create or move coins by hand.

const FORBIDDEN = /withdraw|cashout\/eth|payout_address|transfer|gift|trade|sell|redeem|send|set.?balance|adjust|grant|credit|give|mint/i;

test('no withdrawal, transfer or manual-balance routes exist (tips are the one, limited, exception)', () => {
  for (const r of ROUTES) if (r !== 'POST /tip') assert.doesNotMatch(r, FORBIDDEN, r);
  assert.deepEqual(ROUTES.filter((r) => /tip/i.test(r)), ['POST /tip']);
});

test('every admin route is read-only (GET)', () => {
  const admin = ROUTES.filter((r) => r.includes('/admin'));
  assert.ok(admin.length >= 3);
  for (const r of admin) assert.ok(r.startsWith('GET '), `${r} must be GET`);
});

test('admin functions never write to the database', () => {
  const src = readFileSync(new URL('../src/admin.js', import.meta.url), 'utf8');
  assert.doesNotMatch(src, /\b(INSERT|UPDATE|DELETE|REPLACE|DROP|ALTER)\b/i);
  const db = openDb();
  const u = L.getOrCreateUser(db, 'a', 'Alice');
  const before = JSON.stringify(db.prepare('SELECT * FROM users').all());
  adminUser(db, 'Alice'); adminStats(db); adminLocked(db);
  assert.equal(JSON.stringify(db.prepare('SELECT * FROM users').all()), before);
});

test('balances only change through deposits, games and rule-based bonuses', () => {
  // Every place in the code that adds to a balance must be one of the known, rule-based paths.
  const files = ['ledger.js', 'games/crash.js', 'games/mines.js', 'games/jackpot.js', 'games/roulette.js', 'games/coinflip.js', 'games/plinko.js', 'games/table.js', 'server.js', 'watcher.js', 'admin.js', 'leaderboard.js', 'testcoins.js', 'tips.js', 'promo.js', 'staff.js', 'games/crates.js', 'games/livebj.js', 'donate.js', 'donatebot.js'];
  // Table games: settleTableBet pays a finished bet by the game's rules; refundTableBet returns an unanswered coinflip challenge.
  const allowed = ['creditDeposit', 'placeBet', 'settleRound', 'claimDaily', 'claimRakeback', 'settleJackpotRound', 'settleTableBet', 'refundTableBet', 'grantTestCoins', 'credit', 'tip', 'resetOne'];
  for (const f of files) {
    const src = readFileSync(new URL('../src/' + f, import.meta.url), 'utf8');
    const lines = src.split('\n');
    lines.forEach((line, i) => {
      if (!/balance = balance \+/.test(line)) return;
      // find the enclosing top-level function (exported or not)
      let j = i; while (j >= 0 && !/^(export )?function (\w+)/.test(lines[j])) j--;
      const fn = j >= 0 ? lines[j].match(/^(export )?function (\w+)/)[2] : '?';
      assert.ok(allowed.includes(fn), `${f}:${i + 1} adds to a balance inside ${fn}()`);
    });
  }
});

test('ledger only allows deposit, bet, win, bonus, refund, tip, staff (staff resets, scripts/staff.js only) and donation', () => {
  const db = openDb();
  const u = L.getOrCreateUser(db, 'x');
  for (const kind of ['withdrawal', 'transfer', 'sell', 'adjustment', 'admin'])
    assert.throws(() => db.prepare('INSERT INTO ledger (user_id,kind,amount) VALUES (?,?,1)').run(u.id, kind));
});

test('donations only burn the player\'s own paid coins; the donation bot never touches balances', () => {
  const code = (f) => readFileSync(new URL('../src/' + f, import.meta.url), 'utf8').replace(/^\s*\/\/.*$/gm, '');   // code only
  const d = code('donate.js');
  // one balance change: a subtraction from the donor; one ledger row: kind donation, promo 0, negative amount
  assert.deepEqual(d.match(/UPDATE users SET[^']*/g), ['UPDATE users SET balance = balance - ?, tip_lock = MIN(tip_lock, balance - promo_balance - ?) WHERE id = ?']);
  assert.deepEqual(d.match(/INSERT INTO ledger[^;]*/g), ["INSERT INTO ledger (user_id,kind,amount,ref,promo) VALUES (?, 'donation', ?, ?, 0)\").run(u.id, -amount, 'donation:' + row.code)"]);
  assert.doesNotMatch(d, /promo_balance\s*=|balance\s*\+|fetch\(|https?:/);
  const bot = code('donatebot.js');
  assert.doesNotMatch(bot, /\b(INSERT|UPDATE|DELETE|REPLACE|DROP|ALTER)\b|balance|ledger|db\.prepare/);
  assert.match(bot, /api\.telegram\.org/);
  // the in-game routes: a read-only check and the burn, both for the calling player only
  assert.deepEqual(ROUTES.filter((r) => /donat/i.test(r)), ['GET /donate/check', 'POST /donate']);
});

test('API listens on localhost only by default', () => {
  assert.equal(config.host, '127.0.0.1');
});

test('HTTP: unauthorized without the plugin key; /me reports state', async () => {
  const srv = createApp(openDb()).listen(0);
  try {
    const port = srv.address().port;
    const base = `http://127.0.0.1:${port}`;
    assert.equal((await fetch(`${base}/me?uuid=p1`)).status, 401);
    const h = { 'x-plugin-key': config.pluginKey, 'content-type': 'application/json' };
    const me = async () => (await fetch(`${base}/me?uuid=p1&name=Pat`, { headers: h })).json();
    let m = await me();
    assert.equal(m.attested, false); assert.equal(m.locked, false); assert.equal(m.balance, 0); assert.equal(m.tier, 'Bronze');
    await fetch(`${base}/attest?uuid=p1`, { method: 'POST', headers: h, body: JSON.stringify({ confirm18: true, termsVersion: config.termsVersion }) });
    assert.equal((await me()).attested, true);
    await fetch(`${base}/lock?uuid=p1`, { method: 'POST', headers: h, body: JSON.stringify({ reason: 'under18' }) });
    assert.equal((await me()).locked, true);
  } finally { srv.close(); srv.closeAllConnections?.(); }
});
