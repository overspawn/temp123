import { config } from '../config.js';
import { newSeed, hashSeed, roll, payoutAt } from '../fair.js';
import { tx, assertCanPlay, checkWager, recordBet, takeWager, credit, promoShare } from '../ledger.js';
import { colorOf, PAYOUT } from './roulette.js';
import { crashPoint, multiplierAt, msToReach } from './crash.js';
import { STATION_RE } from './jackpot.js';
import { available, assertRoundCovered, coveredMultiplier, paidPart, ReserveError } from '../reserve.js';

// Physical (in-world) tables. Each station runs one shared round at a time.
//   roulette: the first bet opens a betting window; everyone's bets ride on the same spin.
//   crash:    the first bet opens a betting window; then one rocket for everyone, each player cashes out alone.
//   coinflip: player vs player. One player opens a challenge, another takes the other side.
// Provably fair: every round has its own server seed, whose hash is public while the round is open
// and which is revealed once it is over. result = roll(seed, "<game>", roundId).

const T = () => config.tables;
const user = (db, id) => db.prepare('SELECT * FROM users WHERE id = ?').get(id);
const checkStation = (s) => { if (!STATION_RE.test(String(s))) throw new Error('invalid station'); };
const live = (db, station, game) => db.prepare(
  "SELECT * FROM table_rounds WHERE station = ? AND game = ? AND status IN ('betting','running') ORDER BY id DESC LIMIT 1").get(station, game);

// Take a table wager; returns its promo part. Coinflip is player vs player, so paid coins only.
function debit(db, u, wager, ref, pvp = false) {
  assertCanPlay(u);
  return takeWager(db, u, wager, ref, { pvp });
}

function newRound(db, game, station, now, status = 'betting') {
  const r = db.prepare('INSERT INTO table_rounds (game, station, status, server_seed, created_ms) VALUES (?,?,?,?,?)')
    .run(game, station, status, newSeed(), now);
  return db.prepare('SELECT * FROM table_rounds WHERE id = ?').get(Number(r.lastInsertRowid));
}

// Pay one table bet (payout may be 0) and record it. Idempotent per bet.
function settleTableBet(db, round, bet, payout, result) {
  if (bet.status !== 'open') return;
  payout = Math.max(0, Math.floor(payout));
  credit(db, bet.user_id, payout, promoShare(payout, bet.wager, bet.promo), 'win', `table:${round.game}:${round.id}`);
  db.prepare("UPDATE table_bets SET status = 'settled', payout = ? WHERE id = ?").run(payout, bet.id);
  recordBet(db, user(db, bet.user_id), round.game, bet.wager, payout, result, round.id, hashSeed(round.server_seed), 'table:' + round.station, bet.promo);
}

// Give a bet back untouched (unanswered coinflip challenge). Not a bet: no stats, no rakeback.
function refundTableBet(db, round, bet) {
  if (bet.status !== 'open') return;
  credit(db, bet.user_id, bet.wager, bet.promo, 'refund', `table:${round.game}:${round.id}`);
  db.prepare("UPDATE table_bets SET status = 'refunded', payout = 0 WHERE id = ?").run(bet.id);
}

const betsOf = (db, roundId) => db.prepare('SELECT * FROM table_bets WHERE round_id = ? ORDER BY id').all(roundId);

// ------------------------------------------------------------------ roulette

export function betTableRoulette(db, userId, station, color, wager, now = Date.now()) {
  checkStation(station); checkWager(wager);
  if (!(color in PAYOUT)) throw new Error('bet on red, black or green');
  return tx(db, () => {
    settleTables(db, now);
    let r = live(db, station, 'roulette');
    if (!r) r = newRound(db, 'roulette', station, now);
    if (!r.starts_ms) { db.prepare('UPDATE table_rounds SET starts_ms = ? WHERE id = ?').run(now + T().rouletteBetSec * 1000, r.id); }
    const before = available(db);
    const promo = debit(db, user(db, userId), wager, 'table:roulette:' + r.id);
    db.prepare("INSERT INTO table_bets (round_id,user_id,wager,choice,status,created_ms,promo) VALUES (?,?,?,?, 'open', ?, ?)").run(r.id, userId, wager, color, now, promo);
    assertRoundCovered(db, r.id, before, wager * PAYOUT[color]);
    return { roundId: r.id, ...tableView(db, station, 'roulette', userId, now) };
  });
}

function spinTableRoulette(db, r, now) {
  const n = Math.floor(roll(r.server_seed, 'roulette', r.id) * 37);
  const c = colorOf(n);
  for (const b of betsOf(db, r.id)) settleTableBet(db, r, b, b.choice === c ? b.wager * PAYOUT[c] : 0, `${n} ${c}`);
  db.prepare("UPDATE table_rounds SET status = 'done', result = ?, done_ms = ? WHERE id = ?").run(String(n), now, r.id);
}

// ------------------------------------------------------------------ horses
// Five horses race down the five lanes of a track. Each race has a favourite and a long shot:
// win chances 32 / 25 / 19 / 14 / 10 %, shuffled across the lanes by the race's (public) number at that
// track, so the odds of the next race are known before anyone bets. Payout = (1 - edge) / chance. When betting closes, the winner and the full
// finishing order are drawn from the round's secret seed (revealed afterwards); the race then runs for
// horsesRaceSec and pays out at the finish.
export const HORSE_CHANCES = [0.32, 0.25, 0.19, 0.14, 0.10];
export function horseOdds(roundId) {
  const lanes = [0, 1, 2, 3, 4];
  let x = (roundId * 2654435761) >>> 0;
  for (let i = 4; i > 0; i--) { x = (Math.imul(x, 1103515245) + 12345) >>> 0; const j = x % (i + 1); [lanes[i], lanes[j]] = [lanes[j], lanes[i]]; }
  const chance = Array(5);
  lanes.forEach((lane, rank) => { chance[lane] = HORSE_CHANCES[rank]; });
  return chance.map((c) => ({ chance: c, multiplier: Math.floor((1 - config.edge.horses) / c * 100) / 100 }));
}

// Race number at a track: how many horse races it had before this one (or in total, for the next race).
const horseSeq = (db, station, id = null) => db.prepare(
  `SELECT COUNT(*) c FROM table_rounds WHERE station = ? AND game = 'horses'${id ? ' AND id < ?' : ''}`).get(...(id ? [station, id] : [station])).c;

function horseResult(db, r) {
  const odds = horseOdds(horseSeq(db, r.station, r.id));
  let x = roll(r.server_seed, 'horses', r.id), winner = 4;
  for (let i = 0; i < 5; i++) { if (x < odds[i].chance) { winner = i; break; } x -= odds[i].chance; }
  const rest = [0, 1, 2, 3, 4].filter((i) => i !== winner);
  for (let i = rest.length - 1; i > 0; i--) { const j = Math.floor(roll(r.server_seed, 'horses-order', r.id, i) * (i + 1)); [rest[i], rest[j]] = [rest[j], rest[i]]; }
  return [winner, ...rest];
}

export function betTableHorses(db, userId, station, lane, wager, now = Date.now()) {
  checkStation(station); checkWager(wager);
  if (!Number.isInteger(lane) || lane < 0 || lane > 4) throw new Error('pick a horse, 1 to 5');
  return tx(db, () => {
    settleTables(db, now);
    let r = live(db, station, 'horses');
    if (r && r.status === 'running') throw new Error('this race is running; bet on the next one');
    if (!r) r = newRound(db, 'horses', station, now);
    if (!r.starts_ms) db.prepare('UPDATE table_rounds SET starts_ms = ? WHERE id = ?').run(now + T().horsesBetSec * 1000, r.id);
    const before = available(db);
    const promo = debit(db, user(db, userId), wager, 'table:horses:' + r.id);
    db.prepare("INSERT INTO table_bets (round_id,user_id,wager,choice,status,created_ms,promo) VALUES (?,?,?,?, 'open', ?, ?)").run(r.id, userId, wager, String(lane), now, promo);
    assertRoundCovered(db, r.id, before, payoutAt(wager, horseOdds(horseSeq(db, station, r.id))[lane].multiplier));
    return { roundId: r.id, ...tableView(db, station, 'horses', userId, now) };
  });
}

function advanceTableHorses(db, r, now) {
  if (r.status === 'betting' && now >= r.starts_ms) {
    db.prepare("UPDATE table_rounds SET status = 'running', result = ? WHERE id = ?").run(horseResult(db, r).join(','), r.id);
    return;
  }
  if (r.status === 'running' && now >= r.starts_ms + T().horsesRaceSec * 1000) {
    const order = r.result.split(',').map(Number), odds = horseOdds(horseSeq(db, r.station, r.id));
    for (const b of betsOf(db, r.id)) {
      const lane = Number(b.choice);
      settleTableBet(db, r, b, lane === order[0] ? payoutAt(b.wager, odds[lane].multiplier) : 0, `horse ${order[0] + 1} won (${r.result})`);
    }
    db.prepare("UPDATE table_rounds SET status = 'done', done_ms = ? WHERE id = ?").run(now, r.id);
  }
}

// ------------------------------------------------------------------ crash

export function betTableCrash(db, userId, station, wager, auto = null, now = Date.now()) {
  checkStation(station); checkWager(wager);
  if (auto !== null && !(auto >= 1.01 && auto <= config.crash.maxMultiplier))
    throw new Error(`auto cash-out must be between 1.01x and ${config.crash.maxMultiplier}x`);
  return tx(db, () => {
    settleTables(db, now);
    let r = live(db, station, 'crash');
    if (r && r.status === 'running') throw new Error('this rocket is already flying; bet on the next one');
    if (!r) r = newRound(db, 'crash', station, now);
    if (db.prepare("SELECT 1 FROM table_bets WHERE round_id = ? AND user_id = ?").get(r.id, userId)) throw new Error('you are already in this round');
    if (!r.starts_ms) db.prepare('UPDATE table_rounds SET starts_ms = ? WHERE id = ?').run(now + T().crashBetSec * 1000, r.id);
    const before = available(db);
    const promo = debit(db, user(db, userId), wager, 'table:crash:' + r.id);
    // cashes out at the player's auto cash-out, or sooner at the highest multiplier the reserve covers
    const top = Math.min(coveredMultiplier(db, wager, wager - promo, Infinity, 1), config.crash.maxMultiplier);
    if (top < 1.01) throw new ReserveError("the house can't cover that bet right now: try a smaller bet");
    const cap = Math.min(auto ? Math.floor(auto * 100) / 100 : top, top);
    db.prepare("INSERT INTO table_bets (round_id,user_id,wager,auto,status,created_ms,promo) VALUES (?,?,?,?, 'open', ?, ?)")
      .run(r.id, userId, wager, cap, now, promo);
    assertRoundCovered(db, r.id, before, payoutAt(wager, cap));
    return { roundId: r.id, maxMultiplier: cap, ...tableView(db, station, 'crash', userId, now) };
  });
}

const crashOf = (r) => crashPoint(roll(r.server_seed, 'crash', r.id));

export function cashOutTableCrash(db, userId, station, now = Date.now()) {
  checkStation(station);
  return tx(db, () => {
    settleTables(db, now);
    const r = db.prepare("SELECT * FROM table_rounds WHERE station = ? AND game = 'crash' AND status = 'running' ORDER BY id DESC LIMIT 1").get(station);
    if (!r) throw new Error('no rocket is flying');
    const b = db.prepare("SELECT * FROM table_bets WHERE round_id = ? AND user_id = ? AND status = 'open'").get(r.id, userId);
    if (!b) throw new Error('you have nothing riding on this rocket');
    const crash = crashOf(r), elapsed = now - r.starts_ms;
    if (elapsed >= msToReach(crash)) throw new Error('too late, it popped');
    const m = multiplierAt(elapsed);
    db.prepare('UPDATE table_bets SET cashout = ? WHERE id = ?').run(m, b.id);
    settleTableBet(db, r, b, payoutAt(b.wager, m), `cashed ${m}x`);
    return { multiplier: m, payout: payoutAt(b.wager, m), balance: user(db, userId).balance };
  });
}

function advanceTableCrash(db, r, now) {
  const crash = crashOf(r);
  if (r.status === 'betting') {
    if (now < r.starts_ms) return;
    db.prepare("UPDATE table_rounds SET status = 'running' WHERE id = ?").run(r.id);
    r = { ...r, status: 'running' };
  }
  const elapsed = now - r.starts_ms;
  for (const b of betsOf(db, r.id)) {
    if (b.status !== 'open' || !b.auto || b.auto > crash || elapsed < msToReach(b.auto)) continue;
    db.prepare('UPDATE table_bets SET cashout = ? WHERE id = ?').run(b.auto, b.id);
    settleTableBet(db, r, b, payoutAt(b.wager, b.auto), `auto ${b.auto}x`);
  }
  if (elapsed >= msToReach(crash)) {
    for (const b of betsOf(db, r.id)) settleTableBet(db, r, b, 0, `crashed ${crash}x`);
    db.prepare("UPDATE table_rounds SET status = 'done', result = ?, done_ms = ? WHERE id = ?").run(String(crash), now, r.id);
  }
}

// ------------------------------------------------------------------ coinflip (player vs player)

export function openTableCoinflip(db, userId, station, side, wager, now = Date.now(), expireSec = T().coinflipExpireSec) {
  checkStation(station); checkWager(wager);
  if (side !== 'heads' && side !== 'tails') throw new Error('pick heads or tails');
  return tx(db, () => {
    settleTables(db, now);
    if (live(db, station, 'coinflip')) throw new Error('this table already has a challenge waiting');
    const r = newRound(db, 'coinflip', station, now);
    db.prepare('UPDATE table_rounds SET starts_ms = ? WHERE id = ?').run(now + expireSec * 1000, r.id);
    debit(db, user(db, userId), wager, 'table:coinflip:' + r.id, true);
    db.prepare("INSERT INTO table_bets (round_id,user_id,wager,choice,status,created_ms) VALUES (?,?,?,?, 'open', ?)").run(r.id, userId, wager, side, now);
    return { roundId: r.id, ...tableView(db, station, 'coinflip', userId, now) };
  });
}

export function joinTableCoinflip(db, userId, station, now = Date.now()) {
  checkStation(station);
  return tx(db, () => {
    settleTables(db, now);
    const r = live(db, station, 'coinflip');
    if (!r) throw new Error('no challenge is waiting at this table');
    const [first] = betsOf(db, r.id);
    if (first.user_id === userId) throw new Error("you can't take your own challenge");
    const side = first.choice === 'heads' ? 'tails' : 'heads';
    debit(db, user(db, userId), first.wager, 'table:coinflip:' + r.id, true);
    db.prepare("INSERT INTO table_bets (round_id,user_id,wager,choice,status,created_ms) VALUES (?,?,?,?, 'open', ?)").run(r.id, userId, first.wager, side, now);
    const result = roll(r.server_seed, 'coinflip', r.id) < 0.5 ? 'heads' : 'tails';
    const prize = Math.floor(first.wager * 2 * (1 - config.edge.coinflip));
    for (const b of betsOf(db, r.id)) settleTableBet(db, r, b, b.choice === result ? prize : 0, result);
    db.prepare("UPDATE table_rounds SET status = 'done', result = ?, done_ms = ? WHERE id = ?").run(result, now, r.id);
    return { roundId: r.id, result, ...tableView(db, station, 'coinflip', userId, now) };
  });
}

export function cancelTableCoinflip(db, userId, station, now = Date.now()) {
  checkStation(station);
  return tx(db, () => {
    const r = live(db, station, 'coinflip');
    const b = r && betsOf(db, r.id)[0];
    if (!b || b.user_id !== userId) throw new Error('you have no challenge waiting here');
    refundTableBet(db, r, b);
    db.prepare("UPDATE table_rounds SET status = 'refunded', done_ms = ? WHERE id = ?").run(now, r.id);
    return { refunded: b.wager, balance: user(db, userId).balance };
  });
}

// ------------------------------------------------------------------ settling + views

// ------------------------------------------------------------------ coinflip duels (/coinflip <player>)
// A challenge sent to one named player. It is a table coinflip on a private station "duel-<from>-<to>",
// so only that player can take it; unanswered it expires and the stake goes back. Paid coins only.
export const DUEL_SEC = 60;
const duelStation = (fromId, toId) => `duel-${fromId}-${toId}`;
function player(db, nameOrUuid) {
  const u = db.prepare('SELECT * FROM users WHERE lower(name) = lower(?) OR mc_uuid = ?').get(String(nameOrUuid ?? ''), String(nameOrUuid ?? ''));
  if (!u) throw new Error('no player by that name has joined BlockBet');
  return u;
}

export function challengeCoinflip(db, fromId, to, side, wager, now = Date.now()) {
  const rcv = player(db, to);
  if (rcv.id === fromId) throw new Error("you can't challenge yourself");
  if (rcv.locked_at || !rcv.age_verified) throw new Error("that player can't play coinflip right now");
  const out = openTableCoinflip(db, fromId, duelStation(fromId, rcv.id), side, wager, now, DUEL_SEC);
  return { ...out, to: { uuid: rcv.mc_uuid, name: rcv.name }, side, wager, expiresInMs: DUEL_SEC * 1000 };
}

export function acceptCoinflip(db, userId, from, now = Date.now()) {
  const ch = player(db, from);
  const out = joinTableCoinflip(db, userId, duelStation(ch.id, userId), now);
  const bets = betsOf(db, out.roundId);
  const win = bets.find((b) => b.choice === out.result);
  return { roundId: out.roundId, result: out.result, wager: bets[0].wager, prize: win.payout, winner: who(db, win.user_id), from: { uuid: ch.mc_uuid, name: ch.name } };
}

// Either side can call it off while it waits: the challenger cancels, the player challenged declines.
export function declineCoinflip(db, userId, other, now = Date.now()) {
  const o = player(db, other);
  return tx(db, () => {
    for (const station of [duelStation(userId, o.id), duelStation(o.id, userId)]) {
      const r = live(db, station, 'coinflip');
      if (!r) continue;
      for (const b of betsOf(db, r.id)) refundTableBet(db, r, b);
      db.prepare("UPDATE table_rounds SET status = 'refunded', done_ms = ? WHERE id = ?").run(now, r.id);
      return { ok: true, with: { uuid: o.mc_uuid, name: o.name } };
    }
    throw new Error('there is no coinflip challenge waiting between you two');
  });
}

// Advance every table whose time has come. Safe to call often; called by the server every second.
export function settleTables(db, now = Date.now()) {
  return tx(db, () => {
    for (const r of db.prepare("SELECT * FROM table_rounds WHERE status IN ('betting','running') AND starts_ms IS NOT NULL").all()) {
      if (r.game === 'roulette' && now >= r.starts_ms) spinTableRoulette(db, r, now);
      else if (r.game === 'crash') advanceTableCrash(db, r, now);
      else if (r.game === 'horses') advanceTableHorses(db, r, now);
      else if (r.game === 'coinflip' && now >= r.starts_ms) {
        for (const b of betsOf(db, r.id)) refundTableBet(db, r, b);
        db.prepare("UPDATE table_rounds SET status = 'refunded', done_ms = ? WHERE id = ?").run(now, r.id);
      }
    }
  });
}

const who = (db, id) => { const u = user(db, id); return { uuid: u.mc_uuid, name: u.name }; };

export function tableView(db, station, game, viewerId = null, now = Date.now()) {
  checkStation(station);
  if (!['roulette', 'crash', 'coinflip', 'horses'].includes(game)) throw new Error('unknown table game');
  const r = live(db, station, game);
  const bet = (b) => ({ ...who(db, b.user_id), wager: b.wager, choice: b.choice, auto: b.auto, cashout: b.cashout, payout: b.payout, status: b.status, mine: b.user_id === viewerId });
  let round = null;
  if (r) {
    round = { id: r.id, status: r.status, seedHash: hashSeed(r.server_seed), bets: betsOf(db, r.id).map(bet) };
    if (r.status === 'betting') round.closesInMs = r.starts_ms ? Math.max(0, r.starts_ms - now) : null;
    if (r.status === 'running' && game === 'crash') { round.elapsedMs = now - r.starts_ms; round.multiplier = multiplierAt(now - r.starts_ms); round.growthPerSec = config.crash.growthPerSec; }
    if (game === 'horses') {
      round.horses = horseOdds(horseSeq(db, station, r.id));
      if (r.status === 'running') { round.elapsedMs = now - r.starts_ms; round.raceMs = T().horsesRaceSec * 1000; round.order = r.result.split(',').map(Number); }
    }
  }
  const lastRow = db.prepare("SELECT * FROM table_rounds WHERE station = ? AND game = ? AND status = 'done' ORDER BY id DESC LIMIT 1").get(station, game);
  const last = !lastRow ? null : { id: lastRow.id, result: lastRow.result, seed: lastRow.server_seed, seedHash: hashSeed(lastRow.server_seed),
    doneAgoMs: now - lastRow.done_ms, bets: betsOf(db, lastRow.id).map(bet) };
  const history = db.prepare("SELECT result FROM table_rounds WHERE station = ? AND game = ? AND status = 'done' ORDER BY id DESC LIMIT 8")
    .all(station, game).map((x) => x.result);
  const next = game === 'horses' && !r ? { horses: horseOdds(horseSeq(db, station)) } : null;
  return { station, game, round, last, history, next };
}

// ------------------------------------------------------------------ one game at a time

// Physical and menu games can't run at the same time for one player. These say what is still open.
export function physicalActive(db, userId) {
  return !!(db.prepare("SELECT 1 FROM rounds WHERE user_id = ? AND status = 'open' AND json_extract(state, '$.physical') = 1").get(userId)
    || db.prepare("SELECT 1 FROM table_bets b JOIN table_rounds r ON r.id = b.round_id WHERE b.user_id = ? AND b.status = 'open' AND r.status IN ('betting','running')").get(userId)
    || db.prepare("SELECT 1 FROM jackpot_entries e JOIN jackpot_rounds j ON j.id = e.round_id WHERE e.user_id = ? AND j.status = 'open' AND j.station <> 'menu'").get(userId)
    || db.prepare("SELECT 1 FROM livebj_seats s JOIN livebj_rounds r ON r.id = s.round_id WHERE s.user_id = ? AND s.status = 'open' AND r.status IN ('betting','playing')").get(userId));
}
export function menuActive(db, userId) {
  return !!(db.prepare("SELECT 1 FROM rounds WHERE user_id = ? AND status = 'open' AND COALESCE(json_extract(state, '$.physical'), 0) = 0").get(userId)
    || db.prepare("SELECT 1 FROM jackpot_entries e JOIN jackpot_rounds j ON j.id = e.round_id WHERE e.user_id = ? AND j.status = 'open' AND j.station = 'menu'").get(userId));
}
export function assertNotPhysical(db, userId) {
  if (physicalActive(db, userId)) throw new Error('finish your game at the casino tables first');
}
export function assertNotMenu(db, userId) {
  if (menuActive(db, userId)) throw new Error('finish your game in the /casino menu first');
}

// ------------------------------------------------------------------ exposure (for the house reserve)

// Every live roulette, crash and horse round's worst case in paid coins: the most its open bets could
// pay out together (roulette and horses: the worst single result; crash: everyone at their cash-out cap),
// and the paid stakes riding on it. Coinflip tables are player vs player: the house risks nothing.
export function liveTableExposure(db) {
  const out = [];
  for (const r of db.prepare("SELECT * FROM table_rounds WHERE status IN ('betting','running') AND game IN ('roulette','crash','horses')").all()) {
    const bets = betsOf(db, r.id).filter((b) => b.status === 'open');
    if (!bets.length) continue;
    const pay = {};
    let worst = 0;
    if (r.game === 'crash') worst = bets.reduce((a, b) => a + paidPart(payoutAt(b.wager, b.auto ?? config.crash.maxMultiplier), b.wager, b.promo), 0);
    else {
      const odds = r.game === 'horses' ? horseOdds(horseSeq(db, r.station, r.id)) : null;
      for (const b of bets) {
        const gross = r.game === 'roulette' ? b.wager * PAYOUT[b.choice] : payoutAt(b.wager, odds[Number(b.choice)].multiplier);
        pay[b.choice] = (pay[b.choice] ?? 0) + paidPart(gross, b.wager, b.promo);
      }
      worst = Math.max(0, ...Object.values(pay));
    }
    out.push({ roundId: r.id, game: r.game, station: r.station, worst, paidStakes: bets.reduce((a, b) => a + b.wager - b.promo, 0) });
  }
  return out;
}
