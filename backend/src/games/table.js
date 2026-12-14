import { config } from '../config.js';
import { newSeed, hashSeed, roll, payoutAt } from '../fair.js';
import { tx, assertCanPlay, checkWager, recordBet } from '../ledger.js';
import { colorOf, PAYOUT } from './roulette.js';
import { crashPoint, multiplierAt, msToReach } from './crash.js';
import { STATION_RE } from './jackpot.js';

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

function debit(db, u, wager, ref) {
  assertCanPlay(u);
  if (u.balance < wager) throw new Error('insufficient balance');
  db.prepare('UPDATE users SET balance = balance - ? WHERE id = ?').run(wager, u.id);
  db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'bet', ?, ?)").run(u.id, -wager, ref);
}

function newRound(db, game, station, now, status = 'betting') {
  const r = db.prepare('INSERT INTO table_rounds (game, station, status, server_seed, created_ms) VALUES (?,?,?,?,?)')
    .run(game, station, status, newSeed(), now);
  return db.prepare('SELECT * FROM table_rounds WHERE id = ?').get(Number(r.lastInsertRowid));
}

// Pay one table bet (payout may be 0) and record it. Idempotent per bet.
function settleTableBet(db, round, bet, payout, result) {
  if (bet.status !== 'open') return;
  payout = Math.min(Math.max(0, Math.floor(payout)), config.maxPayout);
  if (payout > 0) {
    db.prepare('UPDATE users SET balance = balance + ? WHERE id = ?').run(payout, bet.user_id);
    db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'win', ?, ?)").run(bet.user_id, payout, `table:${round.game}:${round.id}`);
  }
  db.prepare("UPDATE table_bets SET status = 'settled', payout = ? WHERE id = ?").run(payout, bet.id);
  recordBet(db, user(db, bet.user_id), round.game, bet.wager, payout, result, round.id, hashSeed(round.server_seed), 'table:' + round.station);
}

// Give a bet back untouched (unanswered coinflip challenge). Not a bet: no stats, no rakeback.
function refundTableBet(db, round, bet) {
  if (bet.status !== 'open') return;
  db.prepare('UPDATE users SET balance = balance + ? WHERE id = ?').run(bet.wager, bet.user_id);
  db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'refund', ?, ?)").run(bet.user_id, bet.wager, `table:${round.game}:${round.id}`);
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
    debit(db, user(db, userId), wager, 'table:roulette:' + r.id);
    db.prepare("INSERT INTO table_bets (round_id,user_id,wager,choice,status,created_ms) VALUES (?,?,?,?, 'open', ?)").run(r.id, userId, wager, color, now);
    return { roundId: r.id, ...tableView(db, station, 'roulette', userId, now) };
  });
}

function spinTableRoulette(db, r, now) {
  const n = Math.floor(roll(r.server_seed, 'roulette', r.id) * 37);
  const c = colorOf(n);
  for (const b of betsOf(db, r.id)) settleTableBet(db, r, b, b.choice === c ? b.wager * PAYOUT[c] : 0, `${n} ${c}`);
  db.prepare("UPDATE table_rounds SET status = 'done', result = ?, done_ms = ? WHERE id = ?").run(String(n), now, r.id);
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
    debit(db, user(db, userId), wager, 'table:crash:' + r.id);
    db.prepare("INSERT INTO table_bets (round_id,user_id,wager,auto,status,created_ms) VALUES (?,?,?,?, 'open', ?)")
      .run(r.id, userId, wager, auto ? Math.floor(auto * 100) / 100 : null, now);
    return { roundId: r.id, ...tableView(db, station, 'crash', userId, now) };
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
    return { multiplier: m, payout: Math.min(payoutAt(b.wager, m), config.maxPayout), balance: user(db, userId).balance };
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

export function openTableCoinflip(db, userId, station, side, wager, now = Date.now()) {
  checkStation(station); checkWager(wager);
  if (side !== 'heads' && side !== 'tails') throw new Error('pick heads or tails');
  return tx(db, () => {
    settleTables(db, now);
    if (live(db, station, 'coinflip')) throw new Error('this table already has a challenge waiting');
    const r = newRound(db, 'coinflip', station, now);
    db.prepare('UPDATE table_rounds SET starts_ms = ? WHERE id = ?').run(now + T().coinflipExpireSec * 1000, r.id);
    debit(db, user(db, userId), wager, 'table:coinflip:' + r.id);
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
    debit(db, user(db, userId), first.wager, 'table:coinflip:' + r.id);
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

// Advance every table whose time has come. Safe to call often; called by the server every second.
export function settleTables(db, now = Date.now()) {
  return tx(db, () => {
    for (const r of db.prepare("SELECT * FROM table_rounds WHERE status IN ('betting','running') AND starts_ms IS NOT NULL").all()) {
      if (r.game === 'roulette' && now >= r.starts_ms) spinTableRoulette(db, r, now);
      else if (r.game === 'crash') advanceTableCrash(db, r, now);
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
  if (!['roulette', 'crash', 'coinflip'].includes(game)) throw new Error('unknown table game');
  const r = live(db, station, game);
  const bet = (b) => ({ ...who(db, b.user_id), wager: b.wager, choice: b.choice, auto: b.auto, cashout: b.cashout, payout: b.payout, status: b.status, mine: b.user_id === viewerId });
  let round = null;
  if (r) {
    round = { id: r.id, status: r.status, seedHash: hashSeed(r.server_seed), bets: betsOf(db, r.id).map(bet) };
    if (r.status === 'betting') round.closesInMs = r.starts_ms ? Math.max(0, r.starts_ms - now) : null;
    if (r.status === 'running') { round.elapsedMs = now - r.starts_ms; round.multiplier = multiplierAt(now - r.starts_ms); round.growthPerSec = config.crash.growthPerSec; }
  }
  const lastRow = db.prepare("SELECT * FROM table_rounds WHERE station = ? AND game = ? AND status = 'done' ORDER BY id DESC LIMIT 1").get(station, game);
  const last = !lastRow ? null : { id: lastRow.id, result: lastRow.result, seed: lastRow.server_seed, seedHash: hashSeed(lastRow.server_seed),
    doneAgoMs: now - lastRow.done_ms, bets: betsOf(db, lastRow.id).map(bet) };
  const history = db.prepare("SELECT result FROM table_rounds WHERE station = ? AND game = ? AND status = 'done' ORDER BY id DESC LIMIT 8")
    .all(station, game).map((x) => x.result);
  return { station, game, round, last, history };
}

// ------------------------------------------------------------------ one game at a time

// Physical and menu games can't run at the same time for one player. These say what is still open.
export function physicalActive(db, userId) {
  return !!(db.prepare("SELECT 1 FROM rounds WHERE user_id = ? AND status = 'open' AND json_extract(state, '$.physical') = 1").get(userId)
    || db.prepare("SELECT 1 FROM table_bets b JOIN table_rounds r ON r.id = b.round_id WHERE b.user_id = ? AND b.status = 'open' AND r.status IN ('betting','running')").get(userId)
    || db.prepare("SELECT 1 FROM jackpot_entries e JOIN jackpot_rounds j ON j.id = e.round_id WHERE e.user_id = ? AND j.status = 'open' AND j.station <> 'menu'").get(userId));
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
