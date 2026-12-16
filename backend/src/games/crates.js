import { config } from '../config.js';
import { roll, payoutAt, withMax, newSeed, hashSeed } from '../fair.js';
import { tx, assertCanPlay, recordBet, takeWager, credit, checkWager } from '../ledger.js';
import { assertCovered } from '../reserve.js';

// Crates: each crate holds items worth a multiple of its price. Every item has a fixed coin value and a
// fixed chance (shown in the menu); a crate returns 96% of its price on average.
//
//   solo     open 1 to 5 crates of one kind; you get the items' values.
//   bots     a battle against house bots: every seat opens the same crates, the highest total takes
//            every seat's items (ties split). Seats are alike, so your expected return is still 96%.
//   battles  the same against other players, paid coins only. The house still sells the crates:
//            each seat pays the price, the winner is paid every seat's items. Empty seats can be filled
//            with bots by the creator. Open battles are refunded after battleTimeoutSec.
//
// Provably fair: solo and bot battles use the player's own seeds (like every house game);
// a player battle has its own seed, its hash shown when it opens and the seed shown once it is done.

// [key (Minecraft item), name, multiplier, weight]
export const CRATES = {
  wood: { name: 'Wooden crate', price: 100, items: [
    ['coal', 'Coal', 0.2, 1830], ['flint', 'Flint', 0.5, 2600], ['iron_ingot', 'Iron Ingot', 0.9, 1600], ['redstone', 'Redstone', 1.3, 1100],
    ['lapis_lazuli', 'Lapis Lazuli', 2, 600], ['gold_ingot', 'Gold Ingot', 4, 250], ['emerald', 'Emerald', 10, 70], ['diamond', 'Diamond', 25, 12]] },
  iron: { name: 'Iron crate', price: 500, items: [
    ['bone', 'Bone', 0.15, 2440], ['string', 'String', 0.4, 2600], ['iron_ingot', 'Iron Ingot', 0.8, 1500], ['gold_ingot', 'Gold Ingot', 1.5, 1000],
    ['emerald', 'Emerald', 3, 450], ['diamond', 'Diamond', 8, 150], ['diamond_sword', 'Diamond Sword', 20, 40], ['golden_apple', 'Golden Apple', 50, 8]] },
  gold: { name: 'Gold crate', price: 2500, items: [
    ['gold_nugget', 'Gold Nugget', 0.1, 2230], ['gold_ingot', 'Gold Ingot', 0.3, 2500], ['golden_carrot', 'Golden Carrot', 0.7, 1500], ['golden_apple', 'Golden Apple', 1.5, 900],
    ['gold_block', 'Gold Block', 3.5, 400], ['diamond_block', 'Diamond Block', 10, 120], ['enchanted_golden_apple', 'Enchanted Golden Apple', 30, 30], ['nether_star', 'Nether Star', 100, 5]] },
  diamond: { name: 'Diamond crate', price: 10000, items: [
    ['coal', 'Coal', 0.05, 1805], ['diamond', 'Diamond', 0.2, 2500], ['diamond_pickaxe', 'Diamond Pickaxe', 0.6, 1500], ['diamond_sword', 'Diamond Sword', 1.5, 800],
    ['diamond_chestplate', 'Diamond Chestplate', 4, 350], ['diamond_block', 'Diamond Block', 12, 100], ['beacon', 'Beacon', 50, 20], ['dragon_egg', 'Dragon Egg', 250, 2]] },
};

export const MAX_OPEN = 5, MAX_ROUNDS = 10, SEATS = [2, 3, 4];

function crate(key) {
  const c = CRATES[key];
  if (!c) throw new Error('unknown crate');
  return c;
}
const totalWeight = (c) => c.items.reduce((a, it) => a + it[3], 0);
export const maxMult = (c) => Math.max(...c.items.map((it) => it[2]));
export const expected = (c) => c.items.reduce((a, it) => a + it[2] * it[3], 0) / totalWeight(c);

/** The item a roll in [0,1) lands on. */
export function pick(c, x) {
  let t = Math.floor(x * totalWeight(c));
  for (const it of c.items) { if (t < it[3]) return it; t -= it[3]; }
  return c.items[c.items.length - 1];
}
const item = (c, it) => ({ key: it[0], name: it[1], multiplier: it[2], value: payoutAt(c.price, it[2]) });

/** The menu's view of every crate: items, values and chances. */
export function cratesView() {
  return {
    maxOpen: MAX_OPEN, maxRounds: MAX_ROUNDS, seats: SEATS, battleTimeoutSec: config.crates.battleTimeoutSec,
    crates: Object.entries(CRATES).map(([key, c]) => ({
      key, name: c.name, price: c.price,
      items: c.items.map((it) => ({ ...item(c, it), chance: it[3] / totalWeight(c) })),
    })),
  };
}

function checkCount(n, max, what) {
  if (!Number.isInteger(n) || n < 1 || n > max) throw new Error(`${what} must be 1 to ${max}`);
}

// ------------------------------------------------------------------ solo
export function openCrates(key, count) {
  const c = crate(key);
  checkCount(count, MAX_OPEN, 'crates');
  return withMax(maxMult(c), (u) => {
    const items = [];
    for (let i = 0; i < count; i++) items.push(item(c, pick(c, roll(u.server_seed, u.client_seed, u.nonce, i + 1))));
    const payout = items.reduce((a, it) => a + it.value, 0);
    return { payout, items, crate: key, count, result: `${c.name} x${count}: ${items.map((it) => it.name).join(', ')}`, win: payout > c.price * count };
  });
}
export const soloWager = (key, count) => crate(key).price * count;

// ------------------------------------------------------------------ battles
/** Draw every seat's items and find the winners. draw(seat, round) -> roll in [0,1). */
function fight(c, seats, rounds, draw) {
  const pulls = [];
  for (let s = 0; s < seats; s++) {
    const row = [];
    for (let r = 0; r < rounds; r++) row.push(item(c, pick(c, draw(s, r))));
    pulls.push(row);
  }
  const totals = pulls.map((row) => row.reduce((a, it) => a + it.value, 0));
  const best = Math.max(...totals);
  const winners = totals.map((t, i) => (t === best ? i : -1)).filter((i) => i >= 0);
  const pot = totals.reduce((a, b) => a + b, 0);
  return { pulls, totals, winners, pot, share: Math.floor(pot / winners.length) };
}

function checkBattle(key, seats, rounds) {
  const c = crate(key);
  if (!SEATS.includes(seats)) throw new Error('battles have 2, 3 or 4 seats');
  checkCount(rounds, MAX_ROUNDS, 'rounds');
  return c;
}

/** A battle against house bots, settled at once. You are seat 0. */
export function botBattle(key, seats, rounds) {
  const c = checkBattle(key, seats, rounds);
  return withMax(maxMult(c) * seats, (u) => {
    const f = fight(c, seats, rounds, (s, r) => roll(u.server_seed, u.client_seed, u.nonce, 1 + s * rounds + r));
    const won = f.winners.includes(0);
    return { payout: won ? f.share : 0, crate: key, seats, rounds, ...f, win: won,
             result: `${c.name} battle ${seats} seats x${rounds}: ${f.totals.join('/')}${won ? (f.winners.length > 1 ? ' tie' : ' won') : ' lost'}` };
  });
}
export const battleCost = (key, rounds) => crate(key).price * rounds;

// Player battles -------------------------------------------------------------
const seatsOf = (db, id) => db.prepare(`SELECT s.seat, s.user_id, u.name, u.mc_uuid uuid FROM crate_battle_seats s
  LEFT JOIN users u ON u.id = s.user_id WHERE s.battle_id = ? ORDER BY s.seat`).all(id);

export function createBattle(db, userId, key, seats, rounds, now = Date.now()) {
  const c = checkBattle(key, seats, rounds);
  const cost = c.price * rounds;
  checkWager(cost);
  return tx(db, () => {
    expireBattles(db, now);
    const u = db.prepare('SELECT * FROM users WHERE id = ?').get(userId);
    assertCanPlay(u);
    if (db.prepare("SELECT 1 FROM crate_battles WHERE creator_id = ? AND status = 'open'").get(userId)) throw new Error('you already have an open battle');
    // every seat pays the house for its crates; the winner is paid every seat's items. Worst case for the
    // house: every item of every seat is the top prize. Checked now, as if the creator paid it all alone.
    const worst = payoutAt(cost * seats, maxMult(c));
    const r = db.prepare(`INSERT INTO crate_battles (creator_id, crate, seats, rounds, cost, status, server_seed, created_ms, exposure)
                          VALUES (?,?,?,?,?, 'open', ?,?,?)`).run(userId, key, seats, rounds, cost, newSeed(), now, 0);
    const id = Number(r.lastInsertRowid);
    takeWager(db, u, cost, 'battle:' + id, { pvp: true });   // paid coins only: the prize can go to another player
    assertCovered(db, cost, cost, worst);
    db.prepare('UPDATE crate_battles SET exposure = ? WHERE id = ?').run(worst, id);
    db.prepare('INSERT INTO crate_battle_seats (battle_id, seat, user_id) VALUES (?,0,?)').run(id, userId);
    return battleView(db, id);
  });
}

export function joinBattle(db, userId, id, now = Date.now()) {
  return tx(db, () => {
    expireBattles(db, now);
    const b = db.prepare("SELECT * FROM crate_battles WHERE id = ? AND status = 'open'").get(id);
    if (!b) throw new Error('that battle is no longer open');
    const taken = seatsOf(db, id);
    if (taken.some((s) => s.user_id === userId)) throw new Error('you are already in this battle');
    const u = db.prepare('SELECT * FROM users WHERE id = ?').get(userId);
    assertCanPlay(u);
    takeWager(db, u, b.cost, 'battle:' + id, { pvp: true });
    db.prepare('INSERT INTO crate_battle_seats (battle_id, seat, user_id) VALUES (?,?,?)').run(id, taken.length, userId);
    if (taken.length + 1 >= b.seats) runBattle(db, id, now);
    return battleView(db, id);
  });
}

/** The creator fills the empty seats with house bots and the battle runs. */
export function fillWithBots(db, userId, id, now = Date.now()) {
  return tx(db, () => {
    const b = db.prepare("SELECT * FROM crate_battles WHERE id = ? AND status = 'open'").get(id);
    if (!b) throw new Error('that battle is no longer open');
    if (b.creator_id !== userId) throw new Error('only the player who opened the battle can call bots');
    const n = seatsOf(db, id).length;
    for (let s = n; s < b.seats; s++) db.prepare('INSERT INTO crate_battle_seats (battle_id, seat, user_id) VALUES (?,?,NULL)').run(id, s);
    runBattle(db, id, now);
    return battleView(db, id);
  });
}

export function cancelBattle(db, userId, id, now = Date.now()) {
  return tx(db, () => {
    const b = db.prepare("SELECT * FROM crate_battles WHERE id = ? AND status = 'open'").get(id);
    if (!b) throw new Error('that battle is no longer open');
    if (b.creator_id !== userId) throw new Error('only the player who opened the battle can cancel it');
    refundBattle(db, b, now);
    return battleView(db, id);
  });
}

function refundBattle(db, b, now) {
  for (const s of seatsOf(db, b.id)) if (s.user_id) credit(db, s.user_id, b.cost, 0, 'refund', 'battle:' + b.id);
  db.prepare("UPDATE crate_battles SET status = 'refunded', exposure = 0, done_ms = ? WHERE id = ?").run(now, b.id);
}

/** Refund open battles nobody filled in time. Safe to call often. */
export function expireBattles(db, now = Date.now()) {
  const old = db.prepare("SELECT * FROM crate_battles WHERE status = 'open' AND created_ms < ?").all(now - config.crates.battleTimeoutSec * 1000);
  for (const b of old) tx(db, () => refundBattle(db, b, now));
  return old.length;
}

function runBattle(db, id, now) {
  const b = db.prepare('SELECT * FROM crate_battles WHERE id = ?').get(id);
  const c = CRATES[b.crate];
  const seats = seatsOf(db, id);
  const f = fight(c, b.seats, b.rounds, (s, r) => roll(b.server_seed, 'battle', id, 1 + s * b.rounds + r));
  for (const s of seats) {
    if (!s.user_id) continue;
    const won = f.winners.includes(s.seat);
    if (won) credit(db, s.user_id, f.share, 0, 'win', 'battle:' + id);
    const u = db.prepare('SELECT * FROM users WHERE id = ?').get(s.user_id);
    recordBet(db, u, 'crates', b.cost, won ? f.share : 0, `battle ${id} seat ${s.seat + 1}: ${f.totals.join('/')}`, id, hashSeed(b.server_seed), 'battle');
  }
  db.prepare("UPDATE crate_battles SET status = 'done', exposure = 0, done_ms = ?, result = ? WHERE id = ?").run(now, JSON.stringify(f), id);
}

export function battleView(db, id) {
  const b = db.prepare('SELECT * FROM crate_battles WHERE id = ?').get(id);
  if (!b) throw new Error('no such battle');
  const seats = seatsOf(db, id).map((s) => ({ seat: s.seat, bot: !s.user_id, name: s.user_id ? s.name : 'Bot', uuid: s.uuid ?? null }));
  const done = b.status === 'done';
  return {
    id: b.id, crate: b.crate, seats: b.seats, rounds: b.rounds, cost: b.cost, status: b.status,
    creator: seatsOf(db, id)[0]?.name ?? null, players: seats, seedHash: hashSeed(b.server_seed),
    seed: done || b.status === 'refunded' ? b.server_seed : null,
    result: done ? JSON.parse(b.result) : null, createdMs: b.created_ms, doneMs: b.done_ms,
  };
}

export function battlesView(db, now = Date.now()) {
  expireBattles(db, now);
  const open = db.prepare("SELECT id FROM crate_battles WHERE status = 'open' ORDER BY id").all().map((r) => battleView(db, r.id));
  const recent = db.prepare("SELECT id FROM crate_battles WHERE status = 'done' ORDER BY id DESC LIMIT 5").all().map((r) => battleView(db, r.id));
  return { open, recent };
}

export const openBattleExposure = (db) => db.prepare("SELECT COALESCE(SUM(exposure),0) e FROM crate_battles WHERE status = 'open'").get().e;
