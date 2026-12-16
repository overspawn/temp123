// Tips between players. Paid coins only (never promo coins), with guardrails against selling coins
// and against emptying a hacked account in one go. Every tip is in the tips table and the ledger.
import { config } from './config.js';
import { tx, assertCanPlay, paidBalance, tippable, stats, isStaff } from './ledger.js';

const T = () => config.tips;

export function tip(db, fromId, to, amount, now = Date.now()) {
  if (!T().enabled) throw new Error('tips are turned off');
  if (!Number.isInteger(amount) || amount < T().min) throw new Error(`the smallest tip is ${(T().min / config.unitsPerCoin).toFixed(2)} coins`);
  return tx(db, () => {
    const from = db.prepare('SELECT * FROM users WHERE id = ?').get(fromId);
    assertCanPlay(from);
    const rcv = db.prepare('SELECT * FROM users WHERE lower(name) = lower(?) OR mc_uuid = ?').get(String(to ?? ''), String(to ?? ''));
    if (!rcv) throw new Error('no player by that name has joined BlockBet');
    if (rcv.id === from.id) throw new Error('you cannot tip yourself');
    if (isStaff(from) || isStaff(rcv)) throw new Error('staff accounts play with staff coins only: they cannot send or receive tips');
    if (rcv.locked_at || !rcv.age_verified) throw new Error('that player cannot receive tips');
    if (stats(db, from.id).deposited <= 0) throw new Error('tips unlock after your first deposit');
    const first = db.prepare('SELECT MIN(created_at) t FROM attestations WHERE user_id = ?').get(from.id).t;
    const since = first ? Date.parse(first.replace(' ', 'T') + 'Z') : now;
    if (now - since < T().minAccountAgeMs) throw new Error(`tips unlock ${Math.round(T().minAccountAgeMs / 3_600_000)} hours after you first joined`);
    const sent = db.prepare('SELECT COALESCE(SUM(amount),0) s FROM tips WHERE from_user = ? AND created_ms > ?').get(from.id, now - 86_400_000).s;
    if (sent + amount > T().dailyMax)
      throw new Error(`you can tip up to ${(T().dailyMax / config.unitsPerCoin).toFixed(2)} coins a day (${((T().dailyMax - sent) / config.unitsPerCoin).toFixed(2)} left today)`);
    if (paidBalance(from) < amount)
      throw new Error(from.balance >= amount ? 'promo coins cannot be tipped: not enough paid coins' : 'insufficient balance');
    if (tippable(from) < amount)
      throw new Error(`${(from.tip_lock / config.unitsPerCoin).toFixed(2)} coins of rakeback must be wagered before they can be tipped`);
    const r = db.prepare('INSERT INTO tips (from_user, to_user, amount, created_ms) VALUES (?,?,?,?)').run(from.id, rcv.id, amount, now);
    const ref = 'tip:' + Number(r.lastInsertRowid);
    db.prepare('UPDATE users SET balance = balance - ? WHERE id = ?').run(amount, from.id);
    db.prepare('UPDATE users SET balance = balance + ? WHERE id = ?').run(amount, rcv.id);
    db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'tip', ?, ?)").run(from.id, -amount, ref);
    db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'tip', ?, ?)").run(rcv.id, amount, ref);
    return { amount, to: rcv.name, toUuid: rcv.mc_uuid, balance: from.balance - amount, sentToday: sent + amount };
  });
}
