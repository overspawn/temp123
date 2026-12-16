// House reserve: how much real (paid) money the house holds, owes and could lose right now.
//
//   total reserve  = starting reserve + adjustments (reserve_events) + every ETH deposit credited
//   liabilities    = paid coins in player balances + rakeback and referral earnings not yet claimed
//   exposure       = the most that open bets could still pay out in paid coins
//   available      = total reserve - liabilities - exposure
//
// Everything except reserve_events is read from the tables the games already keep (users, deposits,
// rounds, table_bets, crate_battles), inside the same transaction that takes a bet, so the numbers cannot drift and
// survive restarts. Promo coins (balance.promo_balance, bet.promo) are left out everywhere: promo stakes
// add nothing to the reserve and promo winnings take nothing from it.
//
// Limits: a paid bet is refused before it is taken if, at its worst case, it would
//   - risk more than reserve.betShare of the available capital (net: payout minus its own paid stake),
//   - push a shared table round's worst case past reserve.roundShare of the available capital,
//   - leave available capital below reserve.floor, or pay more than maxPayout.
// The check runs on the bet's largest possible payout, never on its actual result, so it cannot change
// a game's odds. Crash and mines are not refused but get a top multiplier the reserve covers, shown
// before the bet (the round cashes out there). Nothing is ever paid less than it won.
import { config } from './config.js';
import { staffUuids } from './staffList.js';
import { payoutAt } from './fair.js';
import { liveTableExposure } from './games/table.js';

const one = (db, sql, ...a) => db.prepare(sql).get(...a);
const paidPart = (amount, wager, promo) => (wager > 0 ? Math.floor(amount * (wager - promo) / wager) : 0);
export { paidPart };

export class ReserveError extends Error {}
const refuse = (why) => { throw new ReserveError(why); };

// ------------------------------------------------------------------ state

export function exposure(db) {
  const solo = one(db, "SELECT COALESCE(SUM(exposure),0) e FROM rounds WHERE status = 'open'").e
    + one(db, "SELECT COALESCE(SUM(exposure),0) e FROM crate_battles WHERE status = 'open'").e   // player crate battles waiting for seats
    + one(db, "SELECT COALESCE(SUM(exposure),0) e FROM livebj_rounds WHERE status IN ('betting','playing')").e;   // live blackjack seats
  const tables = liveTableExposure(db).reduce((a, t) => a + t.worst, 0);
  return { solo, tables, total: solo + tables };
}

export function reserveState(db) {
  const start = one(db, "SELECT COALESCE(SUM(amount),0) a FROM reserve_events WHERE kind = 'initial'").a;
  const adjustments = one(db, "SELECT COALESCE(SUM(amount),0) a FROM reserve_events WHERE kind = 'adjust'").a;
  const deposits = one(db, 'SELECT COALESCE(SUM(coins),0) c FROM deposits').c;
  const u = one(db, `SELECT COALESCE(SUM(balance - promo_balance),0) paid, COALESCE(SUM(rakeback_milli),0) rb,
                     COALESCE(SUM(ref_milli),0) rf FROM users`);
  const rakebackOwed = Math.floor(u.rb / 1000), referralOwed = Math.floor(u.rf / 1000);
  const total = start + adjustments + deposits;
  const liabilities = u.paid + rakebackOwed + referralOwed;
  const ex = exposure(db);
  return { start, adjustments, deposits, total, paidBalances: u.paid, rakebackOwed, referralOwed, liabilities,
           exposure: ex.total, soloExposure: ex.solo, tableExposure: ex.tables,
           houseCapital: total - liabilities, available: total - liabilities - ex.total };
}

export const available = (db) => reserveState(db).available;

// ------------------------------------------------------------------ limits

/** Most paid coins a new stake (already taken; `paid` of it paid coins) may be able to pay out. Can be <= paid: no room. */
export function paidRoom(db, paid) {
  const before = available(db) - paid;                // capital as it was before this stake came in (taking it cut what is owed)
  return paid + Math.min(config.reserve.betShare * before, before - config.reserve.floor);
}

/** Largest gross payout a new bet may have: its paid stake is already taken. paid = its paid stake, wager = whole stake. */
export function maxCoveredPayout(db, wager, paid) {
  const cap = config.maxPayout;
  if (paid <= 0) return cap;                          // promo-only bet: the reserve is not involved
  const room = paidRoom(db, paid);
  if (room <= paid) return 0;
  return Math.min(cap, Math.floor(room * wager / paid));
}

const coins = (u) => (u / config.unitsPerCoin).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

/** Refuse a bet (inside its transaction, after its stake was taken) whose largest payout the reserve can't cover. */
export function assertCovered(db, wager, paid, grossMax) {
  if (grossMax > config.maxPayout) refuse(`the most a single bet can win is ${coins(config.maxPayout)} coins: lower your bet`);
  const max = maxCoveredPayout(db, wager, paid);
  if (grossMax > max) refuse(max > wager
    ? `the house can't cover that bet right now: lower it so it can win at most ${coins(max)} coins`
    : "the house can't cover that bet right now: try a smaller bet");
}

/** A shared table round after a bet joined it (inside the transaction, stake taken, bet inserted): refuse if this
 * bet, the round or the house is over its limit. before = available capital before the stake; gross = the bet's top payout. */
export function assertRoundCovered(db, roundId, before, gross) {
  if (gross > config.maxPayout) refuse(`the most a single bet can win is ${coins(config.maxPayout)} coins: lower your bet`);
  const st = reserveState(db);
  const t = liveTableExposure(db).find((x) => x.roundId === roundId);
  const roundNet = t ? t.worst - t.paidStakes : 0;          // the round's worst case, net of the paid stakes on it
  const added = before - st.available;                      // what this bet added to the house's worst case
  if (added > 0 && (st.available < config.reserve.floor || added > config.reserve.betShare * before))
    refuse("the house can't cover that bet right now: try a smaller bet");
  if (roundNet > 0 && roundNet > config.reserve.roundShare * (st.available + roundNet))
    refuse('this table is at its limit for this round: bet less, bet on another outcome, or wait for the next round');
}

/** Highest multiplier (2 decimals, at most `top`) the reserve covers for a bet; 0 if not even `min`. */
export function coveredMultiplier(db, wager, paid, top, min = 1.01) {
  const max = Math.min(maxCoveredPayout(db, wager, paid), config.maxPayout);
  let m = Math.min(top, Math.floor(max / wager * 100) / 100);
  while (m >= min && payoutAt(wager, m) > max) m = Math.round((m - 0.01) * 100) / 100;
  return m >= min ? m : 0;
}

// ------------------------------------------------------------------ admin changes (scripts/reserve.js only)

/** Add (or remove, if negative) house capital. key makes it apply once: the same key again is refused. */
export function adjustReserve(db, units, note, key) {
  if (!Number.isInteger(units) || units === 0) throw new Error('amount must be a non-zero whole number of units');
  note = String(note ?? '').trim();
  if (note.length < 3 || note.length > 80) throw new Error('give a note (3-80 characters)');
  key = String(key ?? '').trim();
  if (!key) throw new Error('key required');
  if (one(db, 'SELECT 1 x FROM reserve_events WHERE key = ?', key)) throw new Error(`already recorded (key ${key}): nothing changed`);
  db.prepare("INSERT INTO reserve_events (key, kind, amount, note) VALUES (?, 'adjust', ?, ?)").run(key, units, note);
  return reserveState(db);
}

// ------------------------------------------------------------------ reports (read-only)

// Paid part of a settled bet's profit for the house, in SQL (promo share of a payout = payout * promo / wager, rounded down).
const PAID_PROFIT = '(wager - promo) - (payout - (payout * promo) / wager)';

export function profit(db) {
  const win = (since) => {
    const b = one(db, `SELECT COALESCE(SUM(${PAID_PROFIT}),0) p, COALESCE(SUM(wager - promo),0) w, COUNT(*) n FROM bets
                       WHERE wager > 0 AND created_at >= datetime('now', ?)`, since);
    const bonus = one(db, "SELECT COALESCE(SUM(amount - promo),0) a FROM ledger WHERE kind = 'bonus' AND created_at >= datetime('now', ?)", since).a;
    return { betProfit: b.p, bonuses: bonus, net: b.p - bonus, paidWagered: b.w, bets: b.n };
  };
  return { day: win('-1 day'), week: win('-7 days'), month: win('-30 days'), all: win('-100 years') };
}

export function gameStats(db, since = '-30 days') {
  return db.prepare(`SELECT game, COUNT(*) bets, SUM(wager - promo) paidWagered, SUM(${PAID_PROFIT}) paidProfit,
                            SUM(wager) wagered, SUM(payout) paid, MAX(payout) biggestPayout
                     FROM bets WHERE wager > 0 AND created_at >= datetime('now', ?) GROUP BY game ORDER BY paidWagered DESC`).all(since);
}

export function depositStats(db) {
  const d = (since) => one(db, "SELECT COALESCE(SUM(coins),0) c, COUNT(*) n FROM deposits WHERE coins > 0 AND created_at >= datetime('now', ?)", since);
  return { day: d('-1 day'), week: d('-7 days'), month: d('-30 days'), all: d('-100 years'),
           depositors: one(db, 'SELECT COUNT(DISTINCT user_id) c FROM deposits WHERE coins > 0').c };
}

/** Bookkeeping checks. Returns a list of problems (empty = books balance). Read-only. */
export function reconcile(db) {
  const bad = [];
  const l = one(db, 'SELECT COALESCE(SUM(amount),0) a, COALESCE(SUM(promo),0) p FROM ledger');
  const u = one(db, 'SELECT COALESCE(SUM(balance),0) b, COALESCE(SUM(promo_balance),0) p FROM users');
  if (l.a !== u.b) bad.push(`balances (${coins(u.b)}) differ from the ledger (${coins(l.a)})`);
  if (l.p !== u.p) bad.push(`promo balances (${coins(u.p)}) differ from the ledger (${coins(l.p)})`);
  const users = one(db, `SELECT COUNT(*) n FROM users x WHERE balance != (SELECT COALESCE(SUM(amount),0) FROM ledger WHERE user_id = x.id)
                         OR promo_balance != (SELECT COALESCE(SUM(promo),0) FROM ledger WHERE user_id = x.id)`).n;
  if (users) bad.push(`${users} account(s) whose balance differs from their ledger`);
  const dep = one(db, 'SELECT COALESCE(SUM(coins),0) c FROM deposits').c;
  const ldep = one(db, "SELECT COALESCE(SUM(amount),0) a FROM ledger WHERE kind = 'deposit'").a;
  if (dep !== ldep) bad.push(`deposits (${coins(dep)}) differ from deposit ledger entries (${coins(ldep)})`);
  if (one(db, "SELECT COUNT(*) n FROM ledger WHERE kind IN ('deposit','tip') AND promo != 0").n) bad.push('deposits or tips carry promo coins');
  const staff = [...staffUuids()];
  if (staff.length) {
    const ph = staff.map(() => '?').join(',');
    const sp = one(db, `SELECT COALESCE(SUM(balance - promo_balance),0) p FROM users WHERE lower(mc_uuid) IN (${ph})`, ...staff).p;
    if (sp > 0) bad.push(`staff accounts hold ${coins(sp)} paid coins (run scripts/staff.js reset)`);
  }
  if (one(db, 'SELECT COUNT(*) n FROM users WHERE promo_balance > balance').n) bad.push('an account holds more promo than coins');
  // Paid money in = paid money out: stakes - wins - refunds on the ledger = settled bet profit + stakes still riding.
  const flow = one(db, `SELECT COALESCE(SUM(CASE WHEN kind = 'bet' THEN -(amount - promo) ELSE 0 END),0)
                             - COALESCE(SUM(CASE WHEN kind IN ('win','refund') THEN amount - promo ELSE 0 END),0) f FROM ledger`).f;
  const settled = one(db, `SELECT COALESCE(SUM(${PAID_PROFIT}),0) p FROM bets WHERE wager > 0`).p;
  const riding = one(db, "SELECT COALESCE(SUM(wager - promo),0) s FROM rounds WHERE status = 'open'").s
    + one(db, "SELECT COALESCE(SUM(wager - promo),0) s FROM table_bets WHERE status = 'open'").s
    + one(db, "SELECT COALESCE(SUM(e.amount),0) s FROM jackpot_entries e JOIN jackpot_rounds r ON r.id = e.round_id WHERE r.status = 'open'").s;
  if (flow !== settled + riding) bad.push(`paid bets don't add up: ledger ${coins(flow)} vs settled ${coins(settled)} + open ${coins(riding)}`);
  const st = reserveState(db);
  if (st.houseCapital < 0) bad.push(`house capital is negative (${coins(st.houseCapital)})`);
  return bad;
}
