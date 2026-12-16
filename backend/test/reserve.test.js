import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import * as TB from '../src/games/table.js';
import * as R from '../src/reserve.js';
import { plinko } from '../src/games/plinko.js';
import { coinflip } from '../src/games/coinflip.js';
import { startCrash, crashStatus, msToReach } from '../src/games/crash.js';
import { startMines } from '../src/games/mines.js';
import { startBlackjack } from '../src/games/blackjack.js';
import { grantPromo } from '../src/promo.js';
import { tip } from '../src/tips.js';
import { replyTo, checkAlerts } from '../src/telegram.js';

const PRICE = 10_000n * 10n ** 8n;   // deposit(units) = units * 1e12 wei
function player(db, name, paid = 0) {
  const u = L.getOrCreateUser(db, 'uuid-' + name, name);
  L.attest(db, u.id, config.termsVersion);
  db.prepare("UPDATE attestations SET created_at = datetime('now', '-48 hours') WHERE user_id = ?").run(u.id);
  if (paid) L.creditDeposit(db, u.id, 'dep-' + name, BigInt(paid) * 10n ** 12n, PRICE);
  return u;
}
const bal = (db, u) => db.prepare('SELECT balance FROM users WHERE id = ?').get(u.id).balance;
// A database whose house reserve is exactly `units` (tests run with a huge RESERVE_START; take the rest out).
function house(units) {
  const db = openDb();
  const s = R.reserveState(db);
  if (s.start + s.adjustments !== units) L.tx(db, () => R.adjustReserve(db, units - s.start - s.adjustments, 'test reserve', 'test'));
  return db;
}

test('reserve: deposits add to it, paid balances are owed, promo and tips change nothing, books balance', () => {
  const db = house(100_000);                                   // 1,000 coins of house money
  const a = player(db, 'a', 20_000), b = player(db, 'b', 10_000);
  let s = R.reserveState(db);
  assert.equal(s.deposits, 30_000); assert.equal(s.total, 130_000);
  assert.equal(s.liabilities, 30_000); assert.equal(s.houseCapital, 100_000); assert.equal(s.available, 100_000);
  grantPromo(db, config, a.mc_uuid, a.name, 50_000, 'advertisement');
  tip(db, a.id, 'b', 1_000);
  s = R.reserveState(db);
  assert.equal(s.liabilities, 30_000); assert.equal(s.houseCapital, 100_000);   // promo + tips: no change
  // a paid loss raises the house's capital by exactly the stake
  L.placeBet(db, b.id, 'coinflip', 1_000, Object.assign(() => ({ payout: 0, result: 'lost' }), { maxMultiplier: 1.92 }));
  assert.equal(R.reserveState(db).houseCapital, 101_000 - R.reserveState(db).rakebackOwed);   // minus the rakeback now owed
  assert.deepEqual(R.reconcile(db), []);
  // an adjustment applies once per key
  L.tx(db, () => R.adjustReserve(db, 5_000, 'owner top-up', 'k1'));
  assert.throws(() => L.tx(db, () => R.adjustReserve(db, 5_000, 'owner top-up', 'k1')), /already recorded/);
  assert.equal(R.reserveState(db).houseCapital, 106_000 - R.reserveState(db).rakebackOwed);
});

test('limits: a paid bet the reserve cannot cover is refused before it is taken; promo bets are not limited', () => {
  const db = house(100_000);                                   // 1,000 coins: one bet may risk 2% = 20 coins
  const p = player(db, 'p', 50_000);
  const before = bal(db, p);
  // 1 coin on high-risk plinko could win 970 coins: refused, nothing taken
  assert.throws(() => L.placeBet(db, p.id, 'plinko', 100, plinko('high', 100)), /can't cover/);
  assert.equal(bal(db, p), before);
  // low risk (15.5x, at most 14.50 coins net) fits
  L.placeBet(db, p.id, 'plinko', 100, plinko('low', 100));
  // coinflip 1.92x: 25 coins risks 23 net > 20.4: refused; 20 coins fits
  assert.throws(() => L.placeBet(db, p.id, 'coinflip', 2_500, coinflip('heads', 2_500)), /can't cover/);
  L.placeBet(db, p.id, 'coinflip', 2_000, coinflip('heads', 2_000));
  // all-promo player: high plinko is fine (promo never touches the reserve)
  const q = player(db, 'q');
  grantPromo(db, config, q.mc_uuid, q.name, 10_000, 'advertisement');
  L.placeBet(db, q.id, 'plinko', 100, plinko('high', 100));
  assert.deepEqual(R.reconcile(db), []);
});

test('crash and mines get a top multiplier the reserve covers; the payout is never cut', () => {
  const db = house(100_000);
  const p = player(db, 'p', 50_000);
  const c = startCrash(db, p.id, 1_000);                         // 10 coins: may risk ~20 coins net
  assert.ok(c.maxMultiplier >= 2 && c.maxMultiplier < 4, `cap ${c.maxMultiplier}`);
  const r = L.getRound(db, c.roundId);
  assert.equal(r.exposure, Math.floor(1_000 * c.maxMultiplier));
  assert.ok(R.reserveState(db).exposure >= r.exposure);
  const st = crashStatus(db, c.roundId, p.id, r.created_ms + msToReach(1000) + 1);
  if (st.status === 'cashed') { assert.equal(st.multiplier, c.maxMultiplier); assert.equal(st.payout, Math.floor(1_000 * c.maxMultiplier)); }
  else assert.equal(st.payout, 0);
  assert.equal(R.reserveState(db).exposure, 0);
  const m = startMines(db, p.id, 1_000, 5);
  assert.ok(m.maxPicks >= 1 && m.maxPicks < 20, `picks ${m.maxPicks}`);
  // blackjack needs room for a 6:5 natural (2.2x) up front
  assert.throws(() => startBlackjack(db, p.id, 2_000), /can't cover/);   // still has the mines round's exposure
  assert.deepEqual(R.reconcile(db), []);
});

test('shared tables: the round as a whole is limited, opposite bets offset, exposure clears after the spin', () => {
  const db = house(1_000_000);                                 // 10,000 coins: a round may risk 5% = 500 coins
  const ps = Array.from({ length: 30 }, (_, i) => player(db, 'r' + i, 100_000));
  const t = Date.now();
  let refused = 0;
  for (const p of ps) { try { TB.betTableRoulette(db, p.id, 'rt1', 'red', 10_000, t); } catch (e) { assert.match(e.message, /limit/); refused++; } }
  assert.ok(refused > 0, 'the round filled up');
  const reds = 30 - refused;
  // bets on black offset the red worst case and are accepted
  TB.betTableRoulette(db, ps[0].id, 'rt1', 'black', 10_000, t);
  const ex = TB.liveTableExposure(db)[0];
  assert.equal(ex.worst, reds * 20_000);
  TB.settleTables(db, t + config.tables.rouletteBetSec * 1000 + 10);
  assert.equal(R.reserveState(db).exposure, 0);
  assert.deepEqual(R.reconcile(db), []);
});

test('bets are checked and taken in one transaction: nothing changes when a check fails', () => {
  const db = house(10_000);
  const p = player(db, 'p', 50_000);
  const rows = () => db.prepare('SELECT COUNT(*) n FROM ledger').get().n;
  const n = rows(), b = bal(db, p);
  assert.throws(() => L.placeBet(db, p.id, 'plinko', 100, plinko('high', 100)));
  assert.throws(() => startCrash(db, p.id, 50_000));
  assert.equal(rows(), n); assert.equal(bal(db, p), b);
  assert.equal(db.prepare("SELECT COUNT(*) n FROM rounds").get().n, 0);
});

test('reconcile spots a tampered balance', () => {
  const db = house(100_000);
  const p = player(db, 'p', 10_000);
  db.prepare('UPDATE users SET balance = balance + 500 WHERE id = ?').run(p.id);
  assert.ok(R.reconcile(db).length >= 2);
});

test('telegram bot: answers admins in private chats only, shows totals and never player details', () => {
  const db = house(100_000);
  const p = player(db, 'SecretPlayerName', 20_000);
  L.placeBet(db, p.id, 'coinflip', 1_000, coinflip('heads', 1_000));
  const msg = (text, id = 42, type = 'private') => ({ text, chat: { id, type }, from: { id } });
  assert.equal(replyTo(db, msg('/reserve', 7), ['42']), null);
  assert.equal(replyTo(db, msg('/reserve', 42, 'group'), ['42']), null);          // a group that isn't the staff chat
  const inGroup = (text, from) => ({ text, chat: { id: -100555, type: 'supergroup' }, from: { id: from } });
  assert.match(replyTo(db, inGroup('/reserve', 42), ['42'], '-100555'), /Available/);   // admin in the staff group
  assert.equal(replyTo(db, inGroup('/reserve', 7), ['42'], '-100555'), null);          // non-admin in the staff group
  assert.match(replyTo(db, inGroup('/chatid', 42), ['42'], ''), /-100555/);
  for (const cmd of ['/reserve', '/liabilities', '/exposure', '/profit', '/stats', '/help']) {
    const out = replyTo(db, msg(cmd), ['42']);
    assert.ok(out && out.length > 10, cmd);
    for (const secret of ['SecretPlayerName', p.mc_uuid, 'dep-', '0x']) assert.ok(!out.includes(secret), `${cmd} leaks ${secret}`);
  }
  assert.match(replyTo(db, msg('/reserve'), ['42']), /Available: (990|1,0\d\d)\.\d\d/);
  const src = readFileSync(new URL('../src/telegram.js', import.meta.url), 'utf8').replace(/^\s*\/\/.*$/gm, '');   // code only
  assert.doesNotMatch(src, /\b(INSERT|UPDATE|DELETE|REPLACE|DROP|ALTER)\b/);
  assert.doesNotMatch(src, /\b(name|mc_uuid|deposit_address|tx_hash|xpub|seed)\b/);
});

test('telegram alerts: low reserve, big payout, discrepancy; repeats are held back', () => {
  const db = house(100_000);
  const p = player(db, 'p', 50_000);
  const t = { ...config.telegram, lowReserve: 200_000, bigPayout: 500, exposureShare: 0.25, repeatMs: 3_600_000 };
  const state = {};
  let a = checkAlerts(db, state, 0, t);
  assert.ok(a.some((x) => x.startsWith('Low reserve')));
  assert.deepEqual(checkAlerts(db, state, 1000, t), []);          // same condition: no repeat within the hour
  L.placeBet(db, p.id, 'coinflip', 1_000, Object.assign(() => ({ payout: 1_920, result: 'won' }), { maxMultiplier: 1.92 }));
  a = checkAlerts(db, state, 2000, t);
  assert.ok(a.some((x) => x.startsWith('Large payout: coinflip')), a.join('|'));
  db.prepare('UPDATE users SET promo_balance = promo_balance + 1 WHERE id = ?').run(p.id);
  a = checkAlerts(db, state, 3000, t);
  assert.ok(a.some((x) => x.startsWith('Accounting discrepancy')));
});

test('telegram alerts: a player far up over 24h, again when it doubles, and lucky streaks', () => {
  const db = house(100_000);
  const p = player(db, 'w', 50_000);
  const t = { ...config.telegram, lowReserve: 0, bigPayout: 10 ** 12, winnerShare: 0.05, winnerMin: 1_000, winnerCap: 1_000, streakBets: 2, streakReturn: 3, streakMin: 500 };
  const state = {};
  const win = (n) => L.placeBet(db, p.id, 'dice', 100, Object.assign(() => ({ payout: 100 + n, result: 'won' }), { maxMultiplier: 1 + n / 100 }));
  checkAlerts(db, state, Date.now(), t);
  win(900);
  assert.deepEqual(checkAlerts(db, state, Date.now(), t).filter((x) => /player #/i.test(x)), []);
  win(200);                                              // up 1,100 units: past the 1,000 level
  let a = checkAlerts(db, state, Date.now(), t);
  assert.ok(a.some((x) => x.startsWith(`Player #${p.id} is up 11.00`)), a.join('|'));
  assert.ok(a.some((x) => x.startsWith(`Lucky streak: player #${p.id}`)), a.join("|"));
  assert.ok(!a.some((x) => x.includes('W')), 'never shows the name');
  win(500);
  assert.deepEqual(checkAlerts(db, state, Date.now(), t), []);   // 16.00 is not double 11.00, streak already sent today
  win(700);
  assert.ok(checkAlerts(db, state, Date.now(), t).some((x) => x.startsWith(`Player #${p.id} is up 23.00`)));
});
