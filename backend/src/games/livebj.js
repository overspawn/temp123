import { config } from '../config.js';
import { newSeed, hashSeed, roll, payoutAt } from '../fair.js';
import { tx, assertCanPlay, checkWager, recordBet, takeWager, credit, promoShare, tierFor } from '../ledger.js';
import { available, ReserveError } from '../reserve.js';
import { STATION_RE } from './jackpot.js';
import { hand, cardName } from './blackjack.js';

// Live blackjack: a dealer at a physical table and up to five players against the same dealer hand.
//
//   betting  the first bet opens a short betting window; anyone can take a free seat (1-5) with a bet.
//   playing  everyone gets two cards and the dealer one up, one down. Seats act in order, each with a
//            turn timer; a seat that runs out of time stands. Then the dealer plays and every seat is paid.
//
// Same rules as the single-player game (6 decks, blackjack pays 6:5 (3:2 at VIP lounge tables, bjPays 2.5), dealer hits soft 17,
// dealer peeks with an ace or ten up, double on any two cards, one split, split aces get one card).
// Tables in VIP rooms pass a minimum bet and a minimum VIP tier, checked here as well.
// Provably fair: each round has its own server seed; its hash is public while the round runs and the
// seed itself once it is over. The shoe is a Fisher-Yates shuffle driven by roll(seed, 'livebj', round, i).

const SEATS = 5, DECKS = 6, SHOE = 52 * DECKS, DRAWN = 120;
const L = () => config.liveBlackjack;
const value = (c) => Math.min(10, (c % 13) + 1);
const isBJ = (cards, split) => !split && cards.length === 2 && hand(cards).total === 21;
const checkStation = (s) => { if (!STATION_RE.test(String(s))) throw new Error('invalid station'); };
const user = (db, id) => db.prepare('SELECT * FROM users WHERE id = ?').get(id);
const refuse = (why) => { throw new ReserveError(why); };

function shoeOf(seed, id) {
  const cards = [...Array(SHOE).keys()];
  for (let i = 0; i < DRAWN; i++) {
    const j = i + Math.floor(roll(seed, 'livebj', id, i + 1) * (SHOE - i));
    [cards[i], cards[j]] = [cards[j], cards[i]];
  }
  return cards.slice(0, DRAWN);
}

const current = (db, station) => db.prepare("SELECT * FROM livebj_rounds WHERE station = ? AND status IN ('betting','playing') ORDER BY id DESC LIMIT 1").get(station);
const latest = (db, station) => db.prepare('SELECT * FROM livebj_rounds WHERE station = ? ORDER BY id DESC LIMIT 1').get(station);
const seatsOf = (db, roundId) => db.prepare('SELECT * FROM livebj_seats WHERE round_id = ? ORDER BY seat').all(roundId);
const stateOf = (r) => (r.state ? JSON.parse(r.state) : null);
const save = (db, r, s) => db.prepare('UPDATE livebj_rounds SET state = ? WHERE id = ?').run(JSON.stringify(s), r.id);

/** The most a seat can still be paid, in paid coins (every hand winning; an untouched first hand at 6:5). */
function seatExposure(seat, s, bj) {
  const hands = s?.seats?.[seat.seat]?.hands;
  const gross = hands ? hands.reduce((a, h) => a + (h.result ? 0 : payoutAt(h.bet, hands.length === 1 && h.cards.length === 2 ? bj : 2)), 0) : payoutAt(seat.wager, bj);
  return seat.wager > 0 ? Math.floor(gross * (seat.wager - seat.promo) / seat.wager) : 0;
}
function recalc(db, r, s) {
  const e = seatsOf(db, r.id).filter((x) => x.status === 'open').reduce((a, x) => a + seatExposure(x, s, r.bj_mult ?? 2.2), 0);
  db.prepare('UPDATE livebj_rounds SET exposure = ? WHERE id = ?').run(e, r.id);
}

/** Take more of a player's stake (bet, double, split) and check the house can cover what it adds. */
function stake(db, r, seat, amount, s) {
  const before = available(db);
  const promo = takeWager(db, user(db, seat.user_id), amount, 'livebj:' + r.id);
  db.prepare('UPDATE livebj_seats SET wager = wager + ?, promo = promo + ? WHERE id = ?').run(amount, promo, seat.id);
  recalc(db, r, s);
  const after = available(db);
  const added = before - after;
  if (added > 0 && (after < config.reserve.floor || added > config.reserve.betShare * before))
    refuse("the house can't cover that bet right now: try a smaller bet");
}

function checkVip(u, { minWager = 0, minTier = null } = {}) {
  if (minTier) {
    const need = config.tiers.findIndex((t) => t.name.toLowerCase() === String(minTier).toLowerCase());
    if (need < 0) throw new Error('unknown VIP tier ' + minTier);
    const wagered = u._wagered;
    if (tierFor(wagered).index < need) throw new Error(`this table is for ${config.tiers[need].name} members and up`);
  }
  return Math.max(config.minBet, Number(minWager) || 0);
}

export function betLiveBlackjack(db, userId, station, seat, wager, opts = {}, now = Date.now()) {
  checkStation(station); checkWager(wager);
  seat = Number(seat);
  if (!Number.isInteger(seat) || seat < 1 || seat > SEATS) throw new Error('pick a seat from 1 to 5');
  const bj = opts.bjPays === undefined || opts.bjPays === null ? 2.2 : Number(opts.bjPays);
  if (bj !== 2.2 && bj !== 2.5) throw new Error('blackjack pays 6:5 (2.2) or 3:2 (2.5)');
  return tx(db, () => {
    advanceLiveBlackjack(db, now);
    const u = user(db, userId);
    assertCanPlay(u);
    u._wagered = db.prepare('SELECT COALESCE(SUM(wager),0) w FROM bets WHERE user_id = ?').get(userId).w;
    const min = checkVip(u, opts);
    if (wager < min) throw new Error(`the minimum bet at this table is ${(min / config.unitsPerCoin).toFixed(2)} coins`);
    let r = current(db, station);
    if (r && r.status === 'playing') throw new Error('a hand is being played: bet on the next one');
    if (db.prepare("SELECT 1 FROM livebj_seats s JOIN livebj_rounds r ON r.id = s.round_id WHERE s.user_id = ? AND s.status = 'open' AND r.status IN ('betting','playing')").get(userId))
      throw new Error('you already have a seat at a blackjack table');
    if (r && r.bj_mult !== bj) throw new Error('this table changed its rules: bet on the next hand');
    if (!r) {
      const ins = db.prepare("INSERT INTO livebj_rounds (station, status, server_seed, created_ms, closes_ms, bj_mult) VALUES (?, 'betting', ?, ?, ?, ?)")
        .run(station, newSeed(), now, now + L().betSec * 1000, bj);
      r = db.prepare('SELECT * FROM livebj_rounds WHERE id = ?').get(Number(ins.lastInsertRowid));
    }
    if (db.prepare('SELECT 1 FROM livebj_seats WHERE round_id = ? AND seat = ?').get(r.id, seat)) throw new Error('that seat is taken');
    const ins = db.prepare("INSERT INTO livebj_seats (round_id, user_id, seat, wager, promo, status) VALUES (?,?,?,0,0,'open')").run(r.id, userId, seat);
    stake(db, r, db.prepare('SELECT * FROM livebj_seats WHERE id = ?').get(Number(ins.lastInsertRowid)), wager, null);
    return liveBlackjackView(db, station, userId, now);
  });
}

/** Leave before the cards are dealt: the bet comes back. */
export function leaveLiveBlackjack(db, userId, station, now = Date.now()) {
  return tx(db, () => {
    const r = current(db, station);
    const seat = r && seatsOf(db, r.id).find((x) => x.user_id === userId && x.status === 'open');
    if (!seat) throw new Error('you have no seat at this table');
    if (r.status !== 'betting') throw new Error('the cards are out: play your hand (it stands by itself when your time runs out)');
    credit(db, userId, seat.wager, seat.promo, 'refund', 'livebj:' + r.id);
    db.prepare('DELETE FROM livebj_seats WHERE id = ?').run(seat.id);
    if (!seatsOf(db, r.id).length) db.prepare("UPDATE livebj_rounds SET status = 'refunded', exposure = 0, done_ms = ? WHERE id = ?").run(now, r.id);
    else recalc(db, r, null);
    return liveBlackjackView(db, station, userId, now);
  });
}

function deal(db, r, now) {
  const seats = seatsOf(db, r.id);
  const s = { shoe: shoeOf(r.server_seed, r.id), pos: 0, dealer: [], seats: {}, order: seats.map((x) => x.seat), turn: 0 };
  const draw = () => s.shoe[s.pos++];
  for (const x of seats) s.seats[x.seat] = { hands: [{ cards: [draw()], bet: x.wager, done: false }], active: 0 };
  s.dealer.push(draw());
  for (const x of seats) s.seats[x.seat].hands[0].cards.push(draw());
  s.dealer.push(draw());
  const peek = value(s.dealer[0]) === 1 || value(s.dealer[0]) === 10;
  const dealerBJ = isBJ(s.dealer, false);
  for (const x of seats) { const h = s.seats[x.seat].hands[0]; if (isBJ(h.cards, false) || (peek && dealerBJ)) h.done = true; }
  db.prepare("UPDATE livebj_rounds SET status = 'playing' WHERE id = ?").run(r.id);
  r.status = 'playing';
  if (peek && dealerBJ) s.dealerBJ = true;
  nextTurn(db, r, s, now);
}

/** Move to the next hand that still has to act, or finish the round. */
function nextTurn(db, r, s, now) {
  while (s.turn < s.order.length) {
    const seat = s.seats[s.order[s.turn]];
    while (seat.active < seat.hands.length && seat.hands[seat.active].done) seat.active++;
    if (seat.active < seat.hands.length) break;
    seat.active = seat.hands.length - 1;
    s.turn++;
  }
  if (s.turn >= s.order.length) return finish(db, r, s, now);
  db.prepare('UPDATE livebj_rounds SET turn_ms = ? WHERE id = ?').run(now + L().turnSec * 1000, r.id);
  save(db, r, s);
  recalc(db, r, s);
}

function finish(db, r, s, now) {
  const draw = () => s.shoe[s.pos++];
  const anyLive = Object.values(s.seats).some((x) => x.hands.some((h) => hand(h.cards).total <= 21 && !isBJ(h.cards, x.hands.length > 1)));
  if (anyLive && !s.dealerBJ) while (true) {
    const d = hand(s.dealer);
    if (d.total < 17 || (d.total === 17 && d.soft)) s.dealer.push(draw()); else break;
  }
  const d = hand(s.dealer).total, dBJ = isBJ(s.dealer, false);
  const lines = [];
  for (const seat of seatsOf(db, r.id)) {
    const st = s.seats[seat.seat];
    const split = st.hands.length > 1;
    let pay = 0;
    for (const h of st.hands) {
      const p = hand(h.cards).total, bj = isBJ(h.cards, split);
      if (bj && dBJ) { h.result = 'push'; pay += h.bet; }
      else if (bj) { h.result = 'blackjack'; pay += payoutAt(h.bet, r.bj_mult ?? 2.2); }
      else if (p > 21) h.result = 'bust';
      else if (dBJ) h.result = 'lose';
      else if (d > 21 || p > d) { h.result = 'win'; pay += payoutAt(h.bet, 2); }
      else if (p === d) { h.result = 'push'; pay += h.bet; }
      else h.result = 'lose';
    }
    const res = st.hands.map((h) => `${h.cards.map(cardName).join(' ')}=${hand(h.cards).total} ${h.result}`).join(' | ') + ` vs ${s.dealer.map(cardName).join(' ')}=${d}`;
    credit(db, seat.user_id, pay, promoShare(pay, seat.wager, seat.promo), 'win', 'livebj:' + r.id);
    db.prepare("UPDATE livebj_seats SET status = 'settled', payout = ? WHERE id = ?").run(pay, seat.id);
    recordBet(db, user(db, seat.user_id), 'blackjack', seat.wager, pay, res, r.id, hashSeed(r.server_seed), 'table:' + r.station, seat.promo);
    lines.push(`seat ${seat.seat}: ${res}`);
  }
  s.over = true;
  db.prepare("UPDATE livebj_rounds SET status = 'done', state = ?, result = ?, exposure = 0, done_ms = ? WHERE id = ?").run(JSON.stringify(s), lines.join('\n'), now, r.id);
}

export function actLiveBlackjack(db, userId, station, action, now = Date.now()) {
  checkStation(station);
  return tx(db, () => {
    advanceLiveBlackjack(db, now);
    const r = current(db, station);
    if (!r || r.status !== 'playing') throw new Error('no hand is being played at this table');
    const s = stateOf(r);
    const seatNo = s.order[s.turn];
    const seat = seatsOf(db, r.id).find((x) => x.seat === seatNo);
    if (seat.user_id !== userId) throw new Error("it isn't your turn");
    const st = s.seats[seatNo], h = st.hands[st.active];
    const draw = () => s.shoe[s.pos++];
    const two = h.cards.length === 2;
    if (action === 'hit') {
      h.cards.push(draw());
      if (hand(h.cards).total >= 21) h.done = true;
    } else if (action === 'stand') {
      h.done = true;
    } else if (action === 'double') {
      if (!two) throw new Error('you can only double on your first two cards');
      const add = h.bet;
      h.bet *= 2; h.doubled = true;
      stake(db, r, seat, add, s);
      h.cards.push(draw()); h.done = true;
    } else if (action === 'split') {
      if (!two || st.hands.length > 1 || value(h.cards[0]) !== value(h.cards[1])) throw new Error('you can only split a pair, once');
      const aces = h.cards[0] % 13 === 0;
      const second = { cards: [h.cards.pop(), draw()], bet: h.bet, done: aces };
      h.cards.push(draw()); h.done = aces;
      st.hands.push(second);
      stake(db, r, seat, h.bet, s);
      for (const x of st.hands) if (hand(x.cards).total === 21) x.done = true;
    } else throw new Error('action must be hit, stand, double or split');
    nextTurn(db, r, s, now);
    return liveBlackjackView(db, station, userId, now);
  });
}

/** The host (a dealer at the table) closes betting now instead of waiting for the timer. */
export function dealLiveBlackjack(db, station, now = Date.now()) {
  checkStation(station);
  return tx(db, () => {
    const r = current(db, station);
    if (!r || r.status !== 'betting') throw new Error('there are no bets waiting to be dealt');
    db.prepare('UPDATE livebj_rounds SET closes_ms = ? WHERE id = ?').run(now, r.id);
    advanceLiveBlackjack(db, now);
    return liveBlackjackView(db, station, null, now);
  });
}

/** Close betting windows, stand hands whose time ran out. Called every second and before every action. */
export function advanceLiveBlackjack(db, now = Date.now()) {
  return tx(db, () => {
    for (const r of db.prepare("SELECT * FROM livebj_rounds WHERE status IN ('betting','playing')").all()) {
      if (r.status === 'betting' && now >= r.closes_ms) deal(db, r, now);
      else if (r.status === 'playing' && r.turn_ms && now >= r.turn_ms) {
        const s = stateOf(r);
        const st = s.seats[s.order[s.turn]];
        st.hands[st.active].done = true;
        st.timedOut = true;
        nextTurn(db, r, s, now);
      }
    }
  });
}

export const liveBlackjackExposure = (db) => db.prepare("SELECT COALESCE(SUM(exposure),0) e FROM livebj_rounds WHERE status IN ('betting','playing')").get().e;
export const liveBlackjackSeated = (db, userId) => !!db.prepare("SELECT 1 FROM livebj_seats s JOIN livebj_rounds r ON r.id = s.round_id WHERE s.user_id = ? AND s.status = 'open' AND r.status IN ('betting','playing')").get(userId);

export function liveBlackjackView(db, station, viewerId = null, now = Date.now()) {
  checkStation(station);
  const r = latest(db, station);
  if (!r || r.status === 'refunded') return { station, round: null, seats: SEATS, minBet: config.minBet };
  const s = stateOf(r);
  const playing = r.status === 'playing', done = r.status === 'done';
  const turnSeat = playing ? s.order[s.turn] : null;
  const seats = seatsOf(db, r.id).map((x) => {
    const u = user(db, x.user_id), st = s?.seats?.[x.seat];
    return {
      seat: x.seat, uuid: u.mc_uuid, name: u.name, wager: x.wager, payout: x.payout, mine: x.user_id === viewerId, status: x.status,
      active: st ? st.active : 0, timedOut: !!st?.timedOut,
      hands: st ? st.hands.map((h) => ({ cards: h.cards.map(cardName), ...hand(h.cards), bet: h.bet, doubled: !!h.doubled, done: !!h.done, result: h.result ?? null })) : [],
    };
  });
  const dealerCards = !s ? [] : done ? s.dealer : [s.dealer[0], null];
  const mySeat = seats.find((x) => x.mine && x.seat === turnSeat);
  const myHand = mySeat && s.seats[turnSeat].hands[s.seats[turnSeat].active];
  return {
    station, seats: SEATS,
    round: {
      blackjackPays: r.bj_mult === 2.5 ? '3:2' : '6:5',
      id: r.id, status: r.status, seedHash: hashSeed(r.server_seed), seed: done ? r.server_seed : undefined,
      closesInMs: r.status === 'betting' ? Math.max(0, r.closes_ms - now) : null,
      turn: playing ? { seat: turnSeat, hand: s.seats[turnSeat].active, msLeft: Math.max(0, r.turn_ms - now) } : null,
      doneAgoMs: done ? now - r.done_ms : null,
      dealer: { cards: dealerCards.map((c) => (c === null ? null : cardName(c))), total: hand(dealerCards.filter((c) => c !== null)).total },
      seats,
      canDouble: !!myHand && myHand.cards.length === 2,
      canSplit: !!myHand && myHand.cards.length === 2 && s.seats[turnSeat].hands.length === 1 && value(myHand.cards[0]) === value(myHand.cards[1]),
    },
  };
}
