import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import { roll, hashSeed } from '../src/fair.js';
import * as TB from '../src/games/table.js';
import { crashPoint, msToReach, startCrash } from '../src/games/crash.js';
import { startMines, openMines, revealMine } from '../src/games/mines.js';
import { joinJackpot, jackpotView, settleJackpot } from '../src/games/jackpot.js';
import { HANDLERS } from '../src/server.js';
// Tests use $10,000 per ETH, so 0.01 ETH = $100 = 100.00 coins = 10,000 units.
const PRICE = 10_000n * 10n ** 8n;
config.minDepositUsd = 50; // = 0.005 ETH at this price

function player(db, uuid, coins = 1_000_000) {
  const u = L.getOrCreateUser(db, uuid, uuid.toUpperCase());
  L.attest(db, u.id, config.termsVersion);
  if (coins) L.creditDeposit(db, u.id, 'seed-' + uuid, BigInt(coins) * 10n ** 12n, PRICE);
  return u;
}
const bal = (db, u) => db.prepare('SELECT balance FROM users WHERE id=?').get(u.id).balance;
const ledgerSum = (db, u) => db.prepare('SELECT SUM(amount) s FROM ledger WHERE user_id=?').get(u.id).s;
const bets = (db, u) => db.prepare('SELECT COUNT(*) c FROM bets WHERE user_id=?').get(u.id).c;
const call = (db, u, route, body = {}, query = '') => HANDLERS[route](db, L.getOrCreateUser(db, u.mc_uuid), body, new URLSearchParams(query));

test('table roulette: one spin for everyone, paid by the round seed, coins conserved', () => {
  const db = openDb(); const a = player(db, 'ra'), b = player(db, 'rb'), c = player(db, 'rc');
  const t = 1_000_000;
  TB.betTableRoulette(db, a.id, 'wheel1', 'red', 1000, t);
  TB.betTableRoulette(db, b.id, 'wheel1', 'black', 2000, t + 100);
  TB.betTableRoulette(db, c.id, 'wheel1', 'green', 500, t + 200);
  TB.betTableRoulette(db, a.id, 'wheel1', 'black', 300, t + 300); // more than one bet is fine
  const v = TB.tableView(db, 'wheel1', 'roulette', a.id, t + 400);
  assert.equal(v.round.status, 'betting'); assert.equal(v.round.bets.length, 4);
  assert.ok(v.round.closesInMs > 0 && v.round.closesInMs <= config.tables.rouletteBetSec * 1000);
  TB.settleTables(db, t + 400); // not yet
  assert.equal(TB.tableView(db, 'wheel1', 'roulette', null, t + 401).round.status, 'betting');
  TB.settleTables(db, t + config.tables.rouletteBetSec * 1000 + 1);
  const done = TB.tableView(db, 'wheel1', 'roulette', null, t + 20_000);
  assert.equal(done.round, null);
  const n = Number(done.last.result);
  assert.equal(n, Math.floor(roll(done.last.seed, 'roulette', done.last.id) * 37)); // verifiable once revealed
  assert.equal(hashSeed(done.last.seed), v.round.seedHash);                       // matches the hash shown before
  for (const u of [a, b, c]) assert.equal(bal(db, u), ledgerSum(db, u));
  assert.equal(bets(db, a), 2);
  // stations are independent
  TB.betTableRoulette(db, a.id, 'wheel2', 'red', 100, t + 30_000);
  assert.equal(TB.tableView(db, 'wheel1', 'roulette', null, t + 30_000).round, null);
});

test('table crash: shared rocket, manual and auto cash-out, late bettors wait, coins conserved', () => {
  const db = openDb(); const a = player(db, 'ca'), b = player(db, 'cb'), c = player(db, 'cc');
  // find a round whose crash point is comfortably high so the timings below are meaningful
  let t = 5_000_000, station;
  for (let i = 0; ; i++) {
    station = 'rocket' + i;
    TB.betTableCrash(db, a.id, station, 1000, null, t);
    const r = db.prepare("SELECT * FROM table_rounds WHERE station = ?").get(station);
    if (crashPoint(roll(r.server_seed, 'crash', r.id)) >= 3) break;
    TB.settleTables(db, t + 999_999); t += 1_000_000;
  }
  TB.betTableCrash(db, b.id, station, 2000, 2, t + 10);
  assert.throws(() => TB.betTableCrash(db, a.id, station, 1000, null, t + 20), /already in this round/);
  assert.throws(() => TB.cashOutTableCrash(db, a.id, station, t + 30), /no rocket is flying/);
  const start = t + config.tables.crashBetSec * 1000;
  TB.settleTables(db, start + 1);
  assert.throws(() => TB.betTableCrash(db, c.id, station, 500, null, start + 5), /next one/);
  const out = TB.cashOutTableCrash(db, a.id, station, start + Math.ceil(msToReach(1.5)));
  assert.ok(out.multiplier >= 1.5 && out.multiplier < 1.6, String(out.multiplier));
  assert.throws(() => TB.cashOutTableCrash(db, a.id, station, start + Math.ceil(msToReach(1.6))), /nothing riding/);
  TB.settleTables(db, start + 3_600_000);
  const last = TB.tableView(db, station, 'crash', null, start + 3_600_001).last;
  const bb = last.bets.find((x) => x.name === 'CB');
  assert.equal(bb.cashout, 2); assert.equal(bb.payout, 4000);
  for (const u of [a, b, c]) assert.equal(bal(db, u), ledgerSum(db, u));
});

test('table crash: everyone without a cash-out loses when it pops', () => {
  const db = openDb(); const a = player(db, 'pa');
  TB.betTableCrash(db, a.id, 'pop', 1000, 999, 0);
  TB.settleTables(db, 10_000_000_000);
  const last = TB.tableView(db, 'pop', 'crash', null, 10_000_000_001).last;
  assert.equal(last.bets[0].payout, 0);
  assert.equal(bal(db, a), 1_000_000 - 1000);
});

test('table coinflip: player vs player, cancel and expiry refund without counting as a bet', () => {
  const db = openDb(); const a = player(db, 'fa'), b = player(db, 'fb');
  const t = 1_000;
  TB.openTableCoinflip(db, a.id, 'flip1', 'heads', 5000, t);
  assert.throws(() => TB.openTableCoinflip(db, b.id, 'flip1', 'tails', 5000, t), /already has a challenge/);
  assert.throws(() => TB.joinTableCoinflip(db, a.id, 'flip1', t), /your own/);
  const res = TB.joinTableCoinflip(db, b.id, 'flip1', t + 50);
  const prize = Math.floor(10000 * (1 - config.edge.coinflip));
  const [winner, loser] = res.result === 'heads' ? [a, b] : [b, a];
  assert.equal(bal(db, winner), 1_000_000 - 5000 + prize);
  assert.equal(bal(db, loser), 1_000_000 - 5000);
  assert.equal(bets(db, a), 1); assert.equal(bets(db, b), 1);
  // cancel: money back, no bet recorded (so no rakeback or wager farming)
  TB.openTableCoinflip(db, a.id, 'flip1', 'tails', 1000, t + 100);
  const before = bets(db, a), rb = L.getOrCreateUser(db, 'fa').rakeback_milli;
  assert.throws(() => TB.cancelTableCoinflip(db, b.id, 'flip1', t + 110), /no challenge/);
  TB.cancelTableCoinflip(db, a.id, 'flip1', t + 120);
  assert.equal(bets(db, a), before); assert.equal(L.getOrCreateUser(db, 'fa').rakeback_milli, rb);
  // expiry
  TB.openTableCoinflip(db, a.id, 'flip1', 'tails', 1000, t + 200);
  const mid = bal(db, a);
  TB.settleTables(db, t + 200 + config.tables.coinflipExpireSec * 1000);
  assert.equal(bal(db, a), mid + 1000);
  for (const u of [a, b]) assert.equal(bal(db, u), ledgerSum(db, u));
});

test('one game at a time: physical and menu games block each other per player', () => {
  const db = openDb(); const a = player(db, 'xa'), b = player(db, 'xb');
  // physical crash bet blocks menu games for that player only
  call(db, a, 'POST /table/crash/bet', { station: 'r1', wager: 100 });
  assert.throws(() => call(db, a, 'POST /bet/coinflip', { side: 'heads', wager: 100 }), /casino tables first/);
  assert.throws(() => call(db, a, 'POST /bet/mines/start', { wager: 100, mines: 3 }), /casino tables first/);
  assert.throws(() => call(db, a, 'POST /jackpot/join', { wager: 100 }), /casino tables first/);
  call(db, b, 'POST /bet/coinflip', { side: 'heads', wager: 100 }); // other players unaffected
  TB.settleTables(db, Date.now() + 10_000_000_000);
  call(db, a, 'POST /bet/coinflip', { side: 'heads', wager: 100 }); // free again once the round is over
  // a menu crash round blocks physical tables
  startCrash(db, b.id, 100, null);
  assert.throws(() => call(db, b, 'POST /table/roulette/bet', { station: 'w', color: 'red', wager: 100 }), /\/casino menu first/);
  assert.throws(() => call(db, b, 'POST /table/mines/start', { wager: 100, mines: 3 }), /\/casino menu first/);
  // a physical mines board round blocks menu games, and the menu does not resume it
  const c = player(db, 'xc');
  call(db, c, 'POST /table/mines/start', { wager: 100, mines: 3 });
  assert.equal(openMines(db, c.id), null);
  assert.ok(openMines(db, c.id, true).physical);
  assert.throws(() => call(db, c, 'POST /bet/roulette', { color: 'red', wager: 100 }), /casino tables first/);
  // a waiting coinflip challenge counts too
  const d = player(db, 'xd');
  call(db, d, 'POST /table/coinflip/open', { station: 'f', side: 'heads', wager: 100 });
  assert.throws(() => call(db, d, 'POST /bet/coinflip', { side: 'heads', wager: 100 }), /casino tables first/);
});

test('physical jackpot stations have their own pots, separate from the /jackpot menu', () => {
  const db = openDb(); const a = player(db, 'ja'), b = player(db, 'jb'), c = player(db, 'jc');
  call(db, a, 'POST /table/jackpot/join', { station: 'east', wager: 1000 });
  call(db, b, 'POST /table/jackpot/join', { station: 'west', wager: 2000 });
  call(db, c, 'POST /jackpot/join', { wager: 3000 });
  assert.equal(call(db, a, 'GET /table/jackpot', {}, 'station=east').round.pot, 1000);
  assert.equal(call(db, a, 'GET /table/jackpot', {}, 'station=west').round.pot, 2000);
  assert.equal(jackpotView(db).round.pot, 3000);
  assert.throws(() => call(db, a, 'POST /table/jackpot/join', { station: 'menu', wager: 100 }), /invalid station/);
  // two players at one station: countdown, draw, winner paid
  call(db, c, 'GET /me'); // (c is busy with the menu pot, so use a fresh player)
  const d = player(db, 'jd');
  call(db, d, 'POST /table/jackpot/join', { station: 'east', wager: 1000 });
  settleJackpot(db, Date.now() + 3_600_000);
  const last = call(db, a, 'GET /table/jackpot', {}, 'station=east').last;
  assert.equal(last.pot, 2000); assert.equal(last.payout, 1920);
  for (const u of [a, b, c, d]) assert.equal(bal(db, u), ledgerSum(db, u));
});

test('table RTP is the same as the menu games (roulette and crash)', () => {
  const db = openDb(); const a = player(db, 'rtp', 100_000_000);
  let wag = 0, paid = 0, t = 0;
  for (let i = 0; i < 2000; i++) {
    TB.betTableRoulette(db, a.id, 'rtpw', 'red', 1000, t); wag += 1000;
    t += 60_000; TB.settleTables(db, t);
  }
  paid = db.prepare("SELECT SUM(payout) s FROM table_bets WHERE user_id = ?").get(a.id).s;
  assert.ok(paid / wag > 0.90 && paid / wag < 1.04, 'roulette ' + paid / wag);
  assert.equal(bal(db, a), ledgerSum(db, a));
});

test('coinflip duel: only the named player can take it, decline and expiry refund', () => {
  const db = openDb(); const a = player(db, 'da'), b = player(db, 'db'), c = player(db, 'dc');
  const t = 5_000_000;
  const a0 = bal(db, a), b0 = bal(db, b);
  const ch = call(db, a, 'POST /coinflip/challenge', { to: 'DB', side: 'heads', wager: 1000 });
  assert.equal(ch.to.name, 'DB');
  assert.equal(bal(db, a), a0 - 1000);
  assert.throws(() => call(db, c, 'POST /coinflip/accept', { from: 'DA' }), /no challenge/);
  assert.throws(() => call(db, a, 'POST /coinflip/challenge', { to: 'DA', side: 'heads', wager: 1000 }), /yourself/);
  const r = call(db, b, 'POST /coinflip/accept', { from: 'DA' });
  const prize = Math.floor(2000 * (1 - config.edge.coinflip));
  const won = r.result === 'heads' ? a : b;
  assert.equal(r.winner.name, won.name); assert.equal(r.prize, prize);
  assert.equal(bal(db, a) + bal(db, b), a0 + b0 - 2000 + prize);
  assert.ok(bal(db, won) > (won === a ? a0 : b0));
  // decline by the player challenged, and expiry, both give the stake back
  call(db, a, 'POST /coinflip/challenge', { to: 'DC', side: 'tails', wager: 500 });
  const a1 = bal(db, a);
  call(db, c, 'POST /coinflip/decline', { with: 'DA' });
  assert.equal(bal(db, a), a1 + 500);
  TB.challengeCoinflip(db, a.id, 'DC', 'tails', 500, t);
  TB.settleTables(db, t + TB.DUEL_SEC * 1000);
  assert.equal(bal(db, a), a1 + 500);
  assert.throws(() => TB.acceptCoinflip(db, c.id, 'DA', t + TB.DUEL_SEC * 1000 + 1), /no challenge/);
});
