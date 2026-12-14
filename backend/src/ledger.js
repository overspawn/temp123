import { config } from './config.js';
import { newSeed } from './fair.js';
import { deriveAddress } from './hd.js';

const tx = (db, fn) => {
  db.exec('BEGIN IMMEDIATE');
  try { const r = fn(); db.exec('COMMIT'); return r; }
  catch (e) { db.exec('ROLLBACK'); throw e; }
};

export function getOrCreateUser(db, mcUuid) {
  const found = db.prepare('SELECT * FROM users WHERE mc_uuid = ?').get(mcUuid);
  if (found) return found;
  db.prepare('INSERT INTO users (mc_uuid, server_seed, client_seed) VALUES (?,?,?)')
    .run(mcUuid, newSeed(), newSeed().slice(0, 16));
  return db.prepare('SELECT * FROM users WHERE mc_uuid = ?').get(mcUuid);
}

// Self-attestation: the player confirms in the in-game popup that they are 18+ and
// accept the terms. We store the version and time. No ID check is performed.
// Permanent self-exclusion / "I'm under 18" report. Irreversible by design: the
// account can never bet, deposit or re-attest, and any remaining coins are forfeited
// (they stay frozen on the row; they were never redeemable anyway).
export function lockAccount(db, userId, reason) {
  if (!['under18', 'self_exclude'].includes(reason)) throw new Error('invalid reason');
  db.prepare("UPDATE users SET locked_at = COALESCE(locked_at, datetime('now')), lock_reason = COALESCE(lock_reason, ?) WHERE id = ?")
    .run(reason, userId);
}

export function attest(db, userId, termsVersion) {
  if (db.prepare('SELECT locked_at FROM users WHERE id = ?').get(userId).locked_at)
    throw new Error('account is permanently locked');
  if (termsVersion !== config.termsVersion) throw new Error('outdated terms version');
  tx(db, () => {
    db.prepare("UPDATE users SET age_verified = 1, attested_at = datetime('now'), terms_version = ? WHERE id = ?")
      .run(termsVersion, userId);
    db.prepare('INSERT INTO attestations (user_id, terms_version) VALUES (?, ?)').run(userId, termsVersion);
  });
}

// Assign (once) and return the user's personal deposit address. Index = user id.
export function getDepositAddress(db, user) {
  if (user.locked_at) throw new Error('account is permanently locked');
  if (!user.age_verified || user.terms_version !== config.termsVersion)
    throw new Error('you must confirm you are 18+ and accept the current terms');
  if (user.deposit_address) return user.deposit_address;
  const addr = deriveAddress(config.depositXpub, user.id);
  db.prepare('UPDATE users SET deposit_address = ? WHERE id = ?').run(addr, user.id);
  return addr;
}

export const weiToCoins = (wei) =>
  Number((BigInt(wei) * BigInt(config.coinsPerEth)) / 10n ** 18n);

// Credit a confirmed on-chain deposit exactly once. Returns coins credited, or 0 if seen.
// key: a unique id per transfer (one transaction can contain several internal transfers).
// legacyHash: the plain tx hash, so deposits recorded by older versions are not re-credited.
export function creditDeposit(db, userId, key, wei, legacyHash = null) {
  const txHash = key;
  return tx(db, () => {
    if (db.prepare('SELECT 1 FROM deposits WHERE tx_hash = ?').get(txHash)) return 0;
    if (legacyHash && legacyHash !== key && db.prepare('SELECT 1 FROM deposits WHERE tx_hash = ?').get(legacyHash)) return 0;
    // Deposits to a locked account are recorded (so they are visible for review and not
    // reprocessed) but credit nothing.
    if (db.prepare('SELECT locked_at FROM users WHERE id = ?').get(userId).locked_at) {
      db.prepare('INSERT INTO deposits (tx_hash,user_id,wei,coins) VALUES (?,?,?,0)').run(txHash, userId, String(wei));
      return 0;
    }
    const coins = weiToCoins(wei);
    if (coins <= 0) return 0;
    db.prepare('INSERT INTO deposits (tx_hash,user_id,wei,coins) VALUES (?,?,?,?)')
      .run(txHash, userId, String(wei), coins);
    db.prepare('UPDATE users SET balance = balance + ? WHERE id = ?').run(coins, userId);
    db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'deposit', ?, ?)")
      .run(userId, coins, txHash);
    return coins;
  });
}

// Debit the wager, run the game, credit any payout, record everything atomically.
// play(user) -> { payout, result }
export function placeBet(db, userId, game, wager, play, hashSeed) {
  if (!Number.isInteger(wager) || wager < config.minBet || wager > config.maxBet)
    throw new Error(`wager must be an integer between ${config.minBet} and ${config.maxBet}`);
  return tx(db, () => {
    const u = db.prepare('SELECT * FROM users WHERE id = ?').get(userId);
    if (u.locked_at) throw new Error('account is permanently locked');
    if (!u.age_verified || u.terms_version !== config.termsVersion)
      throw new Error('you must confirm you are 18+ and accept the current terms');
    if (u.balance < wager) throw new Error('insufficient balance');
    const { payout, result } = play(u);
    db.prepare('UPDATE users SET balance = balance - ? + ?, nonce = nonce + 1 WHERE id = ?')
      .run(wager, payout, userId);
    db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'bet', ?, ?)")
      .run(userId, -wager, game);
    if (payout > 0)
      db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'win', ?, ?)")
        .run(userId, payout, game);
    db.prepare(`INSERT INTO bets (user_id,game,wager,payout,server_seed_hash,client_seed,nonce,result)
                VALUES (?,?,?,?,?,?,?,?)`)
      .run(userId, game, wager, payout, hashSeed(u.server_seed), u.client_seed, u.nonce, result);
    return { balance: u.balance - wager + payout, wager, payout, result, nonce: u.nonce };
  });
}
