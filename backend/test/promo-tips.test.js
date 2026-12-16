import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import * as TB from '../src/games/table.js';
import { joinJackpot } from '../src/games/jackpot.js';
import { grantPromo } from '../src/promo.js';
import { grantTestCoins } from '../src/testcoins.js';
import { tip } from '../src/tips.js';

const PRICE = 10_000n * 10n ** 8n;   // $10,000 per ETH: deposit(units) = units * 1e12 wei
const DAY = 86_400_000;

function player(db, name, paid = 0, { ageDays = 2 } = {}) {
  const u = L.getOrCreateUser(db, 'uuid-' + name, name);
  L.attest(db, u.id, config.termsVersion);
  db.prepare("UPDATE attestations SET created_at = datetime('now', ?) WHERE user_id = ?").run(`-${ageDays * 24} hours`, u.id);
  if (paid) L.creditDeposit(db, u.id, 'dep-' + name, BigInt(paid) * 10n ** 12n, PRICE);
  return u;
}
const get = (db, u) => db.prepare('SELECT * FROM users WHERE id = ?').get(u.id);
const promoGrant = (db, u, units, reason = 'advertisement') => grantPromo(db, config, u.mc_uuid, u.name, units, reason);
const fixed = (payout) => Object.assign(() => ({ payout, result: 'fixed' }), { maxMultiplier: 5 });   // test stand-in: pays up to 5x

// Books must balance for every user: the ledger adds up to the balance, its promo column to promo_balance.
function audit(db) {
  for (const u of db.prepare('SELECT * FROM users').all()) {
    const l = db.prepare('SELECT COALESCE(SUM(amount),0) a, COALESCE(SUM(promo),0) p FROM ledger WHERE user_id = ?').get(u.id);
    assert.equal(l.a, u.balance, `${u.name} ledger sum`);
    assert.equal(l.p, u.promo_balance, `${u.name} ledger promo sum`);
    assert.ok(u.promo_balance >= 0 && u.promo_balance <= u.balance, `${u.name} 0 <= promo <= balance`);
  }
}

test('promo grant: shows in the balance, tracked as promo, recorded with its reason', () => {
  const db = openDb();
  const a = player(db, 'Ann', 50_000);
  const b = promoGrant(db, a, 30_000, 'tiktok advert');
  assert.equal(b.balance, 80_000); assert.equal(b.promo_balance, 30_000);
  assert.equal(L.paidBalance(get(db, a)), 50_000);
  assert.equal(db.prepare('SELECT reason FROM promo_grants').get().reason, 'tiktok advert');
  assert.throws(() => promoGrant(db, a, 100, ''), /reason/);
  assert.throws(() => promoGrant(db, a, config.promo.maxGrant + 1), /limited/);
  audit(db);
});

test('house games spend promo first, and winnings come back promo in the same share', () => {
  const db = openDb();
  const a = player(db, 'Bea', 500);
  promoGrant(db, a, 300);                                      // 500 paid + 300 promo
  L.placeBet(db, a.id, 'plinko', 400, fixed(800));             // wager: 300 promo + 100 paid; pays 800
  let u = get(db, a);
  assert.equal(u.balance, 1200);
  assert.equal(u.promo_balance, 600);                          // 800 * 300/400 stays promo
  assert.equal(L.paidBalance(u), 600);                          // 400 paid left + 200 paid winnings
  L.placeBet(db, a.id, 'plinko', 600, fixed(0));               // loses the 600 promo first
  u = get(db, a);
  assert.equal(u.promo_balance, 0); assert.equal(u.balance, 600);
  audit(db);
});

test('crash/mines rounds and table bets carry their promo share to settlement and refunds', () => {
  const db = openDb();
  const a = player(db, 'Cal', 1000);
  promoGrant(db, a, 1000);
  const r = L.openRound(db, a.id, 'mines', 1000, () => ({ maxMult: 2 }));   // all promo
  L.settleRound(db, r.roundId, 2500, 'cashed', {});
  assert.equal(get(db, a).promo_balance, 2500);                // a promo-only wager pays promo only
  const now = Date.now();
  TB.betTableRoulette(db, a.id, 'r1', 'red', 2000, now);       // 2000 of the 2500 promo
  TB.settleTables(db, now + 60_000);
  const bet = db.prepare('SELECT * FROM table_bets').get();
  assert.equal(bet.promo, 2000);
  const u = get(db, a);
  assert.equal(u.promo_balance, 500 + Math.floor(bet.payout * 2000 / 2000));
  assert.equal(L.paidBalance(u), 1000);                         // paid coins never touched
  audit(db);
});

test('player-vs-player games take paid coins only: coinflip tables and jackpot refuse promo coins', () => {
  const db = openDb();
  const a = player(db, 'Dee', 0);
  promoGrant(db, a, 5000);
  assert.throws(() => TB.openTableCoinflip(db, a.id, 'c1', 'heads', 1000), /promo coins can only be played against the house/);
  assert.throws(() => joinJackpot(db, a.id, 1000), /promo coins can only be played against the house/);
  const b = player(db, 'Eli', 1000);
  promoGrant(db, b, 5000);
  TB.openTableCoinflip(db, b.id, 'c1', 'heads', 1000);           // has 1000 paid: allowed, takes paid
  const u = get(db, b);
  assert.equal(u.promo_balance, 5000); assert.equal(L.paidBalance(u), 0);
  TB.cancelTableCoinflip(db, b.id, 'c1');
  assert.equal(L.paidBalance(get(db, b)), 1000);                 // refunded as paid coins
  audit(db);
});

test('daily reward and test coins are promo coins; rakeback is real but must be wagered before tipping', () => {
  const db = openDb();
  const a = player(db, 'Fay', config.minDepositUsd * config.unitsPerCoin);
  const d = L.claimDaily(db, a.id);
  assert.equal(get(db, a).promo_balance, d.amount);
  grantTestCoins(db, { testServer: true }, a.mc_uuid, a.name, 700);
  assert.equal(get(db, a).promo_balance, d.amount + 700);
  db.prepare('UPDATE users SET rakeback_milli = 5000 WHERE id = ?').run(a.id);
  L.claimRakeback(db, a.id);
  assert.equal(get(db, a).promo_balance, d.amount + 700);      // rakeback is not promo
  assert.equal(get(db, a).tip_lock, 5);
  audit(db);
});

test('tips: paid coins move to the other player; every guardrail holds', () => {
  const db = openDb();
  const now = Date.now();
  const a = player(db, 'Gus', 250_000);
  const b = player(db, 'Hal', 0);
  const r = tip(db, a.id, 'hal', 1000, now);                    // name is case-insensitive
  assert.equal(r.to, 'Hal');
  assert.equal(get(db, a).balance, 249_000); assert.equal(get(db, b).balance, 1000);
  assert.equal(get(db, b).promo_balance, 0);                    // tipped coins are paid coins
  assert.throws(() => tip(db, a.id, 'Gus', 1000, now), /yourself/);
  assert.throws(() => tip(db, a.id, 'Nobody', 1000, now), /no player/);
  assert.throws(() => tip(db, a.id, 'Hal', 50, now), /smallest tip/);
  assert.throws(() => tip(db, b.id, 'Gus', 500, now), /first deposit/);        // no deposit yet
  assert.throws(() => tip(db, a.id, 'Hal', config.tips.dailyMax, now), /a day/); // over the daily cap
  tip(db, a.id, 'Hal', config.tips.dailyMax - 1000, now);
  assert.throws(() => tip(db, a.id, 'Hal', 100, now + 1000), /a day/);
  tip(db, a.id, 'Hal', 100, now + DAY + 1);                     // next day it works again
  audit(db);
});

test('tips: promo coins cannot be tipped, new accounts wait, locked players cannot receive', () => {
  const db = openDb();
  const now = Date.now();
  const a = player(db, 'Ivy', 1000);
  promoGrant(db, a, 9000);
  assert.throws(() => tip(db, a.id, 'Jo', 100, now), /no player/);
  const j = player(db, 'Jo', 0);
  assert.throws(() => tip(db, a.id, 'Jo', 2000, now), /promo coins cannot be tipped/);
  tip(db, a.id, 'Jo', 1000, now);                               // all of its paid coins: fine
  assert.equal(get(db, a).promo_balance, 9000);
  const k = player(db, 'Kim', 5000, { ageDays: 0 });
  assert.throws(() => tip(db, k.id, 'Jo', 100, now), /hours after you first joined/);
  L.lockAccount(db, j.id, 'self_exclude');
  const m = player(db, 'Max', 5000);
  assert.throws(() => tip(db, m.id, 'Jo', 100, now), /cannot receive/);
  audit(db);
});

test('rakeback: real coins, tippable only after being wagered with paid coins', () => {
  const db = openDb();
  const now = Date.now();
  const a = player(db, 'Rak', 1000);
  player(db, 'Tom', 0);
  db.prepare('UPDATE users SET rakeback_milli = ? WHERE id = ?').run(500 * 1000, a.id);
  L.claimRakeback(db, a.id);                                    // 500 real coins, locked for tips
  assert.equal(L.paidBalance(get(db, a)), 1500);
  assert.equal(L.tippable(get(db, a)), 1000);
  assert.throws(() => tip(db, a.id, 'Tom', 1200, now), /rakeback must be wagered/);
  promoGrant(db, a, 300);
  L.placeBet(db, a.id, 'plinko', 500, fixed(500));             // 300 promo + 200 paid wagered: lock 500 -> 300
  assert.equal(get(db, a).tip_lock, 300);
  L.placeBet(db, a.id, 'plinko', 400, fixed(400));             // promo first again? no promo left after the payout split
  assert.ok(get(db, a).tip_lock <= 300);
  L.placeBet(db, a.id, 'plinko', 1000, fixed(1000));           // enough paid wagering: unlocked
  assert.equal(get(db, a).tip_lock, 0);
  tip(db, a.id, 'Tom', 1200, now);
  audit(db);
});

test('promo coins can only be created by the root-only scripts, never through the API', () => {
  const server = readFileSync(new URL('../src/server.js', import.meta.url), 'utf8');
  assert.doesNotMatch(server, /promo\.js|grantPromo|grantTestCoins/);
  // credit() is the one helper that adds coins; only these functions may call it
  const allowed = ['placeBet', 'settleRound', 'claimDaily', 'claimRakeback', 'settleTableBet', 'refundTableBet', 'settleJackpotRound', 'grantTestCoins', 'grantPromo', 'settleRace', 'claimReferral', 'rainDrop'];
  for (const f of ['ledger.js', 'games/table.js', 'games/jackpot.js', 'games/crash.js', 'games/mines.js', 'testcoins.js', 'promo.js', 'tips.js', 'server.js', 'admin.js', 'social.js']) {
    const lines = readFileSync(new URL('../src/' + f, import.meta.url), 'utf8').split('\n');
    lines.forEach((line, i) => {
      if (!/\bcredit\(db/.test(line) || /function credit\(/.test(line)) return;
      let j = i; while (j >= 0 && !/^(export )?function (\w+)/.test(lines[j])) j--;
      const fn = j >= 0 ? lines[j].match(/^(export )?function (\w+)/)[2] : '?';
      assert.ok(allowed.includes(fn), `${f}:${i + 1} calls credit() inside ${fn}()`);
    });
  }
});

test('random play keeps the books balanced', () => {
  const db = openDb();
  const ps = ['N1', 'N2', 'N3'].map((n) => player(db, n, 20_000));
  ps.forEach((p) => promoGrant(db, p, 20_000));
  let seed = 7; const rnd = () => (seed = (seed * 1103515245 + 12345) % 2 ** 31) / 2 ** 31;
  for (let i = 0; i < 300; i++) {
    const p = ps[i % 3];
    const w = 10 + Math.floor(rnd() * 3000);
    try { L.placeBet(db, p.id, 'plinko', w, fixed(Math.floor(w * rnd() * 2))); } catch { /* out of coins */ }
    if (i % 7 === 0) try { tip(db, p.id, ps[(i + 1) % 3].name, 100 + Math.floor(rnd() * 500)); } catch { /* cap or no paid coins */ }
  }
  audit(db);
});
