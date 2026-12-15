// Promo coins given by hand: advertising, development, giveaways, staff testing. Not reachable from
// the API, the plugin or any command in game: only scripts/promo.js calls this, run as root on the server.
// Promo coins look like normal coins but can only be played against the house and are never tipped
// (see "promo coins" in ledger.js).
import { getOrCreateUser, credit, tx } from './ledger.js';

export function grantPromo(db, cfg, mcUuid, name, units, reason) {
  if (!Number.isInteger(units) || units <= 0) throw new Error('amount must be a positive whole number of units');
  if (units > cfg.promo.maxGrant) throw new Error(`a single grant is limited to ${(cfg.promo.maxGrant / cfg.unitsPerCoin).toFixed(2)} coins (PROMO_MAX_GRANT)`);
  reason = String(reason ?? '').trim();
  if (reason.length < 3 || reason.length > 80) throw new Error('give a reason (3-80 characters), e.g. "advertisement", "dev testing"');
  return tx(db, () => {
    const u = getOrCreateUser(db, mcUuid, name);
    credit(db, u.id, units, units, 'bonus', 'PROMO:' + reason);
    db.prepare('INSERT INTO promo_grants (user_id, amount, reason) VALUES (?,?,?)').run(u.id, units, reason);
    return db.prepare('SELECT balance, promo_balance FROM users WHERE id = ?').get(u.id);
  });
}
