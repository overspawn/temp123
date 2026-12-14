import { stats, tierFor } from './ledger.js';

// READ-ONLY views for the owners. Nothing in this file writes to the database, and the
// API only exposes these as GET routes (enforced by test/no-withdrawal.test.js).

export function findUser(db, name) {
  const u = db.prepare('SELECT * FROM users WHERE lower(name) = lower(?) OR mc_uuid = ?').get(name, name);
  if (!u) throw new Error('player not found');
  return u;
}

export function adminUser(db, name) {
  const u = findUser(db, name);
  const s = stats(db, u.id);
  const wei = db.prepare('SELECT wei FROM deposits WHERE user_id = ?').all(u.id).reduce((a, d) => a + BigInt(d.wei), 0n);
  return {
    name: u.name, uuid: u.mc_uuid, balance: u.balance, ...s, depositedWei: String(wei), tier: tierFor(s.wagered).name,
    attestedAt: u.attested_at, locked: !!u.locked_at, lockedAt: u.locked_at, lockReason: u.lock_reason,
    depositAddress: u.deposit_address, rakebackPending: Math.floor(u.rakeback_milli / 1000),
    recentBets: db.prepare('SELECT game, wager, payout, result, created_at FROM bets WHERE user_id = ? ORDER BY id DESC LIMIT 8').all(u.id),
    recentDeposits: db.prepare('SELECT tx_hash, wei, coins, created_at FROM deposits WHERE user_id = ? ORDER BY rowid DESC LIMIT 5').all(u.id),
  };
}

export function adminStats(db) {
  const one = (sql) => db.prepare(sql).get();
  const wei = db.prepare('SELECT wei FROM deposits').all().reduce((a, d) => a + BigInt(d.wei), 0n);
  return {
    players: one('SELECT COUNT(*) c FROM users').c,
    depositors: one('SELECT COUNT(DISTINCT user_id) c FROM deposits WHERE coins > 0').c,
    depositedCoins: one('SELECT COALESCE(SUM(coins),0) c FROM deposits').c,
    depositedWei: String(wei),
    wagered: one('SELECT COALESCE(SUM(wager),0) c FROM bets').c,
    houseProfit: one('SELECT COALESCE(SUM(wager - payout),0) c FROM bets').c,
    bonusesPaid: one("SELECT COALESCE(SUM(amount),0) c FROM ledger WHERE kind = 'bonus'").c,
    coinsOutstanding: one('SELECT COALESCE(SUM(balance),0) c FROM users').c,
    openRounds: one("SELECT COUNT(*) c FROM rounds WHERE status = 'open'").c,
    lockedAccounts: one('SELECT COUNT(*) c FROM users WHERE locked_at IS NOT NULL').c,
  };
}

export function adminLocked(db) {
  return db.prepare('SELECT name, mc_uuid uuid, balance, lock_reason reason, locked_at FROM users WHERE locked_at IS NOT NULL ORDER BY locked_at DESC LIMIT 50').all();
}
