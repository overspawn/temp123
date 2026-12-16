// Staff accounts (src/staffList.js: STAFF_UUIDS plus the plugin config's admins): advertising and testing.
// scripts/staff.js resets them all; POST /staff/join resets a staff member when they join. Neither can touch anyone
// who isn't staff, and a reset only ever leaves promo coins, so this can't create coins with real value.
// A reset leaves each staff account holding exactly STAFF_BALANCE staff coins. Staff coins are promo coins: house
// games only, never tipped, winnings stay promo, and the reserve never counts them. Any paid coins the account held
// are removed (staff never hold ETH-backed coins), and so are unclaimed rakeback and referral earnings.
import { getOrCreateUser, tx } from './ledger.js';
import { staffUuids } from './staffList.js';

/** Reset every current staff account (scripts/staff.js). */
export function resetStaff(db, cfg) {
  return [...staffUuids()].map((uuid) => resetOne(db, cfg, uuid));
}

/** Reset one staff account to its staff coins. Called by scripts/staff.js and when a staff member joins the server
 *  (POST /staff/join): only for UUIDs that are staff right now, so it can't touch anyone else. */
export function resetOne(db, cfg, uuid) {
  uuid = String(uuid).toLowerCase();
  if (!staffUuids().has(uuid)) return { uuid, error: 'not staff' };
  {
    try {
      return tx(db, () => {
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
      });
    } catch (e) { return { uuid, error: e.message }; }
  }
}
