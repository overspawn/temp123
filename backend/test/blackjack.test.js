import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import { hand, shoe, cardName, startBlackjack, actBlackjack, openBlackjack } from '../src/games/blackjack.js';
import { grantPromo } from '../src/promo.js';

const PRICE = 10_000n * 10n ** 8n;
function player(db, name, units = 100_000_000) {
  const u = L.getOrCreateUser(db, 'uuid-' + name, name);
  L.attest(db, u.id, config.termsVersion);
  L.creditDeposit(db, u.id, 'dep-' + name, BigInt(units) * 10n ** 12n, PRICE);
  return u;
}
const C = (rank, suit = 0) => suit * 13 + rank;   // rank 0 = ace .. 12 = king

test('hand totals: aces count 11 when they fit (soft), else 1', () => {
  assert.deepEqual(hand([C(0), C(9)]), { total: 21, soft: true });
  assert.deepEqual(hand([C(0), C(0), C(8)]), { total: 21, soft: true });
  assert.deepEqual(hand([C(0), C(5), C(9)]), { total: 17, soft: false });
  assert.deepEqual(hand([C(12), C(11), C(1)]), { total: 22, soft: false });
  assert.equal(cardName(C(9, 1)), '10H');
});

test('the shoe is provably fair: same seeds and nonce give the same cards', () => {
  const u = { server_seed: 'a'.repeat(64), client_seed: 'client', nonce: 7 };
  assert.deepEqual(shoe(u), shoe({ ...u }));
  assert.notDeepEqual(shoe(u), shoe({ ...u, nonce: 8 }));
  assert.equal(new Set(shoe(u)).size, 40);
});

// Basic strategy for 6 decks, dealer hits soft 17 (the usual chart, simplified a little).
function decide(v) {
  const h = v.hands[v.active];
  const up = Math.min(10, ['A', '2', '3', '4', '5', '6', '7', '8', '9', '10', 'J', 'Q', 'K'].indexOf(v.dealer.cards[0].slice(0, -1)) + 1) || 11;
  const d = v.dealer.cards[0].startsWith('A') ? 11 : up;
  const r = h.cards.map((c) => c.slice(0, -1));
  if (v.canSplit && (r[0] === 'A' || r[0] === '8')) return 'split';
  if (h.soft) {
    if (h.total >= 19) return 'stand';
    if (h.total === 18) return d >= 9 ? 'hit' : (v.canDouble && d >= 3 && d <= 6 ? 'double' : 'stand');
    return v.canDouble && d >= 5 && d <= 6 ? 'double' : 'hit';
  }
  if (h.total >= 17) return 'stand';
  if (h.total >= 13) return d <= 6 ? 'stand' : 'hit';
  if (h.total === 12) return d >= 4 && d <= 6 ? 'stand' : 'hit';
  if (h.total === 11) return v.canDouble ? 'double' : 'hit';
  if (h.total === 10) return v.canDouble && d <= 9 ? 'double' : 'hit';
  if (h.total === 9) return v.canDouble && d >= 3 && d <= 6 ? 'double' : 'hit';
  return 'hit';
}

test('blackjack with basic strategy keeps a small house edge (about 2%)', () => {
  const db = openDb();
  const u = player(db, 'Sim');
  let staked = 0, paid = 0, bjs = 0;
  const N = 15000;
  for (let i = 0; i < N; i++) {
    let v = startBlackjack(db, u.id, 1000);
    while (!v.over) v = actBlackjack(db, v.roundId, u.id, decide(v));
    staked += v.wager; paid += v.payout;
    if (v.hands[0].result === 'blackjack') { bjs++; assert.equal(v.payout, 2200); }  // 6:5
  }
  const rtp = paid / staked;
  console.log(`  blackjack RTP ${(rtp * 100).toFixed(2)}% over ${N} hands, blackjacks ${bjs}`);
  assert.ok(rtp > 0.94 && rtp < 1.005, 'rtp ' + rtp);
  assert.ok(bjs > N * 0.035 && bjs < N * 0.06, 'blackjack frequency ' + bjs);
});

test('rules: double only on two cards, split only a pair and once, results add up', () => {
  const db = openDb();
  const u = player(db, 'Rul');
  let doubled = 0, split = 0;
  for (let i = 0; i < 400; i++) {
    let v = startBlackjack(db, u.id, 500);
    if (v.over) continue;
    if (!v.canSplit) assert.throws(() => actBlackjack(db, v.roundId, u.id, 'split'), /pair/);
    if (v.canSplit) {
      v = actBlackjack(db, v.roundId, u.id, 'split'); split++;
      assert.equal(v.wager, 1000);
      if (!v.over) assert.equal(v.canSplit, false);
    }
    if (!v.over && v.hands[v.active].cards.length === 2 && v.canDouble) {
      v = actBlackjack(db, v.roundId, u.id, 'hit');
      if (!v.over && v.hands[v.active].cards.length > 2) assert.throws(() => actBlackjack(db, v.roundId, u.id, 'double'), /first two/);
    }
    while (!v.over) v = actBlackjack(db, v.roundId, u.id, 'stand');
    assert.throws(() => actBlackjack(db, v.roundId, u.id, 'hit'), /over/);
  }
  for (let i = 0; i < 200 && doubled < 3; i++) {
    const v = startBlackjack(db, u.id, 500);
    if (v.over) continue;
    const w = actBlackjack(db, v.roundId, u.id, 'double'); doubled++;
    assert.equal(w.over, true); assert.equal(w.wager, 1000); assert.equal(w.hands[0].cards.length, 3);
  }
  assert.ok(split > 0 && doubled > 0);
  const bal = db.prepare('SELECT balance FROM users WHERE id = ?').get(u.id).balance;
  assert.equal(db.prepare('SELECT SUM(amount) s FROM ledger WHERE user_id = ?').get(u.id).s, bal);
});

test('the dealer\'s hole card stays hidden until the hand is over; an open hand can be resumed', () => {
  const db = openDb();
  const u = player(db, 'Hid');
  let v;
  do { v = startBlackjack(db, u.id, 100); } while (v.over);
  assert.equal(v.dealer.cards[1], null);
  assert.equal(openBlackjack(db, u.id).roundId, v.roundId);
  assert.throws(() => startBlackjack(db, u.id, 100), /already have a blackjack round/);
  while (!v.over) v = actBlackjack(db, v.roundId, u.id, 'stand');
  assert.ok(v.dealer.cards.every((c) => c !== null));
  assert.equal(openBlackjack(db, u.id), null);
});

test('promo coins: doubles take promo first and winnings stay promo in the same share', () => {
  const db = openDb();
  const u = L.getOrCreateUser(db, 'uuid-Pro', 'Pro');
  L.attest(db, u.id, config.termsVersion);
  grantPromo(db, config, u.mc_uuid, 'Pro', 1_000_000, 'test');
  for (let i = 0; i < 200; i++) {
    let v = startBlackjack(db, u.id, 1000);
    while (!v.over) v = actBlackjack(db, v.roundId, u.id, v.canDouble && i % 2 ? 'double' : 'stand');
  }
  const x = db.prepare('SELECT balance, promo_balance FROM users WHERE id = ?').get(u.id);
  assert.equal(x.balance, x.promo_balance);                    // only promo in, so only promo out
  const l = db.prepare('SELECT SUM(amount) a, SUM(promo) p FROM ledger WHERE user_id = ?').get(u.id);
  assert.equal(l.a, x.balance); assert.equal(l.p, x.promo_balance);
});
