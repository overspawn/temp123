import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import * as LB from '../src/games/livebj.js';
import { reserveState } from '../src/reserve.js';
const PRICE = 10_000n * 10n ** 8n;
function player(db, uuid, coins = 1_000_000) {
  const u = L.getOrCreateUser(db, uuid, uuid.toUpperCase());
  L.attest(db, u.id, config.termsVersion);
  if (coins) L.creditDeposit(db, u.id, 'seed-' + uuid, BigInt(coins) * 10n ** 12n, PRICE);
  return u;
}
const bal = (db, u) => db.prepare('SELECT balance FROM users WHERE id=?').get(u.id).balance;

test('live blackjack: seats, betting window, turns in order, timeout stands, everyone settled, coins conserved', () => {
  const db = openDb(); const a = player(db, 'la'), b = player(db, 'lb'), c = player(db, 'lc');
  const t = 1_000_000;
  const before = bal(db, a) + bal(db, b) + bal(db, c);
  LB.betLiveBlackjack(db, a.id, 'vip1', 1, 1000, {}, t);
  assert.throws(() => LB.betLiveBlackjack(db, b.id, 'vip1', 1, 1000, {}, t), /seat is taken/);
  assert.throws(() => LB.betLiveBlackjack(db, a.id, 'vip1', 2, 1000, {}, t), /already have a seat/);
  LB.betLiveBlackjack(db, b.id, 'vip1', 3, 2000, {}, t + 100);
  LB.betLiveBlackjack(db, c.id, 'vip1', 5, 500, {}, t + 200);
  LB.leaveLiveBlackjack(db, c.id, 'vip1', t + 300);              // leaving before the deal gives the bet back
  assert.ok(reserveState(db).exposure > 0);
  LB.advanceLiveBlackjack(db, t + config.liveBlackjack.betSec * 1000);
  let v = LB.liveBlackjackView(db, 'vip1', a.id, t + config.liveBlackjack.betSec * 1000);
  assert.equal(v.round.seats.length, 2);
  assert.equal(v.round.dealer.cards[1], null);                    // hole card hidden
  let now = t + config.liveBlackjack.betSec * 1000;
  for (let i = 0; i < 20 && v.round.status === 'playing'; i++) {
    const turn = v.round.turn.seat, who = turn === 1 ? a : b;
    const other = turn === 1 ? b : a;
    assert.throws(() => LB.actLiveBlackjack(db, other.id, 'vip1', 'stand', now), /your turn/);
    if (turn === 3) { now += config.liveBlackjack.turnSec * 1000; LB.advanceLiveBlackjack(db, now); }   // seat 3 times out
    else LB.actLiveBlackjack(db, who.id, 'vip1', 'hit', now);
    v = LB.liveBlackjackView(db, 'vip1', a.id, now);
  }
  assert.equal(v.round.status, 'done');
  assert.ok(v.round.seed && v.round.dealer.cards.every((x) => x));
  assert.equal(reserveState(db).exposure, 0);
  const paid = v.round.seats.reduce((s, x) => s + x.payout, 0), staked = v.round.seats.reduce((s, x) => s + x.wager, 0);
  assert.equal(bal(db, a) + bal(db, b) + bal(db, c), before - staked + paid);
  assert.equal(db.prepare("SELECT COUNT(*) n FROM bets WHERE game = 'blackjack'").get().n, 2);
  // a new round starts with the next bet
  LB.betLiveBlackjack(db, c.id, 'vip1', 2, 1000, {}, now + 1000);
  assert.equal(LB.liveBlackjackView(db, 'vip1', c.id, now + 1000).round.status, 'betting');
});

test('live blackjack: VIP tables check the minimum bet and tier', () => {
  const db = openDb(); const a = player(db, 'va');
  assert.throws(() => LB.betLiveBlackjack(db, a.id, 'gold1', 1, 1000, { minWager: 2500 }), /minimum bet at this table is 25.00/);
  assert.throws(() => LB.betLiveBlackjack(db, a.id, 'gold1', 1, 5000, { minTier: 'Gold' }), /for Gold members and up/);
  LB.betLiveBlackjack(db, a.id, 'bronze1', 1, 5000, { minTier: 'Bronze', minWager: 2500 });
});

test('live blackjack: lounge tables pay 3:2 on a blackjack', () => {
  const db = openDb(); const a = player(db, 'ta');
  // find a seed-independent check: the payout multiple is stored on the round and used for its exposure
  LB.betLiveBlackjack(db, a.id, 'lounge1', 1, 1000, { bjPays: 2.5 }, 1);
  const r = db.prepare("SELECT * FROM livebj_rounds WHERE station = 'lounge1'").get();
  assert.equal(r.bj_mult, 2.5);
  assert.equal(r.exposure, 2500);
  assert.equal(LB.liveBlackjackView(db, 'lounge1', a.id, 2).round.blackjackPays, '3:2');
  assert.throws(() => LB.betLiveBlackjack(db, a.id, 'x', 1, 1000, { bjPays: 3 }), /6:5/);
});

test('live blackjack: the host can deal before the timer runs out', () => {
  const db = openDb(); const a = player(db, 'ha');
  assert.throws(() => LB.dealLiveBlackjack(db, 'host1', 5), /no bets/);
  LB.betLiveBlackjack(db, a.id, 'host1', 1, 1000, {}, 10);
  const v = LB.dealLiveBlackjack(db, 'host1', 20);
  assert.ok(['playing', 'done'].includes(v.round.status));
});
