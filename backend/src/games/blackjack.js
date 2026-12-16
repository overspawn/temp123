import { payoutAt, roll } from '../fair.js';
import { ReserveError } from '../reserve.js';
import { openRound, getRound, saveRoundState, settleRound, addToRound, tx } from '../ledger.js';

// Blackjack against the house. Rules (about 2% house edge with good play):
//   6 decks, blackjack pays 6:5, dealer hits soft 17, dealer peeks for blackjack with an ace or ten up,
//   double on any first two cards (also after a split), one split (two hands), split aces get one card each,
//   no insurance, no surrender. A split hand's 21 is not a blackjack.
// Provably fair: the shoe for each hand is a Fisher-Yates shuffle of 312 cards driven by the player's
// seeds and nonce, exactly like the mine positions in mines. Only the first 40 cards can ever be used.

const DECKS = 6, SHOE = 52 * DECKS, DRAWN = 40;
const RANKS = ['A', '2', '3', '4', '5', '6', '7', '8', '9', '10', 'J', 'Q', 'K'];
const SUITS = ['S', 'H', 'D', 'C'];

export const cardName = (c) => RANKS[c % 13] + SUITS[Math.floor(c / 13) % 4];
const value = (c) => Math.min(10, (c % 13) + 1);           // ace = 1 here; hand() adds 10 when it helps

export function shoe(u) {
  const cards = [...Array(SHOE).keys()];
  for (let i = 0; i < DRAWN; i++) {
    const j = i + Math.floor(roll(u.server_seed, u.client_seed, u.nonce, i + 1) * (SHOE - i));
    [cards[i], cards[j]] = [cards[j], cards[i]];
  }
  return cards.slice(0, DRAWN);
}

export function hand(cards) {
  let total = 0, aces = 0;
  for (const c of cards) { total += value(c); if (c % 13 === 0) aces++; }
  const soft = aces > 0 && total + 10 <= 21;
  return { total: soft ? total + 10 : total, soft };
}
const isBlackjack = (cards, split) => !split && cards.length === 2 && hand(cards).total === 21;

function view(r, extra = {}) {
  const s = r.state, over = r.status !== 'open' || s.over;
  const dealer = over ? s.dealer : [s.dealer[0], null];
  const cur = s.hands[s.active];
  const can = !over && cur && !cur.done;
  return {
    roundId: r.id, wager: r.wager, physical: !!s.physical, active: s.active, over: !!over,
    hands: s.hands.map((h) => ({ cards: h.cards.map(cardName), ...hand(h.cards), bet: h.bet, done: h.done, doubled: !!h.doubled, result: h.result ?? null })),
    dealer: { cards: dealer.map((c) => (c === null ? null : cardName(c))), total: hand(dealer.filter((c) => c !== null)).total },
    canHit: !!can, canStand: !!can, canDouble: !!can && cur.cards.length === 2,
    canSplit: !!can && s.hands.length === 1 && cur.cards.length === 2 && value(cur.cards[0]) === value(cur.cards[1]),
    ...extra,
  };
}

const draw = (s) => s.shoe[s.pos++];

// Dealer plays out and every hand is settled. Returns the total payout.
function finish(db, r) {
  const s = r.state;
  const live = s.hands.some((h) => hand(h.cards).total <= 21);
  if (live) while (true) {
    const d = hand(s.dealer);
    if (d.total < 17 || (d.total === 17 && d.soft)) s.dealer.push(draw(s)); else break;
  }
  const d = hand(s.dealer).total;
  let payout = 0;
  for (const h of s.hands) {
    const p = hand(h.cards).total;
    if (p > 21) h.result = 'bust';
    else if (d > 21 || p > d) { h.result = 'win'; payout += payoutAt(h.bet, 2); }
    else if (p === d) { h.result = 'push'; payout += h.bet; }
    else h.result = 'lose';
  }
  s.over = true;
  const res = s.hands.map((h) => `${h.cards.map(cardName).join(' ')}=${hand(h.cards).total} ${h.result}`).join(' | ') + ` vs ${s.dealer.map(cardName).join(' ')}=${d}`;
  const out = settleRound(db, r.id, payout, res, s);
  return { payout: out.payout, balance: out.balance };
}

// physical = played at an in-world blackjack table instead of the /blackjack menu (same game, same odds).
export function startBlackjack(db, userId, wager, physical = false) {
  return tx(db, () => {
    const o = openRound(db, userId, 'blackjack', wager, (u, cover) => {
      if (cover < 2.2) throw new ReserveError("the house can't cover that bet right now: try a smaller bet");
      const s = { maxMult: 2.2, shoe: shoe(u), pos: 0, hands: [], dealer: [], active: 0, ...(physical ? { physical: 1 } : {}) };
      const p = [draw(s)]; s.dealer.push(draw(s)); p.push(draw(s)); s.dealer.push(draw(s));
      s.hands.push({ cards: p, bet: wager, done: false });
      return s;
    });
    const r = getRound(db, o.roundId);
    const s = r.state, p = s.hands[0];
    const pBJ = isBlackjack(p.cards, false), dBJ = isBlackjack(s.dealer, false);
    const peek = value(s.dealer[0]) === 1 || value(s.dealer[0]) === 10;
    if (pBJ || (dBJ && peek)) {
      // decided on the deal: blackjack pays 6:5, both blackjack is a push
      p.done = true; s.over = true;
      p.result = pBJ && dBJ ? 'push' : pBJ ? 'blackjack' : 'lose';
      const pay = p.result === 'push' ? wager : p.result === 'blackjack' ? payoutAt(wager, 2.2) : 0;
      const out = settleRound(db, r.id, pay, `${p.cards.map(cardName).join(' ')} ${p.result} vs ${s.dealer.map(cardName).join(' ')}`, s);
      return view({ ...r, status: 'settled' }, { payout: out.payout, balance: out.balance });
    }
    return view(r, { balance: o.balance });
  });
}

export function openBlackjack(db, userId, physical = false) {
  const r = db.prepare("SELECT id FROM rounds WHERE user_id = ? AND game = 'blackjack' AND status = 'open' AND COALESCE(json_extract(state, '$.physical'), 0) = ?").get(userId, physical ? 1 : 0);
  return r ? view(getRound(db, r.id)) : null;
}

export function actBlackjack(db, roundId, userId, action) {
  return tx(db, () => {
    const r = getRound(db, roundId, userId);
    if (r.status !== 'open') throw new Error('this hand is over');
    const v = view(r), s = r.state, h = s.hands[s.active];
    if (action === 'hit') {
      if (!v.canHit) throw new Error('you cannot hit now');
      h.cards.push(draw(s));
      if (hand(h.cards).total >= 21) h.done = true;
    } else if (action === 'stand') {
      if (!v.canStand) throw new Error('you cannot stand now');
      h.done = true;
    } else if (action === 'double') {
      if (!v.canDouble) throw new Error('you can only double on your first two cards');
      addToRound(db, r, h.bet, 'blackjack', 2 * (s.hands.reduce((a, x) => a + x.bet, 0) + h.bet));
      h.bet *= 2; h.doubled = true;
      h.cards.push(draw(s)); h.done = true;
    } else if (action === 'split') {
      if (!v.canSplit) throw new Error('you can only split a pair, once');
      addToRound(db, r, h.bet, 'blackjack', 2 * (s.hands.reduce((a, x) => a + x.bet, 0) + h.bet));
      const aces = h.cards[0] % 13 === 0;
      const second = { cards: [h.cards.pop(), draw(s)], bet: h.bet, done: aces };
      h.cards.push(draw(s)); h.done = aces;
      s.hands.push(second); s.split = true;
      for (const x of s.hands) if (hand(x.cards).total === 21) x.done = true;
    } else throw new Error('action must be hit, stand, double or split');
    while (s.active < s.hands.length && s.hands[s.active].done) s.active++;
    if (s.active >= s.hands.length) {
      s.active = s.hands.length - 1;
      const out = finish(db, r);
      return view({ ...r, status: 'settled' }, out);
    }
    saveRoundState(db, r.id, s);
    return view(r);
  });
}
