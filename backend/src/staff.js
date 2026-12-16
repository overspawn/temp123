// Staff accounts (STAFF_UUIDS in backend.env): advertising and testing. Not reachable from the API, the plugin or any
// command in game: only scripts/staff.js calls resetStaff, run as root on the server, so a hacked admin Minecraft
// account can't use it.
// A reset leaves each staff account holding exactly STAFF_BALANCE staff coins. Staff coins are promo coins: house
// games only, never tipped, winnings stay promo, and the reserve never counts them. Any paid coins the account held
// are removed (staff never hold ETH-backed coins), and so are unclaimed rakeback and referral earnings.
import { getOrCreateUser, tx } from './ledger.js';

export function resetStaff(db, cfg) {
  const out = [];
  for (const uuid of cfg.staff) {
    try {
      out.push(tx(db, () => {
        const u = getOrCreateUser(db, uuid);
        if (db.prepare("SELECT COUNT(*) n FROM ledger WHERE user_id = ? AND kind = 'deposit'").get(u.id).n)
          throw new Error('this account has deposited ETH, so its coins are real: not reset (take it off STAFF_UUIDS)');
        const open = db.prepare("SELECT COUNT(*) n FROM rounds WHERE user_id = ? AND status = 'open'").get(u.id).n
          + db.prepare("SELECT COUNT(*) n FROM table_bets WHERE user_id = ? AND status = 'open'").get(u.id).n
          + db.prepare(`SELECT COUNT(*) n FROM jackpot_entries e JOIN jackpot_rounds r ON r.id = e.round_id
                        WHERE e.user_id = ? AND r.status = 'open'`).get(u.id).n;
        if (open) throw new Error('a bet is still running on this account: try again in a minute');
        const target = cfg.staffBalance;
        const amount = target - u.balance, promo = target - u.promo_balance;
        db.prepare('UPDATE users SET balance = balance + ?, promo_balance = promo_balance + ?, rakeback_milli = 0, ref_milli = 0, tip_lock = 0 WHERE id = ?')
          .run(amount, promo, u.id);
        db.prepare("INSERT INTO ledger (user_id,kind,amount,ref,promo) VALUES (?, 'staff', ?, 'staff-reset', ?)").run(u.id, amount, promo);
        return { uuid, name: u.name, paidRemoved: u.balance - u.promo_balance, balance: target };
      }));
    } catch (e) { out.push({ uuid, error: e.message }); }
  }
  return out;
}
