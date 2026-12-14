import { config } from '../config.js';
import { newSeed, hashSeed, roll } from '../fair.js';
import { tx, assertCanPlay, checkWager, recordBet } from '../ledger.js';

// Shared pot. Each player's chance = their coins / pot. When a second player joins, a
// countdown starts; the winner gets the pot minus the house cut. If nobody else joins
// within the refund window, entries are returned.
// Provably fair: the round's seed hash is public while it runs; the seed is revealed after.
// roll = HMAC(seed, "jackpot:<roundId>"); winning ticket = floor(roll * pot).

// Each station has its own pot. 'menu' is the /jackpot menu; physical jackpot stations use their station id.
export const STATION_RE = /^[a-z0-9_-]{1,32}$/;
function current(db, now = Date.now(), station = 'menu') {
  const q = "SELECT * FROM jackpot_rounds WHERE status = 'open' AND station = ? ORDER BY id DESC LIMIT 1";
  let r = db.prepare(q).get(station);
  if (!r) {
    db.prepare("INSERT INTO jackpot_rounds (status, server_seed, created_ms, station) VALUES ('open', ?, ?, ?)").run(newSeed(), now, station);
    r = db.prepare(q).get(station);
  }
  return r;
}

const entriesOf = (db, roundId) => db.prepare(`
  SELECT e.user_id, u.mc_uuid uuid, u.name, SUM(e.amount) amount, MIN(e.id) first
  FROM jackpot_entries e JOIN users u ON u.id = e.user_id WHERE e.round_id = ? GROUP BY e.user_id ORDER BY first`).all(roundId);

export function joinJackpot(db, userId, amount, now = Date.now(), station = 'menu') {
  checkWager(amount);
  if (!STATION_RE.test(station)) throw new Error('invalid station');
  return tx(db, () => {
    settleJackpot(db, now);
    const u = db.prepare('SELECT * FROM users WHERE id = ?').get(userId);
    assertCanPlay(u);
    if (u.balance < amount) throw new Error('insufficient balance');
    const r = current(db, now, station);
    db.prepare('UPDATE users SET balance = balance - ? WHERE id = ?').run(amount, userId);
    db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'bet', ?, ?)").run(userId, -amount, 'jackpot:' + r.id);
    db.prepare('INSERT INTO jackpot_entries (round_id,user_id,amount,created_ms) VALUES (?,?,?,?)').run(r.id, userId, amount, now);
    db.prepare('UPDATE jackpot_rounds SET pot = pot + ? WHERE id = ?').run(amount, r.id);
    if (!r.ends_ms && entriesOf(db, r.id).length >= 2)
      db.prepare('UPDATE jackpot_rounds SET ends_ms = ? WHERE id = ?').run(now + config.jackpot.countdownSec * 1000, r.id);
    return { roundId: r.id, balance: u.balance - amount, ...jackpotView(db, now, station) };
  });
}

// Draw or refund every pot that is due. Safe to call often.
export function settleJackpot(db, now = Date.now()) {
  let out = null;
  for (const { id } of db.prepare("SELECT id FROM jackpot_rounds WHERE status = 'open'").all()) out = settleJackpotRound(db, id, now) ?? out;
  return out;
}

function settleJackpotRound(db, roundId, now) {
  return tx(db, () => {
    const r = db.prepare("SELECT * FROM jackpot_rounds WHERE id = ? AND status = 'open'").get(roundId);
    if (!r) return null;
    const entries = entriesOf(db, r.id);
    if (r.ends_ms && now >= r.ends_ms) {
      const x = roll(r.server_seed, 'jackpot', r.id);
      let ticket = Math.floor(x * r.pot), winner = entries[entries.length - 1];
      for (const e of entries) { if (ticket < e.amount) { winner = e; break; } ticket -= e.amount; }
      const payout = Math.floor(r.pot * (1 - config.edge.jackpot));
      db.prepare('UPDATE users SET balance = balance + ? WHERE id = ?').run(payout, winner.user_id);
      db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'win', ?, ?)").run(winner.user_id, payout, 'jackpot:' + r.id);
      db.prepare("UPDATE jackpot_rounds SET status='done', winner_user_id=?, payout=?, roll=?, drawn_ms=? WHERE id=?")
        .run(winner.user_id, payout, x, now, r.id);
      for (const e of entries) {
        const u = db.prepare('SELECT * FROM users WHERE id = ?').get(e.user_id);
        recordBet(db, u, 'jackpot', e.amount, e.user_id === winner.user_id ? payout : 0,
          `round ${r.id}: ${e.amount}/${r.pot}`, r.id, hashSeed(r.server_seed), 'jackpot');
      }
      return { drawn: r.id };
    }
    if (!r.ends_ms && entries.length === 1 && now - Math.min(...db.prepare('SELECT created_ms c FROM jackpot_entries WHERE round_id = ?').all(r.id).map((x) => x.c)) >= config.jackpot.refundAfterSec * 1000) {
      const e = entries[0];
      db.prepare('UPDATE users SET balance = balance + ? WHERE id = ?').run(e.amount, e.user_id);
      db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'refund', ?, ?)").run(e.user_id, e.amount, 'jackpot:' + r.id);
      db.prepare("UPDATE jackpot_rounds SET status='refunded', drawn_ms=? WHERE id=?").run(now, r.id);
      return { refunded: r.id };
    }
    return null;
  });
}

export function jackpotView(db, now = Date.now(), station = 'menu') {
  const r = current(db, now, station);
  const last = db.prepare(`SELECT j.*, u.name winner_name, u.mc_uuid winner_uuid FROM jackpot_rounds j
                           LEFT JOIN users u ON u.id = j.winner_user_id WHERE j.status = 'done' AND j.station = ? ORDER BY j.id DESC LIMIT 1`).get(station);
  return {
    round: {
      id: r.id, pot: r.pot, seedHash: hashSeed(r.server_seed),
      endsInMs: r.ends_ms ? Math.max(0, r.ends_ms - now) : null,
      entries: entriesOf(db, r.id).map((e) => ({ uuid: e.uuid, name: e.name, amount: e.amount, chance: r.pot ? e.amount / r.pot : 0 })),
    },
    last: !last ? null : { id: last.id, pot: last.pot, payout: last.payout, winner: last.winner_name, winnerUuid: last.winner_uuid,
                    winnerStake: db.prepare('SELECT COALESCE(SUM(amount),0) s FROM jackpot_entries WHERE round_id = ? AND user_id = ?').get(last.id, last.winner_user_id).s,
                    seed: last.server_seed, seedHash: hashSeed(last.server_seed), roll: last.roll },
  };
}
